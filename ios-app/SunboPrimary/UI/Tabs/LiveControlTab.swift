import SunboProtocol
import SwiftUI

/// Tab 1: Remote Live Capture Control, real-time captions, sync telemetry, KPIs, and quick jump actions.
public struct LiveControlTab: View {
    @Bindable public var controller: RemoteSovereignController
    public let onOpenAsk: () -> Void
    public let onOpenSecondMind: (SecondMindSegment) -> Void
    public let onOpenAudio: (String?) -> Void
    public let onOpenSettings: () -> Void
    public let onOpenCaptureSheet: () -> Void
    public var onOpenJournal: () -> Void = {}

    @State private var showStopConfirmation = false
    @State private var dismissedErrorText: String?
    @State private var selectedAndroidMode: UnifiedRecordingMode = .ambient
    @State private var meetingTitleInput: String = ""
    @State private var executiveSheetSegment: ExecutiveCompanionSegment? = nil

    public var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 18) {
                    LiveHeaderSectionView(controller: controller, onOpenSettings: onOpenSettings)
                    LiveCaptureHeroCardView(
                        controller: controller,
                        dismissedErrorText: $dismissedErrorText,
                        showStopConfirmation: $showStopConfirmation,
                        selectedAndroidMode: $selectedAndroidMode,
                        meetingTitleInput: $meetingTitleInput,
                        onOpenSettings: onOpenSettings
                    )
                    LiveIphoneCaptureShortcutCardView(
                        controller: controller,
                        onOpenJournal: onOpenJournal
                    )
                    LiveSyncTelemetryBarView(controller: controller)
                    LiveExecutiveOverviewCardView(controller: controller) { seg in
                        executiveSheetSegment = seg
                    }
                    LiveMetricsGridView(controller: controller)
                    quickActionsStrip
                    LiveRecentTranscriptsSectionView(controller: controller, onOpenAudio: onOpenAudio)
                    LiveFocusTasksSectionView(controller: controller, onOpenSecondMind: onOpenSecondMind)
                }
                .padding(.horizontal, 16)
                .padding(.top, 10)
                .padding(.bottom, 28)
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .refreshable {
                await controller.flushOutboxQueue()
                await controller.syncDeltaNow(forceFull: false)
                await controller.refreshLiveStatus()
            }
            .navigationBarTitleDisplayMode(.inline)
            .sheet(isPresented: Binding(
                get: { executiveSheetSegment != nil },
                set: { if !$0 { executiveSheetSegment = nil } }
            )) {
                ExecutiveCompanionSheet(
                    controller: controller,
                    initialSegment: executiveSheetSegment ?? .briefing,
                    onAskAboutContext: { prompt in
                        controller.prefillAskQuestion = prompt
                        onOpenAsk()
                    },
                    onOpenTranscript: { tid in
                        onOpenAudio(tid)
                    }
                )
            }
            .alert("Stop Sovereign Vault Mic?", isPresented: $showStopConfirmation) {
                Button("Pause to Standby (Instant Resume)", role: nil) {
                    controller.controlCapture(.pauseStandby)
                }
                Button("Full Stop Service", role: .destructive) {
                    controller.controlCapture(.stop)
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Standby turns off the microphone immediately while letting your iPhone resume remotely even if your Android Vault screen is locked. Full Stop terminates the mic service cleanly until started on the Vault phone.")
            }
        }
    }

    private var quickActionsStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                SoftPillButton(
                    controller.iosRecorder.activeMode == .quickCapture && controller.iosRecorder.recordingState == .recording
                        ? "Stop Quick Capture"
                        : "1-Tap Quick Capture",
                    systemImage: "waveform.circle.fill",
                    fg: .white,
                    bg: SunboPalette.heroCoral,
                    border: nil
                ) {
                    Task {
                        if controller.iosRecorder.activeMode == .quickCapture &&
                            (controller.iosRecorder.recordingState == .recording || controller.iosRecorder.recordingState == .paused) {
                            await controller.stopIphoneRecording()
                        } else {
                            await controller.startQuickCaptureOneTap()
                        }
                    }
                }
                SoftPillButton("Briefing", systemImage: "doc.plaintext", fg: SunboPalette.inkPrimary, bg: SunboPalette.surface, border: SunboPalette.border) {
                    executiveSheetSegment = .briefing
                }
                SoftPillButton("Quick Note", systemImage: "note.text.badge.plus", fg: SunboPalette.inkPrimary, bg: SunboPalette.surface, border: SunboPalette.border, action: onOpenCaptureSheet)
                SoftPillButton("Ask Sunbo", systemImage: "sparkles", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, border: nil, action: onOpenAsk)
                SoftPillButton("Digests", systemImage: "doc.text.magnifyingglass") { onOpenSecondMind(.digests) }
                SoftPillButton("Insights", systemImage: "chart.bar.xaxis") { onOpenSecondMind(.insights) }
                SoftPillButton("Vault Link", systemImage: "gearshape") { onOpenSettings() }
            }
        }
    }
}

