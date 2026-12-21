import Foundation

public enum SystemMediaKind: String, Codable, Sendable, Equatable {
    case microphone = "MICROPHONE"
    case camera = "CAMERA"
    case microphoneAndCamera = "MICROPHONE_AND_CAMERA"

    public var displayLabel: String {
        switch self {
        case .microphone: return "Microphone"
        case .camera: return "Camera"
        case .microphoneAndCamera: return "Microphone & Camera"
        }
    }
}

public struct SystemMediaUsageSnapshot: Codable, Sendable, Equatable {
    public let micActive: Bool
    public let cameraActive: Bool
    public let activeAppName: String?
    public let timestampMs: Int64

    public init(
        micActive: Bool,
        cameraActive: Bool,
        activeAppName: String? = nil,
        timestampMs: Int64
    ) {
        self.micActive = micActive
        self.cameraActive = cameraActive
        self.activeAppName = activeAppName
        self.timestampMs = timestampMs
    }
}

public struct MediaUsageAlertConfig: Codable, Sendable, Equatable {
    public var notifyOnMicrophone: Bool
    public var notifyOnCamera: Bool
    public var cooldownSeconds: Int
    public var debounceSeconds: Double

    public init(
        notifyOnMicrophone: Bool = true,
        notifyOnCamera: Bool = true,
        cooldownSeconds: Int = 900,
        debounceSeconds: Double = 1.5
    ) {
        self.notifyOnMicrophone = notifyOnMicrophone
        self.notifyOnCamera = notifyOnCamera
        self.cooldownSeconds = max(0, cooldownSeconds)
        self.debounceSeconds = max(0, debounceSeconds)
    }
}

public struct MediaUsageAlertDecision: Sendable, Equatable {
    public let shouldNotify: Bool
    public let kind: SystemMediaKind?
    public let title: String
    public let body: String
    public let suggestedMeetingTitle: String?
    public let suppressionReason: String?

    public init(
        shouldNotify: Bool,
        kind: SystemMediaKind?,
        title: String,
        body: String,
        suggestedMeetingTitle: String?,
        suppressionReason: String? = nil
    ) {
        self.shouldNotify = shouldNotify
        self.kind = kind
        self.title = title
        self.body = body
        self.suggestedMeetingTitle = suggestedMeetingTitle
        self.suppressionReason = suppressionReason
    }

    public static func suppressed(_ reason: String) -> MediaUsageAlertDecision {
        MediaUsageAlertDecision(
            shouldNotify: false,
            kind: nil,
            title: "",
            body: "",
            suggestedMeetingTitle: nil,
            suppressionReason: reason
        )
    }
}

/// Pure, deterministic policy evaluating whether a macOS mic/camera activation should trigger
/// a meeting-capture prompt notification.
public struct MediaUsageAlertPolicy: Sendable, Equatable {
    public private(set) var lastAlertMs: Int64?
    public private(set) var lastAlertKind: SystemMediaKind?
    public private(set) var idleSinceMs: Int64?
    public var snoozedUntilMs: Int64?

    public init(
        lastAlertMs: Int64? = nil,
        lastAlertKind: SystemMediaKind? = nil,
        idleSinceMs: Int64? = nil,
        snoozedUntilMs: Int64? = nil
    ) {
        self.lastAlertMs = lastAlertMs
        self.lastAlertKind = lastAlertKind
        self.idleSinceMs = idleSinceMs
        self.snoozedUntilMs = snoozedUntilMs
    }

    public mutating func snooze(untilMs: Int64) {
        snoozedUntilMs = untilMs
    }

    public mutating func clearSnooze() {
        snoozedUntilMs = nil
    }

    public mutating func resetCooldown() {
        lastAlertMs = nil
        lastAlertKind = nil
    }

    public mutating func recordSensorsIdle(atMs: Int64) {
        if idleSinceMs == nil {
            idleSinceMs = atMs
        }
    }

    public mutating func recordAlertDelivered(kind: SystemMediaKind, timestampMs: Int64) {
        lastAlertMs = timestampMs
        lastAlertKind = kind
        idleSinceMs = nil
    }

