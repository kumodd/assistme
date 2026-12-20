import SunboProtocol
import SwiftUI

/// Clean, message-first Transcript Timeline with ZERO stacked/inline timeline headers.
/// Search and scope/speaker filters tuck neatly into compact navigation icons; a single
/// uncluttered AI prompt bar and rich Markdown response drawer sit above the composer.
public struct TranscriptChatTimelineView: View {
    @Bindable public var controller: RemoteSovereignController
    public var initialSessionId: String? = nil

    @State private var selectedSessionId: String?
    @State private var selectedSpeakerFilter: String?
    @State private var todayOnly: Bool = false
    @State private var searchQuery: String = ""
    @State private var isSearchExpanded: Bool = false
    @State private var showInlineAi: Bool = true
    @State private var isAiDrawerExpanded: Bool = false
    @State private var askInput: String = ""
    @State private var showSettingsSheet: Bool = false
    @State private var timelineAiHistory: [AskAnswerState] = []
    @State private var selectedHistoryIndex: Int?
    @State private var evidenceTarget: EvidenceLookupTarget?
    @State private var renamingOldLabel: String?
    @State private var renamingTurn: RemoteSpeakerTurnDto?
    @State private var renamingSessionId: String?
    @State private var renameDraft: String = ""
    @State private var editingTranscript: RemoteTranscriptDto?
    @State private var transcriptEditDraft: String = ""

    public init(controller: RemoteSovereignController, initialSessionId: String? = nil) {
        self.controller = controller
        self.initialSessionId = initialSessionId
        _selectedSessionId = State(initialValue: initialSessionId)
    }

    private struct TimelineEntry: Identifiable {
        let id: String
        let sessionId: String
        let sessionTitle: String
        let captureModeName: String
        let speakerLabel: String
        let text: String
        let timestampMs: Int64
        let linkedSegment: RemoteSegmentDto?
        let linkedTranscript: RemoteTranscriptDto?
        let linkedTurn: RemoteSpeakerTurnDto?
    }

    private struct CommonPrompt: Identifiable {
        let id: String
        let label: String
        let icon: String
        let prompt: String
        let extraHint: String?
    }

    private var sortedSessions: [RemoteConversationSessionDto] {
        controller.snapshot.conversationSessions.sorted { $0.updatedAtMs > $1.updatedAtMs }
    }

    private var activeSession: RemoteConversationSessionDto? {
        guard let sid = selectedSessionId else { return nil }
        return sortedSessions.first { $0.sessionId == sid }
    }

    private var activeScopeLabel: String {
        if let s = activeSession {
            return s.title.isEmpty ? SunboFormatters.formatHumanEnum(s.captureModeName) : s.title
        }
        return todayOnly ? "today's transcripts" : "these transcripts"
    }

    private var promptTargetPhrase: String {
        let scope: String
        if let s = activeSession {
            let name = s.title.isEmpty ? SunboFormatters.formatHumanEnum(s.captureModeName) : s.title
            scope = "this session (\(name))"
        } else {
            scope = todayOnly ? "today's transcripts" : "all transcripts"
        }
        if let sp = selectedSpeakerFilter, !sp.isEmpty {
            return "\(scope) focusing on \(sp)"
        }
        return scope
    }

    private var hasActiveFilter: Bool {
        selectedSessionId != nil || todayOnly || selectedSpeakerFilter != nil
    }