private struct LiveHeaderSectionView: View {
    let controller: RemoteSovereignController
    let onOpenSettings: () -> Void

    var body: some View {
        HStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 4) {
                StarEyebrowBadge("Sunbo • Sovereign Vault Link")
                Text(SunboFormatters.greetingForCurrentHour())
                    .font(.largeTitle.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text(controller.keyBundle.pairedServerName ?? "Paired Sovereign Vault")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(SunboPalette.inkSecondary)
            }
            Spacer()
            HStack(spacing: 8) {
                Button(action: onOpenSettings) {
                    BleStateBadge(state: controller.bleState)
                }
                .buttonStyle(.plain)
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
        .transaction { $0.animation = nil }
    }
}

private struct LiveCaptureHeroCardView: View {
    let controller: RemoteSovereignController
    @Binding var dismissedErrorText: String?
    @Binding var showStopConfirmation: Bool
    @Binding var selectedAndroidMode: UnifiedRecordingMode
    @Binding var meetingTitleInput: String
    let onOpenSettings: () -> Void

    @State private var pendingAction: SovereignCaptureAction?

    var body: some View {
        let status = controller.liveStatus
        let isListening = status?.isListening == true
        let isStandby = status?.isStandby == true
        let isWaitingArm = controller.isAndroidWaitingForArm
        let isKillSwitch = status?.privacyKillSwitch == true
        let androidModeName = (status?.activeCaptureModeName ?? "AMBIENT").uppercased()
        let androidModeLabel = androidModeName == "MEETING" ? "Meeting" : "Ambient"

        let (stateLabel, stateFg, stateBg, iconName): (String, Color, Color, String) = {
            if isWaitingArm {
                return ("Waiting on Android Tap", SunboPalette.amber, SunboPalette.amberSoft, "hand.tap.fill")
            }
            if !controller.isReady {
                return ("Android Mic Offline", SunboPalette.inkMuted, SunboPalette.tonalPill, "antenna.radiowaves.left.and.right.slash")
            }
            if isKillSwitch {
                return ("Privacy Kill-Switch", SunboPalette.heroCoral, SunboPalette.heroCoralSoft, "mic.slash.fill")
            }
            if let st = status {
                switch st.captureStateName {
                case "SPEECH_DETECTED":
                    return ("Android \(androidModeLabel) • Speech", SunboPalette.emerald, SunboPalette.emeraldSoft, "mic.fill")
                case "LISTENING", "TRAILING_SILENCE", "STARTING":
                    return ("Android \(androidModeLabel) • Live", SunboPalette.emerald, SunboPalette.emeraldSoft, "mic.fill")
                case "PAUSED_STANDBY":
                    return ("Android \(androidModeLabel) Paused", SunboPalette.amber, SunboPalette.amberSoft, "pause.circle.fill")
                default:
                    return ("Android Mic Ready • \(selectedAndroidMode.displayName)", SunboPalette.linkBlue, SunboPalette.linkBlueSoft, "mic.circle")
                }
            }
            return ("Connected", SunboPalette.emerald, SunboPalette.emeraldSoft, "cpu")
        }()

        MindSurfaceCard(
            background: SunboPalette.surface,
            borderColor: isListening ? SunboPalette.emerald.opacity(0.4) : SunboPalette.border
        ) {
            HStack(alignment: .center, spacing: 12) {
                Image(systemName: iconName)
                    .font(.title2.weight(.semibold))
                    .foregroundStyle(stateFg)
                    .frame(width: 48, height: 48)
                    .background(stateBg)
                    .clipShape(Circle())

                VStack(alignment: .leading, spacing: 4) {
                    Text(stateLabel)
                        .font(.headline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .lineLimit(1)

                    if let st = status, controller.isReady {
                        let titleNote = st.activeCaptureTitle.map { " • \($0)" } ?? ""
                        Text("Android Mic\(titleNote) • \(st.vadBackendLabel) • \(st.sessionClipsCount) clips")
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .lineLimit(1)
                    } else {
                        Text("Ambient & Meeting capture exclusively via your Android phone mic.")
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkMuted)
                            .lineLimit(2)
                    }
                }
                Spacer(minLength: 0)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    if let st = status, controller.isReady {
                        StatusPill(
                            st.localAiReady ? (st.activeLlmModelName ?? "Gemma 4 Ready") : st.localAiStatusLabel,
                            fg: st.localAiReady ? SunboPalette.emerald : SunboPalette.amber,
                            bg: st.localAiReady ? SunboPalette.emeraldSoft : SunboPalette.amberSoft,
                            systemImage: "sparkles"
                        )
                        if st.isTranscribing {
                            StatusPill("ASR Active", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                        } else if st.isExtracting {
                            StatusPill("Extracting", fg: SunboPalette.amber, bg: SunboPalette.amberSoft)
                        } else if st.queuedCount > 0 {
                            StatusPill("\(st.queuedCount) queued", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                        }
                    } else {
                        StatusPill(
                            controller.isReady ? "Syncing Runtime" : "Android BT Disconnected",
                            fg: SunboPalette.inkMuted,
                            bg: SunboPalette.tonalPill,
                            systemImage: "sparkles"
                        )
                    }
                }
            }
            .frame(minHeight: 24)

            if isWaitingArm, let reason = status?.waitingForUserActionReason, !reason.isEmpty {
                HStack(alignment: .top, spacing: 8) {
                    Image(systemName: "hand.tap.fill")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.amber)
                    Text("Android waiting for confirmation: \(reason)")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(SunboPalette.amberSoft)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }

            if let err = status?.captureError ?? status?.pipelineError ?? status?.pipelineBackoffMessage,
               !err.isEmpty,
               dismissedErrorText != err {
                HStack(alignment: .top, spacing: 8) {
                    Image(systemName: "info.circle.fill")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.heroCoral)
                        .padding(.top, 1)
                    Text(err)
                        .font(.caption)
                        .foregroundStyle(SunboPalette.heroCoral)
                        .fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 4)
                    Button {
                        dismissedErrorText = err
                    } label: {
                        Image(systemName: "xmark")
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(SunboPalette.heroCoral.opacity(0.75))
                    }
                    .buttonStyle(.plain)
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(SunboPalette.heroCoralSoft)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }

            // Exclusive Android Mode Controls (Ambient <-> Meeting)
            Group {
                if !controller.isReady {
                    SoftPillButton(
                        controller.bleState == .connecting || controller.bleState == .authenticating
                            ? "Connecting to Android…"
                            : "Connect Android for Ambient / Meeting",
                        systemImage: "arrow.triangle.2.circlepath",
                        fg: .white,
                        bg: SunboPalette.linkBlue,
                        border: nil,
                        fullWidth: true
                    ) {
                        controller.connectNow()
                    }
                } else if isKillSwitch {
                    SoftPillButton(
                        "Disable Kill-Switch in Settings",
                        systemImage: "lock.open",
                        fg: SunboPalette.heroCoral,
                        bg: SunboPalette.heroCoralSoft,
                        border: SunboPalette.heroCoral.opacity(0.3),
                        fullWidth: true,
                        action: onOpenSettings
                    )
                } else if isListening || isStandby {
                    VStack(spacing: 8) {
                        HStack(spacing: 10) {
                            SoftPillButton(
                                isListening
                                    ? (pendingAction == .pauseStandby ? "Pausing…" : "Pause Android")
                                    : (pendingAction == .resumeStandby ? "Resuming…" : "Resume Android"),
                                systemImage: isListening ? "pause.fill" : "mic.fill",
                                fg: isListening ? SunboPalette.inkPrimary : .white,
                                bg: isListening ? SunboPalette.amberSoft : SunboPalette.emerald,
                                border: isListening ? SunboPalette.amber.opacity(0.3) : nil,
                                fullWidth: true,
                                disabled: pendingAction != nil
                            ) {
                                dispatchCapture(isListening ? .pauseStandby : .resumeStandby)
                            }
                            SoftPillButton(
                                "Stop",
                                systemImage: "stop.fill",
                                fg: SunboPalette.heroCoral,
                                bg: SunboPalette.heroCoralSoft,
                                border: SunboPalette.heroCoral.opacity(0.25),
                                disabled: pendingAction != nil
                            ) {
                                showStopConfirmation = true
                            }
                        }

                        let activeAndroidMode = UnifiedRecordingMode.fromWire(androidModeName) ?? .ambient
                        let oppositeMode: UnifiedRecordingMode = (activeAndroidMode == .meeting) ? .ambient : .meeting
                        SoftPillButton(
                            "Switch Android to \(oppositeMode.displayName) (New Session)",
                            systemImage: "arrow.triangle.swap",
                            fg: SunboPalette.linkBlue,
                            bg: SunboPalette.linkBlueSoft,
                            border: nil,
                            fullWidth: true
                        ) {
                            Task {
                                await controller.switchAndroidCaptureMode(
                                    targetMode: oppositeMode,
                                    title: oppositeMode == .meeting ? meetingTitleInput : ""
                                )
                                meetingTitleInput = ""
                            }
                        }
                    }
                } else {
                    VStack(spacing: 8) {
                        HStack(spacing: 8) {
                            ForEach([
                                (UnifiedRecordingMode.ambient, "Ambient", "Continuous listening"),
                                (UnifiedRecordingMode.meeting, "Meeting", "Structured speakers & summary")
                            ], id: \.0.rawValue) { mode, label, sub in
                                let active = selectedAndroidMode == mode
                                Button {
                                    selectedAndroidMode = mode
                                } label: {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(label)
                                            .font(.caption.weight(.bold))
                                        Text(sub)
                                            .font(.caption2)
                                            .opacity(0.85)
                                            .lineLimit(1)
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 8)
                                    .foregroundStyle(active ? .white : SunboPalette.inkPrimary)
                                    .background(active ? SunboPalette.linkBlue : SunboPalette.surfaceMuted)
                                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        if selectedAndroidMode == .meeting {
                            TextField("Optional meeting title…", text: $meetingTitleInput)
                                .font(.caption)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 7)
                                .background(SunboPalette.surfaceMuted)
                                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }

                        SoftPillButton(
                            pendingAction == .start
                                ? "Starting Android Mic…"
                                : (isWaitingArm ? "Retry Start on Android" : "Start \(selectedAndroidMode.displayName) (Android Mic)"),
                            systemImage: "mic.fill",
                            fg: .white,
                            bg: SunboPalette.linkBlue,
                            border: nil,
                            fullWidth: true,
                            disabled: pendingAction != nil
                        ) {
                            dismissedErrorText = nil
                            let cleanTitle = meetingTitleInput.trimmingCharacters(in: .whitespacesAndNewlines)
                            pendingAction = .start
                            Task {
                                await controller.startAndroidRecording(selectedAndroidMode, title: cleanTitle)
                                meetingTitleInput = ""
                            }
                        }
                    }
                }
            }
            .frame(minHeight: 44)

            LiveCaptureFooterTrayView(
                controller: controller,
                isReady: controller.isReady,
                isListening: isListening,
                isStandby: isStandby,
                isKillSwitch: isKillSwitch
            )
        }
        .transaction { $0.animation = nil }
        .onChange(of: controller.liveStatus?.captureStateName) { _, _ in
            pendingAction = nil
        }
        .task(id: pendingAction) {
            guard pendingAction != nil else { return }
            try? await Task.sleep(for: .seconds(3))
            if !Task.isCancelled {
                pendingAction = nil
            }
        }
    }

    private func dispatchCapture(_ action: SovereignCaptureAction) {
        pendingAction = action
        controller.controlCapture(action)
    }
}

/// Independent iPhone Mic card on Live tab: allows concurrent Voice Journal & Quick Capture
/// on iPhone without ever interrupting or stopping Android's Ambient/Meeting session.
private struct LiveIphoneCaptureShortcutCardView: View {
    let controller: RemoteSovereignController
    let onOpenJournal: () -> Void

