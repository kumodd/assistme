import SunboProtocol
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// Tab 2: Remote Ask Sunbo — multi-turn BLE-streamed Gemma 4 executive Q&A executed on Sovereign Vault,
/// with precision `[S#]` citation routing, follow-up suggestions, 1-tap executive actions, and searchable history.
public struct AskSunboTab: View {
    @Bindable public var controller: RemoteSovereignController
    public let onOpenTranscript: (String) -> Void
    public var onOpenMemoryInVault: (String) -> Void = { _ in }
    public var onOpenSettings: () -> Void = {}

    @State private var questionText: String = ""
    @State private var historySearchQuery: String = ""
    @State private var expandedAuditId: String?
    @State private var confirmClearHistory: Bool = false
    @FocusState private var composerFocused: Bool

    private func dynamicContextPrompts() -> [String] {
        var prompts: [String] = []
        if let latestSession = controller.snapshot.conversationSessions.first {
            let title = latestSession.title.isEmpty ? "my latest session" : latestSession.title
            prompts.append("Summarize key decisions & next steps from \(title)")
        }
        let openCommitCount = controller.snapshot.commitments.filter { $0.statusName != "COMPLETED" }.count
        if openCommitCount > 0 {
            prompts.append("Which of my \(openCommitCount) open commitments have upcoming deadlines?")
        }
        if let risk = controller.snapshot.risks.first {
            prompts.append("What evidence backs risk: \"\(String(risk.description.prefix(48)))\"?")
        }
        prompts.append("What commitments am I waiting on others to finish?")
        return Array(prompts.prefix(4))
    }

    public init(
        controller: RemoteSovereignController,
        onOpenTranscript: @escaping (String) -> Void,
        onOpenMemoryInVault: @escaping (String) -> Void = { _ in },
        onOpenSettings: @escaping () -> Void = {}
    ) {
        self.controller = controller
        self.onOpenTranscript = onOpenTranscript
        self.onOpenMemoryInVault = onOpenMemoryInVault
        self.onOpenSettings = onOpenSettings
    }

    private var hasActiveThread: Bool {
        controller.latestAskAnswer != nil || !controller.askSessionTurns.isEmpty
    }

    private var spokenTranscriptIds: Set<String> {
        Set(
            controller.snapshot.segmentsWithTranscripts
                .filter { $0.segment.sessionId != "manual_notes" }
                .compactMap { $0.transcript?.transcriptId }
        )
    }

    private var memoryTitleById: [String: String] {
        var map: [String: String] = [:]
        for m in controller.snapshot.activeMemories + controller.snapshot.archivedMemories {
            map[m.memoryId] = m.title
        }
        return map
    }

