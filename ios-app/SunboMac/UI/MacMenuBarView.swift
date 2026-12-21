import AppKit
import SunboProtocol
import SwiftUI

/// Compact stealth menu bar popover styled with Sunbo's Editorial Light (matching Android Vault)
/// and Sovereign Dark design system for instant Vault control, Mic/Camera Guard status, and task triage.
public struct MacMenuBarView: View {
    @Bindable public var controller: RemoteSovereignController
    @Bindable public var preferences: MacCompanionPreferences
    @Bindable public var mediaMonitor: SystemMediaUsageMonitor
    @Bindable public var notificationManager: MacNotificationManager
    @Bindable public var macMeetingCapture: MacMeetingCaptureManager
    public let onOpenMainWindow: (MacDestination?) -> Void

    public var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            headerSection
            captureSection
            if preferences.notificationsEnabled && !notificationManager.permissionGuidance.canDeliverSystemAlerts {
                notificationPermissionWarningRow
            }
            mediaGuardSection
            if !upcomingTasks.isEmpty {
                tasksSection
            }
            footerSection
        }
        .padding(12)
        .frame(width: 324)
        .background(SunboPalette.canvas)
    }

    private var notificationPermissionWarningRow: some View {
        let guidance = notificationManager.permissionGuidance
        let isDenied = guidance.state == .denied
        return HStack(spacing: 8) {
            Image(systemName: isDenied ? "bell.slash.fill" : "bell.badge.fill")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(isDenied ? SunboPalette.coralAlert : SunboPalette.amber)
            Text(guidance.bannersDisabled ? "Banners turned off" : (isDenied ? "Notifications denied" : "Notifications off"))
                .font(SunboTypography.labelMedium.weight(.semibold))
                .foregroundStyle(SunboPalette.inkPrimary)
                .lineLimit(1)
            Spacer()
            if guidance.primaryActionLabel != nil, guidance.primaryAction != .none {
                Button(guidance.primaryAction == .requestSystemPrompt ? "Enable" : "Settings") {
                    Task { await notificationManager.requestOrOpenSettings() }
                }
                .font(SunboTypography.labelSmall.weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 9)
                .padding(.vertical, 4)
                .background(isDenied ? SunboPalette.coralAlert : SunboPalette.amber, in: Capsule())
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 9)
        .background(isDenied ? SunboPalette.heroCoralSoft : SunboPalette.amberSoft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke((isDenied ? SunboPalette.coralAlert : SunboPalette.amber).opacity(0.25), lineWidth: 1)
        )
    }

    private var headerSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                ZStack {
                    Circle()
                        .fill(statusBgColor)
                        .frame(width: 28, height: 28)
                    Image(systemName: "shield.fill")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(statusColor)
                }
                VStack(alignment: .leading, spacing: 1) {
                    Text(controller.linkHealth.label)
                        .font(SunboTypography.titleSmall)
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text(controller.keyBundle.pairedServerName.flatMap { $0.isEmpty ? nil : $0 } ?? "Open Sunbo to pair your Vault")
                        .font(SunboTypography.labelSmall)
                        .foregroundStyle(SunboPalette.inkMuted)
                        .lineLimit(1)
                }
                Spacer()
                if let batt = controller.liveStatus?.batteryPct, batt >= 0 {
                    StatusPill(
                        "\(batt)%",
                        fg: SunboPalette.inkSecondary,
                        bg: SunboPalette.tonalPill,
                        systemImage: controller.liveStatus?.isCharging == true ? "battery.100.bolt" : "battery.75"
                    )
                }
            }

            if controller.isPaired {
                HStack {
                    StatusPill(
                        controller.isAndroidSessionActive ? "Mic Live" : (controller.isReady ? "Encrypted BLE" : "Local Cache"),
                        fg: controller.isReady ? SunboPalette.emerald : SunboPalette.linkBlue,
                        bg: controller.isReady ? SunboPalette.emeraldSoft : SunboPalette.linkBlueSoft,
                        dot: true
                    )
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
                            .padding(.vertical, 4)
                            .background(controller.isReady ? SunboPalette.linkBlueSoft : SunboPalette.linkBlue, in: Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .padding(12)
        .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(SunboPalette.border, lineWidth: 1)
        )
    }

    private var captureSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            if macMeetingCapture.isCapturing {
                HStack(spacing: 6) {
                    Circle()
                        .fill(SunboPalette.heroCoral)
                        .frame(width: 7, height: 7)
                    Text("Mac Meeting (Mic + System)")
                        .font(SunboTypography.labelMedium.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .lineLimit(1)
                    Spacer()
                    Text(SunboFormatters.formatDurationFriendly(seconds: Int(macMeetingCapture.recordingDurationSeconds)))
                        .font(SunboTypography.labelSmall.monospacedDigit())
                        .foregroundStyle(SunboPalette.inkMuted)
                }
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
                HStack(spacing: 6) {
                    Image(systemName: "waveform")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(SunboPalette.emerald)
                    Text(controller.liveStatus?.activeCaptureTitle.flatMap { $0.isEmpty ? nil : $0 } ?? "Vault Capturing")
                        .font(SunboTypography.labelMedium.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .lineLimit(1)
                    Spacer()
                }
                HStack(spacing: 8) {
                    SoftPillButton(
                        "Bookmark",
                        systemImage: "bookmark.fill",
                        fg: SunboPalette.amber,
                        bg: SunboPalette.amberSoft,
                        border: SunboPalette.amber.opacity(0.25),
                        fullWidth: true
                    ) {
                        controller.addActiveBookmark()
                    }
                    SoftPillButton(
                        "Stop",
                        systemImage: "stop.fill",
                        fg: .white,
                        bg: SunboPalette.heroCoral,
                        border: nil,
                        fullWidth: true
                    ) {
                        controller.controlCapture(.stop)
                    }
                }
            } else {
                HStack(spacing: 8) {
                    SoftPillButton(
                        "Meeting",
                        systemImage: "person.2.wave.2",
                        fg: .white,
                        bg: SunboPalette.heroCoral,
                        border: nil,
                        fullWidth: true
                    ) {
                        Task { _ = await macMeetingCapture.startMeeting(title: "") }
                    }
                    SoftPillButton(
                        "Ambient",
                        systemImage: "waveform.circle",
                        fg: SunboPalette.inkPrimary,
                        bg: SunboPalette.tonalPill,
                        border: SunboPalette.tonalPillBorder,
                        fullWidth: true,
                        disabled: !controller.isReady
                    ) {
                        Task { await controller.startAndroidRecording(.ambient, title: "") }
                    }
                }
            }
        }
        .padding(12)
        .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(SunboPalette.border, lineWidth: 1)
        )
    }

    private var mediaGuardSection: some View {
        let sensorActive = mediaMonitor.isMicActive || mediaMonitor.isCameraActive
        return HStack(spacing: 10) {
            Image(systemName: sensorActive ? "video.fill" : "mic.slash")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(sensorActive ? SunboPalette.amber : SunboPalette.inkMuted)
                .frame(width: 26, height: 26)
                .background(sensorActive ? SunboPalette.amberSoft : SunboPalette.tonalPill, in: Circle())
            VStack(alignment: .leading, spacing: 1) {
                HStack(spacing: 5) {
                    Text(mediaStatusTitle)
                        .font(SunboTypography.labelMedium.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    if preferences.autoCaptureMeetingOnSensor {
                        StatusPill("Auto", fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft)
                    }
                }
                Text(mediaStatusSubtitle)
                    .font(SunboTypography.labelSmall)
                    .foregroundStyle(SunboPalette.inkMuted)
                    .lineLimit(1)
            }
            Spacer()
            if mediaMonitor.isSnoozed() {
                Button("Resume") {
                    mediaMonitor.clearSnooze()
                }
                .font(SunboTypography.labelSmall.weight(.semibold))
                .foregroundStyle(SunboPalette.linkBlue)
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(SunboPalette.linkBlueSoft, in: Capsule())
                .buttonStyle(.plain)
            } else {
                Button("Snooze 30m") {
                    mediaMonitor.snooze(minutes: 30)
                }
                .font(SunboTypography.labelSmall.weight(.semibold))
                .foregroundStyle(SunboPalette.inkSecondary)
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(SunboPalette.tonalPill, in: Capsule())
                .buttonStyle(.plain)
            }
        }
        .padding(12)
        .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(SunboPalette.border, lineWidth: 1)
        )
    }

    private var upcomingTasks: [RemoteTaskDto] {
        Array(
            controller.snapshot.tasks
                .filter { $0.statusName.uppercased() == "OPEN" }
                .sorted { ($0.dueAtMs ?? Int64.max) < ($1.dueAtMs ?? Int64.max) }
                .prefix(3)
        )
    }

    private var tasksSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("OPEN TASKS")
                    .font(.system(size: 10, weight: .bold))
                    .tracking(0.7)
                    .foregroundStyle(SunboPalette.inkMuted)
                Spacer()
                if notificationManager.overdueCount > 0 {
                    StatusPill("\(notificationManager.overdueCount) overdue", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft)
                }
            }
            ForEach(upcomingTasks) { task in
                Button {
                    controller.updateTaskStatus(taskId: task.taskId, status: "COMPLETED", offerUndo: true)
                } label: {
                    HStack(alignment: .top, spacing: 8) {
                        Image(systemName: "circle")
                            .font(.system(size: 13))
                            .foregroundStyle(SunboPalette.inkMuted)
                            .padding(.top, 1)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(task.title)
                                .font(SunboTypography.labelMedium.weight(.medium))
                                .foregroundStyle(SunboPalette.inkPrimary)
                                .lineLimit(1)
                            if let due = task.dueLabel, !due.isEmpty {
                                Text(due)
                                    .font(SunboTypography.labelSmall)
                                    .foregroundStyle(SunboPalette.inkMuted)
                            }
                        }
                        Spacer()
                    }
                    .padding(.vertical, 2)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(12)
        .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(SunboPalette.border, lineWidth: 1)
        )
    }

    private var footerSection: some View {
        let isDark = controller.keyBundle.isStealthDark
        return HStack(spacing: 8) {
            Button {
                onOpenMainWindow(nil)
            } label: {
                Text("Open Sunbo")
                    .font(SunboTypography.labelMedium.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(SunboPalette.linkBlue, in: Capsule())
            }
            .buttonStyle(.plain)

            Button {
                onOpenMainWindow(.actions)
            } label: {
                Text("Actions")
                    .font(SunboTypography.labelMedium.weight(.medium))
                    .foregroundStyle(SunboPalette.inkSecondary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(SunboPalette.tonalPill, in: Capsule())
            }
            .buttonStyle(.plain)

            Spacer()

            Button {
                controller.updatePrivacyPreferences(stealthDark: !isDark)
            } label: {
                Image(systemName: isDark ? "sun.max.fill" : "moon.stars.fill")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(isDark ? SunboPalette.goldStar : SunboPalette.inkSecondary)
                    .frame(width: 26, height: 26)
                    .background(SunboPalette.tonalPill, in: Circle())
            }
            .buttonStyle(.plain)
            .help(isDark ? "Switch to Editorial Light" : "Switch to Sovereign Dark")

            Button("Quit") {
                NSApplication.shared.terminate(nil)
            }
            .buttonStyle(.plain)
            .font(SunboTypography.labelMedium)
            .foregroundStyle(SunboPalette.inkMuted)
        }
        .padding(.horizontal, 2)
    }

    private var statusColor: Color {
        if controller.isReady { return SunboPalette.emerald }
        if controller.linkHealth == .connecting || controller.linkHealth == .reconnecting { return SunboPalette.amber }
        return SunboPalette.heroCoral
    }

    private var statusBgColor: Color {
        if controller.isReady { return SunboPalette.emeraldSoft }
        if controller.linkHealth == .connecting || controller.linkHealth == .reconnecting { return SunboPalette.amberSoft }
        return SunboPalette.heroCoralSoft
    }

    private var mediaStatusTitle: String {
        if mediaMonitor.isMicActive && mediaMonitor.isCameraActive {
            return "Mic & Camera Active"
        } else if mediaMonitor.isCameraActive {
            return "Camera Active"
        } else if mediaMonitor.isMicActive {
            return "Microphone Active"
        } else {
            return "Mic & Camera Guard"
        }
    }

    private var mediaStatusSubtitle: String {
        if mediaMonitor.isSnoozed() {
            return "Alerts snoozed"
        }
        if let app = mediaMonitor.detectedAppName, !app.isEmpty {
            return "Detected in \(app)"
        }
        if !preferences.notificationsEnabled {
            return "Notifications disabled"
        }
        return "Watching macOS sensors"
    }
}