    private var iosRecorder: IosRecordingSessionManager { controller.iosRecorder }
    private var iosTransfer: IphoneAudioTransferManager { controller.iosTransferManager }

    var body: some View {
        let isActive = iosRecorder.recordingState == .recording || iosRecorder.recordingState == .paused || iosRecorder.recordingState == .starting
        let isPaused = iosRecorder.recordingState == .paused

        MindSurfaceCard(
            background: SunboPalette.surface,
            borderColor: isActive ? SunboPalette.heroCoral.opacity(0.45) : SunboPalette.border,
            padding: 14
        ) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(isActive
                         ? "iPhone \(iosRecorder.activeMode?.displayName ?? "Audio") • \(isPaused ? "Paused" : "Recording")"
                         : "iPhone Mic • Journal & Quick Capture")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text(isActive
                         ? "Runs independently without stopping Android • \(SunboFormatters.formatDurationMs(Int64(iosRecorder.recordingDurationSeconds * 1000)))"
                         : "Records offline on iPhone mic anytime — even while Android captures Ambient/Meeting.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)
                }
                Spacer()
                Button("Open Journal", action: onOpenJournal)
                    .font(.caption.weight(.bold))
                    .foregroundStyle(SunboPalette.linkBlue)
            }

            if isActive {
                HStack(spacing: 8) {
                    SoftPillButton(
                        isPaused ? "Resume iPhone" : "Pause iPhone",
                        systemImage: isPaused ? "mic.fill" : "pause.fill",
                        fg: isPaused ? .white : SunboPalette.inkPrimary,
                        bg: isPaused ? SunboPalette.emerald : SunboPalette.amberSoft,
                        fullWidth: true
                    ) {
                        Task {
                            if isPaused { await controller.resumeIphoneRecording() } else { await controller.pauseIphoneRecording() }
                        }
                    }
                    SoftPillButton("Stop & Save", systemImage: "stop.fill", fg: .white, bg: SunboPalette.heroCoral, fullWidth: true) {
                        Task { await controller.stopIphoneRecording() }
                    }
                }
            } else {
                HStack(spacing: 8) {
                    SoftPillButton("Voice Journal", systemImage: "book.closed.fill", fg: SunboPalette.inkPrimary, bg: SunboPalette.surfaceMuted, border: SunboPalette.border, fullWidth: true) {
                        Task { await controller.startIphoneRecording(.voiceJournal) }
                    }
                    SoftPillButton("1-Tap Quick", systemImage: "bolt.fill", fg: .white, bg: SunboPalette.heroCoral, fullWidth: true) {
                        Task { await controller.startQuickCaptureOneTap() }
                    }
                }
            }

