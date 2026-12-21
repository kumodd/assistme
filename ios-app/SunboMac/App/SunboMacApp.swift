import AppKit
import SunboProtocol
import SwiftUI

@MainActor
final class SunboMacAppDelegate: NSObject, NSApplicationDelegate {
    let env = AppEnvironment.shared
    let preferences = MacCompanionPreferences.shared
    let mediaMonitor: SystemMediaUsageMonitor
    let notificationManager: MacNotificationManager
    let macMeetingCapture: MacMeetingCaptureManager

    override init() {
        let env = AppEnvironment.shared
        let prefs = MacCompanionPreferences.shared
        let monitor = SystemMediaUsageMonitor(preferences: prefs, controller: env.controller)
        let notif = MacNotificationManager(preferences: prefs, controller: env.controller, mediaMonitor: monitor)
        let mtgCapture = MacMeetingCaptureManager(
            database: env.iosAudioDb,
            transferManager: env.iosTransferManager,
            controller: env.controller
        )
        self.mediaMonitor = monitor
        self.notificationManager = notif
        self.macMeetingCapture = mtgCapture
        super.init()
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        env.bleManager.setAppForegroundState(true)
        env.controller.onAppBecameActive()

        notificationManager.onRequestStartMeeting = { [weak self] title in
            guard let self else { return }
            let started = await self.macMeetingCapture.startMeeting(title: title)
            if started {
                self.notificationManager.postVaultStatusNotification(
                    title: "Started Mac Meeting Capture",
                    body: "Capturing Microphone & System Audio separately for \(title.isEmpty ? "this meeting" : title)."
                )
            }
        }
        mediaMonitor.onMeetingDetected = { [weak self] decision in
            self?.notificationManager.handleMediaUsageAlert(decision)
        }
        mediaMonitor.onAutoCaptureStartRequested = { [weak self] title in
            guard let self else { return }
            Task { @MainActor in
                let started = await self.macMeetingCapture.startMeeting(title: title)
                if started {
                    self.notificationManager.postVaultStatusNotification(
                        title: "Auto-Started Mac Meeting Capture",
                        body: "\(title) detected — capturing Mic & System Audio separately."
                    )
                }
            }
        }
        mediaMonitor.onAutoCaptureStopRequested = { [weak self] in
            guard let self else { return }
            Task { @MainActor in
                if self.macMeetingCapture.isCapturing {
                    _ = await self.macMeetingCapture.stopMeeting()
                } else {
                    self.env.controller.controlCapture(.stop)
                }
                self.notificationManager.postVaultStatusNotification(
                    title: "Auto-Stopped Meeting Capture",
                    body: "Mic & Camera went idle — Sovereign Vault is transcribing & summarizing."
                )
            }
        }
        mediaMonitor.onAutoCaptureVaultOffline = { [weak self] title in
            guard let self else { return }
            self.notificationManager.postVaultStatusNotification(
                title: "Mic/Camera Active — Vault Offline",
                body: "Connect Sovereign Vault over Bluetooth to process \(title)."
            )
        }
        env.controller.onSnapshotUpdated = { [weak self] snapshot in
            self?.notificationManager.reconcileReminders(snapshot: snapshot)
        }

        notificationManager.configure()
        mediaMonitor.start()
    }

    func applicationDidBecomeActive(_ notification: Notification) {
        env.bleManager.setAppForegroundState(true)
        env.controller.onAppBecameActive()
        notificationManager.onAppBecameActive()
        macMeetingCapture.refreshPermissionStatuses()
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        !preferences.keepMenuBarActive
    }

    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        if !flag, let window = sender.windows.first(where: { $0.canBecomeMain }) {
            window.makeKeyAndOrderFront(nil)
        }
        return true
    }

    func applicationWillTerminate(_ notification: Notification) {
        mediaMonitor.stop()
        if macMeetingCapture.isCapturing {
            let mgr = macMeetingCapture
            Task { @MainActor in
                _ = await mgr.stopMeeting()
            }
        }
    }
}

@main
struct SunboMacApp: App {
    @NSApplicationDelegateAdaptor(SunboMacAppDelegate.self) private var appDelegate
    @Environment(\.openWindow) private var openWindow
    @State private var selection: MacDestination = .ask

    private var preferredScheme: ColorScheme {
        appDelegate.env.controller.keyBundle.isStealthDark ? .dark : .light
    }

