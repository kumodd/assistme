import SwiftUI
import SunboProtocol

public struct SessionDetailView: View {
    public let controller: RemoteSovereignController
    public let sessionId: String

    @State private var selectedSegment: Int = 0 // 0: Summary, 1: Actions, 2: Transcript, 3: Ask
    @State private var selectedTemplateKey: String = "EXECUTIVE_BRIEF"
    @State private var evidenceTarget: EvidenceLookupTarget?
    @State private var renamingTurn: RemoteSpeakerTurnDto?
    @State private var renamingOldLabel: String?
    @State private var renameDraft: String = ""
    @State private var editingTranscript: RemoteTranscriptDto?
    @State private var transcriptEditDraft: String = ""
    @State private var reassignCommitment: RemoteCommitmentDto?
    @State private var ownerDraft: String = ""
    @State private var askInput: String = ""
    @State private var shareUrlItem: ShareFileItem?
    @State private var showRenameSessionAlert = false
    @State private var sessionRenameDraft: String = ""

    public init(controller: RemoteSovereignController, sessionId: String) {
        self.controller = controller
        self.sessionId = sessionId
    }

    private struct ShareFileItem: Identifiable {
        let id = UUID()
        let url: URL
    }

    private var session: RemoteConversationSessionDto? {
        controller.snapshot.conversationSessions.first { $0.sessionId == sessionId }
    }

    private var sessionSegments: [MirroredSegmentWithTranscript] {
        controller.snapshot.segmentsWithTranscripts
            .filter { $0.segment.sessionId == sessionId }
            .sorted { $0.segment.startTimestampMs < $1.segment.startTimestampMs }
    }

    private var sessionTranscripts: [RemoteTranscriptDto] {
        sessionSegments.compactMap(\.transcript)
    }

    private var sessionTurns: [RemoteSpeakerTurnDto] {
        controller.snapshot.speakerTurns
            .filter { $0.sessionId == sessionId }
            .sorted { $0.startTimeMs < $1.startTimeMs }
    }

    private var sessionBookmarks: [RemoteSessionBookmarkDto] {
        controller.snapshot.bookmarks
            .filter { $0.sessionId == sessionId }
            .sorted { $0.timestampMs < $1.timestampMs }
    }

    private var sessionSummaries: [RemoteSummaryDto] {
        controller.snapshot.summaries
            .filter { $0.sessionId == sessionId }
            .sorted { $0.createdAtMs > $1.createdAtMs }
    }

    private var activeSummary: RemoteSummaryDto? {
        sessionSummaries.first { $0.templateKey.caseInsensitiveCompare(selectedTemplateKey) == .orderedSame }
            ?? sessionSummaries.first
    }

    private var sessionDecisions: [RemoteDecisionDto] {
        controller.snapshot.decisions.filter { $0.sessionId == sessionId }
    }

    private var sessionRisks: [RemoteRiskDto] {
        controller.snapshot.risks.filter { $0.sessionId == sessionId }
    }

    private var sessionCommitments: [RemoteCommitmentDto] {
        controller.snapshot.commitments.filter { $0.sessionId == sessionId }
    }

    private var allAudioShredded: Bool {
        !sessionSegments.isEmpty && sessionSegments.allSatisfy { $0.segment.audioDeleted }
    }

    private var displayTitle: String {
        if let t = session?.title.trimmingCharacters(in: .whitespacesAndNewlines), !t.isEmpty {
            return t
        }
        if let st = activeSummary?.title, !st.isEmpty {
            return st
        }
        return SunboFormatters.formatHumanEnum(session?.captureModeName ?? "Session")
    }

    public var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                headerCard

                Picker("Section", selection: $selectedSegment) {
                    Text("Summary").tag(0)
                    Text("Actions (\(sessionCommitments.count))").tag(1)
                    Text("Transcript").tag(2)
                    Text("Ask").tag(3)
                }
                .pickerStyle(.segmented)