            if iosRecorder.queuedUploadCount > 0 {
                HStack {
                    Text(iosTransfer.isTransferring
                         ? "Transferring over encrypted Bluetooth…"
                         : "\(iosRecorder.queuedUploadCount) clip(s) queued for encrypted BLE transfer")
                        .font(.caption2)
                        .foregroundStyle(SunboPalette.inkMuted)
                    Spacer()
                    if controller.isReady && !iosTransfer.isTransferring {
                        Button("Send Now") { controller.triggerIphoneAudioUploadNow() }
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(SunboPalette.linkBlue)
                    }
                }
            }
        }
    }
}

private struct LiveCaptureFooterTrayView: View {
    let controller: RemoteSovereignController
    let isReady: Bool
    let isListening: Bool
    let isStandby: Bool
    let isKillSwitch: Bool

    var body: some View {
        let trimmedCaption = controller.liveCaption?.text.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""

        Group {
            if isReady && !isKillSwitch && isListening && !trimmedCaption.isEmpty {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Text(controller.liveCaption?.isFinal == true ? "Latest" : "Live Caption")
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(SunboPalette.linkBlue)
                        if let seq = controller.liveCaption?.segmentSequence {
                            Text("#\(seq)")
                                .font(.caption2.monospacedDigit().weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue.opacity(0.8))
                        }
                        Spacer()
                        if let prov = controller.liveCaption?.providerName, !prov.isEmpty {
                            Text(prov)
                                .font(.caption2)
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                    }
                    Text(trimmedCaption)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .lineLimit(2)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .background(SunboPalette.linkBlueSoft.opacity(0.6))
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            } else {
                Text(footerHintText)
                    .font(.caption2)
                    .foregroundStyle(SunboPalette.inkMuted)
                    .lineLimit(2)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .frame(maxWidth: .infinity, minHeight: 40, alignment: .topLeading)
        .transaction { $0.animation = nil }
    }

    private var footerHintText: String {
        if !isReady {
            return "Vault offline — mirrored transcripts, memories, and commitments remain readable below."
        }
        if isKillSwitch {
            return "Privacy kill-switch is active in Vault Link Settings."
        }
        if isListening {
            return "Listening cleanly — live speech & streaming captions appear here while you talk."
        }
        if isStandby {
            return "Standby ready — mic hardware is off; tap Resume Mic anytime even when Vault screen is locked."
        }
        return "Tip: Once started on Sovereign Vault, use Pause Mic (Standby) for instant remote resume even when your Android phone is locked."
    }
}

private struct LiveSyncTelemetryBarView: View {
    let controller: RemoteSovereignController
    @State private var showSyncSpinner = false

    var body: some View {
        let isSyncing = controller.syncStatus.isSyncing

        MindSurfaceCard(padding: 14) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(showSyncSpinner ? "Syncing Mirror…" : "Synced \(SunboFormatters.formatRelativeSync(controller.syncStatus.lastSyncedAt))")
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                            .monospacedDigit()
                        if controller.syncStatus.lastSyncedRevision > 0 {
                            Text("r\(controller.syncStatus.lastSyncedRevision)")
                                .font(.caption2.monospaced())
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                    }

                    HStack(spacing: 10) {
                        if let transport = controller.syncStatus.lastTransportLabel {
                            Text("\(transport)\(controller.syncStatus.lastIntegrityVerified ? " • SHA-256 ✓" : "")")
                        } else if let st = controller.liveStatus {
                            Label("\(st.batteryPct)%\(st.isCharging ? " ⚡" : "")", systemImage: "battery.75")
                            Label(SunboFormatters.formatStorageBytes(st.freeStorageBytes) + " free", systemImage: "internaldrive")
                        } else {
                            Text("Encrypted local mirror on iPhone")
                        }
                    }
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(SunboPalette.inkMuted)
                    .lineLimit(1)
                }

                Spacer()

                if controller.snapshot.pendingOutboxCount > 0 {
                    StatusPill("\(controller.snapshot.pendingOutboxCount) queued", fg: SunboPalette.amber, bg: SunboPalette.amberSoft)
                }

                Button {
                    Task {
                        await controller.flushOutboxQueue()
                        await controller.syncDeltaNow(forceFull: false)
                        await controller.refreshLiveStatus()
                    }
                } label: {
                    Group {
                        if showSyncSpinner {
                            ProgressView().controlSize(.small)
                        } else {
                            Image(systemName: "arrow.clockwise")
                                .font(.footnote.weight(.bold))
                        }
                    }
                    .foregroundStyle(SunboPalette.linkBlue)
                    .frame(width: 34, height: 34)
                    .background(SunboPalette.linkBlueSoft)
                    .clipShape(Circle())
                }
                .buttonStyle(.plain)
                .disabled(!controller.isReady || isSyncing)
            }
        }
        .transaction { $0.animation = nil }
        .task(id: isSyncing) {
            if !isSyncing {
                showSyncSpinner = false
                return
            }
            // Suppress sub-320ms BLE push sync strobing in the telemetry bar.
            try? await Task.sleep(for: .milliseconds(320))
            if !Task.isCancelled && controller.syncStatus.isSyncing {
                showSyncSpinner = true
            }
        }
    }
}