    public mutating func evaluate(
        snapshot: SystemMediaUsageSnapshot,
        config: MediaUsageAlertConfig,
        isVaultRecording: Bool,
        isLocalMicRecording: Bool,
        commitCooldown: Bool = true,
        idleResetThresholdMs: Int64 = 10_000
    ) -> MediaUsageAlertDecision {
        // Treat a clean idle gap (all sensors idle >= idleResetThresholdMs) as a fresh meeting session.
        if let idleStart = idleSinceMs, (snapshot.micActive || snapshot.cameraActive) {
            if (snapshot.timestampMs - idleStart) >= idleResetThresholdMs {
                lastAlertMs = nil
                lastAlertKind = nil
            }
            idleSinceMs = nil
        }

        let micTriggered = snapshot.micActive && config.notifyOnMicrophone
        let camTriggered = snapshot.cameraActive && config.notifyOnCamera

        guard micTriggered || camTriggered else {
            return .suppressed("no_enabled_sensor_active")
        }
        if isVaultRecording {
            return .suppressed("vault_already_recording")
        }
        if isLocalMicRecording {
            return .suppressed("local_mic_recording")
        }
        if let snoozedUntil = snoozedUntilMs, snapshot.timestampMs < snoozedUntil {
            return .suppressed("snoozed")
        }
        let cooldownMs = Int64(config.cooldownSeconds) * 1000
        if let last = lastAlertMs, cooldownMs > 0, (snapshot.timestampMs - last) < cooldownMs {
            return .suppressed("cooldown_active")
        }

        let kind: SystemMediaKind
        if micTriggered && camTriggered {
            kind = .microphoneAndCamera
        } else if camTriggered {
            kind = .camera
        } else {
            kind = .microphone
        }

        let appName = snapshot.activeAppName?.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanApp = (appName?.isEmpty == false) ? appName : nil

        let title: String
        let body: String
        let suggestedTitle: String
        switch kind {
        case .microphoneAndCamera:
            title = cleanApp.map { "\($0) is using Mic & Camera" } ?? "Meeting Detected (Mic & Camera)"
            body = "Want Sunbo Vault to start capturing notes and action items for this call?"
            suggestedTitle = cleanApp.map { "\($0) Meeting" } ?? "Meeting Capture"
        case .camera:
            title = cleanApp.map { "\($0) is using your Camera" } ?? "macOS Camera Active"
            body = "Looks like a video call started. Tap to begin Sovereign Vault capture."
            suggestedTitle = cleanApp.map { "\($0) Call" } ?? "Video Call"
        case .microphone:
            title = cleanApp.map { "\($0) is using your Microphone" } ?? "macOS Microphone Active"
            body = "Tap to start recording on Sovereign Vault so you don't miss decisions or tasks."
            suggestedTitle = cleanApp.map { "\($0) Call" } ?? "Voice Call"
        }

        if commitCooldown {
            lastAlertMs = snapshot.timestampMs
            lastAlertKind = kind
        }

        return MediaUsageAlertDecision(
            shouldNotify: true,
            kind: kind,
            title: title,
            body: body,
            suggestedMeetingTitle: suggestedTitle
        )
    }
}

public enum TaskReminderKind: String, Codable, Sendable, Equatable {
    case task = "TASK"
    case commitment = "COMMITMENT"
}

public struct TaskReminderCandidate: Sendable, Equatable, Identifiable {
    public let id: String
    public let kind: TaskReminderKind
    public let title: String
    public let ownerLabel: String?
    public let dueAtMs: Int64
    public let dueLabel: String?
    public let isHighPriority: Bool
    public let sessionId: String?

    public init(
        id: String,
        kind: TaskReminderKind,
        title: String,
        ownerLabel: String? = nil,
        dueAtMs: Int64,
        dueLabel: String? = nil,
        isHighPriority: Bool = false,
        sessionId: String? = nil
    ) {
        self.id = id
        self.kind = kind
        self.title = title
        self.ownerLabel = ownerLabel
        self.dueAtMs = dueAtMs
        self.dueLabel = dueLabel
        self.isHighPriority = isHighPriority
        self.sessionId = sessionId
    }
}

public struct ScheduledReminderNotification: Sendable, Equatable, Identifiable {
    public var id: String { identifier }
    public let identifier: String
    public let candidateId: String
    public let kind: TaskReminderKind
    public let isLeadReminder: Bool
    public let fireAtMs: Int64
    public let dueAtMs: Int64
    public let title: String
    public let body: String

    public init(
        identifier: String,
        candidateId: String,
        kind: TaskReminderKind,
        isLeadReminder: Bool,
        fireAtMs: Int64,
        dueAtMs: Int64,
        title: String,
        body: String
    ) {
        self.identifier = identifier
        self.candidateId = candidateId
        self.kind = kind
        self.isLeadReminder = isLeadReminder
        self.fireAtMs = fireAtMs
        self.dueAtMs = dueAtMs
        self.title = title
        self.body = body
    }
}

public struct OverdueReminderDigest: Sendable, Equatable {
    public let overdueCount: Int
    public let topTitles: [String]
    public let title: String
    public let body: String

