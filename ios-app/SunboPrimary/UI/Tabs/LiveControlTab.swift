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
                LazyVStack(alignment: .leading, spacing: 14) {
                    LiveHeaderSectionView(
                        controller: controller,
                        onOpenCaptureSheet: onOpenCaptureSheet,
                        onOpenJournal: onOpenJournal,
                        onOpenBriefing: { executiveSheetSegment = .briefing },
                        onOpenSettings: onOpenSettings
                    )
                    LiveReadinessStripView(controller: controller, onOpenSettings: onOpenSettings)
                    LiveCaptureHeroCardView(
                        controller: controller,
                        dismissedErrorText: $dismissedErrorText,
                        showStopConfirmation: $showStopConfirmation,
                        selectedAndroidMode: $selectedAndroidMode,
                        meetingTitleInput: $meetingTitleInput,
                        onOpenSettings: onOpenSettings
                    )
                    LivePipelineQueueBannerView(controller: controller)
                    if controller.iosRecorder.recordingState != .idle || controller.iosRecorder.queuedUploadCount > 0 {
                        LiveIphoneCaptureShortcutCardView(
                            controller: controller,
                            onOpenJournal: onOpenJournal
                        )
                    }
                    if controller.snapshot.pendingOutboxCount > 0 {
                        LivePendingOutboxBannerView(controller: controller)
                    }
                    LiveRecentSessionsSectionView(controller: controller, onOpenAllSessions: { onOpenAudio(nil) })
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 24)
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
}

private struct LiveHeaderSectionView: View {
    let controller: RemoteSovereignController
    let onOpenCaptureSheet: () -> Void
    let onOpenJournal: () -> Void
    let onOpenBriefing: () -> Void
    let onOpenSettings: () -> Void

