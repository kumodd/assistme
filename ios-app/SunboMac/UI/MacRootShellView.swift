import SunboProtocol
import SwiftUI
import UniformTypeIdentifiers
import UserNotifications

public enum MacDestination: String, CaseIterable, Identifiable, Hashable {
    case ask
    case captureHub
    case actions
    case secondMind
    case settings

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .ask: return "Ask Sunbo"
        case .captureHub: return "Capture Hub"
        case .actions: return "Actions"
        case .secondMind: return "2nd Mind"
        case .settings: return "Settings"
        }
    }

    public var systemImage: String {
        switch self {
        case .ask: return "bubble.left.and.text.bubble.right"
        case .captureHub: return "waveform.circle"
        case .actions: return "checklist"
        case .secondMind: return "brain.head.profile"
        case .settings: return "gearshape"
        }
    }
}

/// Native macOS companion shell using Sunbo's Editorial Light (matching Android Sovereign Vault)
/// and Sovereign Dark design system across a custom sidebar, ChatGPT-simple Ask Sunbo workspace,
/// and native macOS Notifications / Reminders / Mic & Camera Guard controls.
public struct MacRootShellView: View {
    @Bindable public var controller: RemoteSovereignController
    @Bindable public var preferences: MacCompanionPreferences
    @Bindable public var mediaMonitor: SystemMediaUsageMonitor
    @Bindable public var notificationManager: MacNotificationManager
    @Bindable public var macMeetingCapture: MacMeetingCaptureManager
    @Binding public var selection: MacDestination

    @State private var secondMindSegment: SecondMindSegment = .vault
    @State private var settingsSegment: Int = 0
    @State private var sidebarSessionSearch: String = ""
    @State private var sidebarSessionModeFilter: String = "ALL"
    @State private var hubModeFilter: CaptureHubModeFilter = .all
    @State private var selectedMacSessionId: String? = nil
    @State private var showMacJournalSheet = false
    @State private var sidebarSessionToRename: RemoteConversationSessionDto? = nil
    @State private var sidebarRenameDraft: String = ""
    @State private var questionText: String = ""
    @State private var showCaptureSheet = false
    @State private var showFaqToolsSheet = false
    @State private var showQuickTaskSheet = false
    @State private var showScopePickerSheet = false
    @State private var showRenameSpeakerSheet = false
    @State private var showNamedMeetingAlert = false
    @State private var namedMeetingTitle = ""
    @State private var activeSourcesTurn: AskAnswerState?
    @State private var evidenceTarget: EvidenceLookupTarget?
    @State private var showDocFileImporter = false

    public init(
        controller: RemoteSovereignController,
        preferences: MacCompanionPreferences,
        mediaMonitor: SystemMediaUsageMonitor,
        notificationManager: MacNotificationManager,
        macMeetingCapture: MacMeetingCaptureManager,
        selection: Binding<MacDestination>
    ) {
        self.controller = controller
        self.preferences = preferences
        self.mediaMonitor = mediaMonitor
        self.notificationManager = notificationManager
        self.macMeetingCapture = macMeetingCapture
        self._selection = selection
    }