    public init(overdueCount: Int, topTitles: [String], title: String, body: String) {
        self.overdueCount = overdueCount
        self.topTitles = topTitles
        self.title = title
        self.body = body
    }
}

public struct TaskReminderPlan: Sendable, Equatable {
    public let upcomingSchedules: [ScheduledReminderNotification]
    public let overdueItems: [TaskReminderCandidate]
    public let overdueDigest: OverdueReminderDigest?

    public init(
        upcomingSchedules: [ScheduledReminderNotification],
        overdueItems: [TaskReminderCandidate],
        overdueDigest: OverdueReminderDigest?
    ) {
        self.upcomingSchedules = upcomingSchedules
        self.overdueItems = overdueItems
        self.overdueDigest = overdueDigest
    }
}

public enum TaskReminderPlanBuilder {
    public static let maxScheduledReminders = 32
    public static let notificationPrefix = "sunbo-mac-task-"

    public static func build(
        tasks: [RemoteTaskDto],
        commitments: [RemoteCommitmentDto],
        nowMs: Int64,
        leadMinutes: Int = 10,
        showTitles: Bool = true,
        maxSchedules: Int = maxScheduledReminders
    ) -> TaskReminderPlan {
        let openTasks = tasks.filter { $0.statusName.uppercased() == "OPEN" }
        let existingTaskIds = Set(openTasks.map(\.taskId))
        let allKnownTaskIds = Set(tasks.map(\.taskId))

        var candidates: [TaskReminderCandidate] = []
        for task in openTasks {
            guard let dueMs = task.dueAtMs, dueMs > 0 else { continue }
            candidates.append(
                TaskReminderCandidate(
                    id: task.taskId,
                    kind: .task,
                    title: task.title.trimmingCharacters(in: .whitespacesAndNewlines),
                    ownerLabel: nil,
                    dueAtMs: dueMs,
                    dueLabel: task.dueLabel,
                    isHighPriority: task.priority >= 2,
                    sessionId: nil
                )
            )
        }

        for commitment in commitments {
            let status = commitment.statusName.uppercased()
            guard status == "PENDING" || status == "OVERDUE" else { continue }
            if let linked = commitment.linkedTaskId, !linked.isEmpty,
               existingTaskIds.contains(linked) || allKnownTaskIds.contains(linked) {
                continue
            }
            guard let dueMs = commitment.dueAtMs, dueMs > 0 else { continue }
            let owner = commitment.ownerName.trimmingCharacters(in: .whitespacesAndNewlines)
            candidates.append(
                TaskReminderCandidate(
                    id: commitment.commitmentId,
                    kind: .commitment,
                    title: commitment.actionText.trimmingCharacters(in: .whitespacesAndNewlines),
                    ownerLabel: owner.isEmpty ? nil : owner,
                    dueAtMs: dueMs,
                    dueLabel: commitment.dueLabel,
                    isHighPriority: status == "OVERDUE",
                    sessionId: commitment.sessionId.isEmpty ? nil : commitment.sessionId
                )
            )
        }

        candidates.sort { lhs, rhs in
            if lhs.dueAtMs != rhs.dueAtMs { return lhs.dueAtMs < rhs.dueAtMs }
            if lhs.isHighPriority != rhs.isHighPriority { return lhs.isHighPriority && !rhs.isHighPriority }
            return lhs.id < rhs.id
        }

        var overdue: [TaskReminderCandidate] = []
        var scheduled: [ScheduledReminderNotification] = []
        let leadMs = Int64(max(0, leadMinutes)) * 60_000

        for item in candidates {
            if item.dueAtMs <= nowMs {
                overdue.append(item)
                continue
            }
            let safeTitle = displayTitle(for: item, showTitles: showTitles)
            let ownerPrefix = (showTitles ? item.ownerLabel : nil).map { "\($0): " } ?? ""

            if leadMs > 0 {
                let leadFireAt = item.dueAtMs - leadMs
                if leadFireAt > nowMs + 5_000 {
                    let notifTitle = item.isHighPriority
                        ? "Upcoming Priority Task (\(leadMinutes)m)"
                        : "Meeting Task in \(leadMinutes) min"
                    let notifBody = showTitles
                        ? "\(ownerPrefix)\(safeTitle)"
                        : "You have an upcoming meeting task in \(leadMinutes) minutes."
                    scheduled.append(
                        ScheduledReminderNotification(
                            identifier: "\(notificationPrefix)\(item.id)-lead",
                            candidateId: item.id,
                            kind: item.kind,
                            isLeadReminder: true,
                            fireAtMs: leadFireAt,
                            dueAtMs: item.dueAtMs,
                            title: notifTitle,
                            body: notifBody
                        )
                    )
                }
            }

            if item.dueAtMs > nowMs + 5_000 {
                let notifTitle = item.isHighPriority
                    ? "High Priority Meeting Task Due"
                    : (item.kind == .commitment ? "Commitment Due Now" : "Meeting Task Due Now")
                let notifBody = showTitles
                    ? "\(ownerPrefix)\(safeTitle)"
                    : "A Sunbo meeting task is due now. Open Sunbo to review."
                scheduled.append(
                    ScheduledReminderNotification(
                        identifier: "\(notificationPrefix)\(item.id)-due",
                        candidateId: item.id,
                        kind: item.kind,
                        isLeadReminder: false,
                        fireAtMs: item.dueAtMs,
                        dueAtMs: item.dueAtMs,
                        title: notifTitle,
                        body: notifBody
                    )
                )
            }
        }

        scheduled.sort { lhs, rhs in
            if lhs.fireAtMs != rhs.fireAtMs { return lhs.fireAtMs < rhs.fireAtMs }
            return lhs.identifier < rhs.identifier
        }
        let capped = Array(scheduled.prefix(max(0, maxSchedules)))

        let digest: OverdueReminderDigest?
        if overdue.isEmpty {
            digest = nil
        } else {
            let titles = overdue.prefix(3).map { displayTitle(for: $0, showTitles: showTitles) }
            let count = overdue.count
            let heading = count == 1 ? "1 Overdue Meeting Task" : "\(count) Overdue Meeting Tasks"
            let body: String
            if showTitles {
                let summary = titles.joined(separator: " • ")
                body = count > 3 ? "\(summary) (+\(count - 3) more)" : summary
            } else {
                body = "Open Sunbo Actions to review overdue commitments."
            }
            digest = OverdueReminderDigest(
                overdueCount: count,
                topTitles: Array(titles),
                title: heading,
                body: body
            )
        }

        return TaskReminderPlan(
            upcomingSchedules: capped,
            overdueItems: overdue,
            overdueDigest: digest
        )
    }

