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

    @State private var showStopConfirmation = false
    @State private var dismissedErrorText: String?

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    headerSection
                    captureHeroCard
                    if let cap = controller.liveCaption, !cap.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        liveCaptionCard(cap)
                    }
                    syncTelemetryBar
                    metricsGrid
                    quickActionsStrip
                    recentTranscriptsSection
                    focusTasksSection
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

    private var headerSection: some View {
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
            Button(action: onOpenSettings) {
                BleStateBadge(state: controller.bleState)
            }
            .buttonStyle(.plain)
        }
    }

    private var captureHeroCard: some View {
        let status = controller.liveStatus
        let isListening = status?.isListening == true
        let isStandby = status?.isStandby == true
        let isKillSwitch = status?.privacyKillSwitch == true

        let (stateLabel, stateFg, stateBg, iconName): (String, Color, Color, String) = {
            if !controller.isReady {
                return ("Vault Offline", SunboPalette.inkMuted, SunboPalette.tonalPill, "antenna.radiowaves.left.and.right.slash")
            }
            if isKillSwitch {
                return ("Privacy Kill-Switch", SunboPalette.heroCoral, SunboPalette.heroCoralSoft, "mic.slash.fill")
            }
            if let st = status {
                switch st.captureStateName {
                case "SPEECH_DETECTED":
                    return ("Speech Detected", SunboPalette.heroCoral, SunboPalette.heroCoralSoft, "waveform")
                case "LISTENING", "TRAILING_SILENCE", "STARTING":
                    return ("Listening Live", SunboPalette.emerald, SunboPalette.emeraldSoft, "mic.fill")
                case "PAUSED_STANDBY":
                    return ("Standby • Ready", SunboPalette.amber, SunboPalette.amberSoft, "pause.circle.fill")
                default:
                    return ("Mic Stopped", SunboPalette.linkBlue, SunboPalette.linkBlueSoft, "mic.slash")
                }
            }
            return ("Connected", SunboPalette.emerald, SunboPalette.emeraldSoft, "cpu")
        }()

        return MindSurfaceCard(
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
                    HStack(spacing: 8) {
                        Text(stateLabel)
                            .font(.headline.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        if status?.isTranscribing == true {
                            StatusPill("ASR Active", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                        } else if status?.isExtracting == true {
                            StatusPill("Extracting", fg: SunboPalette.amber, bg: SunboPalette.amberSoft)
                        }
                    }

                    if let st = status {
                        Text("\(st.inputDeviceName) • \(st.vadBackendLabel) • \(st.sessionClipsCount) clips this session")
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .lineLimit(1)
                    } else {
                        Text(controller.isReady
                             ? "Fetching live status from Sovereign Vault…"
                             : "Bring your iPhone within Bluetooth range or tap Reconnect.")
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkMuted)
                    }
                }
                Spacer()
            }

            if let st = status {
                HStack(spacing: 8) {
                    StatusPill(
                        st.localAiReady ? (st.activeLlmModelName ?? "Gemma 4 Ready") : st.localAiStatusLabel,
                        fg: st.localAiReady ? SunboPalette.emerald : SunboPalette.amber,
                        bg: st.localAiReady ? SunboPalette.emeraldSoft : SunboPalette.amberSoft,
                        systemImage: "sparkles"
                    )
                    if st.queuedCount > 0 {
                        StatusPill("\(st.queuedCount) queued", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                    }
                    Spacer()
                }

                if let err = st.captureError ?? st.pipelineError ?? st.pipelineBackoffMessage,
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
            }

            // Two-tier Remote Capture Actions
            if !controller.isReady {
                SoftPillButton(
                    controller.bleState == .connecting || controller.bleState == .authenticating ? "Connecting to Vault…" : "Reconnect Bluetooth",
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
            } else if isListening {
                HStack(spacing: 10) {
                    SoftPillButton(
                        "Pause Mic",
                        systemImage: "pause.fill",
                        fg: SunboPalette.inkPrimary,
                        bg: SunboPalette.amberSoft,
                        border: SunboPalette.amber.opacity(0.3),
                        fullWidth: true
                    ) {
                        controller.controlCapture(.pauseStandby)
                    }
                    SoftPillButton(
                        "Stop",
                        systemImage: "stop.fill",
                        fg: SunboPalette.heroCoral,
                        bg: SunboPalette.heroCoralSoft,
                        border: SunboPalette.heroCoral.opacity(0.25)
                    ) {
                        showStopConfirmation = true
                    }
                }
            } else if isStandby {
                HStack(spacing: 10) {
                    SoftPillButton(
                        "Resume Mic",
                        systemImage: "mic.fill",
                        fg: .white,
                        bg: SunboPalette.emerald,
                        border: nil,
                        fullWidth: true
                    ) {
                        controller.controlCapture(.resumeStandby)
                    }
                    SoftPillButton(
                        "Stop",
                        systemImage: "stop.fill",
                        fg: SunboPalette.heroCoral,
                        bg: SunboPalette.heroCoralSoft,
                        border: SunboPalette.heroCoral.opacity(0.25)
                    ) {
                        showStopConfirmation = true
                    }
                }
            } else {
                VStack(alignment: .leading, spacing: 8) {
                    SoftPillButton(
                        "Start Remote Listening",
                        systemImage: "mic.fill",
                        fg: .white,
                        bg: SunboPalette.heroCoral,
                        border: nil,
                        fullWidth: true
                    ) {
                        dismissedErrorText = nil
                        controller.controlCapture(.start)
                    }
                    Text("Tip: Once started on Sovereign Vault, use Pause Mic (Standby) for instant remote resume even when your Android phone is locked.")
                        .font(.caption2)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            }
        }
    }

    private func liveCaptionCard(_ caption: SovereignLiveCaptionPayload) -> some View {
        MindSurfaceCard(background: SunboPalette.linkBlueSoft.opacity(0.55), borderColor: SunboPalette.linkBlue.opacity(0.2), padding: 14) {
            HStack {
                StatusPill(
                    caption.isFinal ? "Latest Transcript" : "Live Caption",
                    fg: SunboPalette.linkBlue,
                    bg: .white,
                    systemImage: "captions.bubble.fill"
                )
                if let seq = caption.segmentSequence {
                    Text("#\(seq)")
                        .font(.caption.monospacedDigit().weight(.semibold))
                        .foregroundStyle(SunboPalette.linkBlue)
                }
                Spacer()
                if let prov = caption.providerName {
                    Text(prov)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            }
            Text(caption.text)
                .font(.subheadline)
                .foregroundStyle(SunboPalette.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var syncTelemetryBar: some View {
        MindSurfaceCard(padding: 14) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(controller.syncStatus.isSyncing ? "Syncing Mirror…" : "Synced \(SunboFormatters.formatRelativeSync(controller.syncStatus.lastSyncedAt))")
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        if controller.syncStatus.lastSyncedRevision > 0 {
                            Text("r\(controller.syncStatus.lastSyncedRevision)")
                                .font(.caption2.monospaced())
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                    }

                    HStack(spacing: 10) {
                        if let st = controller.liveStatus {
                            Label("\(st.batteryPct)%\(st.isCharging ? " ⚡" : "")", systemImage: "battery.75")
                            Label(SunboFormatters.formatStorageBytes(st.freeStorageBytes) + " free", systemImage: "internaldrive")
                        } else if let transport = controller.syncStatus.lastTransportLabel {
                            Text("Via \(transport)")
                        } else {
                            Text("Encrypted local mirror on iPhone")
                        }
                    }
                    .font(.caption2)
                    .foregroundStyle(SunboPalette.inkMuted)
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
                        if controller.syncStatus.isSyncing {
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
                .disabled(!controller.isReady || controller.syncStatus.isSyncing)
            }
        }
    }

    private var metricsGrid: some View {
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
            MetricTile(
                value: "\(controller.insights.todayClipsCount)",
                label: "Clips Today • \(SunboFormatters.formatDurationFriendly(seconds: controller.insights.todaySpokenSeconds))",
                systemImage: "waveform",
                tint: SunboPalette.heroCoral,
                tintBg: SunboPalette.heroCoralSoft
            )
            MetricTile(
                value: "\(controller.snapshot.activeMemories.count)",
                label: "2nd Mind Memories",
                systemImage: "brain.head.profile",
                tint: SunboPalette.linkBlue,
                tintBg: SunboPalette.linkBlueSoft
            )
            MetricTile(
                value: "\(controller.insights.openTasksCount)",
                label: "Open Tasks",
                systemImage: "checkmark.circle",
                tint: SunboPalette.amber,
                tintBg: SunboPalette.amberSoft
            )
            MetricTile(
                value: "\(controller.insights.captureStreakDays)d",
                label: "Capture Streak",
                systemImage: "flame.fill",
                tint: SunboPalette.emerald,
                tintBg: SunboPalette.emeraldSoft
            )
        }
    }

    private var quickActionsStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                SoftPillButton("Capture", systemImage: "plus.circle.fill", fg: .white, bg: SunboPalette.heroCoral, border: nil, action: onOpenCaptureSheet)
                SoftPillButton("Ask Sunbo", systemImage: "sparkles", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, border: nil, action: onOpenAsk)
                SoftPillButton("Digests", systemImage: "doc.text.magnifyingglass") { onOpenSecondMind(.digests) }
                SoftPillButton("Insights", systemImage: "chart.bar.xaxis") { onOpenSecondMind(.insights) }
                SoftPillButton("Vault Link", systemImage: "gearshape") { onOpenSettings() }
            }
        }
    }

    private var recentTranscriptsSection: some View {
        let recent = Array(controller.snapshot.segmentsWithTranscripts.prefix(3))
        return VStack(alignment: .leading, spacing: 10) {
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
                ForEach(recent) { item in
                    let seg = item.segment
                    let isPlaying = controller.audioPlayer.playingSegmentId == seg.segmentId
                    let isFetching = controller.fetchingAudioSegmentId == seg.segmentId

                    MindSurfaceCard(padding: 14) {
                        HStack {
                            Text("Clip #\(seg.sequenceNumber)")
                                .font(.caption.weight(.bold))
                                .foregroundStyle(SunboPalette.heroCoral)
                            Text("• \(SunboFormatters.formatTimestampShort(seg.startTimestampMs))")
                                .font(.caption)
                                .foregroundStyle(SunboPalette.inkMuted)
                            Spacer()
                            if !seg.audioDeleted {
                                Button {
                                    controller.togglePlayClip(seg)
                                } label: {
                                    HStack(spacing: 4) {
                                        if isFetching {
                                            ProgressView().controlSize(.mini)
                                        } else {
                                            Image(systemName: isPlaying ? "stop.fill" : "play.fill")
                                                .font(.caption2)
                                        }
                                        Text(isFetching ? "\(Int(controller.fetchingAudioProgress * 100))%" : (isPlaying ? "Stop" : "Play"))
                                            .font(.caption2.weight(.semibold))
                                    }
                                    .foregroundStyle(SunboPalette.linkBlue)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 5)
                                    .background(SunboPalette.linkBlueSoft)
                                    .clipShape(Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        Text(item.transcript?.text ?? (seg.asrStatusName == "FAILED" ? "Transcription failed on Vault" : "Transcribing on Sovereign Vault…"))
                            .font(.subheadline)
                            .foregroundStyle(item.transcript == nil ? SunboPalette.inkMuted : SunboPalette.inkPrimary)
                            .lineLimit(3)
                            .onTapGesture {
                                onOpenAudio(item.transcript?.transcriptId)
                            }
                    }
                }
            }
        }
    }

    private var focusTasksSection: some View {
        let openTasks = Array(controller.snapshot.tasks.filter { $0.statusName == "OPEN" }.prefix(3))
        return VStack(alignment: .leading, spacing: 10) {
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
    }
}
