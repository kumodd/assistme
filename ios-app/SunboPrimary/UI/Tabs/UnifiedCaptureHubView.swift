import SunboProtocol
import SwiftUI

/// Unified filter for the cross-device Capture Hub across Meeting Mode, Ambient Mode, and Voice Journals.
public enum CaptureHubModeFilter: String, CaseIterable, Identifiable, Hashable {
    case all
    case meeting
    case ambient
    case journal

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .all: return "All"
        case .meeting: return "Meetings"
        case .ambient: return "Ambient"
        case .journal: return "Journals"
        }
    }

    public var wireFilterCode: String {
        switch self {
        case .all: return "ALL"
        case .meeting: return "MEETING"
        case .ambient: return "AMBIENT"
        case .journal: return "JOURNALS"
        }
    }

    public var systemImage: String {
        switch self {
        case .all: return "square.grid.2x2"
        case .meeting: return "person.2.fill"
        case .ambient: return "waveform"
        case .journal: return "book.closed.fill"
        }
    }
}

/// Optional live status bridge so macOS can show dual-stream ScreenCaptureKit mic/system VAD state
/// directly inside the shared UnifiedCaptureHubView without importing Mac-only managers into iOS.
public struct CaptureHubLiveMacState {
    public let isCapturing: Bool
    public let title: String
    public let durationSeconds: TimeInterval
    public let micSpeechActive: Bool
    public let systemSpeechActive: Bool
    public let filteredSilenceSeconds: TimeInterval
    public let onStartMeeting: () -> Void
    public let onStopMeeting: () -> Void

    public init(
        isCapturing: Bool,
        title: String,
        durationSeconds: TimeInterval,
        micSpeechActive: Bool,
        systemSpeechActive: Bool,
        filteredSilenceSeconds: TimeInterval,
        onStartMeeting: @escaping () -> Void,
        onStopMeeting: @escaping () -> Void
    ) {
        self.isCapturing = isCapturing
        self.title = title
        self.durationSeconds = durationSeconds
        self.micSpeechActive = micSpeechActive
        self.systemSpeechActive = systemSpeechActive
        self.filteredSilenceSeconds = filteredSilenceSeconds
        self.onStartMeeting = onStartMeeting
        self.onStopMeeting = onStopMeeting
    }
}

private enum UnifiedHubRowItem: Identifiable {
    case remote(RemoteConversationSessionDto)
    case local(IosLocalSessionRecord)

    var id: String {
        switch self {
        case .remote(let s): return "r:\(s.sessionId)"
        case .local(let s): return "l:\(s.sessionId)"
        }
    }

    var sortTimestampMs: Int64 {
        switch self {
        case .remote(let s): return SessionOrganizer.sortTimestampMs(for: s)
        case .local(let s): return max(s.updatedAtMs, s.startTimestampMs)
        }
    }

    var captureModeName: String {
        switch self {
        case .remote(let s): return s.captureModeName.uppercased()
        case .local(let s): return s.captureMode.rawValue.uppercased()
        }
    }
}

private struct UnifiedHubDateGroup: Identifiable {
    var id: String { title }
    let title: String
    let items: [UnifiedHubRowItem]
}

/// Central cross-device Capture Hub organizing **Meeting Mode**, **Ambient Mode**, and **Voice Journals**
/// under one common interface across iPhone and macOS — with date grouping, device origin badges
/// (`Mac` / `iPhone` / `Vault`), VAD silence savings, and parallel BLE L2CAP upload status.
public struct UnifiedCaptureHubView: View {
    @Bindable public var controller: RemoteSovereignController
    @Binding public var modeFilter: CaptureHubModeFilter
    public var liveMacState: CaptureHubLiveMacState? = nil
    public var onOpenSettings: () -> Void = {}
    public var onAskAboutContext: (String) -> Void = { _ in }
    public var onSelectRemoteSession: ((String) -> Void)? = nil

    @State private var hubTab: Int = 0 // 0 = Sessions, 1 = Timeline, 2 = Clips
    @State private var searchQuery: String = ""
    @State private var showJournalRecorderSheet: Bool = false
    @State private var showMeetingPromptAlert: Bool = false
    @State private var pendingMeetingTitle: String = ""
    @State private var sessionToRename: RemoteConversationSessionDto?
    @State private var renameSessionDraft: String = ""