    public var body: some View {
        Group {
            if !controller.isPaired {
                SovereignPairingScreen(controller: controller)
                    .frame(minWidth: 760, minHeight: 560)
                    .background(SunboPalette.canvas)
            } else {
                NavigationSplitView {
                    sidebarContent
                        .navigationSplitViewColumnWidth(min: 248, ideal: 268, max: 320)
                } detail: {
                    detailContent
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(SunboPalette.canvas)
                }
                .navigationTitle("Sunbo")
            }
        }
        .background(SunboPalette.canvas)
        .overlay(alignment: .bottom) {
            RootToastBannerHost(controller: controller)
                .padding(.bottom, 12)
        }
        .sheet(isPresented: $showCaptureSheet) {
            QuickCaptureThoughtSheet(isConnected: controller.isReady) { title, content, category, pinned, createTask in
                controller.captureManualMemory(
                    title: title,
                    content: content,
                    category: category,
                    pinned: pinned,
                    createTask: createTask
                )
            }
        }
        .sheet(isPresented: $showFaqToolsSheet) {
            ChatFaqAndToolsSheet(
                controller: controller,
                onRunPrompt: { prompt, extraHint in
                    showFaqToolsSheet = false
                    selection = .ask
                    controller.askQuestion(prompt, extraInstruction: extraHint)
                },
                onOpenQuickTask: {
                    showFaqToolsSheet = false
                    showQuickTaskSheet = true
                },
                onOpenQuickNote: {
                    showFaqToolsSheet = false
                    showCaptureSheet = true
                },
                onOpenScopePicker: {
                    showFaqToolsSheet = false
                    showScopePickerSheet = true
                },
                onOpenRenameSpeaker: {
                    showFaqToolsSheet = false
                    showRenameSpeakerSheet = true
                },
                onOpenSettings: {
                    showFaqToolsSheet = false
                    selection = .settings
                }
            )
            .frame(minWidth: 520, minHeight: 540)
        }
        .sheet(isPresented: $showQuickTaskSheet) {
            ChatQuickTaskSheet { title, notes, dueLabel, priority in
                controller.createManualTask(title: title, notes: notes, dueLabel: dueLabel, priority: priority)
                controller.showNotice("Created task \"\(title)\".")
            }
            .frame(minWidth: 420, minHeight: 360)
        }
        .sheet(isPresented: $showScopePickerSheet) {
            ChatSessionScopeSheet(controller: controller)
                .frame(minWidth: 440, minHeight: 420)
        }
        .sheet(isPresented: $showRenameSpeakerSheet) {
            ChatRenameSpeakerSheet(controller: controller)
                .frame(minWidth: 420, minHeight: 380)
        }
        .sheet(item: $activeSourcesTurn) { turn in
            ChatAnswerSourcesSheet(
                controller: controller,
                turn: turn,
                onOpenEvidence: { target in
                    activeSourcesTurn = nil
                    evidenceTarget = target
                },
                onOpenMemory: { mid in
                    activeSourcesTurn = nil
                    controller.memoryVaultFilter = .active
                    controller.selectedMemoryCategory = nil
                    controller.selectedEntityFilter = nil
                    controller.highlightedMemoryId = mid
                    secondMindSegment = .vault
                    selection = .secondMind
                }
            )
            .frame(minWidth: 480, minHeight: 420)
        }
        .sheet(item: $evidenceTarget) { target in
            TranscriptEvidenceSheet(controller: controller, target: target)
                .frame(minWidth: 480, minHeight: 380)
        }
        .sheet(item: $controller.pendingModelReadiness) { req in
            ModelReadinessSheet(
                controller: controller,
                request: req,
                onDismiss: { controller.pendingModelReadiness = nil },
                onOpenSettings: { selection = .settings }
            )
            .frame(minWidth: 460, minHeight: 380)
        }
        .alert("Start Meeting", isPresented: $showNamedMeetingAlert) {
            TextField("Optional meeting title…", text: $namedMeetingTitle)
            Button("Start Meeting") {
                let clean = namedMeetingTitle.trimmingCharacters(in: .whitespacesAndNewlines)
                namedMeetingTitle = ""
                Task { _ = await macMeetingCapture.startMeeting(title: clean) }
            }
            Button("Cancel", role: .cancel) { namedMeetingTitle = "" }
        } message: {
            Text("Captures macOS Microphone & System Audio separately via ScreenCaptureKit and sends both streams to Sovereign Vault.")
        }
        .fileImporter(
            isPresented: $showDocFileImporter,
            allowedContentTypes: AttachedDocumentExtractor.supportedContentTypes,
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case .success(let urls):
                controller.activeChatMode = .general
                controller.attachGeneralDocuments(urls: urls)
            case .failure(let err):
                controller.showNotice("Could not open document: \(err.localizedDescription)")
            }
        }
        .alert("Rename Session", isPresented: Binding(
            get: { sidebarSessionToRename != nil },
            set: { if !$0 { sidebarSessionToRename = nil } }
        )) {
            TextField("Session title", text: $sidebarRenameDraft)
            Button("Save") {
                if let target = sidebarSessionToRename {
                    controller.renameSession(sessionId: target.sessionId, newTitle: sidebarRenameDraft)
                }
                sidebarSessionToRename = nil
            }
            Button("Cancel", role: .cancel) { sidebarSessionToRename = nil }
        } message: {
            Text("Syncs across your Sovereign Vault, iPhone, and Mac.")
        }
    }

    // MARK: - Editorial Sidebar (Matches Android Sovereign Vault Chrome)

    private var sidebarContent: some View {
        HStack(spacing: 0) {
            VStack(spacing: 0) {
                sidebarBrandHeader
                    .padding(.horizontal, 14)
                    .padding(.top, 8)
                    .padding(.bottom, 8)

                vaultHealthHeader
                    .padding(.horizontal, 14)
                    .padding(.bottom, 12)

                Rectangle()
                    .fill(SunboPalette.border)
                    .frame(height: 1)

                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        sidebarWorkspaceSection
                        sidebarCaptureSection
                        if !recentSidebarSessions.isEmpty || !sidebarSessionSearch.isEmpty {
                            sidebarRecentSessionsSection
                        }
                    }
                    .padding(14)
                }
                .scrollContentBackground(.hidden)

                Rectangle()
                    .fill(SunboPalette.border)
                    .frame(height: 1)

                mediaGuardFooter
                    .padding(.horizontal, 14)
                    .padding(.vertical, 12)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(SunboPalette.topBarSurface)

            Rectangle()
                .fill(SunboPalette.border)
                .frame(width: 1)
        }
    }

    private var sidebarBrandHeader: some View {
        let subtitleText: String
        let subtitleColor: Color
        if controller.isReady {
            subtitleText = "BLE LINKED · ENCRYPTED"
            subtitleColor = SunboPalette.emerald
        } else if controller.linkHealth == .connecting || controller.linkHealth == .reconnecting {
            subtitleText = "CONNECTING TO VAULT…"
            subtitleColor = SunboPalette.amber
        } else {
            subtitleText = "OFFLINE · LOCAL CACHE"
            subtitleColor = SunboPalette.linkBlue
        }

        return HStack(spacing: 10) {
            ZStack {
                Circle()
                    .fill(controller.isReady ? SunboPalette.emeraldSoft : SunboPalette.linkBlueSoft)
                    .frame(width: 34, height: 34)
                Image(systemName: "shield.fill")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(controller.isReady ? SunboPalette.emerald : SunboPalette.linkBlue)
            }

            VStack(alignment: .leading, spacing: 1) {
                Text("Sunbo")
                    .font(SunboTypography.titleMedium.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .lineLimit(1)
                Text(subtitleText)
                    .font(.system(size: 9.5, weight: .bold))
                    .tracking(0.4)
                    .foregroundStyle(subtitleColor)
                    .lineLimit(1)
            }

            Spacer()
        }
    }

    private var vaultHealthHeader: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(controller.keyBundle.pairedServerName.flatMap { $0.isEmpty ? nil : $0 } ?? "Sovereign Vault")
                        .font(SunboTypography.titleSmall)
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .lineLimit(1)
                    Text(controller.linkHealth.label)
                        .font(SunboTypography.labelSmall)
                        .foregroundStyle(SunboPalette.inkMuted)
                        .lineLimit(1)
                }
                Spacer()
                StatusPill(
                    controller.isAndroidSessionActive ? "Mic Live" : (controller.isReady ? "Ready" : "Offline"),
                    fg: controller.isAndroidSessionActive || controller.isReady ? SunboPalette.emerald : SunboPalette.inkMuted,
                    bg: controller.isAndroidSessionActive || controller.isReady ? SunboPalette.emeraldSoft : SunboPalette.tonalPill,
                    dot: true
                )
            }

            HStack(spacing: 8) {
                if let batt = controller.liveStatus?.batteryPct, batt >= 0 {
                    Label("\(batt)%", systemImage: controller.liveStatus?.isCharging == true ? "battery.100.bolt" : "battery.75")
                        .font(SunboTypography.labelSmall.monospacedDigit())
                        .foregroundStyle(SunboPalette.inkSecondary)
                }
                if let free = controller.liveStatus?.freeStorageBytes, free > 0 {
                    Text("· \(SunboFormatters.formatStorageBytes(free))")
                        .font(SunboTypography.labelSmall.monospacedDigit())
                        .foregroundStyle(SunboPalette.inkMuted)
                        .lineLimit(1)
                }
                Spacer()
                Button {
                    if controller.isReady {
                        Task {
                            await controller.syncDeltaNow(forceFull: false)
                            await controller.refreshLiveStatus()
                        }
                    } else {
                        controller.connectNow()
                    }
                } label: {
                    Text(controller.isReady ? "Sync" : "Reconnect")
                        .font(SunboTypography.labelSmall.weight(.semibold))
                        .foregroundStyle(controller.isReady ? SunboPalette.linkBlue : .white)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(controller.isReady ? SunboPalette.linkBlueSoft : SunboPalette.linkBlue, in: Capsule())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(12)
        .background(SunboPalette.surfaceMuted, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(SunboPalette.border, lineWidth: 1)
        )
    }

    private var sidebarWorkspaceSection: some View {
        VStack(alignment: .leading, spacing: 4) {
            sidebarSectionHeader("WORKSPACE")

            ForEach(MacDestination.allCases) { dest in
                let isSelected = selection == dest
                let openCount = dest == .actions
                    ? controller.snapshot.tasks.filter { $0.statusName.uppercased() == "OPEN" }.count
                    : 0

                Button {
                    selection = dest
                } label: {
                    HStack(spacing: 10) {
                        Image(systemName: dest.systemImage)
                            .font(.system(size: 14, weight: isSelected ? .semibold : .medium))
                            .foregroundStyle(isSelected ? SunboPalette.heroCoral : SunboPalette.inkSecondary)
                            .frame(width: 20, alignment: .center)

                        Text(dest.title)
                            .font(SunboTypography.labelLarge.weight(isSelected ? .semibold : .medium))
                            .foregroundStyle(isSelected ? SunboPalette.inkPrimary : SunboPalette.inkSecondary)

                        Spacer()

                        if openCount > 0 {
                            Text("\(openCount)")
                                .font(SunboTypography.labelSmall.monospacedDigit().weight(.bold))
                                .padding(.horizontal, 7)
                                .padding(.vertical, 2)
                                .background(notificationManager.overdueCount > 0 ? SunboPalette.heroCoralSoft : SunboPalette.tonalPill)
                                .foregroundStyle(notificationManager.overdueCount > 0 ? SunboPalette.heroCoral : SunboPalette.inkSecondary)
                                .clipShape(Capsule())
                        }
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(isSelected ? SunboPalette.heroCoralSoft : Color.clear)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(isSelected ? SunboPalette.heroCoral.opacity(0.22) : Color.clear, lineWidth: 1)
                    )
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
    }

    private var sidebarCaptureSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            sidebarSectionHeader("VAULT CAPTURE")

            if macMeetingCapture.isCapturing {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 6) {
                        Circle()
                            .fill(SunboPalette.heroCoral)
                            .frame(width: 7, height: 7)
                        Text(macMeetingCapture.activeTitle.isEmpty ? "Mac Meeting" : macMeetingCapture.activeTitle)
                            .font(SunboTypography.labelMedium.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                            .lineLimit(1)
                        Spacer()
                        Text(SunboFormatters.formatDurationFriendly(seconds: Int(macMeetingCapture.recordingDurationSeconds)))
                            .font(SunboTypography.labelSmall.monospacedDigit())
                            .foregroundStyle(SunboPalette.inkMuted)
                    }
                    HStack(spacing: 6) {
                        StatusPill(
                            macMeetingCapture.micLevelDb > -45 ? "Mic Live" : "Mic Idle",
                            fg: macMeetingCapture.micLevelDb > -45 ? SunboPalette.emerald : SunboPalette.inkMuted,
                            bg: macMeetingCapture.micLevelDb > -45 ? SunboPalette.emeraldSoft : SunboPalette.tonalPill,
                            systemImage: "mic.fill"
                        )
                        StatusPill(
                            macMeetingCapture.systemAudioLevelDb > -45 ? "System Live" : "System Idle",
                            fg: macMeetingCapture.systemAudioLevelDb > -45 ? SunboPalette.linkBlue : SunboPalette.inkMuted,
                            bg: macMeetingCapture.systemAudioLevelDb > -45 ? SunboPalette.linkBlueSoft : SunboPalette.tonalPill,
                            systemImage: "speaker.wave.2.fill"
                        )
                    }
                }
                .padding(8)
                .background(SunboPalette.surfaceMuted, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))

                SoftPillButton(
                    "Stop & Process",
                    systemImage: "stop.fill",
                    fg: .white,
                    bg: SunboPalette.heroCoral,
                    border: nil,
                    fullWidth: true
                ) {
                    Task { _ = await macMeetingCapture.stopMeeting() }
                }
            } else if controller.isAndroidSessionActive {
                SoftPillButton(
                    "Bookmark Moment",
                    systemImage: "bookmark.fill",
                    fg: SunboPalette.amber,
                    bg: SunboPalette.amberSoft,
                    border: SunboPalette.amber.opacity(0.25),
                    fullWidth: true
                ) {
                    controller.addActiveBookmark()
                }

                SoftPillButton(
                    "Stop & Process",
                    systemImage: "stop.fill",
                    fg: .white,
                    bg: SunboPalette.heroCoral,
                    border: nil,
                    fullWidth: true
                ) {
                    controller.controlCapture(.stop)
                }
            } else {
                SoftPillButton(
                    "Start Meeting",
                    systemImage: "person.2.wave.2",
                    fg: .white,
                    bg: SunboPalette.heroCoral,
                    border: nil,
                    fullWidth: true
                ) {
                    showNamedMeetingAlert = true
                }

                if let captureErr = macMeetingCapture.lastError, !captureErr.isEmpty {
                    Text(captureErr)
                        .font(.system(size: 10))
                        .foregroundStyle(SunboPalette.coralAlert)
                        .padding(.horizontal, 4)
                    if macMeetingCapture.permissionActionNeeded == "MIC" {
                        Button("Open Microphone Settings") {
                            macMeetingCapture.openMicrophoneSystemSettings()
                        }
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(SunboPalette.linkBlue)
                        .buttonStyle(.plain)
                        .padding(.horizontal, 4)
                    } else if macMeetingCapture.permissionActionNeeded == "SYSTEM" {
                        Button("Open Screen & System Audio Settings") {
                            macMeetingCapture.openSystemAudioSystemSettings()
                        }
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(SunboPalette.linkBlue)
                        .buttonStyle(.plain)
                        .padding(.horizontal, 4)
                    }
                }

                SoftPillButton(
                    "Start Ambient",
                    systemImage: "waveform",
                    fg: SunboPalette.inkPrimary,
                    bg: SunboPalette.tonalPill,
                    border: SunboPalette.tonalPillBorder,
                    fullWidth: true,
                    disabled: !controller.isReady
                ) {
                    Task { await controller.startAndroidRecording(.ambient, title: "") }
                }

                SoftPillButton(
                    "Voice Journal",
                    systemImage: "book.closed",
                    fg: SunboPalette.violetAi,
                    bg: SunboPalette.violetAi.opacity(0.10),
                    border: SunboPalette.violetAi.opacity(0.22),
                    fullWidth: true
                ) {
                    hubModeFilter = .journal
                    selection = .captureHub
                    showMacJournalSheet = true
                }
            }
        }
    }

    private var sidebarRecentSessionsSection: some View {
        let grouped = recentSidebarSessionGroups
        let totalCount = controller.snapshot.conversationSessions.count
        let clipCounts = Dictionary(grouping: controller.snapshot.segmentsWithTranscripts, by: { $0.segment.sessionId }).mapValues(\.count)

        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                sidebarSectionHeader("RECENT SESSIONS")
                if totalCount > 0 {
                    Text("\(totalCount)")
                        .font(.system(size: 9.5, weight: .bold).monospacedDigit())
                        .foregroundStyle(SunboPalette.inkSecondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 1)
                        .background(SunboPalette.tonalPill, in: Capsule())
                }
                Spacer()
                Button("See All") {
                    selectedMacSessionId = nil
                    hubModeFilter = .all
                    selection = .captureHub
                }
                .font(.system(size: 10.5, weight: .semibold))
                .foregroundStyle(SunboPalette.linkBlue)
                .buttonStyle(.plain)
            }

            if controller.activeChatSessionId != nil {
                Button {
                    controller.activeChatSessionId = nil
                } label: {
                    Label("Clear chat scope", systemImage: "xmark.circle.fill")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(SunboPalette.heroCoral)
                }
                .buttonStyle(.plain)
                .padding(.horizontal, 4)
            }

            HStack(spacing: 6) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 11.5, weight: .medium))
                    .foregroundStyle(SunboPalette.inkMuted)
                TextField("Filter sessions…", text: $sidebarSessionSearch)
                    .textFieldStyle(.plain)
                    .font(SunboTypography.labelMedium)
                    .foregroundStyle(SunboPalette.inkPrimary)
                if !sidebarSessionSearch.isEmpty {
                    Button { sidebarSessionSearch = "" } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.system(size: 11))
                            .foregroundStyle(SunboPalette.inkMuted)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(SunboPalette.surfaceMuted, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .stroke(SunboPalette.border, lineWidth: 1)
            )

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 4) {
                    ForEach([("ALL", "All"), ("MEETING", "Meetings"), ("AMBIENT", "Ambient"), ("JOURNALS", "Journals")], id: \.0) { code, label in
                        let active = sidebarSessionModeFilter == code
                        Button {
                            sidebarSessionModeFilter = code
                        } label: {
                            Text(label)
                                .font(.system(size: 10, weight: .semibold))
                                .foregroundStyle(active ? .white : SunboPalette.inkSecondary)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3.5)
                                .background(active ? SunboPalette.linkBlue : SunboPalette.tonalPill, in: Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            if grouped.isEmpty {
                Text("No matching sessions")
                    .font(SunboTypography.labelSmall)
                    .foregroundStyle(SunboPalette.inkMuted)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 4)
            } else {
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(grouped) { group in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(group.title.uppercased())
                                .font(.system(size: 9, weight: .bold))
                                .tracking(0.7)
                                .foregroundStyle(SunboPalette.inkMuted)
                                .padding(.horizontal, 6)

                            ForEach(group.sessions, id: \.sessionId) { sess in
                                let isScoped = controller.activeChatSessionId == sess.sessionId
                                let isOpened = selection == .captureHub && selectedMacSessionId == sess.sessionId
                                let modeUpper = sess.captureModeName.uppercased()
                                let modeIcon: String = {
                                    switch modeUpper {
                                    case "MEETING": return "person.2.fill"
                                    case "VOICE_JOURNAL": return "book.closed.fill"
                                    case "QUICK_CAPTURE": return "bolt.fill"
                                    default: return "waveform"
                                    }
                                }()
                                let modeTint: Color = {
                                    switch modeUpper {
                                    case "MEETING": return SunboPalette.heroCoral
                                    case "VOICE_JOURNAL": return SunboPalette.violetAi
                                    default: return SunboPalette.linkBlue
                                    }
                                }()
                                let ts = SessionOrganizer.sortTimestampMs(for: sess)
                                let clips = clipCounts[sess.sessionId] ?? 0
                                let subParts = [
                                    SessionOrganizer.formatTimeOrDate(ts),
                                    clips > 0 ? "\(clips) clip\(clips == 1 ? "" : "s")" : nil
                                ].compactMap { $0?.isEmpty == false ? $0 : nil }

                                HStack(spacing: 6) {
                                    Button {
                                        selectedMacSessionId = sess.sessionId
                                        selection = .captureHub
                                    } label: {
                                        HStack(spacing: 8) {
                                            Image(systemName: modeIcon)
                                                .font(.system(size: 10.5, weight: .semibold))
                                                .foregroundStyle(isOpened ? SunboPalette.linkBlue : modeTint)
                                                .frame(width: 15)
                                            VStack(alignment: .leading, spacing: 1) {
                                                Text(SessionOrganizer.displayTitle(for: sess))
                                                    .font(SunboTypography.labelMedium.weight(isOpened || isScoped ? .semibold : .regular))
                                                    .foregroundStyle(isOpened ? SunboPalette.linkBlue : SunboPalette.inkPrimary)
                                                    .lineLimit(1)
                                                if !subParts.isEmpty {
                                                    Text(subParts.joined(separator: " · "))
                                                        .font(.system(size: 9.5).monospacedDigit())
                                                        .foregroundStyle(SunboPalette.inkMuted)
                                                        .lineLimit(1)
                                                }
                                            }
                                            Spacer(minLength: 0)
                                        }
                                        .contentShape(Rectangle())
                                    }
                                    .buttonStyle(.plain)
                                    .contextMenu {
                                        Button {
                                            sidebarRenameDraft = sess.title.isEmpty ? SessionOrganizer.displayTitle(for: sess) : sess.title
                                            sidebarSessionToRename = sess
                                        } label: {
                                            Label("Rename Session…", systemImage: "pencil")
                                        }
                                    }

                                    Button {
                                        controller.activeChatSessionId = sess.sessionId
                                        selection = .ask
                                    } label: {
                                        Image(systemName: isScoped ? "bubble.left.and.text.bubble.right.fill" : "bubble.left.and.text.bubble.right")
                                            .font(.system(size: 10.5, weight: .medium))
                                            .foregroundStyle(isScoped ? SunboPalette.linkBlue : SunboPalette.inkMuted)
                                            .frame(width: 22, height: 22)
                                            .background(isScoped ? SunboPalette.linkBlueSoft : Color.clear, in: Circle())
                                    }
                                    .buttonStyle(.plain)
                                    .help("Scope Ask Sunbo to this session")
                                }
                                .padding(.horizontal, 7)
                                .padding(.vertical, 5)
                                .background(
                                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                                        .fill(isOpened ? SunboPalette.linkBlueSoft : (isScoped ? SunboPalette.surfaceMuted : Color.clear))
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private func sidebarSectionHeader(_ title: String) -> some View {
        Text(title)
            .font(.system(size: 10, weight: .bold))
            .tracking(0.8)
            .foregroundStyle(SunboPalette.inkMuted)
            .padding(.horizontal, 4)
    }

    private var mediaGuardFooter: some View {
        let sensorActive = mediaMonitor.isMicActive || mediaMonitor.isCameraActive
        let isDark = controller.keyBundle.isStealthDark

        return HStack(spacing: 10) {
            ZStack {
                Circle()
                    .fill(sensorActive ? SunboPalette.amberSoft : SunboPalette.tonalPill)
                    .frame(width: 30, height: 30)
                Image(systemName: sensorActive ? "video.fill" : "mic.badge.plus")
                    .font(.system(size: 12.5, weight: .semibold))
                    .foregroundStyle(sensorActive ? SunboPalette.amber : SunboPalette.inkMuted)
            }

            VStack(alignment: .leading, spacing: 1) {
                Text(sensorActive ? "Sensor Active" : "Mic/Cam Guard")
                    .font(SunboTypography.labelMedium.weight(.semibold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text(
                    mediaMonitor.detectedAppName
                        ?? (mediaMonitor.isSnoozed() ? "Snoozed" : (preferences.notificationsEnabled ? "Ready to alert" : "Paused"))
                )
                .font(SunboTypography.labelSmall)
                .foregroundStyle(SunboPalette.inkMuted)
                .lineLimit(1)
            }

            Spacer()

            Button {
                controller.updatePrivacyPreferences(stealthDark: !isDark)
            } label: {
                Image(systemName: isDark ? "sun.max.fill" : "moon.stars.fill")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(isDark ? SunboPalette.goldStar : SunboPalette.inkSecondary)
                    .frame(width: 30, height: 30)
                    .background(SunboPalette.tonalPill, in: Circle())
                    .overlay(Circle().stroke(SunboPalette.tonalPillBorder, lineWidth: 1))
            }
            .buttonStyle(.plain)
            .help(isDark ? "Switch to Editorial Light (matches Android Vault)" : "Switch to Sovereign Dark")
        }
    }

    // MARK: - Detail Workspace

    @ViewBuilder
    private var detailContent: some View {
        switch selection {
        case .ask:
            macAskWorkspace
        case .captureHub:
            NavigationStack {
                UnifiedCaptureHubView(
                    controller: controller,
                    modeFilter: $hubModeFilter,
                    liveMacState: CaptureHubLiveMacState(
                        isCapturing: macMeetingCapture.isCapturing,
                        title: macMeetingCapture.activeTitle,
                        durationSeconds: TimeInterval(macMeetingCapture.recordingDurationSeconds),
                        micSpeechActive: macMeetingCapture.micSpeechActive,
                        systemSpeechActive: macMeetingCapture.systemSpeechActive,
                        filteredSilenceSeconds: TimeInterval(macMeetingCapture.filteredSilenceSeconds),
                        onStartMeeting: { showNamedMeetingAlert = true },
                        onStopMeeting: { Task { _ = await macMeetingCapture.stopMeeting() } }
                    ),
                    onOpenSettings: { selection = .settings },
                    onAskAboutContext: { prompt in
                        selection = .ask
                        controller.askQuestion(prompt)
                    },
                    onSelectRemoteSession: { sid in
                        selectedMacSessionId = sid
                    }
                )
                .navigationDestination(
                    isPresented: Binding(
                        get: { selectedMacSessionId != nil },
                        set: { if !$0 { selectedMacSessionId = nil } }
                    )
                ) {
                    if let sid = selectedMacSessionId {
                        SessionDetailView(controller: controller, sessionId: sid)
                    }
                }
            }
            .sheet(isPresented: $showMacJournalSheet) {
                JournalSpaceTab(
                    controller: controller,
                    onOpenSettings: {
                        showMacJournalSheet = false
                        selection = .settings
                    },
                    onAskAboutContext: { prompt in
                        showMacJournalSheet = false
                        selection = .ask
                        controller.askQuestion(prompt)
                    },
                    onOpenAudioSession: { tid in
                        showMacJournalSheet = false
                        controller.highlightedTranscriptId = tid
                        hubModeFilter = .all
                        selection = .captureHub
                    }
                )
                .frame(minWidth: 560, minHeight: 540)
            }
        case .actions:
            VStack(spacing: 0) {
                if notificationManager.overdueCount > 0 || notificationManager.scheduledReminderCount > 0 {
                    HStack(spacing: 12) {
                        Image(systemName: "bell.badge.fill")
                            .foregroundStyle(notificationManager.overdueCount > 0 ? SunboPalette.heroCoral : SunboPalette.linkBlue)
                        Text(reminderBannerText)
                            .font(SunboTypography.labelMedium.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        Spacer()
                        Button {
                            selection = .settings
                        } label: {
                            Text("Notification Settings")
                                .font(SunboTypography.labelSmall.weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(SunboPalette.linkBlueSoft, in: Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 18)
                    .padding(.vertical, 10)
                    .background(SunboPalette.topBarSurface)

                    Rectangle()
                        .fill(SunboPalette.border)
                        .frame(height: 1)
                }
                ActionsTriageTab(controller: controller)
            }
        case .secondMind:
            NavigationStack {
                SecondMindHubTab(
                    controller: controller,
                    selectedSegment: $secondMindSegment,
                    onOpenTranscript: { tid in
                        controller.highlightedTranscriptId = tid
                        selection = .captureHub
                    },
                    onOpenCaptureSheet: { showCaptureSheet = true },
                    onAskAboutContext: { prompt in
                        selection = .ask
                        controller.askQuestion(prompt)
                    },
                    onOpenSettings: { selection = .settings }
                )
            }
        case .settings:
            VStack(spacing: 0) {
                HStack(spacing: 12) {
                    HStack(spacing: 4) {
                        settingsTabPill(title: "Notifications & Sensors", systemImage: "bell.badge", tag: 0)
                        settingsTabPill(title: "Vault & Link", systemImage: "shield", tag: 1)
                    }
                    .padding(4)
                    .background(SunboPalette.tonalPill, in: Capsule())
                    .overlay(Capsule().stroke(SunboPalette.tonalPillBorder, lineWidth: 1))
                    Spacer()
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
                .background(SunboPalette.topBarSurface)

                Rectangle()
                    .fill(SunboPalette.border)
                    .frame(height: 1)

                if settingsSegment == 0 {
                    ScrollView {
                        MacNotificationSettingsSection(
                            controller: controller,
                            preferences: preferences,
                            mediaMonitor: mediaMonitor,
                            notificationManager: notificationManager,
                            macMeetingCapture: macMeetingCapture,
                            onSettingsChanged: {
                                notificationManager.reconcileReminders(snapshot: controller.snapshot)
                            }
                        )
                        .padding(24)
                        .frame(maxWidth: 780, alignment: .leading)
                        .frame(maxWidth: .infinity)
                    }
                    .background(SunboPalette.canvas)
                } else {
                    VaultSettingsTab(controller: controller)
                }
            }
        }
    }

    private func settingsTabPill(title: String, systemImage: String, tag: Int) -> some View {
        let selected = settingsSegment == tag
        return Button {
            settingsSegment = tag
        } label: {
            HStack(spacing: 6) {
                Image(systemName: systemImage)
                    .font(.system(size: 12, weight: .semibold))
                Text(title)
                    .font(SunboTypography.labelMedium.weight(.semibold))
            }
            .foregroundStyle(selected ? .white : SunboPalette.inkSecondary)
            .padding(.horizontal, 14)
            .padding(.vertical, 7)
            .background(selected ? SunboPalette.linkBlue : Color.clear, in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private var recentSidebarSessions: [RemoteConversationSessionDto] {
        let q = sidebarSessionSearch.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let sorted = controller.snapshot.conversationSessions.sorted {
            SessionOrganizer.sortTimestampMs(for: $0) > SessionOrganizer.sortTimestampMs(for: $1)
        }
        let filtered = sorted.filter { sess in
            guard SessionOrganizer.matchesMode(sess, filterCode: sidebarSessionModeFilter) else { return false }
            guard !q.isEmpty else { return true }
            return sess.title.lowercased().contains(q) || sess.captureModeName.lowercased().contains(q)
        }
        return q.isEmpty ? Array(filtered.prefix(15)) : filtered
    }

    private var recentSidebarSessionGroups: [SessionDateGroup] {
        SessionOrganizer.groupByDate(recentSidebarSessions)
    }

    private var reminderBannerText: String {
        var parts: [String] = []
        if notificationManager.overdueCount > 0 {
            parts.append("\(notificationManager.overdueCount) overdue meeting task(s)")
        }
        if notificationManager.scheduledReminderCount > 0 {
            parts.append("\(notificationManager.scheduledReminderCount) reminder(s) scheduled on macOS")
        }
        return parts.joined(separator: " • ")
    }

    // MARK: - Editorial Desktop Ask Sunbo Workspace

    private var activeTurns: [AskAnswerState] {
        controller.activeChatMode == .general ? controller.generalChatTurns : controller.askSessionTurns
    }

    private var macModelCompactStatusPill: some View {
        Group {
            if !controller.isReady {
                EmptyView()
            } else if controller.isLoadingAllModels {
                Button {
                    settingsSegment = 1
                    selection = .settings
                } label: {
                    HStack(spacing: 5) {
                        ProgressView().controlSize(.mini).tint(SunboPalette.linkBlue)
                        Text("Loading…")
                            .font(SunboTypography.labelSmall.weight(.semibold))
                    }
                    .foregroundStyle(SunboPalette.linkBlue)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(SunboPalette.linkBlueSoft, in: Capsule())
                }
                .buttonStyle(.plain)
                .frame(minWidth: 92)
            } else if let station = controller.modelStation {
                if station.allCoreLoaded {
                    Button {
                        settingsSegment = 1
                        selection = .settings
                    } label: {
                        HStack(spacing: 4) {
                            Circle().fill(SunboPalette.emerald).frame(width: 6, height: 6)
                            Text(controller.autoLoadAllModelsOnVault ? "Models Auto" : "Models Ready")
                                .font(SunboTypography.labelSmall.weight(.semibold))
                        }
                        .foregroundStyle(SunboPalette.emerald)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(SunboPalette.emeraldSoft, in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .help("All Vault AI models loaded — click to manage")
                } else if !station.unloadedDownloadedModelsTextFirst.isEmpty {
                    Button {
                        controller.loadAllDownloadedModelsTextFirst()
                    } label: {
                        Label("Load All", systemImage: "play.fill")
                            .font(SunboTypography.labelSmall.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(SunboPalette.heroCoral, in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .help("Load all downloaded Vault AI models (Text first)")
                } else {
                    Button {
                        settingsSegment = 1
                        selection = .settings
                    } label: {
                        Label("Models", systemImage: "cpu")
                            .font(SunboTypography.labelSmall.weight(.semibold))
                            .foregroundStyle(SunboPalette.amber)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(SunboPalette.amberSoft, in: Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .transaction { $0.animation = nil }
    }

    private var macAskWorkspace: some View {
        let isGeneral = controller.activeChatMode == .general
        let hasActiveThread = !activeTurns.isEmpty
            || controller.isAskingRemote
            || controller.askPartialInterrupted
            || controller.liveAskActivity.phase == .failed
        return VStack(spacing: 0) {
            HStack(spacing: 10) {
                HStack(spacing: 3) {
                    chatModePill("Vault", systemImage: "shield", mode: .vault)
                    chatModePill("General & Docs", systemImage: "doc.text", mode: .general)
                }
                .padding(3)
                .background(SunboPalette.tonalPill, in: Capsule())
                .overlay(Capsule().stroke(SunboPalette.tonalPillBorder, lineWidth: 1))

                if !isGeneral, let sid = controller.activeChatSessionId, let scopedTitle = controller.sessionLookupById[sid]?.title {
                    Button {
                        showScopePickerSheet = true
                    } label: {
                        Label(scopedTitle.isEmpty ? "Scoped" : scopedTitle, systemImage: "scope")
                            .font(SunboTypography.labelSmall.weight(.semibold))
                            .foregroundStyle(SunboPalette.heroCoral)
                            .lineLimit(1)
                            .padding(.horizontal, 9)
                            .padding(.vertical, 5)
                            .background(SunboPalette.heroCoralSoft, in: Capsule())
                    }
                    .buttonStyle(.plain)
                }

                Spacer()

                macModelCompactStatusPill

                if isGeneral {
                    headerPillButton("Attach", systemImage: "paperclip", active: !controller.generalAttachedDocuments.isEmpty) {
                        showDocFileImporter = true
                    }
                    headerPillButton("New", systemImage: "square.and.pencil") {
                        controller.startNewGeneralChat()
                    }
                } else {
                    headerPillButton(
                        "Scope",
                        systemImage: "line.3.horizontal.decrease.circle",
                        active: controller.activeChatSessionId != nil
                    ) {
                        showScopePickerSheet = true
                    }

                    headerPillButton("Tools", systemImage: "wand.and.stars") {
                        showFaqToolsSheet = true
                    }

                    headerPillButton("New", systemImage: "square.and.pencil") {
                        controller.startNewAskSession()
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 9)
            .background(SunboPalette.topBarSurface)

            Rectangle()
                .fill(SunboPalette.border)
                .frame(height: 1)

            BackgroundOperationsBanner(controller: controller) {
                settingsSegment = 1
                selection = .settings
            }

            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 16) {
                        if !hasActiveThread {
                            if isGeneral {
                                macGeneralEmptyState
                            } else {
                                macAskEmptyState
                            }
                        } else {
                            ForEach(activeTurns) { turn in
                                macAskTurnCard(turn)
                            }
                            if controller.isAskingRemote || controller.askPartialInterrupted || controller.liveAskActivity.phase == .failed {
                                if !controller.activeAskQuestion.isEmpty && activeTurns.last?.question != controller.activeAskQuestion {
                                    HStack {
                                        Spacer(minLength: 80)
                                        Text(controller.activeAskQuestion)
                                            .font(SunboTypography.bodyMedium.weight(.medium))
                                            .foregroundStyle(SunboPalette.inkPrimary)
                                            .padding(.horizontal, 14)
                                            .padding(.vertical, 10)
                                            .background(SunboPalette.tonalPill, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                                    }
                                }
                                LiveAskActivityCard(
                                    activity: controller.liveAskActivity,
                                    streamingText: controller.streamingAskText,
                                    partialInterrupted: controller.askPartialInterrupted,
                                    onStop: { controller.stopAskAi() },
                                    onRetry: { controller.retryLastAsk() },
                                    onOpenModels: {
                                        settingsSegment = 1
                                        selection = .settings
                                    }
                                )
                            }
                        }
                        Color.clear.frame(height: 1).id("mac-chat-bottom")
                    }
                    .padding(.horizontal, 24)
                    .padding(.vertical, 20)
                    .frame(maxWidth: 820)
                    .frame(maxWidth: .infinity)
                }
                .onChange(of: activeTurns.count) { _, _ in
                    proxy.scrollTo("mac-chat-bottom", anchor: .bottom)
                }
                .onChange(of: controller.isAskingRemote) { _, _ in
                    proxy.scrollTo("mac-chat-bottom", anchor: .bottom)
                }
                .onChange(of: controller.activeAskQuestion) { _, _ in
                    proxy.scrollTo("mac-chat-bottom", anchor: .bottom)
                }
                .onChange(of: controller.streamingAskText) { _, _ in
                    proxy.scrollTo("mac-chat-bottom", anchor: .bottom)
                }
            }

            if isGeneral && !controller.generalAttachedDocuments.isEmpty {
                attachedDocsBar
                    .padding(.horizontal, 24)
                    .frame(maxWidth: 840)
                    .frame(maxWidth: .infinity)
            }

            macComposerBar
                .padding(.horizontal, 24)
                .padding(.top, 6)
                .padding(.bottom, 14)
                .frame(maxWidth: 840)
                .frame(maxWidth: .infinity)
        }
        .background(SunboPalette.canvas)
    }

    private func chatModePill(_ title: String, systemImage: String, mode: RemoteSovereignController.CompanionChatMode) -> some View {
        let selected = controller.activeChatMode == mode
        return Button {
            controller.activeChatMode = mode
        } label: {
            HStack(spacing: 5) {
                Image(systemName: systemImage)
                    .font(.system(size: 11, weight: .semibold))
                Text(title)
                    .font(SunboTypography.labelMedium.weight(.semibold))
            }
            .foregroundStyle(selected ? .white : SunboPalette.inkSecondary)
            .padding(.horizontal, 11)
            .padding(.vertical, 5)
            .background(selected ? (mode == .general ? SunboPalette.violetAi : SunboPalette.linkBlue) : Color.clear, in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private var attachedDocsBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(controller.generalAttachedDocuments) { doc in
                    HStack(spacing: 5) {
                        Image(systemName: doc.fileExtension == "pdf" ? "doc.richtext" : "doc.text")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(SunboPalette.violetAi)
                        Text("\(doc.fileName) (\(doc.shortSizeLabel))")
                            .font(SunboTypography.labelSmall.weight(.medium))
                            .foregroundStyle(SunboPalette.inkPrimary)
                            .lineLimit(1)
                        Button {
                            controller.removeGeneralDocument(id: doc.id)
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.system(size: 11))
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 9)
                    .padding(.vertical, 5)
                    .background(SunboPalette.violetAiSoft, in: Capsule())
                }
            }
            .padding(.vertical, 4)
        }
    }

    private var macGeneralEmptyState: some View {
        let prompts: [(String, String, String)] = [
            ("Summarize Attached Doc", "Summarize the key points, numbers, and takeaways from my attached document.", "doc.text.magnifyingglass"),
            ("Draft & Rewrite", "Help me rewrite an email to be concise, clear, and executive-ready.", "square.and.pencil"),
            ("Explain Concept", "Explain the pros and cons of local on-device AI vs cloud APIs in simple bullets.", "lightbulb"),
            ("Extract Action Table", "Pull out every deadline, risk, and deliverable from my attached document as a table.", "tablecells")
        ]
        return VStack(alignment: .leading, spacing: 18) {
            VStack(alignment: .leading, spacing: 8) {
                StatusPill(
                    "General & Docs • Isolated from Meetings",
                    fg: SunboPalette.violetAi,
                    bg: SunboPalette.violetAiSoft,
                    systemImage: "lock.doc"
                )
                Text("Chat generally or attach PDFs & docs")
                    .sunboHeadlineLarge()
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text("Runs 100% locally on your Sovereign Vault Text model without mixing into your meeting notes, tasks, or transcripts.")
                    .sunboBodyMedium()
                    .foregroundStyle(SunboPalette.inkSecondary)
            }

            HStack(spacing: 10) {
                SoftPillButton(
                    "Attach PDF, TXT, MD, CSV, JSON…",
                    systemImage: "paperclip",
                    fg: .white,
                    bg: SunboPalette.violetAi,
                    border: nil
                ) {
                    showDocFileImporter = true
                }
            }

            LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                ForEach(prompts, id: \.0) { title, prompt, icon in
                    Button {
                        controller.askGeneralQuestion(prompt)
                    } label: {
                        HStack(alignment: .top, spacing: 10) {
                            Image(systemName: icon)
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(SunboPalette.violetAi)
                                .frame(width: 30, height: 30)
                                .background(SunboPalette.violetAiSoft, in: Circle())
                            VStack(alignment: .leading, spacing: 3) {
                                Text(title)
                                    .font(SunboTypography.titleSmall)
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                Text(prompt)
                                    .font(SunboTypography.bodySmall)
                                    .foregroundStyle(SunboPalette.inkMuted)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.leading)
                            }
                            Spacer(minLength: 0)
                        }
                        .padding(14)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .padding(.top, 16)
    }

    private func headerPillButton(
        _ title: String,
        systemImage: String,
        active: Bool = false,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Image(systemName: systemImage)
                    .font(.system(size: 12, weight: .semibold))
                Text(title)
                    .font(SunboTypography.labelMedium.weight(.semibold))
            }
            .foregroundStyle(active ? SunboPalette.heroCoral : SunboPalette.inkSecondary)
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .background(active ? SunboPalette.heroCoralSoft : SunboPalette.tonalPill, in: Capsule())
            .overlay(
                Capsule()
                    .stroke(active ? SunboPalette.heroCoral.opacity(0.28) : SunboPalette.tonalPillBorder, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }

    private var macComposerBar: some View {
        let trimmed = questionText.trimmingCharacters(in: .whitespacesAndNewlines)
        let isGeneral = controller.activeChatMode == .general
        return HStack(alignment: .bottom, spacing: 10) {
            if isGeneral {
                Button {
                    showDocFileImporter = true
                } label: {
                    Image(systemName: "paperclip.circle.fill")
                        .font(.system(size: 21))
                        .foregroundStyle(SunboPalette.violetAi)
                        .frame(width: 32, height: 32)
                }
                .buttonStyle(.plain)
                .help("Attach PDF, TXT, MD, CSV, JSON or code documents")
            } else {
                Button {
                    showFaqToolsSheet = true
                } label: {
                    Image(systemName: "plus.circle.fill")
                        .font(.system(size: 21))
                        .foregroundStyle(SunboPalette.linkBlue)
                        .frame(width: 32, height: 32)
                }
                .buttonStyle(.plain)
                .help("Prompts, quick tasks & built-in tools")
            }

            TextField(
                isGeneral
                    ? "Ask anything or ask about attached documents…"
                    : "Ask about meetings, decisions, tasks, or notes…",
                text: $questionText,
                axis: .vertical
            )
                .textFieldStyle(.plain)
                .font(SunboTypography.bodyMedium)
                .foregroundStyle(SunboPalette.inkPrimary)
                .lineLimit(1...5)
                .padding(.vertical, 6)
                .onSubmit {
                    submitAsk()
                }

            if controller.isAskingRemote {
                Button {
                    controller.stopAskAi()
                } label: {
                    Image(systemName: "stop.fill")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: 34, height: 34)
                        .background(SunboPalette.heroCoral, in: Circle())
                }
                .buttonStyle(.plain)
                .help("Stop generation")
            } else {
                Button {
                    submitAsk()
                } label: {
                    Image(systemName: "arrow.up")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundStyle(trimmed.isEmpty ? SunboPalette.inkMuted : .white)
                        .frame(width: 34, height: 34)
                        .background(trimmed.isEmpty ? SunboPalette.tonalPill : SunboPalette.heroCoral, in: Circle())
                }
                .buttonStyle(.plain)
                .disabled(trimmed.isEmpty)
                .keyboardShortcut(.return, modifiers: .command)
                .help("Send (⌘↩)")
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .stroke(SunboPalette.border, lineWidth: 1)
        )
        .shadow(color: Color.black.opacity(0.04), radius: 10, x: 0, y: 3)
    }

    private var macAskEmptyState: some View {
        let iconAccents: [(fg: Color, bg: Color)] = [
            (SunboPalette.heroCoral, SunboPalette.heroCoralSoft),
            (SunboPalette.linkBlue, SunboPalette.linkBlueSoft),
            (SunboPalette.emerald, SunboPalette.emeraldSoft),
            (SunboPalette.amber, SunboPalette.amberSoft)
        ]
        let presets = Array(controller.keyBundle.effectiveCustomToolPrompts.prefix(4))

        return VStack(alignment: .leading, spacing: 18) {
            VStack(alignment: .leading, spacing: 6) {
                Text(SunboFormatters.greetingForCurrentHour())
                    .sunboHeadlineLarge()
                    .foregroundStyle(SunboPalette.inkPrimary)

                Text("Ask your Sovereign Vault anything — 100% local, zero cloud sync.")
                    .sunboBodyMedium()
                    .foregroundStyle(SunboPalette.inkSecondary)
            }

            LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
                ForEach(Array(presets.enumerated()), id: \.element.id) { idx, preset in
                    let accent = iconAccents[idx % iconAccents.count]
                    Button {
                        controller.askQuestion(preset.prompt, extraInstruction: preset.systemHint)
                    } label: {
                        HStack(alignment: .top, spacing: 12) {
                            Image(systemName: preset.iconName)
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundStyle(accent.fg)
                                .frame(width: 34, height: 34)
                                .background(accent.bg, in: Circle())
                            VStack(alignment: .leading, spacing: 4) {
                                Text(preset.title)
                                    .font(SunboTypography.titleSmall)
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                Text(preset.prompt)
                                    .font(SunboTypography.bodySmall)
                                    .foregroundStyle(SunboPalette.inkMuted)
                                    .lineSpacing(2)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.leading)
                            }
                            Spacer(minLength: 0)
                        }
                        .padding(16)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 18, style: .continuous)
                                .stroke(SunboPalette.border, lineWidth: 1)
                        )
                        .shadow(color: Color.black.opacity(0.025), radius: 6, x: 0, y: 2)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .padding(.top, 24)
    }

    private func macAskTurnCard(_ turn: AskAnswerState) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Spacer(minLength: 80)
                Text(turn.question)
                    .font(SunboTypography.bodyMedium.weight(.medium))
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .lineSpacing(3)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 11)
                    .background(SunboPalette.tonalPill, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 18, style: .continuous)
                            .stroke(SunboPalette.tonalPillBorder, lineWidth: 1)
                    )
                    .textSelection(.enabled)
            }

            VStack(alignment: .leading, spacing: 12) {
                MarkdownBlockText(turn.answer, font: SunboTypography.bodyMedium)

                CompletedTurnMetadataBar(turn: turn)

                Rectangle()
                    .fill(SunboPalette.borderSubtle)
                    .frame(height: 1)

                HStack(spacing: 10) {
                    if !turn.citedSources.isEmpty {
                        Button {
                            activeSourcesTurn = turn
                        } label: {
                            Label("Sources (\(turn.citedSources.count))", systemImage: "doc.text.magnifyingglass")
                                .font(SunboTypography.labelMedium.weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(SunboPalette.linkBlueSoft, in: Capsule())
                        }
                        .buttonStyle(.plain)
                    }

                    Spacer()

                    Button {
                        controller.createManualTask(
                            title: String(turn.question.prefix(64)),
                            notes: String(turn.answer.prefix(260)),
                            dueLabel: nil,
                            priority: 1
                        )
                        controller.showNotice("Added to Actions.")
                    } label: {
                        Image(systemName: "checkmark.circle.badge.plus")
                            .font(.system(size: 13.5))
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .frame(width: 28, height: 28)
                            .background(SunboPalette.tonalPill, in: Circle())
                    }
                    .buttonStyle(.plain)
                    .help("Add follow-up to Actions")

                    Button {
                        SunboClipboard.copySensitive(turn.answer)
                        controller.showNotice("Copied locally (auto-clears in 60s).")
                    } label: {
                        Image(systemName: "doc.on.doc")
                            .font(.system(size: 12.5))
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .frame(width: 28, height: 28)
                            .background(SunboPalette.tonalPill, in: Circle())
                    }
                    .buttonStyle(.plain)
                    .help("Copy locally (auto-clears in 60s)")
                }
            }
            .padding(18)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .stroke(SunboPalette.border, lineWidth: 1)
            )
            .shadow(color: Color.black.opacity(0.025), radius: 8, x: 0, y: 2)
        }
    }

    private func submitAsk() {
        let trimmed = questionText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !controller.isAskingRemote else { return }
        questionText = ""
        controller.askQuestion(trimmed)
    }
}

/// Dedicated macOS Settings view controlling Appearance (aligned with Android Sovereign Vault),
/// native notifications, meeting task reminders, and CoreAudio/CoreMediaIO Mic & Camera usage triggers.
public struct MacNotificationSettingsSection: View {
    @Bindable public var controller: RemoteSovereignController
    @Bindable public var preferences: MacCompanionPreferences
    @Bindable public var mediaMonitor: SystemMediaUsageMonitor
    @Bindable public var notificationManager: MacNotificationManager
    @Bindable public var macMeetingCapture: MacMeetingCaptureManager
    public let onSettingsChanged: () -> Void

    public var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            VStack(alignment: .leading, spacing: 6) {
                StarEyebrowBadge("Mac Companion")
                HStack(alignment: .firstTextBaseline) {
                    Text("Preferences & Sensors")
                        .sunboHeadlineMedium()
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Spacer()
                    permissionPill
                }
            }

            MindSurfaceCard {
                SunboThemePickerView(controller: controller)
            }

            MindSurfaceCard {
                GallerySectionLabel(
                    "Meeting Audio Capture (macOS ScreenCaptureKit)",
                    subtitle: "Captures Mac Microphone and System Audio simultaneously as separate streams for Meeting Mode. Ambient Mode stays on Sovereign Vault."
                )

                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Microphone Permission")
                            .font(SunboTypography.bodyMedium.weight(.medium))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        Text("Captures your voice separately (`MIC` track)")
                            .font(SunboTypography.labelSmall)
                            .foregroundStyle(SunboPalette.inkMuted)
                    }
                    Spacer()
                    StatusPill(
                        macMeetingCapture.micPermission == .authorized ? "Allowed" : (macMeetingCapture.micPermission == .denied ? "Denied" : "Not Requested"),
                        fg: macMeetingCapture.micPermission == .authorized ? SunboPalette.emerald : (macMeetingCapture.micPermission == .denied ? SunboPalette.coralAlert : SunboPalette.amber),
                        bg: macMeetingCapture.micPermission == .authorized ? SunboPalette.emeraldSoft : (macMeetingCapture.micPermission == .denied ? SunboPalette.heroCoralSoft : SunboPalette.amberSoft),
                        dot: true
                    )
                    if macMeetingCapture.micPermission != .authorized {
                        Button(macMeetingCapture.micPermission == .denied ? "Settings" : "Allow") {
                            if macMeetingCapture.micPermission == .denied {
                                macMeetingCapture.openMicrophoneSystemSettings()
                            } else {
                                Task { _ = await macMeetingCapture.requestMicrophonePermission() }
                            }
                        }
                        .font(SunboTypography.labelSmall.weight(.semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(SunboPalette.linkBlue, in: Capsule())
                        .buttonStyle(.plain)
                    }
                }

                Rectangle().fill(SunboPalette.borderSubtle).frame(height: 1)

                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Screen & System Audio Permission")
                            .font(SunboTypography.bodyMedium.weight(.medium))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        Text("Captures remote participants separately (`SYSTEM` track)")
                            .font(SunboTypography.labelSmall)
                            .foregroundStyle(SunboPalette.inkMuted)
                    }
                    Spacer()
                    StatusPill(
                        macMeetingCapture.systemAudioPermission == .authorized ? "Allowed" : (macMeetingCapture.systemAudioPermission == .denied ? "Denied" : "Not Requested"),
                        fg: macMeetingCapture.systemAudioPermission == .authorized ? SunboPalette.emerald : (macMeetingCapture.systemAudioPermission == .denied ? SunboPalette.coralAlert : SunboPalette.amber),
                        bg: macMeetingCapture.systemAudioPermission == .authorized ? SunboPalette.emeraldSoft : (macMeetingCapture.systemAudioPermission == .denied ? SunboPalette.heroCoralSoft : SunboPalette.amberSoft),
                        dot: true
                    )
                    if macMeetingCapture.systemAudioPermission != .authorized {
                        Button(macMeetingCapture.systemAudioPermission == .denied ? "Settings" : "Allow") {
                            if macMeetingCapture.systemAudioPermission == .denied {
                                macMeetingCapture.openSystemAudioSystemSettings()
                            } else {
                                Task { _ = await macMeetingCapture.requestSystemAudioPermission() }
                            }
                        }
                        .font(SunboTypography.labelSmall.weight(.semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(SunboPalette.linkBlue, in: Capsule())
                        .buttonStyle(.plain)
                    }
                }
            }

            MindSurfaceCard {
                GallerySectionLabel(
                    "Meeting Detection (System Mic & Camera)",
                    subtitle: "Alerts when macOS apps use your mic or camera (stays silent while Meeting capture is ongoing)"
                )

                Toggle("Enable macOS Notifications", isOn: $preferences.notificationsEnabled)
                    .font(SunboTypography.bodyMedium.weight(.medium))
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .tint(SunboPalette.emerald)
                    .onChange(of: preferences.notificationsEnabled) { _, _ in onSettingsChanged() }

                Group {
                    Rectangle().fill(SunboPalette.borderSubtle).frame(height: 1)

                    Toggle("Alert when macOS Microphone is used", isOn: $preferences.notifyOnMicUsage)
                        .font(SunboTypography.bodyMedium)
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .tint(SunboPalette.emerald)

                    Toggle("Alert when macOS Camera is used", isOn: $preferences.notifyOnCameraUsage)
                        .font(SunboTypography.bodyMedium)
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .tint(SunboPalette.emerald)

                    Rectangle().fill(SunboPalette.borderSubtle).frame(height: 1)

                    Toggle("Auto-Start & Auto-Stop Meeting Capture", isOn: $preferences.autoCaptureMeetingOnSensor)
                        .font(SunboTypography.bodyMedium.weight(.medium))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .tint(SunboPalette.heroCoral)
                    Text("Detects both browser meetings and native apps (Zoom, Teams, FaceTime, Slack, WhatsApp, Discord, or any app using macOS mic/camera). Automatically starts Meeting capture when sensors activate, stops after idle delay (or immediately), and sends a macOS notification.")
                        .font(SunboTypography.labelSmall)
                        .foregroundStyle(SunboPalette.inkMuted)

                    if preferences.autoCaptureMeetingOnSensor {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("Auto-Stop After Sensors Idle For")
                                .font(SunboTypography.labelMedium.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkSecondary)
                            HStack(spacing: 8) {
                                ForEach([(0, "Immediate"), (10, "10s"), (20, "20s"), (45, "45s"), (60, "60s")], id: \.0) { secs, label in
                                    pillOption(label, selected: preferences.autoStopIdleSeconds == secs) {
                                        preferences.autoStopIdleSeconds = secs
                                    }
                                }
                            }
                        }
                    }

                    VStack(alignment: .leading, spacing: 6) {
                        Text("Alert Cooldown")
                            .font(SunboTypography.labelMedium.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkSecondary)
                        HStack(spacing: 8) {
                            ForEach([(5, "5 min"), (15, "15 min"), (30, "30 min"), (60, "60 min")], id: \.0) { mins, label in
                                pillOption(label, selected: preferences.mediaCooldownMinutes == mins) {
                                    preferences.mediaCooldownMinutes = mins
                                }
                            }
                        }
                    }

                    HStack(spacing: 8) {
                        Text("Live Sensor State:")
                            .font(SunboTypography.labelMedium)
                            .foregroundStyle(SunboPalette.inkMuted)
                        StatusPill(
                            mediaMonitor.isMicActive ? "Mic Active" : "Mic Idle",
                            fg: mediaMonitor.isMicActive ? SunboPalette.amber : SunboPalette.inkSecondary,
                            bg: mediaMonitor.isMicActive ? SunboPalette.amberSoft : SunboPalette.tonalPill,
                            systemImage: mediaMonitor.isMicActive ? "mic.fill" : "mic.slash"
                        )
                        StatusPill(
                            mediaMonitor.isCameraActive ? "Camera Active" : "Camera Idle",
                            fg: mediaMonitor.isCameraActive ? SunboPalette.amber : SunboPalette.inkSecondary,
                            bg: mediaMonitor.isCameraActive ? SunboPalette.amberSoft : SunboPalette.tonalPill,
                            systemImage: mediaMonitor.isCameraActive ? "video.fill" : "video.slash"
                        )
                        Spacer()
                    }

                    HStack(spacing: 8) {
                        Text(mediaMonitor.lastGuardStatus)
                            .font(SunboTypography.labelSmall)
                            .foregroundStyle(SunboPalette.inkSecondary)
                        if mediaMonitor.lastSuppressionReason == "cooldown_active" {
                            Button("Reset Cooldown") {
                                mediaMonitor.resetCooldown()
                            }
                            .font(SunboTypography.labelSmall.weight(.semibold))
                            .foregroundStyle(SunboPalette.linkBlue)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(SunboPalette.linkBlueSoft, in: Capsule())
                            .buttonStyle(.plain)
                        }
                        Spacer()
                    }
                }
                .disabled(!preferences.notificationsEnabled)
            }

            MindSurfaceCard {
                GallerySectionLabel(
                    "Meeting Task & Commitment Reminders",
                    subtitle: "Native local macOS alerts synced from your Vault"
                )

                Group {
                    Toggle("Schedule Reminders for Meeting Tasks", isOn: $preferences.taskRemindersEnabled)
                        .font(SunboTypography.bodyMedium)
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .tint(SunboPalette.emerald)
                        .onChange(of: preferences.taskRemindersEnabled) { _, _ in onSettingsChanged() }

                    VStack(alignment: .leading, spacing: 6) {
                        Text("Lead Reminder Before Due Time")
                            .font(SunboTypography.labelMedium.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkSecondary)
                        HStack(spacing: 8) {
                            ForEach([(0, "At due time"), (5, "5 min"), (10, "10 min"), (30, "30 min")], id: \.0) { mins, label in
                                pillOption(label, selected: preferences.taskReminderLeadMinutes == mins) {
                                    preferences.taskReminderLeadMinutes = mins
                                    onSettingsChanged()
                                }
                            }
                        }
                    }

                    Toggle("Overdue Task Digest on Launch / Sync", isOn: $preferences.overdueReminderDigestEnabled)
                        .font(SunboTypography.bodyMedium)
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .tint(SunboPalette.emerald)
                        .onChange(of: preferences.overdueReminderDigestEnabled) { _, _ in onSettingsChanged() }

                    Toggle("Show Task Titles in Banners (disable for privacy)", isOn: $preferences.showTaskTitlesInNotifications)
                        .font(SunboTypography.bodyMedium)
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .tint(SunboPalette.emerald)
                        .onChange(of: preferences.showTaskTitlesInNotifications) { _, _ in onSettingsChanged() }

                    Toggle("Notify When Recording Summary Is Ready", isOn: $preferences.notifyWhenSummaryReady)
                        .font(SunboTypography.bodyMedium)
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .tint(SunboPalette.emerald)
                }
                .disabled(!preferences.notificationsEnabled)
            }

            MindSurfaceCard {
                let guidance = notificationManager.permissionGuidance
                GallerySectionLabel(
                    "Notification Diagnostics & Permissions",
                    subtitle: "Verify alerts or adjust macOS banner permissions"
                )

                if !guidance.canDeliverSystemAlerts {
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: guidance.state == .denied ? "bell.slash.fill" : "exclamationmark.triangle.fill")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(guidance.state == .denied ? SunboPalette.coralAlert : SunboPalette.amber)
                            .padding(.top, 1)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(guidance.detailMessage)
                                .font(SunboTypography.bodySmall)
                                .foregroundStyle(SunboPalette.inkPrimary)
                                .lineSpacing(2)
                            if let warning = notificationManager.lastDeliveryWarning {
                                Text(warning)
                                    .font(SunboTypography.labelSmall)
                                    .foregroundStyle(SunboPalette.coralAlert)
                            }
                        }
                    }
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(guidance.state == .denied ? SunboPalette.heroCoralSoft : SunboPalette.amberSoft, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke((guidance.state == .denied ? SunboPalette.coralAlert : SunboPalette.amber).opacity(0.25), lineWidth: 1)
                    )
                } else if let warning = notificationManager.lastDeliveryWarning {
                    Text(warning)
                        .font(SunboTypography.labelSmall)
                        .foregroundStyle(SunboPalette.coralAlert)
                } else {
                    Text(guidance.detailMessage)
                        .font(SunboTypography.bodySmall)
                        .foregroundStyle(SunboPalette.inkSecondary)
                }

                if notificationManager.isRunningFromEphemeralPath {
                    Text("Running from a temporary build folder — install Sunbo.app in /Applications so it appears in macOS Notification Settings.")
                        .font(SunboTypography.labelSmall)
                        .foregroundStyle(SunboPalette.amber)
                }

                HStack(spacing: 10) {
                    if let actionLabel = guidance.primaryActionLabel, guidance.primaryAction != .none {
                        SoftPillButton(
                            actionLabel,
                            systemImage: guidance.primaryAction == .requestSystemPrompt ? "bell.badge.fill" : "gear",
                            fg: .white,
                            bg: guidance.state == .denied ? SunboPalette.coralAlert : SunboPalette.heroCoral,
                            border: nil
                        ) {
                            Task { await notificationManager.requestOrOpenSettings() }
                        }
                    }
                    SoftPillButton("Test Mic/Cam Alert", systemImage: "video.fill") {
                        notificationManager.sendTestMeetingNotification()
                    }
                    SoftPillButton("Test Task Reminder", systemImage: "checklist") {
                        notificationManager.sendTestTaskReminder()
                    }
                    Spacer()
                    if guidance.primaryAction != .openSystemSettings {
                        Button {
                            SunboSystemSettings.openNotificationSettings()
                        } label: {
                            Text("Open System Settings")
                                .font(SunboTypography.labelMedium.weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    private func pillOption(_ label: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(SunboTypography.labelMedium.weight(.semibold))
                .foregroundStyle(selected ? .white : SunboPalette.inkSecondary)
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(selected ? SunboPalette.linkBlue : SunboPalette.tonalPill, in: Capsule())
                .overlay(
                    Capsule()
                        .stroke(selected ? Color.clear : SunboPalette.tonalPillBorder, lineWidth: 1)
                )
        }
        .buttonStyle(.plain)
    }

    private var permissionPill: some View {
        let guidance = notificationManager.permissionGuidance
        let fg: Color
        let bg: Color
        switch guidance.state {
        case .authorized:
            fg = guidance.bannersDisabled ? SunboPalette.amber : SunboPalette.emerald
            bg = guidance.bannersDisabled ? SunboPalette.amberSoft : SunboPalette.emeraldSoft
        case .provisional, .ephemeral:
            fg = SunboPalette.amber
            bg = SunboPalette.amberSoft
        case .denied:
            fg = SunboPalette.coralAlert
            bg = SunboPalette.heroCoralSoft
        case .notDetermined, .unavailable:
            fg = SunboPalette.amber
            bg = SunboPalette.amberSoft
        }
        return StatusPill(guidance.badgeLabel, fg: fg, bg: bg, dot: true)
    }
}