    var body: some View {
        HStack(alignment: .center) {
            VStack(alignment: .leading, spacing: 2) {
                Text(SunboFormatters.greetingForCurrentHour())
                    .font(.title.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text(controller.keyBundle.pairedServerName ?? "Paired Sovereign Vault")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(SunboPalette.inkMuted)
            }
            Spacer()
            HStack(spacing: 8) {
                Menu {
                    Button {
                        Task {
                            if controller.iosRecorder.activeMode == .quickCapture &&
                                (controller.iosRecorder.recordingState == .recording || controller.iosRecorder.recordingState == .paused) {
                                await controller.stopIphoneRecording()
                            } else {
                                await controller.startQuickCaptureOneTap()
                            }
                        }
                    } label: {
                        Label("1-Tap Quick Voice", systemImage: "waveform.circle")
                    }
                    Button(action: onOpenJournal) {
                        Label("Voice Journal", systemImage: "book.closed")
                    }
                    Button(action: onOpenCaptureSheet) {
                        Label("Quick Text Note", systemImage: "note.text.badge.plus")
                    }
                    Divider()
                    Button(action: onOpenBriefing) {
                        Label("Daily Briefing", systemImage: "doc.plaintext")
                    }
                    Button {
                        Task {
                            await controller.flushOutboxQueue()
                            await controller.syncDeltaNow(forceFull: false)
                            await controller.refreshLiveStatus()
                        }
                    } label: {
                        Label("Sync Vault Now", systemImage: "arrow.clockwise")
                    }
                } label: {
                    Image(systemName: "plus")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .frame(width: 34, height: 34)
                        .background(SunboPalette.surface)
                        .clipShape(Circle())
                        .overlay(Circle().stroke(SunboPalette.border, lineWidth: 1))
                }
                .accessibilityLabel("Quick Actions")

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

        let linkHealth = controller.linkHealth
        let verifiedListening = isListening && controller.isReady && linkHealth == .readyEncrypted

        let (stateLabel, stateFg, stateBg, iconName): (String, Color, Color, String) = {
            if isWaitingArm {
                return ("Waiting on Android Tap", SunboPalette.amber, SunboPalette.amberSoft, "hand.tap.fill")
            }
            if linkHealth == .staleLink {
                return ("Vault Link Stale — Verifying", SunboPalette.amber, SunboPalette.amberSoft, "exclamationmark.triangle.fill")
            }
            if !controller.isReady {
                if status?.isListening == true {
                    return ("Vault Disconnected — Unverified", SunboPalette.amber, SunboPalette.amberSoft, "antenna.radiowaves.left.and.right.slash")
                }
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
            borderColor: verifiedListening ? SunboPalette.emerald.opacity(0.4) : SunboPalette.border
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
                        let aiModel = st.localAiReady ? (st.activeLlmModelName ?? "Gemma 4") : st.localAiStatusLabel
                        Text("\(titleNote.isEmpty ? aiModel : String(titleNote.dropFirst(3))) • \(st.sessionClipsCount) clip(s)")
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .lineLimit(1)
                    } else {
                        Text("Ambient & Meeting capture via Sovereign Vault mic.")
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkMuted)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 0)
            }

            if let st = status, st.thermalPaused || st.thermalStatus >= 3 {
                HStack(alignment: .top, spacing: 8) {
                    Image(systemName: "thermometer.high")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.amber)
                    Text(st.thermalPaused
                        ? "Vault thermal cooldown active — audio capture continues safely while local AI/ASR pauses until temperature drops."
                        : "Vault warm — local ASR/LLM may throttle to protect sustained capture.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(SunboPalette.amberSoft)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }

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

                        if isListening {
                            let bookmarkCount = status?.activeSessionBookmarkCount ?? 0
                            SoftPillButton(
                                bookmarkCount > 0 ? "Bookmark Moment (\(bookmarkCount))" : "Bookmark Moment",
                                systemImage: "bookmark.fill",
                                fg: SunboPalette.amber,
                                bg: SunboPalette.amberSoft,
                                border: SunboPalette.amber.opacity(0.28),
                                fullWidth: true
                            ) {
                                controller.addActiveBookmark(label: "Highlight")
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
                    VStack(spacing: 10) {
                        Picker("Capture Mode", selection: $selectedAndroidMode) {
                            Text("Ambient").tag(UnifiedRecordingMode.ambient)
                            Text("Meeting").tag(UnifiedRecordingMode.meeting)
                        }
                        .pickerStyle(.segmented)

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
                                ? "Starting…"
                                : (isWaitingArm ? "Retry Start" : "Start \(selectedAndroidMode.displayName)"),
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

private struct LivePendingOutboxBannerView: View {
    let controller: RemoteSovereignController

    var body: some View {
        let nearLimit = controller.isOutboxNearLimit || controller.snapshot.pendingOutboxCount >= KeychainCredentialsStore.outboxWarningThreshold
        MindSurfaceCard(
            borderColor: nearLimit ? SunboPalette.heroCoral.opacity(0.45) : SunboPalette.border,
            padding: 12
        ) {
            HStack(spacing: 10) {
                Image(systemName: nearLimit ? "exclamationmark.triangle.fill" : "arrow.triangle.2.circlepath")
                    .font(.subheadline)
                    .foregroundStyle(nearLimit ? SunboPalette.heroCoral : SunboPalette.amber)
                Text(nearLimit
                    ? "Outbox near limit (\(controller.snapshot.pendingOutboxCount)/\(KeychainCredentialsStore.maxOutboxCapacity)) — sync soon"
                    : "\(controller.snapshot.pendingOutboxCount) offline edit(s) waiting for Vault sync")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                Spacer()
                if controller.isReady {
                    Button("Sync") {
                        Task { await controller.flushOutboxQueue() }
                    }
                    .font(.caption.weight(.bold))
                    .foregroundStyle(SunboPalette.linkBlue)
                }
            }
        }
        .transaction { $0.animation = nil }
    }
}

private struct LiveReadinessStripView: View {
    let controller: RemoteSovereignController
    let onOpenSettings: () -> Void

    var body: some View {
        let health = controller.linkHealth
        let dotColor: Color = switch health {
        case .readyEncrypted: SunboPalette.emerald
        case .connecting, .reconnecting, .staleLink: SunboPalette.amber
        case .disconnected, .unpaired: SunboPalette.inkMuted
        }

        Button(action: onOpenSettings) {
            HStack(spacing: 8) {
                Circle()
                    .fill(dotColor)
                    .frame(width: 8, height: 8)
                if let st = controller.liveStatus, controller.isReady {
                    let lowStorage = st.freeStorageBytes < 2_000_000_000
                    let warm = st.thermalPaused || st.thermalStatus >= 3
                    Text("Vault Ready · \(st.batteryPct)%\(st.isCharging ? "⚡" : "") · \(SunboFormatters.formatStorageBytes(st.freeStorageBytes))")
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .foregroundStyle(lowStorage || warm ? SunboPalette.amber : SunboPalette.inkPrimary)
                        .lineLimit(1)
                } else {
                    Text(health.label)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkSecondary)
                        .lineLimit(1)
                }
                Spacer()
                HStack(spacing: 6) {
                    Image(systemName: "lock.shield.fill")
                    Image(systemName: "icloud.slash")
                }
                .font(.caption)
                .foregroundStyle(SunboPalette.emerald)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .transaction { $0.animation = nil }
    }
}

private struct LivePipelineQueueBannerView: View {
    let controller: RemoteSovereignController

    private static let stageOrder = ["CAPTURED", "TRANSCRIBING", "DIARIZING", "SUMMARIZING", "SYNCED", "AUDIO_SHREDDED"]

    var body: some View {
        if let st = controller.liveStatus,
           (st.isTranscribing || st.isExtracting || st.queuedCount > 0 || !st.pipelineQueueItems.isEmpty || st.thermalPaused) {
            let activeStage = (st.pipelineStageName?.uppercased()).flatMap { $0.isEmpty ? nil : $0 }
                ?? (st.isTranscribing ? "TRANSCRIBING" : (st.isExtracting ? "SUMMARIZING" : "CAPTURED"))
            let stepIdx = Self.stageOrder.firstIndex(of: activeStage) ?? 1
            let progress = Double(stepIdx + 1) / Double(Self.stageOrder.count)

            MindSurfaceCard(padding: 12) {
                HStack {
                    Text("Vault Processing · \(SunboFormatters.formatHumanEnum(activeStage))")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Spacer()
                    if st.estimatedQueueSecondsRemaining > 0 {
                        let etaText = st.estimatedQueueSecondsRemaining >= 60
                            ? "~\(max(1, st.estimatedQueueSecondsRemaining / 60))m"
                            : "~\(st.estimatedQueueSecondsRemaining)s"
                        Text(etaText)
                            .font(.caption2.weight(.semibold).monospacedDigit())
                            .foregroundStyle(SunboPalette.linkBlue)
                    }
                }
                ProgressView(value: progress)
                    .tint(SunboPalette.linkBlue)

                if let first = st.pipelineQueueItems.first {
                    let extra = st.pipelineQueueItems.count > 1 ? " (+\(st.pipelineQueueItems.count - 1) queued)" : ""
                    Text("\(first.sessionTitle.isEmpty ? "Session" : first.sessionTitle)\(extra)")
                        .font(.caption2)
                        .foregroundStyle(SunboPalette.inkMuted)
                        .lineLimit(1)
                }
            }
            .transaction { $0.animation = nil }
        }
    }
}

private struct LiveRecentSessionsSectionView: View {
    let controller: RemoteSovereignController
    let onOpenAllSessions: () -> Void

    var body: some View {
        let sessions = Array(
            controller.snapshot.conversationSessions
                .sorted { $0.updatedAtMs > $1.updatedAtMs }
                .prefix(3)
        )
        if !sessions.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                GallerySectionLabel("Recent Sessions", subtitle: nil) {
                    Button("See all", action: onOpenAllSessions)
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(SunboPalette.linkBlue)
                }

                ForEach(sessions) { session in
                    let matchingSummary = controller.snapshot.summaries.first { $0.sessionId == session.sessionId }
                    let sessionSegs = controller.snapshot.segmentsWithTranscripts.filter { $0.segment.sessionId == session.sessionId }
                    let allShredded = !sessionSegs.isEmpty && sessionSegs.allSatisfy { $0.segment.audioDeleted }

                    NavigationLink {
                        SessionDetailView(controller: controller, sessionId: session.sessionId)
                    } label: {
                        MindSurfaceCard(padding: 12) {
                            HStack(alignment: .center, spacing: 8) {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(session.title.isEmpty
                                        ? (UnifiedRecordingMode.fromWire(session.captureModeName)?.displayName ?? "Session")
                                        : session.title)
                                        .font(.subheadline.weight(.bold))
                                        .foregroundStyle(SunboPalette.inkPrimary)
                                        .lineLimit(1)
                                    Text("\(UnifiedRecordingMode.fromWire(session.captureModeName)?.displayName ?? session.captureModeName) • \(SunboFormatters.formatTimestampShort(session.updatedAtMs))")
                                        .font(.caption2)
                                        .foregroundStyle(SunboPalette.inkMuted)
                                }
                                Spacer()
                                if allShredded {
                                    AudioShreddedBadge(compact: true)
                                }
                                Image(systemName: "chevron.right")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(SunboPalette.inkMuted)
                            }
                            if let tldr = matchingSummary?.tldr, !tldr.isEmpty {
                                Text(tldr)
                                    .font(.caption)
                                    .foregroundStyle(SunboPalette.inkSecondary)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.leading)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            .transaction { $0.animation = nil }
        }
    }
}