    private var baseScopedEntries: [TimelineEntry] {
        let cal = Calendar.current
        let todayStart = cal.startOfDay(for: Date()).timeIntervalSince1970 * 1000
        let sessLookup = controller.sessionLookupById

        var entries: [TimelineEntry] = []

        if let sid = selectedSessionId {
            let sessTurns = controller.snapshot.speakerTurns
                .filter { $0.sessionId == sid }
                .sorted { $0.startTimeMs < $1.startTimeMs }
            let sessSegs = controller.snapshot.segmentsWithTranscripts
                .filter { $0.segment.sessionId == sid }
                .sorted { $0.segment.startTimestampMs < $1.segment.startTimestampMs }
            let sessMeta = sessLookup[sid]
            let sTitle = sessMeta?.title.isEmpty == false ? sessMeta!.title : SunboFormatters.formatHumanEnum(sessMeta?.captureModeName ?? "Session")
            let modeName = sessMeta?.captureModeName ?? "AMBIENT"

            if !sessTurns.isEmpty {
                for turn in sessTurns {
                    let speaker = turn.speakerDisplayName.isEmpty ? turn.speakerLabel : turn.speakerDisplayName
                    let matchSeg = sessSegs.min { abs($0.segment.startTimestampMs - turn.startTimeMs) < abs($1.segment.startTimestampMs - turn.startTimeMs) }
                    entries.append(TimelineEntry(
                        id: "turn-\(turn.turnId)",
                        sessionId: sid,
                        sessionTitle: sTitle,
                        captureModeName: modeName,
                        speakerLabel: speaker,
                        text: turn.text,
                        timestampMs: turn.startTimeMs,
                        linkedSegment: matchSeg?.segment,
                        linkedTranscript: matchSeg?.transcript,
                        linkedTurn: turn
                    ))
                }
            } else {
                for row in sessSegs {
                    guard let tr = row.transcript else { continue }
                    let text = tr.text.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !text.isEmpty else { continue }
                    entries.append(TimelineEntry(
                        id: "tr-\(tr.transcriptId)",
                        sessionId: sid,
                        sessionTitle: sTitle,
                        captureModeName: modeName,
                        speakerLabel: tr.speakerLabel?.isEmpty == false ? tr.speakerLabel! : "Speaker",
                        text: text,
                        timestampMs: tr.startTimeMs > 0 ? tr.startTimeMs : row.segment.startTimestampMs,
                        linkedSegment: row.segment,
                        linkedTranscript: tr,
                        linkedTurn: nil
                    ))
                }
            }
        } else {
            let rows = controller.snapshot.segmentsWithTranscripts
                .sorted { $0.segment.startTimestampMs < $1.segment.startTimestampMs }
            for row in rows {
                guard let tr = row.transcript else { continue }
                let ts = tr.startTimeMs > 0 ? tr.startTimeMs : row.segment.startTimestampMs
                if todayOnly && Double(ts) < todayStart { continue }
                let text = tr.text.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !text.isEmpty else { continue }
                let sessMeta = sessLookup[row.segment.sessionId]
                let modeName = sessMeta?.captureModeName ?? row.segment.captureModeName
                let sTitle = sessMeta?.title.isEmpty == false ? sessMeta!.title : SunboFormatters.formatHumanEnum(modeName)
                entries.append(TimelineEntry(
                    id: "seg-\(tr.transcriptId)",
                    sessionId: row.segment.sessionId,
                    sessionTitle: sTitle,
                    captureModeName: modeName,
                    speakerLabel: tr.speakerLabel?.isEmpty == false ? tr.speakerLabel! : "Speaker",
                    text: text,
                    timestampMs: ts,
                    linkedSegment: row.segment,
                    linkedTranscript: tr,
                    linkedTurn: nil
                ))
            }
        }

        return entries
    }

    private var availableSpeakers: [String] {
        var seen = Set<String>()
        var out: [String] = []
        for e in baseScopedEntries {
            if seen.insert(e.speakerLabel).inserted {
                out.append(e.speakerLabel)
            }
        }
        return out
    }

    private var timelineEntries: [TimelineEntry] {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return baseScopedEntries.filter { entry in
            if let sp = selectedSpeakerFilter, entry.speakerLabel != sp { return false }
            if q.isEmpty { return true }
            return entry.text.lowercased().contains(q) ||
                entry.speakerLabel.lowercased().contains(q) ||
                entry.sessionTitle.lowercased().contains(q)
        }
    }

    private var primaryPrompts: [CommonPrompt] {
        let target = promptTargetPhrase
        return [
            CommonPrompt(id: "sum", label: "Summarize", icon: "doc.text", prompt: "Summarize key takeaways from \(target) in crisp bullets with headings.", extraHint: nil),
            CommonPrompt(id: "actions", label: "Action Items", icon: "checklist", prompt: "List all action items, owners, and deadlines from \(target) as a checklist.", extraHint: nil),
            CommonPrompt(id: "decisions", label: "Decisions", icon: "checkmark.seal", prompt: "Separate confirmed decisions from tentative ideas in \(target).", extraHint: nil),
            CommonPrompt(id: "risks", label: "Risks", icon: "exclamationmark.triangle", prompt: "Highlight risks, objections, and unresolved blockers mentioned in \(target).", extraHint: nil),
            CommonPrompt(id: "email", label: "Email", icon: "envelope", prompt: "Draft a concise follow-up email summarizing \(target) and next steps.", extraHint: nil)
        ]
    }

