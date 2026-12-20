import Foundation
import Observation
import SunboProtocol

/// UserDefaults-backed macOS companion notification, task reminder, and mic/camera guard settings.
@Observable
@MainActor
public final class MacCompanionPreferences {
    public static let shared = MacCompanionPreferences()

    private enum Keys {
        static let notificationsEnabled = "sunbo.mac.notificationsEnabled"
        static let notifyOnMicUsage = "sunbo.mac.notifyOnMicUsage"
        static let notifyOnCameraUsage = "sunbo.mac.notifyOnCameraUsage"
        static let mediaCooldownMinutes = "sunbo.mac.mediaCooldownMinutes"
        static let taskRemindersEnabled = "sunbo.mac.taskRemindersEnabled"
        static let taskReminderLeadMinutes = "sunbo.mac.taskReminderLeadMinutes"
        static let overdueReminderDigestEnabled = "sunbo.mac.overdueReminderDigestEnabled"
        static let showTaskTitlesInNotifications = "sunbo.mac.showTaskTitlesInNotifications"
        static let notifyWhenSummaryReady = "sunbo.mac.notifyWhenSummaryReady"
        static let keepMenuBarActive = "sunbo.mac.keepMenuBarActive"
        static let autoCaptureMeetingOnSensor = "sunbo.mac.autoCaptureMeetingOnSensor"
        static let autoStopIdleSeconds = "sunbo.mac.autoStopIdleSeconds"
    }

    private let defaults = UserDefaults.standard

    public var notificationsEnabled: Bool {
        didSet { defaults.set(notificationsEnabled, forKey: Keys.notificationsEnabled) }
    }
    public var notifyOnMicUsage: Bool {
        didSet { defaults.set(notifyOnMicUsage, forKey: Keys.notifyOnMicUsage) }
    }
    public var notifyOnCameraUsage: Bool {
        didSet { defaults.set(notifyOnCameraUsage, forKey: Keys.notifyOnCameraUsage) }
    }
    public var mediaCooldownMinutes: Int {
        didSet { defaults.set(mediaCooldownMinutes, forKey: Keys.mediaCooldownMinutes) }
    }
    public var taskRemindersEnabled: Bool {
        didSet { defaults.set(taskRemindersEnabled, forKey: Keys.taskRemindersEnabled) }
    }
    public var taskReminderLeadMinutes: Int {
        didSet { defaults.set(taskReminderLeadMinutes, forKey: Keys.taskReminderLeadMinutes) }
    }
    public var overdueReminderDigestEnabled: Bool {
        didSet { defaults.set(overdueReminderDigestEnabled, forKey: Keys.overdueReminderDigestEnabled) }
    }
    public var showTaskTitlesInNotifications: Bool {
        didSet { defaults.set(showTaskTitlesInNotifications, forKey: Keys.showTaskTitlesInNotifications) }
    }
    public var notifyWhenSummaryReady: Bool {
        didSet { defaults.set(notifyWhenSummaryReady, forKey: Keys.notifyWhenSummaryReady) }
    }
    public var keepMenuBarActive: Bool {
        didSet { defaults.set(keepMenuBarActive, forKey: Keys.keepMenuBarActive) }
    }
    public var autoCaptureMeetingOnSensor: Bool {
        didSet { defaults.set(autoCaptureMeetingOnSensor, forKey: Keys.autoCaptureMeetingOnSensor) }
    }
    public var autoStopIdleSeconds: Int {
        didSet { defaults.set(autoStopIdleSeconds, forKey: Keys.autoStopIdleSeconds) }
    }

    public init() {
        self.notificationsEnabled = defaults.object(forKey: Keys.notificationsEnabled) as? Bool ?? true
        self.notifyOnMicUsage = defaults.object(forKey: Keys.notifyOnMicUsage) as? Bool ?? true
        self.notifyOnCameraUsage = defaults.object(forKey: Keys.notifyOnCameraUsage) as? Bool ?? true
        self.mediaCooldownMinutes = defaults.object(forKey: Keys.mediaCooldownMinutes) as? Int ?? 15
        self.taskRemindersEnabled = defaults.object(forKey: Keys.taskRemindersEnabled) as? Bool ?? true
        self.taskReminderLeadMinutes = defaults.object(forKey: Keys.taskReminderLeadMinutes) as? Int ?? 10
        self.overdueReminderDigestEnabled = defaults.object(forKey: Keys.overdueReminderDigestEnabled) as? Bool ?? true
        self.showTaskTitlesInNotifications = defaults.object(forKey: Keys.showTaskTitlesInNotifications) as? Bool ?? true
        self.notifyWhenSummaryReady = defaults.object(forKey: Keys.notifyWhenSummaryReady) as? Bool ?? true
        self.keepMenuBarActive = defaults.object(forKey: Keys.keepMenuBarActive) as? Bool ?? true
        self.autoCaptureMeetingOnSensor = defaults.object(forKey: Keys.autoCaptureMeetingOnSensor) as? Bool ?? false
        self.autoStopIdleSeconds = defaults.object(forKey: Keys.autoStopIdleSeconds) as? Int ?? 20
    }

    public var mediaAlertConfig: MediaUsageAlertConfig {
        MediaUsageAlertConfig(
            notifyOnMicrophone: notificationsEnabled && notifyOnMicUsage,
            notifyOnCamera: notificationsEnabled && notifyOnCameraUsage,
            cooldownSeconds: max(60, mediaCooldownMinutes * 60),
            debounceSeconds: 1.5
        )
    }
}