    private static func displayTitle(for item: TaskReminderCandidate, showTitles: Bool) -> String {
        guard showTitles else {
            return item.kind == .commitment ? "Meeting commitment" : "Meeting task"
        }
        return item.title.isEmpty ? "Untitled meeting task" : item.title
    }
}

public enum AutoCaptureSensorAction: String, Sendable, Equatable {
    case none
    case startMeeting
    case stopMeeting
    case notifyVaultOffline
}

/// Deterministic state machine for auto-starting and auto-stopping Vault Meeting capture
/// based on live macOS Mic & Camera activity without ever stopping manually started sessions.
public struct AutoCaptureSensorPolicy: Sendable, Equatable {
    public private(set) var autoStartedActive: Bool
    public private(set) var idleSinceMs: Int64?

    public init(autoStartedActive: Bool = false, idleSinceMs: Int64? = nil) {
        self.autoStartedActive = autoStartedActive
        self.idleSinceMs = idleSinceMs
    }

    public mutating func reset() {
        autoStartedActive = false
        idleSinceMs = nil
    }

    public mutating func evaluate(
        micActive: Bool,
        cameraActive: Bool,
        notifyOnMic: Bool,
        notifyOnCam: Bool,
        autoCaptureEnabled: Bool,
        isVaultReady: Bool,
        isMeetingOngoing: Bool,
        isSnoozed: Bool,
        nowMs: Int64,
        stopIdleDelayMs: Int64 = 20_000
    ) -> AutoCaptureSensorAction {
        guard autoCaptureEnabled else {
            idleSinceMs = nil
            return .none
        }

        let sensorTriggered = (micActive && notifyOnMic) || (cameraActive && notifyOnCam)
        if sensorTriggered {
            idleSinceMs = nil
            guard !isMeetingOngoing && !isSnoozed else { return .none }
            if isVaultReady {
                autoStartedActive = true
                return .startMeeting
            } else {
                return .notifyVaultOffline
            }
        }

        // No enabled sensor active.
        guard !micActive && !cameraActive else {
            return .none
        }
        guard autoStartedActive && isMeetingOngoing else {
            autoStartedActive = false
            idleSinceMs = nil
            return .none
        }
        if stopIdleDelayMs <= 0 {
            autoStartedActive = false
            idleSinceMs = nil
            return .stopMeeting
        }
        if let start = idleSinceMs {
            if (nowMs - start) >= max(0, stopIdleDelayMs) {
                autoStartedActive = false
                idleSinceMs = nil
                return .stopMeeting
            }
            return .none
        } else {
            idleSinceMs = nowMs
            return .none
        }
    }
}