    public init(
        controller: RemoteSovereignController,
        modeFilter: Binding<CaptureHubModeFilter>,
        liveMacState: CaptureHubLiveMacState? = nil,
        onOpenSettings: @escaping () -> Void = {},
        onAskAboutContext: @escaping (String) -> Void = { _ in },
        onSelectRemoteSession: ((String) -> Void)? = nil
    ) {
        self._controller = Bindable(controller)
        self._modeFilter = modeFilter
        self.liveMacState = liveMacState
        self.onOpenSettings = onOpenSettings
        self.onAskAboutContext = onAskAboutContext
        self.onSelectRemoteSession = onSelectRemoteSession
    }

    private var remoteSessionIds: Set<String> {
        Set(controller.snapshot.conversationSessions.map(\.sessionId))
    }

    private var mergedItems: [UnifiedHubRowItem] {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let remoteIds = remoteSessionIds

        let remoteItems = controller.snapshot.conversationSessions.compactMap { s -> UnifiedHubRowItem? in
            guard SessionOrganizer.matchesMode(s, filterCode: modeFilter.wireFilterCode) else { return nil }
            if !q.isEmpty {
                let hay = "\(s.title) \(s.category) \(s.participantsCsv) \(SessionOrganizer.deviceDisplayName(for: s))".lowercased()
                if !hay.contains(q) { return nil }
            }
            return .remote(s)
        }

        // Surface local un-synced / uploading / failed recordings right beside synced ones without duplicates.
        let localOnlyItems = controller.iosRecorder.localSessions.compactMap { s -> UnifiedHubRowItem? in
            if remoteIds.contains(s.sessionId) && s.transferState == .transferred { return nil }
            let modeUpper = s.captureMode.rawValue.uppercased()
            switch modeFilter {
            case .all: break
            case .meeting: if modeUpper != "MEETING" { return nil }
            case .ambient: if modeUpper != "AMBIENT" { return nil }
            case .journal: if modeUpper != "VOICE_JOURNAL" && modeUpper != "QUICK_CAPTURE" { return nil }
            }
            if !q.isEmpty {
                let hay = "\(s.title) \(s.userContext) \(s.captureMode.displayName)".lowercased()
                if !hay.contains(q) { return nil }
            }
            return .local(s)
        }

        return (localOnlyItems + remoteItems).sorted { $0.sortTimestampMs > $1.sortTimestampMs }
    }

    private var groupedItems: [UnifiedHubDateGroup] {
        let cal = Calendar.current
        let now = Date()
        let startOfWeek = cal.date(byAdding: .day, value: -6, to: cal.startOfDay(for: now)) ?? now

        var today: [UnifiedHubRowItem] = []
        var yesterday: [UnifiedHubRowItem] = []
        var thisWeek: [UnifiedHubRowItem] = []
        var earlier: [UnifiedHubRowItem] = []

        for item in mergedItems {
            let ts = item.sortTimestampMs
            guard ts > 0 else {
                earlier.append(item)
                continue
            }
            let d = Date(timeIntervalSince1970: Double(ts) / 1000.0)
            if cal.isDateInToday(d) {
                today.append(item)
            } else if cal.isDateInYesterday(d) {
                yesterday.append(item)
            } else if d >= startOfWeek {
                thisWeek.append(item)
            } else {
                earlier.append(item)
            }
        }

        var result: [UnifiedHubDateGroup] = []
        if !today.isEmpty { result.append(UnifiedHubDateGroup(title: "Today", items: today)) }
        if !yesterday.isEmpty { result.append(UnifiedHubDateGroup(title: "Yesterday", items: yesterday)) }
        if !thisWeek.isEmpty { result.append(UnifiedHubDateGroup(title: "This Week", items: thisWeek)) }
        if !earlier.isEmpty { result.append(UnifiedHubDateGroup(title: "Earlier", items: earlier)) }
        return result
    }