    private var filteredHistory: [RemoteAskAuditDto] {
        let q = historySearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return controller.snapshot.askHistory }
        return controller.snapshot.askHistory.filter {
            $0.question.lowercased().contains(q) || $0.answer.lowercased().contains(q)
        }
    }

    public var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 16) {
                        headerSection

                        if !controller.isReady {
                            InlineOfflineGateBanner(
                                featureName: "Live Ask Sunbo",
                                detail: "Past Q&A threads below remain readable offline. Connect to Sovereign Vault over Bluetooth to run local LLM search & inference."
                            )
                        }

                        if hasActiveThread {
                            activeThreadHeader
                        }

                        if controller.askSessionTurns.count > 1 {
                            ForEach(Array(controller.askSessionTurns.dropLast())) { turn in
                                priorTurnCard(turn)
                            }
                        }

                        if controller.isAskingRemote || controller.askPartialInterrupted {
                            AskStreamingAnswerCardView(controller: controller)
                        } else if let latest = controller.latestAskAnswer {
                            latestAnswerCard(latest)
                        } else {
                            starterPromptsCard
                        }

                        historySection
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 10)
                    .padding(.bottom, 20)
                }
                .scrollDismissesKeyboard(.interactively)

                composerBar
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .sunboInlineNavigationBar()
            .onAppear(perform: consumePrefillIfNeeded)
            .onChange(of: controller.prefillAskQuestion) { _, _ in
                consumePrefillIfNeeded()
            }
            .alert("Clear All Ask History?", isPresented: $confirmClearHistory) {
                Button("Clear History", role: .destructive) {
                    controller.clearAskHistory()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This permanently deletes past Q&A entries from your Sovereign Vault while keeping all transcripts, memories, and tasks intact.")
            }
        }
    }

    private var headerSection: some View {
        HStack(alignment: .center) {
            VStack(alignment: .leading, spacing: 2) {
                Text("Ask Sunbo")
                    .font(.title.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text("\(controller.snapshot.activeMemories.count) memories • \(controller.insights.openTasksCount) open tasks")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkMuted)
            }
            Spacer()
            HStack(spacing: 8) {
                Circle()
                    .fill(controller.isReady ? SunboPalette.emerald : SunboPalette.amber)
                    .frame(width: 8, height: 8)
                Button(action: onOpenSettings) {
                    Image(systemName: "gearshape.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .frame(width: 34, height: 34)
                        .background(SunboPalette.surface)
                        .clipShape(Circle())
                        .overlay(Circle().stroke(SunboPalette.border, lineWidth: 1))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Settings")
            }
        }
    }

    private var activeThreadHeader: some View {
        HStack {
            StatusPill(
                controller.askSessionTurns.count > 1
                    ? "Active Thread • \(controller.askSessionTurns.count) turns"
                    : "Active Thread • Follow-ups ready",
                fg: SunboPalette.emerald,
                bg: SunboPalette.emeraldSoft,
                dot: true
            )
            Spacer()
            SoftPillButton(
                "New Chat",
                systemImage: "arrow.counterclockwise",
                fg: SunboPalette.inkPrimary,
                bg: SunboPalette.surface,
                border: SunboPalette.border
            ) {
                controller.startNewAskSession()
            }
        }
    }

    private func priorTurnCard(_ turn: AskAnswerState) -> some View {
        MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle, padding: 14) {
            Text(turn.question)
                .font(.subheadline.weight(.bold))
                .foregroundStyle(SunboPalette.inkPrimary)
            MarkdownBlockText(turn.answer, font: .footnote)
        }
    }

    private var starterPromptsCard: some View {
        let contextChips = dynamicContextPrompts()
        return MindSurfaceCard {
            Text("Suggested For You")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(SunboPalette.inkPrimary)

            VStack(alignment: .leading, spacing: 8) {
                ForEach(contextChips, id: \.self) { prompt in
                    Button {
                        questionText = prompt
                        submitQuestion()
                    } label: {
                        HStack {
                            Image(systemName: "sparkle")
                                .font(.caption)
                                .foregroundStyle(SunboPalette.heroCoral)
                            Text(prompt)
                                .font(.subheadline)
                                .foregroundStyle(SunboPalette.inkPrimary)
                                .multilineTextAlignment(.leading)
                            Spacer()
                            Image(systemName: "arrow.up.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                        .padding(11)
                        .background(SunboPalette.surfaceMuted)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .buttonStyle(.plain)
                    .disabled(!controller.isReady)
                }
            }
        }
    }

    private func latestAnswerCard(_ ans: AskAnswerState) -> some View {
        let spokenIds = spokenTranscriptIds
        return MindSurfaceCard(borderColor: SunboPalette.linkBlue.opacity(0.35)) {
            HStack {
                Text(ans.grounded ? (ans.detectedIntentLabel ?? "Grounded Answer") : "Vault Answer")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(ans.grounded ? SunboPalette.emerald : SunboPalette.linkBlue)
                Spacer()
                HStack(spacing: 12) {
                    Button {
                        SunboClipboard.copySensitive("\(ans.question)\n\n\(ans.answer)")
                        controller.showNotice("Copied answer (auto-expires from clipboard in 60s).")
                    } label: {
                        Image(systemName: "doc.on.doc")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkSecondary)
                    }
                    .buttonStyle(.plain)

                    ShareLink(item: "\(ans.question)\n\n\(ans.answer)") {
                        Image(systemName: "square.and.arrow.up")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkSecondary)
                    }
                    .buttonStyle(.plain)

                    Menu {
                        Button {
                            controller.captureManualMemory(
                                title: String(ans.question.prefix(58)),
                                content: ans.answer,
                                category: "FACT",
                                pinned: true,
                                createTask: false
                            )
                        } label: {
                            Label("Save to 2nd Mind", systemImage: "bookmark")
                        }
                        Button {
                            controller.createManualTask(
                                title: String(ans.question.prefix(64)),
                                notes: String(ans.answer.prefix(260)),
                                dueLabel: nil,
                                priority: 1
                            )
                            controller.showNotice("Added to Open Tasks.")
                        } label: {
                            Label("Create Task", systemImage: "checkmark.circle.badge.plus")
                        }
                    } label: {
                        Image(systemName: "ellipsis.circle")
                            .font(.subheadline)
                            .foregroundStyle(SunboPalette.inkSecondary)
                    }
                }
            }

            Text(ans.question)
                .font(.headline.weight(.bold))
                .foregroundStyle(SunboPalette.inkPrimary)

            MarkdownBlockText(ans.answer)

            if !ans.citedSources.isEmpty {
                Divider()
                VStack(alignment: .leading, spacing: 8) {
                    Text("Verified Sources (\(ans.citedSources.count))")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkSecondary)

                    ForEach(ans.citedSources) { src in
                        let isSpokenClip = !src.transcriptId.isEmpty && spokenIds.contains(src.transcriptId)
                        let hasVaultMem = !(src.memoryId ?? "").isEmpty
                        let canNavigate = isSpokenClip || hasVaultMem
                        Button {
                            if isSpokenClip {
                                onOpenTranscript(src.transcriptId)
                            } else if let mid = src.memoryId, !mid.isEmpty {
                                onOpenMemoryInVault(mid)
                            }
                        } label: {
                            HStack(alignment: .top, spacing: 10) {
                                Text("S\(src.sourceIndex)")
                                    .font(.caption2.weight(.bold).monospacedDigit())
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 3)
                                    .background(SunboPalette.linkBlue)
                                    .clipShape(Capsule())

                                VStack(alignment: .leading, spacing: 3) {
                                    Text(
                                        src.sourceLabel ?? (
                                            isSpokenClip
                                                ? "Audio Transcript • \(SunboFormatters.formatTimestampShort(src.timestampMs))"
                                                : "\(SunboFormatters.formatHumanEnum(src.ownerType)) • \(SunboFormatters.formatTimestampShort(src.timestampMs))"
                                        )
                                    )
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(canNavigate ? SunboPalette.linkBlue : SunboPalette.inkPrimary)
                                    if src.speakerLabel != nil || src.relativeTimestampLabel != nil || src.verificationLabel != nil {
                                        let meta = [src.speakerLabel, src.relativeTimestampLabel, src.verificationLabel].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " • ")
                                        if !meta.isEmpty {
                                            Text(meta)
                                                .font(.caption2.weight(.semibold))
                                                .foregroundStyle(SunboPalette.inkMuted)
                                        }
                                    }
                                    Text(src.snippet)
                                        .font(.caption)
                                        .foregroundStyle(SunboPalette.inkSecondary)
                                        .lineLimit(2)
                                }
                                Spacer()
                                if canNavigate {
                                    Image(systemName: "chevron.right")
                                        .font(.caption2)
                                        .foregroundStyle(SunboPalette.inkMuted)
                                }
                            }
                            .padding(10)
                            .background(SunboPalette.surfaceMuted)
                            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .disabled(!canNavigate)
                    }
                }
            }

            if !ans.followUpSuggestions.isEmpty {
                Divider()
                VStack(alignment: .leading, spacing: 6) {
                    Text("Suggested Follow-Ups")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkMuted)
                    ForEach(ans.followUpSuggestions, id: \.self) { suggestion in
                        Button {
                            if controller.isReady && !controller.isAskingRemote {
                                controller.askQuestion(suggestion)
                            }
                        } label: {
                            HStack {
                                Text(suggestion)
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                    .multilineTextAlignment(.leading)
                                Spacer()
                                Image(systemName: "arrow.up.circle.fill")
                                    .foregroundStyle(SunboPalette.linkBlue)
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 9)
                            .background(SunboPalette.linkBlueSoft.opacity(0.65))
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .disabled(!controller.isReady || controller.isAskingRemote)
                    }
                }
            }
        }
    }

    private var historySection: some View {
        let spokenIds = spokenTranscriptIds
        let memTitles = memoryTitleById
        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                GallerySectionLabel("Ask History", subtitle: "\(controller.snapshot.askHistory.count) question(s)")
                Spacer()
                if !controller.snapshot.askHistory.isEmpty {
                    Button("Clear All") {
                        confirmClearHistory = true
                    }
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(SunboPalette.inkMuted)
                }
            }

            if controller.snapshot.askHistory.count >= 3 {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(SunboPalette.inkMuted)
                    TextField("Search past questions & answers…", text: $historySearchQuery)
                        .font(.subheadline)
                    if !historySearchQuery.isEmpty {
                        Button { historySearchQuery = "" } label: {
                            Image(systemName: "xmark.circle.fill").foregroundStyle(SunboPalette.inkMuted)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background(SunboPalette.surface)
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))
            }

            if filteredHistory.isEmpty {
                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle, padding: 16) {
                    Text(
                        controller.snapshot.askHistory.isEmpty
                            ? "Your Q&A history with Sovereign Vault will appear here."
                            : "No past Q&A matches this search."
                    )
                    .font(.footnote)
                    .foregroundStyle(SunboPalette.inkMuted)
                }
            } else {
                LazyVStack(alignment: .leading, spacing: 10) {
                    ForEach(filteredHistory) { item in
                        let isExpanded = expandedAuditId == item.queryId
                        let citedMems = SunboFormatters.decodeJsonStringList(item.citedMemoryIdsJson)
                        let citedTrs = SunboFormatters.decodeJsonStringList(item.citedTranscriptIdsJson).filter { spokenIds.contains($0) }
                        MindSurfaceCard(padding: 14) {
                            Button {
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    expandedAuditId = isExpanded ? nil : item.queryId
                                }
                            } label: {
                                HStack(alignment: .top) {
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(item.question)
                                            .font(.subheadline.weight(.bold))
                                            .foregroundStyle(SunboPalette.inkPrimary)
                                            .multilineTextAlignment(.leading)
                                        Text(SunboFormatters.formatTimestampShort(item.createdAtMs))
                                            .font(.caption2)
                                            .foregroundStyle(SunboPalette.inkMuted)
                                    }
                                    Spacer()
                                    Image(systemName: isExpanded ? "chevron.up" : "chevron.down")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(SunboPalette.inkMuted)
                                }
                            }
                            .buttonStyle(.plain)

                            if isExpanded {
                                Divider()
                                MarkdownBlockText(item.answer, font: .subheadline)

                                if !citedMems.isEmpty || !citedTrs.isEmpty {
                                    ScrollView(.horizontal, showsIndicators: false) {
                                        HStack(spacing: 6) {
                                            ForEach(citedMems.prefix(4), id: \.self) { mid in
                                                let label = memTitles[mid].map { String($0.prefix(24)) } ?? "Vault Memory"
                                                SoftPillButton(label, systemImage: "brain", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, border: nil) {
                                                    onOpenMemoryInVault(mid)
                                                }
                                            }
                                            ForEach(Array(citedTrs.prefix(4).enumerated()), id: \.element) { idx, tid in
                                                SoftPillButton("Audio Clip \(idx + 1)", systemImage: "waveform") {
                                                    onOpenTranscript(tid)
                                                }
                                            }
                                        }
                                    }
                                }

                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 8) {
                                        SoftPillButton("Ask Follow-Up", systemImage: "arrowshape.turn.up.left") {
                                            questionText = "Regarding \"\(item.question.prefix(40))\": "
                                            composerFocused = true
                                        }
                                        SoftPillButton("Copy", systemImage: "doc.on.doc") {
                                            SunboClipboard.copySensitive("\(item.question)\n\n\(item.answer)")
                                            controller.showNotice("Copied Q&A (expires in 60s).")
                                        }
                                        SoftPillButton("Delete", systemImage: "trash", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, border: nil) {
                                            controller.deleteAskHistoryItem(item.queryId)
                                        }
                                    }
                                }
                            } else {
                                Text(item.answer)
                                    .font(.footnote)
                                    .foregroundStyle(SunboPalette.inkSecondary)
                                    .lineLimit(2)
                            }
                        }
                    }
                }
            }
        }
    }

    private var composerBar: some View {
        HStack(alignment: .bottom, spacing: 10) {
            TextField(
                hasActiveThread ? "Ask a follow-up question…" : "Ask your Sovereign Vault anything…",
                text: $questionText,
                axis: .vertical
            )
            .lineLimit(1...4)
            .focused($composerFocused)
            .font(.subheadline)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(SunboPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .stroke(SunboPalette.border, lineWidth: 1)
            )
            .onSubmit(submitQuestion)

            if controller.isAskingRemote {
                Button {
                    controller.stopAskAi()
                } label: {
                    Image(systemName: "stop.fill")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(width: 42, height: 42)
                        .background(SunboPalette.heroCoral)
                        .clipShape(Circle())
                }
                .buttonStyle(.plain)
            } else {
                Button(action: submitQuestion) {
                    Image(systemName: "arrow.up")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(width: 42, height: 42)
                        .background(canSend ? SunboPalette.heroCoral : SunboPalette.inkMuted.opacity(0.35))
                        .clipShape(Circle())
                }
                .buttonStyle(.plain)
                .disabled(!canSend)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(SunboPalette.canvas.opacity(0.96))
        .overlay(alignment: .top) { Divider() }
    }

    private var canSend: Bool {
        controller.isReady && !questionText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    private func submitQuestion() {
        let q = questionText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        questionText = ""
        composerFocused = false
        controller.askQuestion(q)
    }

    private func consumePrefillIfNeeded() {
        guard let pre = controller.prefillAskQuestion?.trimmingCharacters(in: .whitespacesAndNewlines), !pre.isEmpty else {
            return
        }
        controller.prefillAskQuestion = nil
        questionText = pre
        composerFocused = true
    }
}

private struct AskStreamingAnswerCardView: View {
    let controller: RemoteSovereignController

    var body: some View {
        let stage = controller.askStageLabel ?? "Generating…"
        MindSurfaceCard(borderColor: (controller.askPartialInterrupted ? SunboPalette.amber : SunboPalette.heroCoral).opacity(0.45)) {
            HStack {
                HStack(spacing: 8) {
                    if controller.askPartialInterrupted {
                        Image(systemName: "wifi.exclamationmark")
                            .foregroundStyle(SunboPalette.amber)
                        Text("Connection dropped — partial response preserved")
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(SunboPalette.amber)
                    } else {
                        Circle()
                            .fill(SunboPalette.heroCoral)
                            .frame(width: 8, height: 8)
                        Text(stage)
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(SunboPalette.heroCoral)
                    }
                }
                Spacer()
                if controller.isAskingRemote {
                    SoftPillButton("Stop", systemImage: "stop.fill", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, border: nil) {
                        controller.stopAskAi()
                    }
                }
            }

            if controller.streamingAskText.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    SkeletonBlock(height: 13, widthFraction: 0.92)
                    SkeletonBlock(height: 13, widthFraction: 0.78)
                    SkeletonBlock(height: 13, widthFraction: 0.56)
                }
                .padding(.top, 2)
            } else {
                MarkdownBlockText(controller.streamingAskText)
            }
        }
        .transaction { $0.animation = nil }
    }
}