    private var overflowPrompts: [CommonPrompt] {
        let target = promptTargetPhrase
        let extra: [CommonPrompt] = [
            CommonPrompt(id: "deadlines", label: "Deadlines", icon: "calendar", prompt: "Extract every date, deadline, and time commitment from \(target).", extraHint: nil),
            CommonPrompt(id: "promises", label: "Who Promised?", icon: "person.2", prompt: "Who promised what to whom in \(target)?", extraHint: nil),
            CommonPrompt(id: "quotes", label: "Key Quotes", icon: "quote.opening", prompt: "Pull the 3 most important verbatim quotes with speakers from \(target).", extraHint: nil),
            CommonPrompt(id: "status", label: "Vault Status", icon: "bolt.circle", prompt: "Vault status", extraHint: nil)
        ]
        let customs = controller.keyBundle.effectiveCustomToolPrompts.map { preset in
            CommonPrompt(id: "c-\(preset.id)", label: preset.title, icon: "sparkles", prompt: preset.prompt, extraHint: preset.systemHint.isEmpty ? nil : preset.systemHint)
        }
        return extra + customs
    }

    private var displayedAnswer: AskAnswerState? {
        if let idx = selectedHistoryIndex, timelineAiHistory.indices.contains(idx) {
            return timelineAiHistory[idx]
        }
        return controller.timelineAskAnswer ?? timelineAiHistory.last
    }