private struct LiveExecutiveOverviewCardView: View {
    let controller: RemoteSovereignController
    let onOpenExecutive: (ExecutiveCompanionSegment) -> Void

    var body: some View {
        let openCommitments = controller.snapshot.commitments.filter { $0.statusName != "COMPLETED" && $0.statusName != "CANCELLED" }.count
        let decisions = controller.snapshot.decisions.count
        let deals = controller.snapshot.opportunities.count
        let people = controller.snapshot.people.filter { !$0.isPrincipal }.count
        let briefingCount = controller.snapshot.dailyBriefing?.topPriorities.count ?? 0

        MindSurfaceCard(borderColor: SunboPalette.linkBlue.opacity(0.25), padding: 14) {
            HStack {
                StarEyebrowBadge("Executive Chief of Staff")
                Spacer()
                Button("Open Hub") { onOpenExecutive(.briefing) }
                    .font(.caption.weight(.bold))
                    .foregroundStyle(SunboPalette.linkBlue)
            }

            if let top = controller.snapshot.dailyBriefing?.topPriorities.first {
                Text(top.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .lineLimit(2)
            } else {
                Text("Private offline briefing, commitments, decisions, investment pipeline & contact dossiers.")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    SoftPillButton("Briefing (\(briefingCount))", systemImage: "doc.plaintext", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, border: nil) {
                        onOpenExecutive(.briefing)
                    }
                    SoftPillButton("Commitments (\(openCommitments))", systemImage: "checklist") {
                        onOpenExecutive(.commitments)
                    }
                    SoftPillButton("Deals (\(deals))", systemImage: "chart.line.uptrend.xyaxis") {
                        onOpenExecutive(.deals)
                    }
                    SoftPillButton("People (\(people)) • \(decisions)d", systemImage: "person.2") {
                        onOpenExecutive(.people)
                    }
                }
            }
        }
        .transaction { $0.animation = nil }
    }
}

