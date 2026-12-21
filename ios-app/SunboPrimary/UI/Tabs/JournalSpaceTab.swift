import SunboProtocol
import SwiftUI

/// Dedicated iPhone studio and session timeline exclusively for **Executive Voice Journal**
/// and **Quick Capture** recordings.
///
/// Records natively on the iPhone microphone completely independently of Android's
/// Ambient or Meeting capture state, queues AES-protected 16 kHz WAV segments locally,
/// streams them over encrypted Bluetooth (L2CAP CoC + GATT fallback), and merges synced
/// Android transcripts and extracted executive intelligence by session.
public struct JournalSpaceTab: View {
    @Bindable public var controller: RemoteSovereignController
    public let onOpenSettings: () -> Void
    public let onAskAboutContext: (String) -> Void
    public let onOpenAudioSession: (String?) -> Void

    @State private var selectedMode: UnifiedRecordingMode = .voiceJournal
    @State private var titleInput: String = ""
    @State private var contextInput: String = ""
    @State private var filterKey: String = "ALL"
    @State private var searchQuery: String = ""
    @State private var expandedSessionIds: Set<String> = []
    @State private var dismissedError: String?

    public init(
        controller: RemoteSovereignController,
        onOpenSettings: @escaping () -> Void = {},
        onAskAboutContext: @escaping (String) -> Void = { _ in },
        onOpenAudioSession: @escaping (String?) -> Void = { _ in }
    ) {
        self.controller = controller
        self.onOpenSettings = onOpenSettings
        self.onAskAboutContext = onAskAboutContext
        self.onOpenAudioSession = onOpenAudioSession
    }

    private var iosRecorder: IosRecordingSessionManager { controller.iosRecorder }
    private var iosTransfer: IphoneAudioTransferManager { controller.iosTransferManager }

    private var filteredEntries: [JournalAndCaptureEntry] {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return controller.journalAndCaptureEntries.filter { entry in
            let filterOk: Bool = switch filterKey {
            case "VOICE_JOURNAL": entry.mode == .voiceJournal
            case "QUICK_CAPTURE": entry.mode == .quickCapture
            case "PENDING": entry.isPendingTransfer || entry.processingStateLabel.contains("Processing")
            default: true
            }
            guard filterOk else { return false }
            guard !q.isEmpty else { return true }
            return entry.title.lowercased().contains(q) ||
                entry.userContext.lowercased().contains(q) ||
                entry.stitchedTranscript.lowercased().contains(q)
        }
    }

