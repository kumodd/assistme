import AppKit
import Foundation
import Observation
import os
import SunboProtocol
@preconcurrency import UserNotifications

/// Native macOS notification & meeting-task reminder center supporting interactive actions
/// for Mic/Camera meeting detection, upcoming/overdue meeting tasks, and Vault status alerts,
/// with graceful permission detection (including "Banners Off") and in-app fallback notices.
@Observable
@MainActor
public final class MacNotificationManager: NSObject, UNUserNotificationCenterDelegate {
    public enum CategoryId {
        static let meetingDetected = "SUNBO_MEETING_DETECTED"
        static let taskReminder = "SUNBO_TASK_REMINDER"
        static let vaultStatus = "SUNBO_VAULT_STATUS"
    }

    public enum ActionId {
        static let startMeeting = "ACTION_START_MEETING"
        static let startAmbient = "ACTION_START_AMBIENT"
        static let ignore30Min = "ACTION_IGNORE_30M"
        static let markDone = "ACTION_MARK_TASK_DONE"
        static let snooze15Min = "ACTION_SNOOZE_TASK_15M"
        static let openTasks = "ACTION_OPEN_TASKS"
    }

    public private(set) var authorizationStatus: UNAuthorizationStatus = .notDetermined
    public private(set) var bannersDisabled: Bool = false
    public private(set) var lastDeliveryWarning: String?
    public private(set) var scheduledReminderCount: Int = 0
    public private(set) var overdueCount: Int = 0

    public var onRequestOpenRoute: ((MacDestination) -> Void)?
    public var onRequestStartMeeting: ((String) async -> Void)?

    private let notifLog = Logger(subsystem: "com.personalai.sunbo", category: "Notifications")

    private var supportsUserNotifications: Bool {
        Bundle.main.bundleURL.pathExtension == "app"
    }

    public var isRunningFromEphemeralPath: Bool {
        let path = Bundle.main.bundleURL.path
        return path.hasPrefix("/tmp/") || path.hasPrefix("/private/tmp/") || path.contains("/DerivedData/")
    }

    public var permissionGuidance: NotificationPermissionGuidance {
        guard supportsUserNotifications else {
            return NotificationPermissionAdvisor.evaluate(state: .unavailable, bannersDisabled: false, isMacOS: true)
        }
        let mapped: NotificationPermissionState
        switch authorizationStatus {
        case .authorized: mapped = .authorized
        case .provisional: mapped = .provisional
        case .ephemeral: mapped = .ephemeral
        case .denied: mapped = .denied
        case .notDetermined: mapped = .notDetermined
        @unknown default: mapped = .notDetermined
        }
        return NotificationPermissionAdvisor.evaluate(
            state: mapped,
            bannersDisabled: bannersDisabled,
            isMacOS: true
        )
    }

    private let preferences: MacCompanionPreferences
    private let controller: RemoteSovereignController
    private let mediaMonitor: SystemMediaUsageMonitor
    private var lastOverdueDigestKey: String?
    private var previousPendingAsrCount: Int = 0

    public init(
        preferences: MacCompanionPreferences,
        controller: RemoteSovereignController,
        mediaMonitor: SystemMediaUsageMonitor
    ) {
        self.preferences = preferences
        self.controller = controller
        self.mediaMonitor = mediaMonitor
        super.init()
    }

    public func configure() {
        guard supportsUserNotifications else { return }
        let center = UNUserNotificationCenter.current()
        center.delegate = self
        registerCategories(on: center)
        Task {
            // Brief settle so the main window is frontmost before macOS decides whether to show the prompt.
            try? await Task.sleep(for: .milliseconds(800))
            await refreshAuthorizationStatus()
            if authorizationStatus == .notDetermined && preferences.notificationsEnabled {
                NSApp.activate(ignoringOtherApps: true)
                _ = await requestAuthorization()
            }
            reconcileReminders(snapshot: controller.snapshot)
        }
    }