private struct LiveMetricsGridView: View {
    let controller: RemoteSovereignController

    var body: some View {
        let insights = controller.insights
        let activeMemoriesCount = controller.snapshot.activeMemories.count

        LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
            MetricTile(
                value: "\(insights.todayClipsCount)",
                label: "Clips Today • \(SunboFormatters.formatDurationFriendly(seconds: insights.todaySpokenSeconds))",
                systemImage: "waveform",
                tint: SunboPalette.heroCoral,
                tintBg: SunboPalette.heroCoralSoft
            )
            MetricTile(
                value: "\(activeMemoriesCount)",
                label: "2nd Mind Memories",
                systemImage: "brain.head.profile",
                tint: SunboPalette.linkBlue,
                tintBg: SunboPalette.linkBlueSoft
            )
            MetricTile(
                value: "\(insights.openTasksCount)",
                label: "Open Tasks",
                systemImage: "checkmark.circle",
                tint: SunboPalette.amber,
                tintBg: SunboPalette.amberSoft
            )
            MetricTile(
                value: "\(insights.captureStreakDays)d",
                label: "Capture Streak",
                systemImage: "flame.fill",
                tint: SunboPalette.emerald,
                tintBg: SunboPalette.emeraldSoft
            )
        }
        .transaction { $0.animation = nil }
    }
}