public enum NotificationPermissionState: String, Sendable, Equatable {
    case notDetermined
    case authorized
    case provisional
    case ephemeral
    case denied
    case unavailable
}

public enum NotificationPermissionAction: String, Sendable, Equatable {
    case none
    case requestSystemPrompt
    case openSystemSettings
}

public struct NotificationPermissionGuidance: Sendable, Equatable {
    public let state: NotificationPermissionState
    public let bannersDisabled: Bool
    public let canDeliverSystemAlerts: Bool
    public let badgeLabel: String
    public let detailMessage: String
    public let primaryAction: NotificationPermissionAction
    public let primaryActionLabel: String?

    public init(
        state: NotificationPermissionState,
        bannersDisabled: Bool,
        canDeliverSystemAlerts: Bool,
        badgeLabel: String,
        detailMessage: String,
        primaryAction: NotificationPermissionAction,
        primaryActionLabel: String?
    ) {
        self.state = state
        self.bannersDisabled = bannersDisabled
        self.canDeliverSystemAlerts = canDeliverSystemAlerts
        self.badgeLabel = badgeLabel
        self.detailMessage = detailMessage
        self.primaryAction = primaryAction
        self.primaryActionLabel = primaryActionLabel
    }
}

/// Pure, cross-platform policy mapping OS notification settings into actionable UX guidance.
public enum NotificationPermissionAdvisor {
    public static func evaluate(
        state: NotificationPermissionState,
        bannersDisabled: Bool = false,
        isMacOS: Bool
    ) -> NotificationPermissionGuidance {
        let settingsName = isMacOS ? "macOS System Settings" : "iOS Settings"
        switch state {
        case .authorized:
            if bannersDisabled {
                return NotificationPermissionGuidance(
                    state: state,
                    bannersDisabled: true,
                    canDeliverSystemAlerts: false,
                    badgeLabel: "Banners Off",
                    detailMessage: "Notifications are allowed, but alert banners are turned off in \(settingsName). Switch Alert Style to Banners so reminders are visible.",
                    primaryAction: .openSystemSettings,
                    primaryActionLabel: "Enable Banners in Settings"
                )
            }
            return NotificationPermissionGuidance(
                state: state,
                bannersDisabled: false,
                canDeliverSystemAlerts: true,
                badgeLabel: "Allowed",
                detailMessage: isMacOS
                    ? "macOS banners are enabled for meeting detection, task reminders, and summary alerts."
                    : "Notifications are enabled for meeting task and commitment reminders.",
                primaryAction: .none,
                primaryActionLabel: nil
            )
        case .provisional, .ephemeral:
            return NotificationPermissionGuidance(
                state: state,
                bannersDisabled: bannersDisabled,
                canDeliverSystemAlerts: true,
                badgeLabel: "Quiet",
                detailMessage: "Notifications are delivered quietly without sounds or prominent banners. Enable full banners in \(settingsName) if you want immediate alerts.",
                primaryAction: .openSystemSettings,
                primaryActionLabel: "Allow Banners"
            )
        case .notDetermined:
            return NotificationPermissionGuidance(
                state: state,
                bannersDisabled: false,
                canDeliverSystemAlerts: false,
                badgeLabel: "Not Requested",
                detailMessage: isMacOS
                    ? "Allow notifications to receive alerts when your mic/camera starts a meeting or a task is due."
                    : "Allow notifications to receive on-device reminders for upcoming meeting tasks and commitments.",
                primaryAction: .requestSystemPrompt,
                primaryActionLabel: "Allow Notifications"
            )
        case .denied:
            return NotificationPermissionGuidance(
                state: state,
                bannersDisabled: false,
                canDeliverSystemAlerts: false,
                badgeLabel: "Denied",
                detailMessage: "Notifications are currently disabled in \(settingsName). Reminders still appear inside Sunbo — open \(settingsName) anytime to re-enable banners.",
                primaryAction: .openSystemSettings,
                primaryActionLabel: "Open Notification Settings"
            )
        case .unavailable:
            return NotificationPermissionGuidance(
                state: state,
                bannersDisabled: false,
                canDeliverSystemAlerts: false,
                badgeLabel: "Unavailable",
                detailMessage: "System notifications are unavailable in this runtime environment. In-app notices remain active.",
                primaryAction: .none,
                primaryActionLabel: nil
            )
        }
    }
}