    private func count(for filter: CaptureHubModeFilter) -> Int {
        let remoteIds = remoteSessionIds
        let remoteCount = controller.snapshot.conversationSessions.filter {
            SessionOrganizer.matchesMode($0, filterCode: filter.wireFilterCode)
        }.count
        let localCount = controller.iosRecorder.localSessions.filter { s in
            if remoteIds.contains(s.sessionId) && s.transferState == .transferred { return false }
            let m = s.captureMode.rawValue.uppercased()
            switch filter {
            case .all: return true
            case .meeting: return m == "MEETING"
            case .ambient: return m == "AMBIENT"
            case .journal: return m == "VOICE_JOURNAL" || m == "QUICK_CAPTURE"
            }
        }.count
        return remoteCount + localCount
    }

    public var body: some View {
        VStack(spacing: 0) {
            hubHeader

            if hubTab == 0 {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 14) {
                        liveStatusAndQuickCaptureSection

                        if controller.iosTransferManager.isTransferring || controller.iosRecorder.queuedUploadCount > 0 {
                            parallelUploadBanner
                        }

                        if groupedItems.isEmpty {
                            emptyStateCard
                        } else {
                            ForEach(groupedItems) { group in
                                VStack(alignment: .leading, spacing: 8) {
                                    Text("\(group.title.uppercased()) (\(group.items.count))")
                                        .font(.system(size: 10.5, weight: .bold))
                                        .tracking(0.8)
                                        .foregroundStyle(SunboPalette.inkMuted)
                                        .padding(.horizontal, 4)

                                    ForEach(group.items) { item in
                                        switch item {
                                        case .remote(let session):
                                            if let onSelectRemoteSession {
                                                Button {
                                                    onSelectRemoteSession(session.sessionId)
                                                } label: {
                                                    unifiedRemoteRow(session)
                                                }
                                                .buttonStyle(.plain)
                                                .contextMenu {
                                                    Button {
                                                        renameSessionDraft = session.title.isEmpty ? SessionOrganizer.displayTitle(for: session) : session.title
                                                        sessionToRename = session
                                                    } label: {
                                                        Label("Rename Session…", systemImage: "pencil")
                                                    }
                                                }
                                            } else {
                                                NavigationLink {
                                                    SessionDetailView(controller: controller, sessionId: session.sessionId)
                                                } label: {
                                                    unifiedRemoteRow(session)
                                                }
                                                .buttonStyle(.plain)
                                                .contextMenu {
                                                    Button {
                                                        renameSessionDraft = session.title.isEmpty ? SessionOrganizer.displayTitle(for: session) : session.title
                                                        sessionToRename = session
                                                    } label: {
                                                        Label("Rename Session…", systemImage: "pencil")
                                                    }
                                                }
                                            }
                                        case .local(let local):
                                            unifiedLocalRow(local)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                }
                .refreshable {
                    await controller.syncDeltaNow(forceFull: false)
                    await controller.refreshLiveStatus()
                }
            } else if hubTab == 1 {
                TranscriptChatTimelineView(controller: controller, initialSessionId: nil)
            } else {
                VaultAudioTab(
                    controller: controller,
                    onOpenSettings: onOpenSettings,
                    onOpenJournal: { showJournalRecorderSheet = true },
                    embeddedClipsOnly: true
                )
            }
        }
        .background(SunboPalette.canvas.ignoresSafeArea())
        .navigationTitle("Capture Hub")
        .sunboInlineNavigationBar()
        .toolbar {
            ToolbarItem(placement: .sunboTrailing) {
                HStack(spacing: 10) {
                    Button {
                        showJournalRecorderSheet = true
                    } label: {
                        Image(systemName: "mic.badge.plus")
                    }
                    .accessibilityLabel("Record Voice Journal")
                    Button(action: onOpenSettings) {
                        Image(systemName: "gearshape")
                    }
                    .accessibilityLabel("Settings")
                }
            }
        }
        .sheet(isPresented: $showJournalRecorderSheet) {
            JournalSpaceTab(
                controller: controller,
                onOpenSettings: {
                    showJournalRecorderSheet = false
                    onOpenSettings()
                },
                onAskAboutContext: { prompt in
                    showJournalRecorderSheet = false
                    onAskAboutContext(prompt)
                },
                onOpenAudioSession: { tid in
                    showJournalRecorderSheet = false
                    controller.highlightedTranscriptId = tid
                    hubTab = 2
                }
            )
            #if os(macOS)
            .frame(minWidth: 560, minHeight: 540)
            #endif
        }
        .alert("Start Meeting", isPresented: $showMeetingPromptAlert) {
            TextField("Optional meeting title", text: $pendingMeetingTitle)
            Button("Cancel", role: .cancel) { pendingMeetingTitle = "" }
            Button("Start") {
                let title = pendingMeetingTitle.trimmingCharacters(in: .whitespacesAndNewlines)
                pendingMeetingTitle = ""
                Task { await controller.startAndroidRecording(.meeting, title: title) }
            }
        } message: {
            Text("Captures on your Sovereign Vault with speaker diarization and automatic executive summary.")
        }
        .alert("Rename Session", isPresented: Binding(
            get: { sessionToRename != nil },
            set: { if !$0 { sessionToRename = nil } }
        )) {
            TextField("Session title", text: $renameSessionDraft)
            Button("Save") {
                if let target = sessionToRename {
                    controller.renameSession(sessionId: target.sessionId, newTitle: renameSessionDraft)
                }
                sessionToRename = nil
            }
            Button("Cancel", role: .cancel) { sessionToRename = nil }
        } message: {
            Text("Syncs across your Sovereign Vault, iPhone, and Mac.")
        }
    }

    // MARK: - Header & Mode Filters

    private var hubHeader: some View {
        VStack(alignment: .leading, spacing: 10) {
            if hubTab == 0 {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 13, weight: .medium))
                        .foregroundStyle(SunboPalette.inkMuted)
                    TextField("Search meetings, ambient, journals, device…", text: $searchQuery)
                        .textFieldStyle(.plain)
                        .font(SunboTypography.bodyMedium)
                        .foregroundStyle(SunboPalette.inkPrimary)
                    if !searchQuery.isEmpty {
                        Button { searchQuery = "" } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(SunboPalette.surfaceMuted, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(SunboPalette.border, lineWidth: 1)
                )

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(CaptureHubModeFilter.allCases) { filter in
                            let active = modeFilter == filter
                            let c = count(for: filter)
                            Button {
                                modeFilter = filter
                            } label: {
                                HStack(spacing: 5) {
                                    Image(systemName: filter.systemImage)
                                        .font(.system(size: 11, weight: .semibold))
                                    Text(filter.label)
                                        .font(SunboTypography.labelMedium.weight(.semibold))
                                    Text("\(c)")
                                        .font(.system(size: 10, weight: .bold).monospacedDigit())
                                        .opacity(active ? 0.9 : 0.7)
                                }
                                .foregroundStyle(active ? .white : SunboPalette.inkSecondary)
                                .padding(.horizontal, 11)
                                .padding(.vertical, 6)
                                .background(active ? SunboPalette.heroCoral : SunboPalette.tonalPill, in: Capsule())
                                .overlay(
                                    Capsule()
                                        .stroke(active ? Color.clear : SunboPalette.tonalPillBorder, lineWidth: 1)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            Picker("Hub View", selection: $hubTab) {
                Text("Sessions (\(mergedItems.count))").tag(0)
                Text("Timeline").tag(1)
                Text("Clips (\(controller.filteredSegments.count))").tag(2)
            }
            .pickerStyle(.segmented)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(SunboPalette.topBarSurface)
        .overlay(alignment: .bottom) {
            Rectangle().fill(SunboPalette.border).frame(height: 1)
        }
    }

    // MARK: - Live Status & Quick Capture

    private var liveStatusAndQuickCaptureSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let mac = liveMacState, mac.isCapturing {
                MindSurfaceCard(background: SunboPalette.heroCoralSoft.opacity(0.45), borderColor: SunboPalette.heroCoral.opacity(0.35), padding: 12) {
                    HStack(spacing: 10) {
                        Circle()
                            .fill(SunboPalette.heroCoral)
                            .frame(width: 9, height: 9)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(mac.title.isEmpty ? "Mac Meeting Recording" : mac.title)
                                .font(SunboTypography.labelLarge.weight(.bold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                            let dur = SunboFormatters.formatDurationFriendly(seconds: Int(mac.durationSeconds))
                            let saved = Int(mac.filteredSilenceSeconds)
                            Text("Dual-stream ScreenCaptureKit • \(dur)\(saved > 0 ? " • \(saved)s silence filtered" : "")")
                                .font(SunboTypography.labelSmall.monospacedDigit())
                                .foregroundStyle(SunboPalette.inkSecondary)
                        }
                        Spacer()
                        SoftPillButton("Stop", systemImage: "stop.fill", fg: .white, bg: SunboPalette.heroCoral, border: nil) {
                            mac.onStopMeeting()
                        }
                    }
                    HStack(spacing: 6) {
                        StatusPill(
                            mac.micSpeechActive ? "You (Mic): Speech" : "You (Mic): Quiet",
                            fg: mac.micSpeechActive ? SunboPalette.emerald : SunboPalette.inkMuted,
                            bg: mac.micSpeechActive ? SunboPalette.emeraldSoft : SunboPalette.tonalPill,
                            systemImage: "mic.fill"
                        )
                        StatusPill(
                            mac.systemSpeechActive ? "System: Speech" : "System: Quiet",
                            fg: mac.systemSpeechActive ? SunboPalette.linkBlue : SunboPalette.inkMuted,
                            bg: mac.systemSpeechActive ? SunboPalette.linkBlueSoft : SunboPalette.tonalPill,
                            systemImage: "speaker.wave.2.fill"
                        )
                    }
                }
            } else if controller.iosRecorder.recordingState == .recording || controller.iosRecorder.recordingState == .paused {
                MindSurfaceCard(background: SunboPalette.violetAi.opacity(0.10), borderColor: SunboPalette.violetAi.opacity(0.35), padding: 12) {
                    HStack(spacing: 10) {
                        Image(systemName: "mic.fill")
                            .foregroundStyle(SunboPalette.violetAi)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(controller.iosRecorder.activeMode?.displayName ?? "Voice Journal") Active")
                                .font(SunboTypography.labelLarge.weight(.bold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                            let dur = SunboFormatters.formatDurationFriendly(seconds: Int(controller.iosRecorder.recordingDurationSeconds))
                            let saved = Int(controller.iosRecorder.filteredSilenceSeconds)
                            let vadLabel = controller.iosRecorder.vadSpeechActive ? "Speech" : "Silence gated"
                            Text("\(vadLabel) • 16 kHz ADPCM • \(dur)\(saved > 0 ? " • \(saved)s skipped" : "")")
                                .font(SunboTypography.labelSmall.monospacedDigit())
                                .foregroundStyle(SunboPalette.inkSecondary)
                        }
                        Spacer()
                        SoftPillButton("Open", systemImage: "arrow.up.right") {
                            showJournalRecorderSheet = true
                        }
                    }
                }
            } else if controller.isAndroidSessionActive {
                MindSurfaceCard(background: SunboPalette.linkBlueSoft.opacity(0.45), borderColor: SunboPalette.linkBlue.opacity(0.35), padding: 12) {
                    HStack(spacing: 10) {
                        Circle()
                            .fill(SunboPalette.linkBlue)
                            .frame(width: 9, height: 9)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Vault Capturing")
                                .font(SunboTypography.labelLarge.weight(.bold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                            Text("Active on Sovereign Vault • Use Bookmark or Stop anytime")
                                .font(SunboTypography.labelSmall)
                                .foregroundStyle(SunboPalette.inkSecondary)
                        }
                        Spacer()
                        SoftPillButton("Stop", systemImage: "stop.fill", fg: .white, bg: SunboPalette.heroCoral, border: nil) {
                            controller.controlCapture(.stop)
                        }
                    }
                }
            }

            // Quick-start bar unifying all 3 capture modes in one place
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    SoftPillButton(
                        "New Meeting",
                        systemImage: "person.2.wave.2",
                        fg: .white,
                        bg: SunboPalette.heroCoral,
                        border: nil,
                        disabled: liveMacState == nil && !controller.isReady
                    ) {
                        if let mac = liveMacState {
                            mac.onStartMeeting()
                        } else {
                            showMeetingPromptAlert = true
                        }
                    }

                    SoftPillButton(
                        "Start Ambient",
                        systemImage: "waveform",
                        fg: SunboPalette.linkBlue,
                        bg: SunboPalette.linkBlueSoft,
                        border: SunboPalette.linkBlue.opacity(0.25),
                        disabled: !controller.isReady
                    ) {
                        Task { await controller.startAndroidRecording(.ambient, title: "") }
                    }

                    SoftPillButton(
                        "Voice Journal",
                        systemImage: "book.closed.fill",
                        fg: SunboPalette.violetAi,
                        bg: SunboPalette.violetAi.opacity(0.12),
                        border: SunboPalette.violetAi.opacity(0.25)
                    ) {
                        showJournalRecorderSheet = true
                    }
                }
            }
        }
    }

    private var parallelUploadBanner: some View {
        let transfer = controller.iosTransferManager
        let channels = max(1, transfer.activeParallelChannelCount)
        let queued = controller.iosRecorder.queuedUploadCount
        return MindSurfaceCard(background: SunboPalette.emeraldSoft.opacity(0.45), borderColor: SunboPalette.emerald.opacity(0.35), padding: 12) {
            HStack(spacing: 10) {
                if transfer.isTransferring {
                    ProgressView().controlSize(.small)
                } else {
                    Image(systemName: "arrow.up.circle.fill")
                        .foregroundStyle(SunboPalette.emerald)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(
                        transfer.isTransferring
                            ? "Uploading \(channels > 1 ? "\(channels) chunks in parallel" : "compressed speech") over BLE"
                            : "\(queued) speech chunk\(queued == 1 ? "" : "s") queued for Vault"
                    )
                    .font(SunboTypography.labelMedium.weight(.semibold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                    Text("16 kHz mono IMA-ADPCM • Silence skipped via VAD")
                        .font(SunboTypography.labelSmall)
                        .foregroundStyle(SunboPalette.inkSecondary)
                }
                Spacer()
                if !transfer.isTransferring && controller.isReady {
                    SoftPillButton("Sync Now", systemImage: "arrow.triangle.2.circlepath") {
                        transfer.triggerUploadDrain(force: true)
                    }
                }
            }
        }
    }

    // MARK: - Rows

    private func unifiedRemoteRow(_ session: RemoteConversationSessionDto) -> some View {
        let modeUpper = session.captureModeName.uppercased()
        let (icon, tint): (String, Color) = {
            switch modeUpper {
            case "MEETING": return ("person.2.fill", SunboPalette.heroCoral)
            case "VOICE_JOURNAL": return ("book.closed.fill", SunboPalette.violetAi)
            case "QUICK_CAPTURE": return ("bolt.fill", SunboPalette.amber)
            default: return ("waveform", SunboPalette.linkBlue)
            }
        }()
        let prettyMode: String = {
            switch modeUpper {
            case "MEETING": return "Meeting"
            case "VOICE_JOURNAL": return "Voice Journal"
            case "QUICK_CAPTURE": return "Quick Capture"
            default: return "Ambient"
            }
        }()
        let deviceLabel = SessionOrganizer.deviceDisplayName(for: session)
        let sessionSegments = controller.snapshot.segmentsWithTranscripts.filter { $0.segment.sessionId == session.sessionId }
        let hasMicStream = sessionSegments.contains { $0.segment.segmentId.hasPrefix("mac_mic_") }
        let hasSysStream = sessionSegments.contains { $0.segment.segmentId.hasPrefix("mac_sys_") }
        let ts = SessionOrganizer.sortTimestampMs(for: session)
        let timeStr = SessionOrganizer.formatTimeOrDate(ts)

        return MindSurfaceCard(background: SunboPalette.surface, borderColor: SunboPalette.border, padding: 13) {
            HStack(alignment: .top, spacing: 11) {
                Image(systemName: icon)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(tint)
                    .frame(width: 34, height: 34)
                    .background(tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Text(SessionOrganizer.displayTitle(for: session))
                            .font(SunboTypography.bodyMedium.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                            .lineLimit(1)
                        Spacer()
                        Button {
                            renameSessionDraft = session.title.isEmpty ? SessionOrganizer.displayTitle(for: session) : session.title
                            sessionToRename = session
                        } label: {
                            Image(systemName: "pencil")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkMuted)
                                .padding(4)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Rename Session")
                        if !timeStr.isEmpty {
                            Text(timeStr)
                                .font(SunboTypography.labelSmall.monospacedDigit())
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                    }

                    HStack(spacing: 5) {
                        StatusPill(prettyMode, fg: tint, bg: tint.opacity(0.12))
                        StatusPill(deviceLabel, fg: SunboPalette.inkSecondary, bg: SunboPalette.tonalPill)
                        if hasMicStream && hasSysStream {
                            StatusPill("Mic + System", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                        } else if hasMicStream {
                            StatusPill("Mac Mic", fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft)
                        } else if hasSysStream {
                            StatusPill("System Audio", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                        }
                        if !sessionSegments.isEmpty {
                            Text("\(sessionSegments.count) clip\(sessionSegments.count == 1 ? "" : "s")")
                                .font(SunboTypography.labelSmall.monospacedDigit())
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                    }

                    if !session.diarizationNote.isEmpty && modeUpper == "MEETING" {
                        Text(session.diarizationNote)
                            .font(SunboTypography.labelSmall)
                            .foregroundStyle(SunboPalette.inkMuted)
                            .lineLimit(1)
                    }
                }
            }
        }
    }

    private func unifiedLocalRow(_ local: IosLocalSessionRecord) -> some View {
        let modeUpper = local.captureMode.rawValue.uppercased()
        let tint: Color = modeUpper == "MEETING" ? SunboPalette.heroCoral : SunboPalette.violetAi
        let icon = modeUpper == "MEETING" ? "person.2.fill" : "book.closed.fill"
        let originLabel = SessionOrganizer.deviceDisplayName(captureDeviceName: "", sessionId: local.sessionId)
        let transferLabel: String = {
            switch local.transferState {
            case .transferring: return "Uploading"
            case .transferred: return "Synced"
            case .pausedRetry: return "Queued"
            case .failed: return "Retry Needed"
            default: return "Local"
            }
        }()
        let timeStr = SessionOrganizer.formatTimeOrDate(max(local.updatedAtMs, local.startTimestampMs))

        return Button {
            showJournalRecorderSheet = true
        } label: {
            MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: tint.opacity(0.3), padding: 13) {
                HStack(alignment: .top, spacing: 11) {
                    Image(systemName: icon)
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(tint)
                        .frame(width: 34, height: 34)
                        .background(tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text(local.title.isEmpty ? local.captureMode.displayName : local.title)
                                .font(SunboTypography.bodyMedium.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                                .lineLimit(1)
                            Spacer()
                            Text(timeStr)
                                .font(SunboTypography.labelSmall.monospacedDigit())
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                        HStack(spacing: 5) {
                            StatusPill(local.captureMode.displayName, fg: tint, bg: tint.opacity(0.12))
                            StatusPill(originLabel, fg: SunboPalette.inkSecondary, bg: SunboPalette.tonalPill)
                            StatusPill(transferLabel, fg: SunboPalette.amber, bg: SunboPalette.amberSoft)
                        }
                    }
                }
            }
        }
        .buttonStyle(.plain)
    }

    private var emptyStateCard: some View {
        MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
            VStack(alignment: .leading, spacing: 6) {
                Text("No \(modeFilter == .all ? "captures" : modeFilter.label.lowercased()) yet")
                    .font(SunboTypography.bodyMedium.weight(.semibold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text("Start a Meeting, Ambient session, or Voice Journal above — all devices sync into this single hub.")
                    .font(SunboTypography.labelSmall)
                    .foregroundStyle(SunboPalette.inkMuted)
                if modeFilter != .all || !searchQuery.isEmpty {
                    SoftPillButton("Show All", systemImage: "arrow.counterclockwise") {
                        modeFilter = .all
                        searchQuery = ""
                    }
                }
            }
        }
    }
}