private struct LiveRecentTranscriptsSectionView: View {
    let controller: RemoteSovereignController
    let onOpenAudio: (String?) -> Void

    var body: some View {
        let recent = Array(controller.snapshot.segmentsWithTranscripts.prefix(3))

        VStack(alignment: .leading, spacing: 10) {
            GallerySectionLabel("Recent Transcripts", subtitle: "Mirrored from Sovereign Vault") {
                Button("See all") { onOpenAudio(nil) }
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(SunboPalette.linkBlue)
            }

            if recent.isEmpty {
                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle, padding: 16) {
                    Text("No transcripts mirrored yet. Start listening on your Sovereign Vault or pull down to sync.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            } else {
                LazyVStack(spacing: 10) {
                    ForEach(recent) { item in
                        LiveRecentTranscriptRowCard(
                            item: item,
                            controller: controller,
                            onOpenAudio: onOpenAudio
                        )
                    }
                }
            }
        }
        .transaction { $0.animation = nil }
    }
}

private struct LiveRecentTranscriptRowCard: View {
    let item: MirroredSegmentWithTranscript
    let controller: RemoteSovereignController
    let onOpenAudio: (String?) -> Void

    var body: some View {
        let seg = item.segment
        let transcriptId = item.transcript?.transcriptId

        MindSurfaceCard(padding: 14) {
            HStack(spacing: 6) {
                Text("Clip #\(seg.sequenceNumber)")
                    .font(.caption.weight(.bold).monospacedDigit())
                    .foregroundStyle(SunboPalette.heroCoral)
                Text("• \(SunboFormatters.formatTimestampShort(seg.startTimestampMs))")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkMuted)
                    .lineLimit(1)
                Spacer(minLength: 4)
                if !seg.audioDeleted {
                    LiveRecentTranscriptPlayButton(controller: controller, segment: seg)
                }
            }

            LiveRecentTranscriptTextBlock(
                text: item.transcript?.text,
                asrStatusName: seg.asrStatusName
            )
            .equatable()
            .onTapGesture {
                onOpenAudio(transcriptId)
            }
        }
        .transaction { $0.animation = nil }
    }
}