    public func onAppBecameActive() {
        guard supportsUserNotifications else { return }
        let prevCanDeliver = permissionGuidance.canDeliverSystemAlerts
        let prevStatus = authorizationStatus
        Task {
            await refreshAuthorizationStatus()
            if permissionGuidance.canDeliverSystemAlerts != prevCanDeliver || authorizationStatus != prevStatus {
                reconcileReminders(snapshot: controller.snapshot)
                if permissionGuidance.canDeliverSystemAlerts && !prevCanDeliver {
                    mediaMonitor.resetCooldown()
                }
            }
        }
    }

    public func refreshAuthorizationStatus() async {
        guard supportsUserNotifications else {
            authorizationStatus = .denied
            bannersDisabled = false
            return
        }
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        authorizationStatus = settings.authorizationStatus
        bannersDisabled = (settings.authorizationStatus == .authorized && settings.alertSetting == .disabled)
        if permissionGuidance.canDeliverSystemAlerts {
            lastDeliveryWarning = nil
        }
    }

    @discardableResult
    public func requestAuthorization() async -> Bool {
        guard supportsUserNotifications else { return false }
        let center = UNUserNotificationCenter.current()
        var granted = false
        do {
            granted = try await center.requestAuthorization(options: [.alert, .sound, .badge])
            notifLog.info("requestAuthorization granted=\(granted, privacy: .public)")
            if granted {
                lastDeliveryWarning = nil
            }
        } catch {
            notifLog.error("requestAuthorization failed: \(error.localizedDescription, privacy: .public)")
            let suffix = isRunningFromEphemeralPath
                ? " Move Sunbo.app to /Applications so macOS Notification Center registers it."
                : ""
            lastDeliveryWarning = "Could not request notifications: \(error.localizedDescription).\(suffix)"
        }
        await refreshAuthorizationStatus()
        return granted
    }

    public func requestOrOpenSettings() async {
        await refreshAuthorizationStatus()
        switch permissionGuidance.primaryAction {
        case .requestSystemPrompt:
            NSApp.activate(ignoringOtherApps: true)
            let granted = await requestAuthorization()
            if granted {
                lastDeliveryWarning = nil
                reconcileReminders(snapshot: controller.snapshot)
                mediaMonitor.resetCooldown()
                controller.showNotice("macOS notifications enabled.")
            } else if let warning = lastDeliveryWarning {
                controller.showNotice(warning)
            } else {
                controller.showNotice("Notifications declined — you can enable them anytime in macOS System Settings.")
            }
        case .openSystemSettings:
            SunboSystemSettings.openNotificationSettings()
            controller.showNotice("Enable banners for Sunbo in macOS Notification Settings, then return here.")
        case .none:
            reconcileReminders(snapshot: controller.snapshot)
        }
    }

    public func handleMediaUsageAlert(_ decision: MediaUsageAlertDecision) {
        guard preferences.notificationsEnabled, decision.shouldNotify else { return }
        // Extra guard: remain strictly silent whenever Sovereign Vault Meeting capture is ongoing.
        guard !controller.isAndroidMeetingCaptureOngoing else { return }
        let content = UNMutableNotificationContent()
        content.title = decision.title
        content.body = decision.body
        content.sound = .default
        content.categoryIdentifier = CategoryId.meetingDetected
        content.userInfo = [
            "suggestedTitle": decision.suggestedMeetingTitle ?? "Meeting Capture",
            "mediaKind": decision.kind?.rawValue ?? SystemMediaKind.microphone.rawValue
        ]
        let req = UNNotificationRequest(
            identifier: "sunbo-mac-media-\(Int(Date().timeIntervalSince1970))",
            content: content,
            trigger: nil
        )
        Task {
            let delivered = await deliver(req, fallbackTitle: decision.title, fallbackBody: decision.body)
            if delivered {
                mediaMonitor.confirmAlertDelivered(
                    kind: decision.kind ?? .microphone,
                    atMs: Int64(Date().timeIntervalSince1970 * 1000)
                )
            }
        }
    }