    public var body: some View {
        let entries = timelineEntries

        VStack(spacing: 0) {
            if isSearchExpanded || !searchQuery.isEmpty {
                inlineSearchField
            }

            ScrollView {
                LazyVStack(alignment: .leading, spacing: 8) {
                    if entries.isEmpty {
                        emptyStateView
                    } else {
                        ForEach(Array(entries.enumerated()), id: \.element.id) { idx, entry in
                            let prev = idx > 0 ? entries[idx - 1] : nil
                            let isGrouped = prev?.speakerLabel == entry.speakerLabel &&
                                prev?.sessionId == entry.sessionId &&
                                abs(entry.timestampMs - (prev?.timestampMs ?? 0)) < 120_000
                            transcriptBubble(entry, grouped: isGrouped)
                        }
                    }

                    if let liveCap = controller.liveCaption,
                       controller.liveStatus?.isListening == true,
                       !liveCap.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        liveCaptionBubble(liveCap)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
            }
            .refreshable {
                if let sid = selectedSessionId, controller.isReady {
                    await controller.fetchSessionTranscriptTier2(sessionId: sid)
                } else {
                    await controller.syncDeltaNow(forceFull: false)
                }
            }

            if showInlineAi && hasAiDrawerContent {
                dockedAiResponseDrawer
            }

            aiPromptRail
            timelineComposerBar
        }
        .background(SunboPalette.canvas.ignoresSafeArea())
        .navigationTitle("")
        .sunboInlineNavigationBar()
        .toolbar {
            ToolbarItemGroup(placement: .sunboTrailing) {
                if !controller.isReady {
                    Button {
                        controller.connectNow()
                    } label: {
                        Image(systemName: "arrow.triangle.2.circlepath")
                            .foregroundStyle(SunboPalette.amber)
                    }
                    .accessibilityLabel("Reconnect Vault")
                }

                Button {
                    withAnimation(.easeInOut(duration: 0.18)) {
                        if isSearchExpanded && !searchQuery.isEmpty {
                            searchQuery = ""
                        }
                        isSearchExpanded.toggle()
                    }
                } label: {
                    Image(systemName: isSearchExpanded ? "xmark" : "magnifyingglass")
                        .foregroundStyle(isSearchExpanded || !searchQuery.isEmpty ? SunboPalette.linkBlue : SunboPalette.inkSecondary)
                }
                .accessibilityLabel("Search Transcripts")

                filterMenu

                if hasAiDrawerContent {
                    Button {
                        withAnimation(.easeInOut(duration: 0.2)) {
                            showInlineAi.toggle()
                        }
                    } label: {
                        Image(systemName: showInlineAi ? "sparkles" : "text.bubble")
                            .foregroundStyle(showInlineAi ? SunboPalette.heroCoral : SunboPalette.inkMuted)
                    }
                    .accessibilityLabel("Toggle AI Panel")
                }
            }
        }
        .task {
            if let sid = selectedSessionId, controller.isReady {
                await controller.fetchSessionTranscriptTier2(sessionId: sid)
            }
        }
        .onAppear {
            seedHistoryIfNeeded()
        }
        .onChange(of: controller.timelineAskAnswer?.queryId) { _, _ in
            seedHistoryIfNeeded()
        }
        .onChange(of: selectedSessionId) { _, _ in
            selectedSpeakerFilter = nil
        }
        .sheet(isPresented: $showSettingsSheet) {
            NavigationStack {
                VaultSettingsTab(controller: controller)
                    .toolbar {
                        ToolbarItem(placement: .sunboLeading) {
                            Button("Done") { showSettingsSheet = false }
                        }
                    }
            }
        }
        .sheet(item: $evidenceTarget) { target in
            TranscriptEvidenceSheet(controller: controller, target: target)
        }
        .alert("Rename Speaker", isPresented: Binding(
            get: { renamingOldLabel != nil },
            set: { if !$0 { renamingOldLabel = nil; renamingTurn = nil; renamingSessionId = nil } }
        )) {
            TextField("Colleague or speaker name", text: $renameDraft)
            Button("Save Everywhere") {
                if let old = renamingOldLabel, let sid = renamingSessionId {
                    controller.renameSpeakerCluster(
                        sessionId: sid,
                        turnId: renamingTurn?.turnId,
                        oldLabel: old,
                        newName: renameDraft
                    )
                }
                renamingOldLabel = nil
                renamingTurn = nil
                renamingSessionId = nil
            }
            Button("Cancel", role: .cancel) {
                renamingOldLabel = nil
                renamingTurn = nil
                renamingSessionId = nil
            }
        } message: {
            Text("Updates this speaker label across transcripts, summaries, and action items.")
        }
        .alert("Edit Transcript", isPresented: Binding(
            get: { editingTranscript != nil },
            set: { if !$0 { editingTranscript = nil } }
        )) {
            TextField("Transcript text", text: $transcriptEditDraft)
            Button("Save") {
                if let tr = editingTranscript {
                    controller.editTranscriptText(transcriptId: tr.transcriptId, segmentId: tr.segmentId, newText: transcriptEditDraft)
                }
                editingTranscript = nil
            }
            Button("Cancel", role: .cancel) { editingTranscript = nil }
        }
    }

    // MARK: - Compact Search & Filter Controls

    private var inlineSearchField: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .font(.caption)
                .foregroundStyle(SunboPalette.inkMuted)
            TextField("Search quotes or speakers…", text: $searchQuery)
                .font(.subheadline)
            if !searchQuery.isEmpty {
                Button { searchQuery = "" } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(SunboPalette.surface, in: Capsule())
        .overlay(Capsule().stroke(SunboPalette.border, lineWidth: 1))
        .padding(.horizontal, 14)
        .padding(.top, 4)
        .padding(.bottom, 6)
    }

    private var filterMenu: some View {
        Menu {
            Section("Scope") {
                Button {
                    selectedSessionId = nil
                    todayOnly = false
                } label: {
                    if selectedSessionId == nil && !todayOnly {
                        Label("All Transcripts", systemImage: "checkmark")
                    } else {
                        Text("All Transcripts")
                    }
                }
                Button {
                    selectedSessionId = nil
                    todayOnly = true
                } label: {
                    if selectedSessionId == nil && todayOnly {
                        Label("Today", systemImage: "checkmark")
                    } else {
                        Text("Today")
                    }
                }
                ForEach(sortedSessions.prefix(8)) { sess in
                    let title = sess.title.isEmpty ? SunboFormatters.formatHumanEnum(sess.captureModeName) : sess.title
                    Button {
                        selectedSessionId = sess.sessionId
                        todayOnly = false
                    } label: {
                        if selectedSessionId == sess.sessionId {
                            Label(title, systemImage: "checkmark")
                        } else {
                            Text(title)
                        }
                    }
                }
            }

            let speakers = availableSpeakers
            if speakers.count >= 2 {
                Section("Speaker") {
                    Button {
                        selectedSpeakerFilter = nil
                    } label: {
                        if selectedSpeakerFilter == nil {
                            Label("All Speakers", systemImage: "checkmark")
                        } else {
                            Text("All Speakers")
                        }
                    }
                    ForEach(speakers, id: \.self) { sp in
                        Button {
                            selectedSpeakerFilter = sp
                        } label: {
                            if selectedSpeakerFilter == sp {
                                Label(sp, systemImage: "checkmark")
                            } else {
                                Text(sp)
                            }
                        }
                    }
                }
            }

            if hasActiveFilter || !searchQuery.isEmpty {
                Divider()
                Button(role: .destructive) {
                    selectedSessionId = nil
                    selectedSpeakerFilter = nil
                    todayOnly = false
                    searchQuery = ""
                } label: {
                    Label("Clear Filters", systemImage: "xmark.circle")
                }
            }

            Divider()
            Button {
                showSettingsSheet = true
            } label: {
                Label("Vault & Models", systemImage: "cpu")
            }
        } label: {
            Image(systemName: hasActiveFilter ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle")
                .foregroundStyle(hasActiveFilter ? SunboPalette.linkBlue : SunboPalette.inkSecondary)
        }
        .accessibilityLabel("Filter Transcripts")
    }

    // MARK: - Empty State & Minimal Chat Bubbles (No Headers)

    private var emptyStateView: some View {
        VStack(spacing: 10) {
            Image(systemName: "bubble.left.and.bubble.right")
                .font(.title2)
                .foregroundStyle(SunboPalette.inkMuted.opacity(0.65))
            Text(hasActiveFilter || !searchQuery.isEmpty ? "No matching transcripts" : "No transcripts yet")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(SunboPalette.inkPrimary)
            Text(hasActiveFilter || !searchQuery.isEmpty
                 ? "Clear your filter or search to view all conversations."
                 : "Captured speech from Sovereign Vault or iPhone appears here cleanly.")
                .font(.caption)
                .foregroundStyle(SunboPalette.inkMuted)
                .multilineTextAlignment(.center)
            if hasActiveFilter || !searchQuery.isEmpty {
                SoftPillButton("Clear Filters", systemImage: "xmark.circle") {
                    searchQuery = ""
                    selectedSpeakerFilter = nil
                    selectedSessionId = nil
                    todayOnly = false
                }
                .padding(.top, 2)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 48)
        .padding(.horizontal, 24)
    }

    private func transcriptBubble(_ entry: TimelineEntry, grouped: Bool) -> some View {
        let tint = SunboPalette.speakerTint(for: entry.speakerLabel)
        let isPlaying = entry.linkedSegment.map { controller.audioPlayer.playingSegmentId == $0.segmentId } ?? false
        let initial = String(entry.speakerLabel.prefix(1)).uppercased()

        return VStack(alignment: .leading, spacing: 5) {
            if !grouped {
                HStack(spacing: 6) {
                    Text(initial)
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(tint)
                        .frame(width: 20, height: 20)
                        .background(tint.opacity(0.16), in: Circle())
                    Text(entry.speakerLabel)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(tint)
                    Text(SunboFormatters.formatTimestampShort(entry.timestampMs))
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(SunboPalette.inkMuted)
                    Spacer()
                    if let seg = entry.linkedSegment, !seg.audioDeleted && controller.isReady {
                        Button {
                            controller.togglePlayClip(seg)
                        } label: {
                            Image(systemName: isPlaying ? "stop.circle.fill" : "play.circle")
                                .font(.subheadline)
                                .foregroundStyle(isPlaying ? SunboPalette.heroCoral : SunboPalette.linkBlue)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(isPlaying ? "Stop Clip" : "Play Clip")
                    }
                    quoteActionsMenu(entry)
                }
            }

            HStack(alignment: .top, spacing: 6) {
                Text(highlightedQuote(entry.text))
                    .font(.subheadline)
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .textSelection(.enabled)

                if grouped {
                    quoteActionsMenu(entry)
                }
            }
        }
        .padding(.horizontal, 13)
        .padding(.vertical, grouped ? 9 : 11)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(SunboPalette.borderSubtle, lineWidth: 1)
        )
        .contextMenu {
            quoteMenuItems(entry)
        }
    }

    private func quoteActionsMenu(_ entry: TimelineEntry) -> some View {
        Menu {
            quoteMenuItems(entry)
        } label: {
            Image(systemName: "ellipsis")
                .font(.caption.weight(.semibold))
                .foregroundStyle(SunboPalette.inkMuted.opacity(0.8))
                .frame(width: 24, height: 20)
        }
        .accessibilityLabel("Quote Actions")
    }

    @ViewBuilder
    private func quoteMenuItems(_ entry: TimelineEntry) -> some View {
        Button {
            let snippet = String(entry.text.prefix(180))
            submitAsk(
                "Regarding this quote by \(entry.speakerLabel): \"\(snippet)\" — explain key context, decisions, or follow-ups.",
                sessionIdOverride: entry.sessionId
            )
        } label: {
            Label("Ask AI About Quote", systemImage: "sparkles")
        }
        .disabled(!controller.isReady || controller.isAskingRemote)

        Divider()

        Button {
            renamingOldLabel = entry.speakerLabel
            renamingTurn = entry.linkedTurn
            renamingSessionId = entry.sessionId
            renameDraft = entry.speakerLabel
        } label: {
            Label("Rename Speaker", systemImage: "person.text.rectangle")
        }
        if let tr = entry.linkedTranscript {
            Button {
                editingTranscript = tr
                transcriptEditDraft = tr.text
            } label: {
                Label("Edit Quote", systemImage: "pencil")
            }
        }
        Button {
            SunboClipboard.copySensitive(entry.text)
            controller.showNotice("Copied quote.")
        } label: {
            Label("Copy Quote", systemImage: "doc.on.doc")
        }
        Divider()
        Button {
            controller.captureManualMemory(
                title: "\(entry.speakerLabel) · \(entry.sessionTitle)",
                content: entry.text,
                category: "NOTE",
                pinned: false,
                createTask: false
            )
            controller.showNotice("Saved quote to Vault notes.")
        } label: {
            Label("Save as Note", systemImage: "bookmark")
        }
        .disabled(!controller.isReady)
        Button {
            controller.createManualTask(
                title: String(entry.text.prefix(72)),
                notes: "From \(entry.speakerLabel) in \(entry.sessionTitle)",
                dueLabel: nil,
                priority: 2
            )
            controller.showNotice("Created task from quote.")
        } label: {
            Label("Create Task", systemImage: "checklist")
        }
        .disabled(!controller.isReady)
    }

    private func liveCaptionBubble(_ cap: SovereignLiveCaptionPayload) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 5) {
                Circle().fill(SunboPalette.emerald).frame(width: 6, height: 6)
                Text("Live")
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(SunboPalette.emerald)
            }
            Text(cap.text)
                .font(.subheadline)
                .foregroundStyle(SunboPalette.inkPrimary)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(SunboPalette.emeraldSoft, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    // MARK: - Docked Rich Markdown AI Response Drawer

    private var hasAiDrawerContent: Bool {
        controller.isAskingRemote || controller.liveAskActivity.phase == .failed || displayedAnswer != nil
    }

    private var dockedAiResponseDrawer: some View {
        VStack(alignment: .leading, spacing: 6) {
            if controller.isAskingRemote || controller.liveAskActivity.phase == .failed {
                LiveAskActivityCard(
                    activity: controller.liveAskActivity,
                    streamingText: controller.streamingAskText,
                    partialInterrupted: controller.askPartialInterrupted,
                    onStop: { controller.stopAskAi() },
                    onRetry: { controller.retryLastAsk() },
                    onOpenModels: { showSettingsSheet = true }
                )
                .frame(maxHeight: isAiDrawerExpanded ? 420 : 240)
            } else if let ans = displayedAnswer {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 8) {
                        Label("Vault AI", systemImage: "sparkles")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(SunboPalette.heroCoral)

                        if timelineAiHistory.count > 1 {
                            Menu {
                                ForEach(Array(timelineAiHistory.enumerated().reversed()), id: \.element.queryId) { idx, item in
                                    Button {
                                        selectedHistoryIndex = idx
                                    } label: {
                                        Text("\(idx + 1). \(item.question)")
                                    }
                                }
                            } label: {
                                let labelIdx = (selectedHistoryIndex ?? (timelineAiHistory.count - 1)) + 1
                                HStack(spacing: 3) {
                                    Text("\(labelIdx)/\(timelineAiHistory.count)")
                                    Image(systemName: "chevron.down")
                                        .font(.system(size: 8, weight: .bold))
                                }
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkSecondary)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 3)
                                .background(SunboPalette.surfaceMuted, in: Capsule())
                            }
                        }

                        Spacer()

                        Button {
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) {
                                isAiDrawerExpanded.toggle()
                            }
                        } label: {
                            Image(systemName: isAiDrawerExpanded ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkSecondary)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(isAiDrawerExpanded ? "Collapse AI Answer" : "Expand AI Answer")

                        Button {
                            controller.clearTimelineAskAnswer()
                            timelineAiHistory.removeAll()
                            selectedHistoryIndex = nil
                            isAiDrawerExpanded = false
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.subheadline)
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Clear AI Answer")
                    }

                    ScrollView {
                        VStack(alignment: .leading, spacing: 8) {
                            MarkdownBlockText(ans.answer, font: .subheadline) { token in
                                evidenceTarget = resolveEvidenceTarget(token: token, turn: ans)
                            }

                            CompletedTurnMetadataBar(turn: ans)

                            if !ans.followUpSuggestions.isEmpty {
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 6) {
                                        ForEach(ans.followUpSuggestions.prefix(4), id: \.self) { followUp in
                                            Button {
                                                submitAsk(followUp)
                                            } label: {
                                                Text(followUp)
                                                    .font(.caption2.weight(.medium))
                                                    .lineLimit(1)
                                                    .foregroundStyle(SunboPalette.linkBlue)
                                                    .padding(.horizontal, 9)
                                                    .padding(.vertical, 5)
                                                    .background(SunboPalette.linkBlueSoft, in: Capsule())
                                            }
                                            .buttonStyle(.plain)
                                            .disabled(!controller.isReady || controller.isAskingRemote)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .frame(maxHeight: isAiDrawerExpanded ? 360 : 210)

                    HStack(spacing: 14) {
                        Button {
                            SunboClipboard.copySensitive(ans.answer)
                            controller.showNotice("Copied answer.")
                        } label: {
                            Label("Copy", systemImage: "doc.on.doc")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue)
                        }
                        .buttonStyle(.plain)

                        Button {
                            controller.captureManualMemory(
                                title: String(ans.question.prefix(64)),
                                content: ans.answer,
                                category: "NOTE",
                                pinned: false,
                                createTask: false
                            )
                            controller.showNotice("Saved AI insight to Vault notes.")
                        } label: {
                            Label("Save Note", systemImage: "bookmark")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(SunboPalette.emerald)
                        }
                        .buttonStyle(.plain)
                        .disabled(!controller.isReady)

                        ShareLink(item: "\(ans.question)\n\n\(ans.answer)") {
                            Label("Share", systemImage: "square.and.arrow.up")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkSecondary)
                        }
                        .buttonStyle(.plain)

                        Spacer()
                    }
                }
                .padding(12)
                .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))
            }
        }
        .padding(.horizontal, 12)
        .padding(.top, 4)
        .padding(.bottom, 2)
        .background(SunboPalette.canvas)
    }

    // MARK: - Compact AI Prompt Rail & Composer

    private var aiPromptRail: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(primaryPrompts) { item in
                    Button {
                        submitAsk(item.prompt, extraInstruction: item.extraHint)
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: item.icon)
                                .font(.caption2)
                            Text(item.label)
                                .font(.caption.weight(.medium))
                                .lineLimit(1)
                        }
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(SunboPalette.tonalPill, in: Capsule())
                        .overlay(Capsule().stroke(SunboPalette.tonalPillBorder, lineWidth: 0.75))
                    }
                    .buttonStyle(.plain)
                    .disabled(!controller.isReady || controller.isAskingRemote)
                }

                Menu {
                    ForEach(overflowPrompts) { item in
                        Button {
                            submitAsk(item.prompt, extraInstruction: item.extraHint)
                        } label: {
                            Label(item.label, systemImage: item.icon)
                        }
                        .disabled(!controller.isReady || controller.isAskingRemote)
                    }
                } label: {
                    HStack(spacing: 3) {
                        Text("More")
                            .font(.caption.weight(.medium))
                        Image(systemName: "chevron.up")
                            .font(.system(size: 8, weight: .bold))
                    }
                    .foregroundStyle(SunboPalette.linkBlue)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(SunboPalette.linkBlueSoft, in: Capsule())
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 6)
        }
        .background(SunboPalette.canvas)
        .overlay(alignment: .top) { Divider().opacity(0.6) }
    }

    private var timelineComposerBar: some View {
        let trimmed = askInput.trimmingCharacters(in: .whitespacesAndNewlines)
        return HStack(spacing: 8) {
            TextField("Ask about \(activeScopeLabel)…", text: $askInput, axis: .vertical)
                .lineLimit(1...3)
                .font(.subheadline)
                .padding(.horizontal, 14)
                .padding(.vertical, 9)
                .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))
                .onSubmit {
                    if !trimmed.isEmpty {
                        askInput = ""
                        submitAsk(trimmed)
                    }
                }

            if controller.isAskingRemote {
                Button {
                    controller.stopAskAi()
                } label: {
                    Image(systemName: "stop.fill")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(width: 36, height: 36)
                        .background(SunboPalette.heroCoral, in: Circle())
                }
                .buttonStyle(.plain)
            } else {
                Button {
                    guard !trimmed.isEmpty else { return }
                    askInput = ""
                    submitAsk(trimmed)
                } label: {
                    Image(systemName: "arrow.up")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle((!trimmed.isEmpty && controller.isReady) ? SunboPalette.onInkPrimary : .white)
                        .frame(width: 36, height: 36)
                        .background((!trimmed.isEmpty && controller.isReady) ? SunboPalette.inkPrimary : SunboPalette.inkMuted.opacity(0.45), in: Circle())
                }
                .buttonStyle(.plain)
                .disabled(trimmed.isEmpty || !controller.isReady)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(SunboPalette.canvas)
    }

    // MARK: - Helpers

    private func seedHistoryIfNeeded() {
        guard let ans = controller.timelineAskAnswer else { return }
        if !timelineAiHistory.contains(where: { $0.queryId == ans.queryId }) {
            timelineAiHistory.append(ans)
            if timelineAiHistory.count > 10 {
                timelineAiHistory.removeFirst(timelineAiHistory.count - 10)
            }
        }
        selectedHistoryIndex = timelineAiHistory.indices.last
    }

    private func submitAsk(_ prompt: String, extraInstruction: String? = nil, sessionIdOverride: String? = nil) {
        showInlineAi = true
        selectedHistoryIndex = nil
        controller.askTimelineQuestion(
            sessionId: sessionIdOverride ?? selectedSessionId,
            question: prompt,
            extraInstruction: extraInstruction
        )
    }

    private func highlightedQuote(_ text: String) -> AttributedString {
        let trimmed = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        var attributed = AttributedString(text)
        guard !trimmed.isEmpty else { return attributed }
        let lowerText = text.lowercased()
        let lowerQuery = trimmed.lowercased()
        var searchRange = lowerText.startIndex..<lowerText.endIndex
        while let found = lowerText.range(of: lowerQuery, range: searchRange) {
            if let attrStart = AttributedString.Index(found.lowerBound, within: attributed),
               let attrEnd = AttributedString.Index(found.upperBound, within: attributed) {
                attributed[attrStart..<attrEnd].backgroundColor = SunboPalette.goldStar.opacity(0.35)
                attributed[attrStart..<attrEnd].foregroundColor = SunboPalette.inkPrimary
            }
            searchRange = found.upperBound..<lowerText.endIndex
        }
        return attributed
    }

    private func resolveEvidenceTarget(token: String, turn: AskAnswerState) -> EvidenceLookupTarget? {
        let upper = token.uppercased()
        if let cited = turn.citedSources.first(where: { "S\($0.sourceIndex)" == upper }),
           !cited.transcriptId.isEmpty {
            return EvidenceLookupTarget(
                transcriptId: cited.transcriptId,
                citationLabel: "S\(cited.sourceIndex)",
                timestampMs: cited.timestampMs > 0 ? cited.timestampMs : nil,
                audioShredded: true
            )
        }
        if let first = turn.citedSources.first(where: { !$0.transcriptId.isEmpty }) {
            return EvidenceLookupTarget(
                transcriptId: first.transcriptId,
                citationLabel: token,
                timestampMs: first.timestampMs > 0 ? first.timestampMs : nil,
                audioShredded: true
            )
        }
        return nil
    }
}