private struct LiveRecentTranscriptTextBlock: View, Equatable {
    let text: String?
    let asrStatusName: String

    var body: some View {
        Text(text ?? (asrStatusName == "FAILED" ? "Transcription failed on Vault" : "Transcribing on Sovereign Vault…"))
            .font(.subheadline)
            .foregroundStyle(text == nil ? SunboPalette.inkMuted : SunboPalette.inkPrimary)
            .lineLimit(3)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
    }
}

private struct LiveRecentTranscriptPlayButton: View {
    let controller: RemoteSovereignController
    let segment: RemoteSegmentDto

    var body: some View {
        let isPlaying = controller.audioPlayer.playingSegmentId == segment.segmentId
        let isFetching = controller.fetchingAudioSegmentId == segment.segmentId

        Button {
            controller.togglePlayClip(segment)
        } label: {
            HStack(spacing: 4) {
                if isFetching {
                    ProgressView()
                        .controlSize(.mini)
                        .frame(width: 12, height: 12)
                } else {
                    Image(systemName: isPlaying ? "stop.fill" : "play.fill")
                        .font(.caption2)
                        .frame(width: 12, height: 12)
                }
                Text(isFetching ? "\(Int(controller.fetchingAudioProgress * 100))%" : (isPlaying ? "Stop" : "Play"))
                    .font(.caption2.weight(.semibold).monospacedDigit())
            }
            .foregroundStyle(SunboPalette.linkBlue)
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(SunboPalette.linkBlueSoft)
            .clipShape(Capsule())
        }
        .buttonStyle(.plain)
        .transaction { $0.animation = nil }
    }
}

private struct LiveFocusTasksSectionView: View {
    let controller: RemoteSovereignController
    let onOpenSecondMind: (SecondMindSegment) -> Void

    var body: some View {
        let openTasks = Array(controller.snapshot.tasks.filter { $0.statusName == "OPEN" }.prefix(3))

        VStack(alignment: .leading, spacing: 10) {
            GallerySectionLabel("Focus Tasks") {
                Button("All tasks") { onOpenSecondMind(.tasks) }
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(SunboPalette.linkBlue)
            }

            if openTasks.isEmpty {
                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle, padding: 16) {
                    Text("No open action items right now. Tasks extracted from your conversations will appear here automatically.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            } else {
                MindSurfaceCard(padding: 14) {
                    ForEach(Array(openTasks.enumerated()), id: \.element.id) { idx, task in
                        if idx > 0 { Divider() }
                        HStack(alignment: .top, spacing: 10) {
                            Button {
                                controller.updateTaskStatus(taskId: task.taskId, status: "DONE", offerUndo: true)
                            } label: {
                                Image(systemName: "circle")
                                    .font(.title3)
                                    .foregroundStyle(SunboPalette.inkMuted)
                            }
                            .buttonStyle(.plain)

                            VStack(alignment: .leading, spacing: 3) {
                                Text(task.title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                if let due = task.dueLabel, !due.isEmpty {
                                    Text(due)
                                        .font(.caption)
                                        .foregroundStyle(SunboPalette.amber)
                                }
                            }
                            Spacer()
                            PriorityBadge(priority: task.priority)
                        }
                    }
                }
            }
        }
        .transaction { $0.animation = nil }
    }
}