                switch selectedSegment {
                case 0:
                    summarySegmentView
                case 1:
                    actionsSegmentView
                case 2:
                    transcriptSegmentView
                default:
                    askSegmentView
                }
            }
            .padding(16)
        }
        .background(SunboPalette.canvas.ignoresSafeArea())
        .navigationTitle(displayTitle)
        .sunboInlineNavigationBar()
        .toolbar {
            ToolbarItem(placement: .sunboTrailing) {
                HStack(spacing: 12) {
                    Button {
                        sessionRenameDraft = session?.title ?? displayTitle
                        showRenameSessionAlert = true
                    } label: {
                        Image(systemName: "pencil")
                    }
                    .accessibilityLabel("Rename Session")
                    NavigationLink {
                        TranscriptChatTimelineView(controller: controller, initialSessionId: sessionId)
                    } label: {
                        Image(systemName: "bubble.left.and.text.bubble.right")
                    }
                    .accessibilityLabel("Chat Timeline")
                    Menu {
                        Button {
                            exportSessionMarkdown()
                        } label: {
                            Label("Export Markdown", systemImage: "doc.plaintext")
                        }
                        Button {
                            exportSessionPdf()
                        } label: {
                            Label("Export PDF Brief", systemImage: "doc.richtext")
                        }
                    } label: {
                        Image(systemName: "square.and.arrow.up")
                    }
                }
            }
        }
        .task {
            if sessionTranscripts.isEmpty && controller.isReady {
                await controller.fetchSessionTranscriptTier2(sessionId: sessionId)
            }
        }
        .sheet(item: $evidenceTarget) { target in
            TranscriptEvidenceSheet(controller: controller, target: target)
        }
        .sheet(item: $shareUrlItem) { item in
            ActivityShareSheet(activityItems: [item.url])
        }
        .alert("Rename Session", isPresented: $showRenameSessionAlert) {
            TextField("Session title", text: $sessionRenameDraft)
            Button("Save") {
                controller.renameSession(sessionId: sessionId, newTitle: sessionRenameDraft)
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Syncs across your Sovereign Vault, iPhone, and Mac.")
        }
        .alert("Rename Speaker", isPresented: Binding(
            get: { renamingOldLabel != nil },
            set: { if !$0 { renamingOldLabel = nil; renamingTurn = nil } }
        )) {
            TextField("Executive or colleague name", text: $renameDraft)
            Button("Save Everywhere") {
                if let old = renamingOldLabel {
                    controller.renameSpeakerCluster(
                        sessionId: sessionId,
                        turnId: renamingTurn?.turnId,
                        oldLabel: old,
                        newName: renameDraft
                    )
                }
                renamingOldLabel = nil
                renamingTurn = nil
            }
            Button("Cancel", role: .cancel) {
                renamingOldLabel = nil
                renamingTurn = nil
            }
        } message: {
            Text("Cascades across the transcript, executive summary, and action item owners for this meeting.")
        }
        .alert("Edit Transcript Text", isPresented: Binding(
            get: { editingTranscript != nil },
            set: { if !$0 { editingTranscript = nil } }
        )) {
            TextField("Transcript text", text: $transcriptEditDraft)
            Button("Save") {
                if let tr = editingTranscript {
                    controller.editTranscriptText(
                        transcriptId: tr.transcriptId,
                        segmentId: tr.segmentId,
                        newText: transcriptEditDraft
                    )
                }
                editingTranscript = nil
            }
            Button("Cancel", role: .cancel) { editingTranscript = nil }
        } message: {
            Text("Fixes local ASR typos and re-indexes on-device search.")
        }
        .alert("Reassign Owner", isPresented: Binding(
            get: { reassignCommitment != nil },
            set: { if !$0 { reassignCommitment = nil } }
        )) {
            TextField("Owner name (or Principal)", text: $ownerDraft)
            Button("Assign to Self (Me)") {
                if let c = reassignCommitment {
                    controller.reassignCommitmentOwner(commitmentId: c.commitmentId, newOwner: "Principal", isSelf: true)
                }
                reassignCommitment = nil
            }
            Button("Assign Custom") {
                if let c = reassignCommitment {
                    controller.reassignCommitmentOwner(commitmentId: c.commitmentId, newOwner: ownerDraft)
                }
                reassignCommitment = nil
            }
            Button("Cancel", role: .cancel) { reassignCommitment = nil }
        } message: {
            Text("Optimistically saved locally and synced cleanly to the Sovereign Vault.")
        }
    }

    private var headerCard: some View {
        MindSurfaceCard {
            HStack(spacing: 8) {
                StatusPill(
                    SunboFormatters.formatHumanEnum(session?.captureModeName ?? "MEETING"),
                    fg: SunboPalette.linkBlue,
                    bg: SunboPalette.linkBlueSoft
                )
                if allAudioShredded {
                    AudioShreddedBadge(compact: true)
                }
                Spacer()
                if let ts = session?.createdAtMs, ts > 0 {
                    Text(SunboFormatters.formatTimestampShort(ts))
                        .font(.caption2)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            }
            HStack(spacing: 8) {
                Text(displayTitle)
                    .font(.title3.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                Button {
                    sessionRenameDraft = session?.title ?? displayTitle
                    showRenameSessionAlert = true
                } label: {
                    Image(systemName: "pencil.circle.fill")
                        .font(.subheadline)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Rename Session")
                Spacer(minLength: 0)
            }
            if let notes = session?.participantsCsv, !notes.isEmpty {
                Text("Participants: \(notes)")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)
            }
        }
    }

    private var summarySegmentView: some View {
        VStack(alignment: .leading, spacing: 12) {
            // 2-3 sentence TL;DR Lead Card with inline View / Template Menu
            MindSurfaceCard(borderColor: SunboPalette.linkBlue.opacity(0.35)) {
                HStack {
                    Text("TL;DR")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.linkBlue)
                    Spacer()
                    Menu {
                        ForEach(["EXECUTIVE_BRIEF", "FOLLOW_UP_EMAIL", "BOARD_MINUTES"], id: \.self) { tpl in
                            let hasView = sessionSummaries.contains { $0.templateKey.caseInsensitiveCompare(tpl) == .orderedSame }
                            Button {
                                selectedTemplateKey = tpl
                                if !hasView && controller.isReady {
                                    controller.generateSessionView(sessionId: sessionId, templateKey: tpl)
                                }
                            } label: {
                                HStack {
                                    Text(SunboFormatters.formatHumanEnum(tpl))
                                    if selectedTemplateKey == tpl {
                                        Image(systemName: "checkmark")
                                    }
                                }
                            }
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Text(SunboFormatters.formatHumanEnum(selectedTemplateKey))
                                .font(.caption.weight(.semibold))
                            Image(systemName: "chevron.up.chevron.down")
                                .font(.caption2)
                        }
                        .foregroundStyle(SunboPalette.linkBlue)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(SunboPalette.linkBlueSoft, in: Capsule())
                    }
                }
                let tldr = resolvedTldr
                if tldr.isEmpty {
                    Text("Processing executive synthesis for this session…")
                        .font(.subheadline)
                        .foregroundStyle(SunboPalette.inkMuted)
                } else {
                    Text(tldr)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }

            if !controller.isReady && !sessionSummaries.contains(where: { $0.templateKey.caseInsensitiveCompare(selectedTemplateKey) == .orderedSame }) {
                InlineOfflineGateBanner(featureName: "+ New View")
            } else if controller.isGeneratingReport {
                SkeletonCardPlaceholder(lineCount: 3)
            }

            // Prioritized Key Decisions
            MindSurfaceCard {
                Text("Key Decisions (\(sessionDecisions.count))")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                if sessionDecisions.isEmpty {
                    Text("No formal decisions recorded in this session.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkMuted)
                } else {
                    ForEach(sessionDecisions) { d in
                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                Text(d.title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                Spacer()
                                citationButton(transcriptId: d.sourceTranscriptId, timestampMs: d.decidedAtMs)
                            }
                            if !d.description.isEmpty {
                                Text(d.description)
                                    .font(.caption)
                                    .foregroundStyle(SunboPalette.inkSecondary)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }
            }

            // Prioritized Open Risks
            MindSurfaceCard {
                Text("Open Risks (\(sessionRisks.count))")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                if sessionRisks.isEmpty {
                    Text("No unresolved risks flagged.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkMuted)
                } else {
                    ForEach(sessionRisks) { r in
                        HStack(alignment: .top, spacing: 8) {
                            StatusPill(r.severityName, fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft)
                            Text(r.description)
                                .font(.caption)
                                .foregroundStyle(SunboPalette.inkPrimary)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            citationButton(transcriptId: r.sourceTranscriptId, timestampMs: r.createdAtMs)
                        }
                    }
                }
            }

            // Highlighted Bookmarks
            if !sessionBookmarks.isEmpty {
                MindSurfaceCard {
                    Text("Bookmarked Moments (\(sessionBookmarks.count))")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(sessionBookmarks) { bm in
                                Button {
                                    if let nearestTr = nearestTranscript(to: bm.timestampMs) {
                                        evidenceTarget = EvidenceLookupTarget(
                                            transcriptId: nearestTr.transcriptId,
                                            citationLabel: SunboFormatters.formatDurationMs(bm.relativeMs),
                                            timestampMs: bm.timestampMs,
                                            audioShredded: allAudioShredded
                                        )
                                    }
                                } label: {
                                    Label("\(SunboFormatters.formatDurationMs(bm.relativeMs)) · \(bm.label)", systemImage: "bookmark.fill")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(SunboPalette.amber)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 6)
                                        .background(SunboPalette.amberSoft, in: Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
            }

            // Structured Body
            if let summary = activeSummary {
                MindSurfaceCard {
                    HStack {
                        Text(summary.title)
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        Spacer()
                        Button {
                            SunboClipboard.copySensitive(summary.markdownBody)
                            controller.showNotice("Copied encrypted note (auto-expires from clipboard in 60s).")
                        } label: {
                            Image(systemName: "doc.on.doc")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue)
                        }
                    }
                    MarkdownBlockText(summary.markdownBody, font: .subheadline) { token in
                        openCitationToken(token)
                    }
                }
            }

            if allAudioShredded {
                AudioShreddedBadge(compact: false)
            }
        }
    }

    private var actionsSegmentView: some View {
        VStack(alignment: .leading, spacing: 10) {
            if sessionCommitments.isEmpty {
                MindSurfaceCard {
                    Text("0 Action Items Extracted")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text("No explicit commitments or follow-up tasks were detected in this conversation.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            } else {
                ForEach(sessionCommitments) { item in
                    let done = item.statusName == "COMPLETED"
                    MindSurfaceCard {
                        HStack(alignment: .top, spacing: 10) {
                            Button {
                                SunboHaptics.impact(.light)
                                controller.updateCommitmentStatus(
                                    commitmentId: item.commitmentId,
                                    status: done ? "PENDING" : "COMPLETED"
                                )
                            } label: {
                                Image(systemName: done ? "checkmark.circle.fill" : "circle")
                                    .font(.title3)
                                    .foregroundStyle(done ? SunboPalette.emerald : SunboPalette.inkMuted)
                            }
                            .buttonStyle(.plain)

                            VStack(alignment: .leading, spacing: 6) {
                                Text(item.actionText)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(done ? SunboPalette.inkMuted : SunboPalette.inkPrimary)
                                    .strikethrough(done)
                                HStack(spacing: 8) {
                                    Button {
                                        reassignCommitment = item
                                        ownerDraft = item.ownerName
                                    } label: {
                                        let label = item.ownerName.isEmpty ? SunboFormatters.formatHumanEnum(item.ownerRoleName) : item.ownerName
                                        Label(label, systemImage: "person.fill")
                                            .font(.caption2.weight(.semibold))
                                            .foregroundStyle(SunboPalette.linkBlue)
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 4)
                                            .background(SunboPalette.linkBlueSoft, in: Capsule())
                                    }
                                    .buttonStyle(.plain)

                                    if let due = item.dueLabel, !due.isEmpty {
                                        StatusPill(due, fg: SunboPalette.amber, bg: SunboPalette.amberSoft)
                                    }
                                    Spacer()
                                    citationButton(transcriptId: item.sourceTranscriptId, timestampMs: item.createdAtMs)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private var transcriptSegmentView: some View {
        VStack(alignment: .leading, spacing: 10) {
            if allAudioShredded {
                AudioShreddedBadge(compact: false)
            }
            if controller.isSyncingTier2Transcripts && sessionTurns.isEmpty && sessionTranscripts.isEmpty {
                SkeletonCardPlaceholder(lineCount: 4)
                SkeletonCardPlaceholder(lineCount: 3)
            } else if sessionTurns.isEmpty && sessionTranscripts.isEmpty {
                MindSurfaceCard {
                    Text("No synced transcript lines for this session yet.")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    if controller.isReady {
                        Button("Fetch Transcript from Vault") {
                            Task { await controller.fetchSessionTranscriptTier2(sessionId: sessionId) }
                        }
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(SunboPalette.linkBlue)
                    }
                }
            } else if !sessionTurns.isEmpty {
                let distinctSpeakers = Set(sessionTurns.map { $0.speakerDisplayName.isEmpty ? $0.speakerLabel : $0.speakerDisplayName })
                if distinctSpeakers.count <= 1 {
                    StatusPill("Monologue / Single Speaker", fg: SunboPalette.inkSecondary, bg: SunboPalette.tonalPill)
                }
                ForEach(Array(sessionTurns.enumerated()), id: \.element.turnId) { idx, turn in
                    let label = turn.speakerDisplayName.isEmpty ? turn.speakerLabel : turn.speakerDisplayName
                    let prevLabel = idx > 0 ? (sessionTurns[idx - 1].speakerDisplayName.isEmpty ? sessionTurns[idx - 1].speakerLabel : sessionTurns[idx - 1].speakerDisplayName) : nil
                    let grouped = prevLabel?.caseInsensitiveCompare(label) == .orderedSame
                    let tint = SunboPalette.speakerTint(for: label)
                    let linkedTr = sessionTranscripts.first { $0.segmentId == turn.segmentId }
                    MindSurfaceCard {
                        if !grouped {
                            HStack {
                                Button {
                                    renamingTurn = turn
                                    renamingOldLabel = label
                                    renameDraft = label
                                } label: {
                                    HStack(spacing: 4) {
                                        Text(label)
                                            .font(.caption.weight(.bold))
                                        Image(systemName: "pencil")
                                            .font(.caption2)
                                    }
                                    .foregroundStyle(tint)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 4)
                                    .background(tint.opacity(0.14), in: Capsule())
                                }
                                .buttonStyle(.plain)
                                Spacer()
                                Text(SunboFormatters.formatTimestampShort(turn.startTimeMs))
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(SunboPalette.inkMuted)
                                if let tr = linkedTr {
                                    Button {
                                        editingTranscript = tr
                                        transcriptEditDraft = tr.text
                                    } label: {
                                        Image(systemName: "square.and.pencil")
                                            .font(.caption)
                                            .foregroundStyle(SunboPalette.inkMuted)
                                    }
                                }
                            }
                        } else {
                            HStack {
                                Text("↳ \(SunboFormatters.formatTimestampShort(turn.startTimeMs))")
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(tint)
                                Spacer()
                                if let tr = linkedTr {
                                    Button {
                                        editingTranscript = tr
                                        transcriptEditDraft = tr.text
                                    } label: {
                                        Image(systemName: "square.and.pencil")
                                            .font(.caption)
                                            .foregroundStyle(SunboPalette.inkMuted)
                                    }
                                }
                            }
                        }
                        Text(turn.text)
                            .font(.subheadline)
                            .foregroundStyle(SunboPalette.inkPrimary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            } else {
                ForEach(sessionSegments, id: \.id) { item in
                    if let tr = item.transcript {
                        let speaker = tr.speakerLabel ?? "Speaker"
                        MindSurfaceCard {
                            HStack {
                                Button {
                                    renamingOldLabel = speaker
                                    renamingTurn = nil
                                    renameDraft = speaker
                                } label: {
                                    Text(speaker)
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(SunboPalette.speakerTint(for: speaker))
                                }
                                .buttonStyle(.plain)
                                Spacer()
                                Text(SunboFormatters.formatTimestampShort(tr.startTimeMs))
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(SunboPalette.inkMuted)
                                if !item.segment.audioDeleted && controller.isReady {
                                    Button {
                                        controller.togglePlayClip(item.segment)
                                    } label: {
                                        Image(systemName: controller.audioPlayer.playingSegmentId == item.segment.segmentId ? "stop.circle.fill" : "play.circle.fill")
                                            .foregroundStyle(SunboPalette.linkBlue)
                                    }
                                }
                                Button {
                                    editingTranscript = tr
                                    transcriptEditDraft = tr.text
                                } label: {
                                    Image(systemName: "square.and.pencil")
                                        .font(.caption)
                                        .foregroundStyle(SunboPalette.inkMuted)
                                }
                            }
                            Text(tr.text)
                                .font(.subheadline)
                                .foregroundStyle(SunboPalette.inkPrimary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
            }
        }
    }

    private var askSegmentView: some View {
        VStack(alignment: .leading, spacing: 12) {
            if !controller.isReady {
                InlineOfflineGateBanner(featureName: "Ask Sunbo")
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(sessionContextPrompts, id: \.self) { prompt in
                            Button {
                                controller.askSessionQuestion(sessionId: sessionId, question: prompt)
                            } label: {
                                Text(prompt)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(SunboPalette.linkBlue)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 8)
                                    .background(SunboPalette.linkBlueSoft, in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                HStack(spacing: 8) {
                    TextField("Ask about \(displayTitle)…", text: $askInput)
                        .textFieldStyle(.roundedBorder)
                    Button {
                        let q = askInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !q.isEmpty else { return }
                        askInput = ""
                        controller.askSessionQuestion(sessionId: sessionId, question: q)
                    } label: {
                        Image(systemName: "arrow.up.circle.fill")
                            .font(.title2)
                            .foregroundStyle(SunboPalette.heroCoral)
                    }
                }

                if controller.isAskingRemote {
                    MindSurfaceCard {
                        Text(controller.askStageLabel ?? "Generating…")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(SunboPalette.linkBlue)
                        if controller.streamingAskText.isEmpty {
                            SkeletonBlock(height: 12, widthFraction: 0.9)
                            SkeletonBlock(height: 12, widthFraction: 0.72)
                        } else {
                            Text(controller.streamingAskText)
                                .font(.subheadline)
                                .foregroundStyle(SunboPalette.inkPrimary)
                        }
                    }
                } else if let latest = controller.latestAskAnswer {
                    MindSurfaceCard {
                        Text(latest.question)
                            .font(.caption.weight(.bold))
                            .foregroundStyle(SunboPalette.inkMuted)
                        MarkdownBlockText(latest.answer, font: .subheadline) { token in
                            openCitationToken(token)
                        }
                    }
                }
            }
        }
    }

    private var sessionContextPrompts: [String] {
        var prompts = [
            "Summarize all action items and owners from \(displayTitle)",
            "What risks or blockers remain unresolved?"
        ]
        if let firstDecision = sessionDecisions.first?.title {
            prompts.append("What evidence supports \"\(firstDecision)\"?")
        } else {
            prompts.append("Draft a tight 3-bullet follow-up email")
        }
        return prompts
    }

    private var resolvedTldr: String {
        if let explicit = activeSummary?.tldr.trimmingCharacters(in: .whitespacesAndNewlines), !explicit.isEmpty {
            return explicit
        }
        if let body = activeSummary?.markdownBody {
            let lines = body.components(separatedBy: "\n")
                .map { $0.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "- ", with: "") }
                .filter { $0.count > 20 }
                .prefix(2)
            if !lines.isEmpty { return lines.joined(separator: " ") }
        }
        return ""
    }

    private func citationButton(transcriptId: String, timestampMs: Int64?) -> some View {
        let matched = sessionTranscripts.first { $0.transcriptId == transcriptId }
        let ts = matched?.startTimeMs ?? timestampMs ?? 0
        let base = session?.startTimestampMs ?? session?.createdAtMs ?? ts
        let relMs = max(0, ts - base)
        let label = "[\(SunboFormatters.formatDurationMs(relMs))]"
        return Button {
            evidenceTarget = EvidenceLookupTarget(
                transcriptId: transcriptId,
                citationLabel: label,
                timestampMs: ts,
                audioShredded: allAudioShredded
            )
        } label: {
            Text(label)
                .font(.caption2.weight(.semibold).monospacedDigit())
                .foregroundStyle(SunboPalette.linkBlue)
                .padding(.horizontal, 7)
                .padding(.vertical, 3)
                .background(SunboPalette.linkBlueSoft, in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private func nearestTranscript(to ts: Int64) -> RemoteTranscriptDto? {
        sessionTranscripts.min { abs($0.startTimeMs - ts) < abs($1.startTimeMs - ts) }
    }

    private func openCitationToken(_ token: String) {
        if let tr = sessionTranscripts.first {
            evidenceTarget = EvidenceLookupTarget(
                transcriptId: tr.transcriptId,
                citationLabel: "[\(token)]",
                timestampMs: tr.startTimeMs,
                audioShredded: allAudioShredded
            )
        }
    }

    private func exportSessionMarkdown() {
        let md = SessionExportHelper.buildMarkdown(
            title: displayTitle,
            dateLabel: session.map { SunboFormatters.formatTimestampShort($0.createdAtMs) } ?? "",
            summary: activeSummary,
            decisions: sessionDecisions,
            commitments: sessionCommitments,
            risks: sessionRisks,
            turns: sessionTurns,
            transcripts: sessionTranscripts,
            bookmarks: sessionBookmarks
        )
        if let data = md.data(using: .utf8),
           let url = SessionExportHelper.writeShareFile(data: data, fileName: "\(displayTitle).md") {
            shareUrlItem = ShareFileItem(url: url)
        }
    }

    private func exportSessionPdf() {
        let md = SessionExportHelper.buildMarkdown(
            title: displayTitle,
            dateLabel: session.map { SunboFormatters.formatTimestampShort($0.createdAtMs) } ?? "",
            summary: activeSummary,
            decisions: sessionDecisions,
            commitments: sessionCommitments,
            risks: sessionRisks,
            turns: sessionTurns,
            transcripts: sessionTranscripts,
            bookmarks: sessionBookmarks
        )
        let pdf = SessionExportHelper.renderPdfData(title: displayTitle, markdownText: md)
        if let url = SessionExportHelper.writeShareFile(data: pdf, fileName: "\(displayTitle).pdf") {
            shareUrlItem = ShareFileItem(url: url)
        }
    }
}