    public var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 16) {
                    headerSection
                    androidConcurrencyStrip
                    recorderStudioCard

                    if iosRecorder.queuedUploadCount > 0 || iosTransfer.isTransferring {
                        transferProgressBanner
                    }

                    feedFilterHeader

                    let items = filteredEntries
                    if items.isEmpty {
                        MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
                            Text(controller.journalAndCaptureEntries.isEmpty
                                 ? "No Voice Journals or Quick Captures yet."
                                 : "No notes match your filter.")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                            Text("Record directly on iPhone anytime — works completely offline even when Android is disconnected or recording Ambient/Meeting simultaneously.")
                                .font(.caption)
                                .foregroundStyle(SunboPalette.inkSecondary)
                        }
                    } else {
                        ForEach(items) { entry in
                            JournalSessionEntryCard(
                                entry: entry,
                                isExpanded: expandedSessionIds.contains(entry.sessionId),
                                controller: controller,
                                onToggleExpand: {
                                    if expandedSessionIds.contains(entry.sessionId) {
                                        expandedSessionIds.remove(entry.sessionId)
                                    } else {
                                        expandedSessionIds.insert(entry.sessionId)
                                    }
                                },
                                onAskAboutContext: onAskAboutContext,
                                onOpenAudioTranscript: { tid in onOpenAudioSession(tid) }
                            )
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 10)
                .padding(.bottom, 28)
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .refreshable {
                controller.iosRecorder.refreshSnapshot()
                if controller.isReady {
                    controller.iosTransferManager.triggerUploadDrain()
                }
                await controller.syncDeltaNow(forceFull: false)
                await controller.refreshLiveStatus()
            }
            .sunboInlineNavigationBar()
        }
    }

    // MARK: - Header & Concurrency Strip

    private var headerSection: some View {
        HStack(alignment: .top, spacing: 10) {
            VStack(alignment: .leading, spacing: 4) {
                StarEyebrowBadge("iPhone Native Mic • Zero Cloud")
                Text("Journal & Captures")
                    .font(.largeTitle.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text("Personal thoughts, commitments & quick voice notes")
                    .font(.footnote)
                    .foregroundStyle(SunboPalette.inkSecondary)
            }
            Spacer()
            HStack(spacing: 8) {
                BleStateBadge(state: controller.bleState)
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

    @ViewBuilder
    private var androidConcurrencyStrip: some View {
        if let st = controller.liveStatus, controller.isReady, (st.isListening || st.isStandby) {
            let modeLabel = (st.activeCaptureModeName ?? "AMBIENT").uppercased() == "MEETING" ? "Meeting" : "Ambient"
            HStack(spacing: 8) {
                Circle()
                    .fill(st.isListening ? SunboPalette.emerald : SunboPalette.amber)
                    .frame(width: 8, height: 8)
                Text("Android \(modeLabel) is \(st.isListening ? "recording live" : "in standby") on its own mic — unaffected by iPhone notes.")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(st.isListening ? SunboPalette.emeraldSoft : SunboPalette.amberSoft)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
    }

    // MARK: - Studio Card

    private var recorderStudioCard: some View {
        let isActive = iosRecorder.recordingState == .recording || iosRecorder.recordingState == .paused || iosRecorder.recordingState == .starting
        let isPaused = iosRecorder.recordingState == .paused

        return MindSurfaceCard(
            background: SunboPalette.surface,
            borderColor: isActive ? SunboPalette.heroCoral.opacity(0.45) : SunboPalette.border
        ) {
            if isActive {
                HStack(spacing: 12) {
                    Image(systemName: isPaused ? "pause.circle.fill" : "mic.circle.fill")
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(isPaused ? SunboPalette.amber : SunboPalette.heroCoral)
                        .frame(width: 44, height: 44)
                        .background(isPaused ? SunboPalette.amberSoft : SunboPalette.heroCoralSoft)
                        .clipShape(Circle())

                    VStack(alignment: .leading, spacing: 2) {
                        Text("\(iosRecorder.activeMode?.displayName ?? "iPhone Audio") \(isPaused ? "Paused" : "Recording")")
                            .font(.headline.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        let durStr = SunboFormatters.formatDurationMs(Int64(iosRecorder.recordingDurationSeconds * 1000))
                        let micSourceLabel: String = {
                            #if os(macOS)
                            return "Mac Mic"
                            #else
                            return "iPhone Mic"
                            #endif
                        }()
                        Text("\(micSourceLabel) • 16 kHz VAD ADPCM • \(durStr)")
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(SunboPalette.inkSecondary)
                    }
                    Spacer()
                }

                // Live RMS meter
                let norm = max(0.02, min(1.0, Double((iosRecorder.liveInputLevelDb + 60) / 55)))
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule()
                            .fill(SunboPalette.surfaceMuted)
                        Capsule()
                            .fill(isPaused ? SunboPalette.amber : SunboPalette.heroCoral)
                            .frame(width: geo.size.width * norm)
                    }
                }
                .frame(height: 6)

                HStack(spacing: 10) {
                    SoftPillButton(
                        isPaused ? "Resume" : "Pause",
                        systemImage: isPaused ? "mic.fill" : "pause.fill",
                        fg: isPaused ? .white : SunboPalette.inkPrimary,
                        bg: isPaused ? SunboPalette.emerald : SunboPalette.amberSoft,
                        border: isPaused ? nil : SunboPalette.amber.opacity(0.3),
                        fullWidth: true
                    ) {
                        Task {
                            if isPaused {
                                await controller.resumeIphoneRecording()
                            } else {
                                await controller.pauseIphoneRecording()
                            }
                        }
                    }
                    SoftPillButton(
                        "Stop & Save",
                        systemImage: "stop.fill",
                        fg: .white,
                        bg: SunboPalette.heroCoral,
                        border: nil,
                        fullWidth: true
                    ) {
                        Task { await controller.stopIphoneRecording() }
                    }
                }
            } else {
                HStack(spacing: 8) {
                    ForEach([
                        (UnifiedRecordingMode.voiceJournal, "Voice Journal", "Long reflections & context"),
                        (UnifiedRecordingMode.quickCapture, "Quick Capture", "Instant 1-tap voice note")
                    ], id: \.0.rawValue) { mode, label, subtitle in
                        let selected = selectedMode == mode
                        Button {
                            selectedMode = mode
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(label)
                                    .font(.caption.weight(.bold))
                                    .lineLimit(1)
                                Text(subtitle)
                                    .font(.caption2)
                                    .opacity(0.85)
                                    .lineLimit(1)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 8)
                            .foregroundStyle(selected ? .white : SunboPalette.inkPrimary)
                            .background(selected ? SunboPalette.heroCoral : SunboPalette.surfaceMuted)
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                }

                if selectedMode == .voiceJournal {
                    TextField("Optional journal title (e.g. Investor Call Prep)…", text: $titleInput)
                        .font(.caption)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 8)
                        .background(SunboPalette.surfaceMuted)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                }

                TextField(
                    selectedMode == .voiceJournal
                        ? "Optional personal context, people, or focus…"
                        : "Optional quick note tag (e.g. Call lawyer)…",
                    text: $contextInput
                )
                .font(.caption)
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .background(SunboPalette.surfaceMuted)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

                HStack(spacing: 10) {
                    SoftPillButton(
                        selectedMode == .voiceJournal ? "Record Voice Journal" : "Start Quick Capture",
                        systemImage: "mic.fill",
                        fg: .white,
                        bg: SunboPalette.heroCoral,
                        border: nil,
                        fullWidth: true
                    ) {
                        let t = titleInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        let c = contextInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        dismissedError = nil
                        Task {
                            await controller.startIphoneRecording(
                                selectedMode,
                                title: t.isEmpty ? c : t,
                                userContext: c
                            )
                            titleInput = ""
                            contextInput = ""
                        }
                    }

                    if selectedMode == .voiceJournal {
                        SoftPillButton(
                            "1-Tap Quick",
                            systemImage: "bolt.fill",
                            fg: SunboPalette.heroCoral,
                            bg: SunboPalette.heroCoralSoft,
                            border: SunboPalette.heroCoral.opacity(0.25)
                        ) {
                            Task { await controller.startQuickCaptureOneTap() }
                        }
                    }
                }
            }

            if let err = iosRecorder.lastError ?? iosTransfer.lastTransferError,
               !err.isEmpty,
               dismissedError != err {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 8) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .font(.caption)
                            .foregroundStyle(SunboPalette.heroCoral)
                        Text(err)
                            .font(.caption)
                            .foregroundStyle(SunboPalette.heroCoral)
                            .fixedSize(horizontal: false, vertical: true)
                        Spacer()
                        Button { dismissedError = err; iosRecorder.clearError() } label: {
                            Image(systemName: "xmark").font(.caption2.weight(.bold))
                        }
                        .buttonStyle(.plain)
                    }
                    if !iosRecorder.micPermissionAuthorized && err.localizedCaseInsensitiveContains("permission") {
                        Button {
                            SunboSystemSettings.openMicrophoneSettings()
                        } label: {
                            Label("Open iOS Settings", systemImage: "gear")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(SunboPalette.heroCoral, in: Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(8)
                .background(SunboPalette.heroCoralSoft)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            }
        }
    }

    // MARK: - Upload Queue Strip & Filters

    private var transferProgressBanner: some View {
        MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.border, padding: 14) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(iosTransfer.isTransferring ? "Transferring to Android over Encrypted BLE…" : "\(iosRecorder.queuedUploadCount) Clip(s) Saved Offline")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text(controller.isReady
                         ? "SHA-256 verified before Android begins transcription & extraction."
                         : "Audio safely stored on iPhone — auto-transfers once Bluetooth connects.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
                Spacer()
                if controller.isReady && !iosTransfer.isTransferring {
                    SoftPillButton("Send Now", systemImage: "arrow.up.circle.fill", fg: .white, bg: SunboPalette.linkBlue) {
                        controller.triggerIphoneAudioUploadNow()
                    }
                }
            }
        }
    }

    private var feedFilterHeader: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(SunboPalette.inkMuted)
                TextField("Search journals, contexts, or transcripts…", text: $searchQuery)
                    .font(.subheadline)
                if !searchQuery.isEmpty {
                    Button { searchQuery = "" } label: {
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

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach([
                        ("ALL", "All (\(controller.journalAndCaptureEntries.count))"),
                        ("VOICE_JOURNAL", "Voice Journals"),
                        ("QUICK_CAPTURE", "Quick Captures"),
                        ("PENDING", "Pending Sync")
                    ], id: \.0) { key, label in
                        let sel = filterKey == key
                        SoftPillButton(
                            label,
                            fg: sel ? SunboPalette.onInkPrimary : SunboPalette.inkSecondary,
                            bg: sel ? SunboPalette.inkPrimary : SunboPalette.surface,
                            border: sel ? nil : SunboPalette.border
                        ) {
                            filterKey = key
                        }
                    }
                }
            }
        }
    }
}

private struct JournalSessionEntryCard: View {
    let entry: JournalAndCaptureEntry
    let isExpanded: Bool
    let controller: RemoteSovereignController
    let onToggleExpand: () -> Void
    let onAskAboutContext: (String) -> Void
    let onOpenAudioTranscript: (String) -> Void

    var body: some View {
        let modeFg = entry.mode == .voiceJournal ? SunboPalette.heroCoral : SunboPalette.linkBlue
        let modeBg = entry.mode == .voiceJournal ? SunboPalette.heroCoralSoft : SunboPalette.linkBlueSoft
        let txFg = entry.isPendingTransfer ? SunboPalette.amber : SunboPalette.emerald
        let txBg = entry.isPendingTransfer ? SunboPalette.amberSoft : SunboPalette.emeraldSoft

        MindSurfaceCard(background: SunboPalette.surface, borderColor: SunboPalette.border, padding: 15) {
            HStack(spacing: 6) {
                StatusPill(entry.mode.displayName, fg: modeFg, bg: modeBg, systemImage: entry.mode == .voiceJournal ? "book.closed.fill" : "bolt.fill")
                let originLabel = SessionOrganizer.deviceDisplayName(
                    captureDeviceName: entry.captureDeviceName,
                    sessionId: entry.sessionId
                )
                StatusPill(originLabel, fg: SunboPalette.inkSecondary, bg: SunboPalette.tonalPill)
                Spacer()
                StatusPill(entry.transferStateLabel, fg: txFg, bg: txBg)
            }

            VStack(alignment: .leading, spacing: 3) {
                Text(entry.title)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)
                if !entry.userContext.isEmpty && entry.userContext != entry.title {
                    Text("Context: \(entry.userContext)")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(SunboPalette.inkSecondary)
                }
                Text("\(SunboFormatters.formatTimestampShort(entry.timestampMs)) • \(SunboFormatters.formatDurationMs(entry.totalDurationMs)) • \(entry.processingStateLabel)")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(SunboPalette.inkMuted)
            }

            if let prog = entry.uploadProgressFraction {
                ProgressView(value: Double(prog))
                    .tint(SunboPalette.linkBlue)
            }

            if !entry.stitchedTranscript.isEmpty {
                Text(entry.stitchedTranscript)
                    .font(.subheadline)
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .lineLimit(isExpanded ? nil : 4)
                    .textSelection(.enabled)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                Text(entry.isPendingTransfer
                     ? "Saved locally on iPhone. Will transcribe & extract memories after encrypted Bluetooth transfer."
                     : "Queued on Android for local offline ASR & executive extraction.")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkMuted)
            }

            if entry.commitmentsCount + entry.decisionsCount + entry.relatedTasksCount > 0 {
                HStack(spacing: 6) {
                    if entry.commitmentsCount > 0 {
                        StatusPill("\(entry.commitmentsCount) Commitment(s)", fg: SunboPalette.amber, bg: SunboPalette.amberSoft)
                    }
                    if entry.decisionsCount > 0 {
                        StatusPill("\(entry.decisionsCount) Decision(s)", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                    }
                    if entry.relatedTasksCount > 0 {
                        StatusPill("\(entry.relatedTasksCount) Task(s)", fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft)
                    }
                }
            }

            HStack(spacing: 8) {
                if let firstSeg = entry.segments.first?.segment {
                    if firstSeg.audioDeleted {
                        AudioShreddedBadge(compact: true)
                    } else {
                        let isPlaying = controller.audioPlayer.playingSegmentId == firstSeg.segmentId
                        SoftPillButton(
                            isPlaying ? "Stop Audio" : "Play Audio",
                            systemImage: isPlaying ? "stop.fill" : "play.fill",
                            fg: isPlaying ? .white : SunboPalette.inkPrimary,
                            bg: isPlaying ? SunboPalette.heroCoral : SunboPalette.surfaceMuted,
                            border: isPlaying ? nil : SunboPalette.border,
                            disabled: !controller.isReady && controller.fetchingAudioSegmentId == nil
                        ) {
                            controller.togglePlayClip(firstSeg)
                        }
                    }
                }
                if !entry.stitchedTranscript.isEmpty {
                    SoftPillButton(
                        "Ask Sunbo",
                        systemImage: "sparkles",
                        fg: SunboPalette.linkBlue,
                        bg: SunboPalette.linkBlueSoft,
                        disabled: !controller.isReady
                    ) {
                        onAskAboutContext("Regarding my note \"\(entry.title)\": summarize key action items and commitments.")
                    }
                }
                Spacer()
                NavigationLink {
                    SessionDetailView(controller: controller, sessionId: entry.sessionId)
                } label: {
                    Text("Open")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.linkBlue)
                }
                if entry.stitchedTranscript.count > 160 || entry.segments.count > 1 {
                    Button(isExpanded ? "Collapse" : "Details") {
                        onToggleExpand()
                    }
                    .font(.caption.weight(.bold))
                    .foregroundStyle(SunboPalette.inkSecondary)
                }
            }
        }
    }
}