    public func reconcileReminders(snapshot: MirrorDatabaseSnapshot) {
        let pendingAsr = snapshot.pendingAsrCount
        if preferences.notificationsEnabled &&
            preferences.notifyWhenSummaryReady &&
            previousPendingAsrCount > 0 &&
            pendingAsr == 0 &&
            snapshot.totalClipsCount > 0 {
            postVaultStatusNotification(
                title: "Sunbo Summary Ready",
                body: "Your latest recording finished transcribing and is synced to your Mac."
            )
        }
        previousPendingAsrCount = pendingAsr

        guard supportsUserNotifications else {
            overdueCount = 0
            scheduledReminderCount = 0
            return
        }

        let center = UNUserNotificationCenter.current()
        guard preferences.notificationsEnabled && preferences.taskRemindersEnabled else {
            overdueCount = 0
            scheduledReminderCount = 0
            Task {
                let pending = await center.pendingNotificationRequests()
                let stale = pending.map(\.identifier).filter { $0.hasPrefix(TaskReminderPlanBuilder.notificationPrefix) }
                if !stale.isEmpty {
                    center.removePendingNotificationRequests(withIdentifiers: stale)
                }
            }
            return
        }

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let plan = TaskReminderPlanBuilder.build(
            tasks: snapshot.tasks,
            commitments: snapshot.commitments,
            nowMs: nowMs,
            leadMinutes: preferences.taskReminderLeadMinutes,
            showTitles: preferences.showTaskTitlesInNotifications
        )
        overdueCount = plan.overdueItems.count

        // When OS notifications are blocked or banners are off, keep overdueCount accurate for in-app badges
        // and skip scheduling dead OS notifications.
        guard permissionGuidance.canDeliverSystemAlerts else {
            scheduledReminderCount = 0
            return
        }

        scheduledReminderCount = plan.upcomingSchedules.count

        Task {
            let pending = await center.pendingNotificationRequests()
            let existingIds = pending
                .map(\.identifier)
                .filter { $0.hasPrefix(TaskReminderPlanBuilder.notificationPrefix) }
            let desiredIds = Set(plan.upcomingSchedules.map(\.identifier))
            let staleIds = existingIds.filter { !desiredIds.contains($0) }
            if !staleIds.isEmpty {
                center.removePendingNotificationRequests(withIdentifiers: staleIds)
            }
            for item in plan.upcomingSchedules {
                let fireDate = Date(timeIntervalSince1970: Double(item.fireAtMs) / 1000.0)
                let comps = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute, .second], from: fireDate)
                let content = UNMutableNotificationContent()
                content.title = item.title
                content.body = item.body
                content.sound = .default
                content.categoryIdentifier = CategoryId.taskReminder
                content.userInfo = [
                    "candidateId": item.candidateId,
                    "candidateKind": item.kind.rawValue,
                    "title": item.title,
                    "body": item.body
                ]
                let trigger = UNCalendarNotificationTrigger(dateMatching: comps, repeats: false)
                let req = UNNotificationRequest(identifier: item.identifier, content: content, trigger: trigger)
                try? await center.add(req)
            }
        }

        if preferences.overdueReminderDigestEnabled, let digest = plan.overdueDigest {
            let digestKey = "\(digest.overdueCount)|\(plan.overdueItems.prefix(3).map(\.id).joined(separator: ","))"
            if digestKey != lastOverdueDigestKey {
                lastOverdueDigestKey = digestKey
                let content = UNMutableNotificationContent()
                content.title = digest.title
                content.body = digest.body
                content.sound = .default
                content.categoryIdentifier = CategoryId.vaultStatus
                let req = UNNotificationRequest(
                    identifier: "sunbo-mac-overdue-digest",
                    content: content,
                    trigger: nil
                )
                Task { await deliver(req, fallbackTitle: digest.title, fallbackBody: digest.body) }
            }
        }
    }

    public func postVaultStatusNotification(title: String, body: String) {
        guard preferences.notificationsEnabled else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        content.categoryIdentifier = CategoryId.vaultStatus
        let req = UNNotificationRequest(
            identifier: "sunbo-mac-status-\(UUID().uuidString.lowercased())",
            content: content,
            trigger: nil
        )
        Task { await deliver(req, fallbackTitle: title, fallbackBody: body) }
    }

    public func sendTestMeetingNotification() {
        guard preferences.notificationsEnabled else {
            controller.showNotice("Enable macOS Notifications first to test meeting alerts.")
            return
        }
        let title = "Zoom is using Mic & Camera"
        let body = "Want Sunbo Vault to start capturing notes and action items for this call?"
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        content.categoryIdentifier = CategoryId.meetingDetected
        content.userInfo = [
            "suggestedTitle": "Zoom Meeting",
            "mediaKind": SystemMediaKind.microphoneAndCamera.rawValue
        ]
        let req = UNNotificationRequest(
            identifier: "sunbo-mac-test-media-\(Int(Date().timeIntervalSince1970))",
            content: content,
            trigger: nil
        )
        Task {
            await deliver(req, fallbackTitle: title, fallbackBody: body, isUserTest: true)
        }
    }

    public func sendTestTaskReminder() {
        guard preferences.notificationsEnabled else {
            controller.showNotice("Enable macOS Notifications first to test task reminders.")
            return
        }
        let title = "Meeting Task in \(preferences.taskReminderLeadMinutes) min"
        let body = "Review Q4 roadmap decisions & action items."
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        content.categoryIdentifier = CategoryId.taskReminder
        content.userInfo = [
            "candidateId": "test-reminder",
            "candidateKind": TaskReminderKind.task.rawValue,
            "title": title,
            "body": body
        ]
        let req = UNNotificationRequest(
            identifier: "sunbo-mac-test-task-\(Int(Date().timeIntervalSince1970))",
            content: content,
            trigger: UNTimeIntervalNotificationTrigger(timeInterval: 1.5, repeats: false)
        )
        Task {
            await deliver(req, fallbackTitle: title, fallbackBody: body, isUserTest: true)
        }
    }

    @discardableResult
    private func deliver(
        _ request: UNNotificationRequest,
        fallbackTitle: String? = nil,
        fallbackBody: String? = nil,
        isUserTest: Bool = false
    ) async -> Bool {
        guard supportsUserNotifications else {
            controller.showNotice(fallbackTitle.map { "\($0) (in-app fallback)" } ?? "System notifications unavailable.")
            return false
        }
        await refreshAuthorizationStatus()
        if authorizationStatus == .notDetermined {
            _ = await requestAuthorization()
        }
        guard permissionGuidance.canDeliverSystemAlerts else {
            let reason = permissionGuidance.bannersDisabled
                ? "Alert banners are turned off in macOS System Settings."
                : "Notifications are disabled in macOS System Settings."
            lastDeliveryWarning = reason
            if isUserTest {
                controller.showNotice("Cannot show macOS banner: \(reason)")
            } else if let fallbackTitle {
                controller.showNotice(fallbackTitle)
            } else if let fallbackBody {
                controller.showNotice(fallbackBody)
            }
            return false
        }
        do {
            try await UNUserNotificationCenter.current().add(request)
            lastDeliveryWarning = nil
            if isUserTest {
                controller.showNotice("Test macOS notification sent.")
            }
            return true
        } catch {
            lastDeliveryWarning = "Could not deliver macOS notification: \(error.localizedDescription)"
            controller.showNotice("Could not deliver notification: \(error.localizedDescription)")
            return false
        }
    }

    private func registerCategories(on center: UNUserNotificationCenter) {
        let meetingCategory = UNNotificationCategory(
            identifier: CategoryId.meetingDetected,
            actions: [
                UNNotificationAction(identifier: ActionId.startMeeting, title: "Start Meeting Capture", options: []),
                UNNotificationAction(identifier: ActionId.startAmbient, title: "Start Ambient", options: []),
                UNNotificationAction(identifier: ActionId.ignore30Min, title: "Ignore 30 min", options: [])
            ],
            intentIdentifiers: [],
            options: []
        )
        let taskCategory = UNNotificationCategory(
            identifier: CategoryId.taskReminder,
            actions: [
                UNNotificationAction(identifier: ActionId.markDone, title: "Mark Done", options: []),
                UNNotificationAction(identifier: ActionId.snooze15Min, title: "Snooze 15 min", options: []),
                UNNotificationAction(identifier: ActionId.openTasks, title: "Open Tasks", options: [.foreground])
            ],
            intentIdentifiers: [],
            options: []
        )
        let statusCategory = UNNotificationCategory(
            identifier: CategoryId.vaultStatus,
            actions: [
                UNNotificationAction(identifier: ActionId.openTasks, title: "Open Sunbo", options: [.foreground])
            ],
            intentIdentifiers: [],
            options: []
        )
        center.setNotificationCategories([meetingCategory, taskCategory, statusCategory])
    }

    // MARK: - UNUserNotificationCenterDelegate

    nonisolated public func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .sound, .list])
    }

    nonisolated public func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let actionId = response.actionIdentifier
        let categoryId = response.notification.request.content.categoryIdentifier
        let userInfo = response.notification.request.content.userInfo
        let suggestedTitle = (userInfo["suggestedTitle"] as? String) ?? "Meeting Capture"
        let candidateId = userInfo["candidateId"] as? String
        let candidateKind = userInfo["candidateKind"] as? String
        let snoozeTitle = (userInfo["title"] as? String) ?? "Meeting Task Reminder"
        let snoozeBody = (userInfo["body"] as? String) ?? "Open Sunbo Actions to review."

        Task { @MainActor in
            switch actionId {
            case ActionId.startMeeting:
                if let onRequestStartMeeting = self.onRequestStartMeeting {
                    await onRequestStartMeeting(suggestedTitle)
                }
                self.bringAppToFront()
            case ActionId.startAmbient:
                await self.controller.startAndroidRecording(.ambient, title: suggestedTitle)
            case ActionId.ignore30Min:
                self.mediaMonitor.snooze(minutes: 30)
            case ActionId.markDone:
                if let candidateId, candidateId != "test-reminder" {
                    if candidateKind == TaskReminderKind.commitment.rawValue {
                        self.controller.updateCommitmentStatus(commitmentId: candidateId, status: "COMPLETED")
                    } else {
                        self.controller.updateTaskStatus(taskId: candidateId, status: "COMPLETED")
                    }
                }
            case ActionId.snooze15Min:
                if let candidateId {
                    let content = UNMutableNotificationContent()
                    content.title = "Snoozed: \(snoozeTitle)"
                    content.body = snoozeBody
                    content.sound = .default
                    content.categoryIdentifier = CategoryId.taskReminder
                    content.userInfo = [
                        "candidateId": candidateId,
                        "candidateKind": candidateKind ?? TaskReminderKind.task.rawValue,
                        "title": snoozeTitle,
                        "body": snoozeBody
                    ]
                    let req = UNNotificationRequest(
                        identifier: "sunbo-mac-snooze-\(candidateId)-\(Int(Date().timeIntervalSince1970))",
                        content: content,
                        trigger: UNTimeIntervalNotificationTrigger(timeInterval: 15 * 60, repeats: false)
                    )
                    await self.deliver(req, fallbackTitle: "Snoozed: \(snoozeTitle)", fallbackBody: snoozeBody)
                }
            case ActionId.openTasks:
                self.onRequestOpenRoute?(.actions)
                self.bringAppToFront()
            case UNNotificationDefaultActionIdentifier:
                if categoryId == CategoryId.taskReminder || categoryId == CategoryId.vaultStatus {
                    self.onRequestOpenRoute?(.actions)
                } else if categoryId == CategoryId.meetingDetected {
                    self.onRequestOpenRoute?(.ask)
                }
                self.bringAppToFront()
            default:
                break
            }
        }
        completionHandler()
    }

    private func bringAppToFront() {
        NSApp.activate(ignoringOtherApps: true)
        if let window = NSApp.windows.first(where: { $0.canBecomeMain }) {
            window.makeKeyAndOrderFront(nil)
        }
    }
}