    var body: some Scene {
        Window("Sunbo", id: "main") {
            ZStack {
                MacRootShellView(
                    controller: appDelegate.env.controller,
                    preferences: appDelegate.preferences,
                    mediaMonitor: appDelegate.mediaMonitor,
                    notificationManager: appDelegate.notificationManager,
                    macMeetingCapture: appDelegate.macMeetingCapture,
                    selection: $selection
                )
                if appDelegate.env.privacyLockManager.isLocked {
                    MacBiometricLockOverlay(lockManager: appDelegate.env.privacyLockManager)
                }
            }
            .preferredColorScheme(preferredScheme)
            .tint(SunboPalette.linkBlue)
            .onAppear {
                appDelegate.notificationManager.onRequestOpenRoute = { dest in
                    selection = dest
                    openWindow(id: "main")
                }
            }
        }
        .defaultSize(width: 1120, height: 760)
        .windowResizability(.contentMinSize)
        .windowToolbarStyle(.unifiedCompact(showsTitle: true))
        .commands {
            CommandMenu("Sunbo") {
                Button("New Ask Chat") {
                    appDelegate.env.controller.startNewAskSession()
                    selection = .ask
                }
                .keyboardShortcut("n", modifiers: .command)

                Button(
                    appDelegate.macMeetingCapture.isCapturing
                        ? "Stop Mac Meeting Capture"
                        : (appDelegate.env.controller.isAndroidSessionActive ? "Stop Ambient Capture" : "Start Meeting Capture")
                ) {
                    if appDelegate.macMeetingCapture.isCapturing {
                        Task { _ = await appDelegate.macMeetingCapture.stopMeeting() }
                    } else if appDelegate.env.controller.isAndroidSessionActive {
                        appDelegate.env.controller.controlCapture(.stop)
                    } else {
                        Task { _ = await appDelegate.macMeetingCapture.startMeeting(title: "") }
                    }
                }
                .keyboardShortcut("r", modifiers: [.command, .shift])

                Button("Bookmark Moment") {
                    appDelegate.env.controller.addActiveBookmark()
                }
                .keyboardShortcut("b", modifiers: [.command, .shift])
                .disabled(!appDelegate.env.controller.isAndroidSessionActive)

                Divider()

                Button("Sync / Reconnect Vault") {
                    if appDelegate.env.controller.isReady {
                        Task {
                            await appDelegate.env.controller.syncDeltaNow(forceFull: false)
                            await appDelegate.env.controller.refreshLiveStatus()
                        }
                    } else {
                        appDelegate.env.controller.connectNow()
                    }
                }
                .keyboardShortcut("r", modifiers: .command)
            }
        }

        Settings {
            ScrollView {
                MacNotificationSettingsSection(
                    controller: appDelegate.env.controller,
                    preferences: appDelegate.preferences,
                    mediaMonitor: appDelegate.mediaMonitor,
                    notificationManager: appDelegate.notificationManager,
                    macMeetingCapture: appDelegate.macMeetingCapture,
                    onSettingsChanged: {
                        appDelegate.notificationManager.reconcileReminders(snapshot: appDelegate.env.controller.snapshot)
                    }
                )
                .padding(20)
            }
            .background(SunboPalette.canvas)
            .preferredColorScheme(preferredScheme)
            .tint(SunboPalette.linkBlue)
            .frame(minWidth: 620, minHeight: 560)
        }

        MenuBarExtra {
            MacMenuBarView(
                controller: appDelegate.env.controller,
                preferences: appDelegate.preferences,
                mediaMonitor: appDelegate.mediaMonitor,
                notificationManager: appDelegate.notificationManager,
                macMeetingCapture: appDelegate.macMeetingCapture,
                onOpenMainWindow: { dest in
                    if let dest { selection = dest }
                    openWindow(id: "main")
                    NSApp.activate(ignoringOtherApps: true)
                }
            )
            .preferredColorScheme(preferredScheme)
            .tint(SunboPalette.linkBlue)
        } label: {
            Image(systemName: menuBarIconName)
        }
        .menuBarExtraStyle(.window)
    }

    private var menuBarIconName: String {
        if appDelegate.macMeetingCapture.isCapturing || appDelegate.env.controller.isAndroidSessionActive {
            return "waveform.circle.fill"
        }
        if appDelegate.mediaMonitor.isMicActive || appDelegate.mediaMonitor.isCameraActive {
            return "video.badge.waveform.fill"
        }
        return appDelegate.env.controller.isReady ? "waveform.circle" : "bolt.horizontal.circle"
    }
}

private struct MacBiometricLockOverlay: View {
    let lockManager: CompanionPrivacyLockManager

    var body: some View {
        ZStack {
            SunboPalette.canvas.ignoresSafeArea()
            MindSurfaceCard(padding: 28) {
                VStack(spacing: 16) {
                    ZStack {
                        Circle()
                            .fill(SunboPalette.emeraldSoft)
                            .frame(width: 68, height: 68)
                        Image(systemName: "touchid")
                            .font(.system(size: 32, weight: .semibold))
                            .foregroundStyle(SunboPalette.emerald)
                    }
                    Text("Sunbo Vault Locked")
                        .sunboHeadlineSmall()
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text("Authenticate to view your local synced meetings, notes, and tasks.")
                        .sunboBodyMedium()
                        .foregroundStyle(SunboPalette.inkSecondary)
                        .multilineTextAlignment(.center)
                    if let err = lockManager.lastAuthError {
                        Text(err)
                            .font(SunboTypography.labelMedium)
                            .foregroundStyle(SunboPalette.coralAlert)
                            .multilineTextAlignment(.center)
                    }
                    SoftPillButton(
                        "Unlock with Touch ID / Password",
                        systemImage: "lock.open.fill",
                        fg: .white,
                        bg: SunboPalette.emerald,
                        border: nil,
                        fullWidth: true
                    ) {
                        lockManager.unlockWithBiometrics()
                    }
                }
                .frame(maxWidth: .infinity)
            }
            .frame(maxWidth: 400)
            .padding(24)
        }
        .onAppear {
            lockManager.unlockWithBiometrics()
        }
    }
}
