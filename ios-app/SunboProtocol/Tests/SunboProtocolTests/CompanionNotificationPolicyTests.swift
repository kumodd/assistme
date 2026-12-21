import XCTest
@testable import SunboProtocol

final class CompanionNotificationPolicyTests: XCTestCase {

    func testMediaAlertTriggersForMicCameraAndBothWithAppName() {
        var policy = MediaUsageAlertPolicy()
        let config = MediaUsageAlertConfig(notifyOnMicrophone: true, notifyOnCamera: true, cooldownSeconds: 900)

        let micDecision = policy.evaluate(
            snapshot: SystemMediaUsageSnapshot(micActive: true, cameraActive: false, activeAppName: "Zoom", timestampMs: 100_000),
            config: config,
            isVaultRecording: false,
            isLocalMicRecording: false
        )
        XCTAssertTrue(micDecision.shouldNotify)
        XCTAssertEqual(micDecision.kind, .microphone)
        XCTAssertEqual(micDecision.title, "Zoom is using your Microphone")
        XCTAssertEqual(micDecision.suggestedMeetingTitle, "Zoom Call")

        policy.resetCooldown()
        let camDecision = policy.evaluate(
            snapshot: SystemMediaUsageSnapshot(micActive: false, cameraActive: true, activeAppName: "FaceTime", timestampMs: 110_000),
            config: config,
            isVaultRecording: false,
            isLocalMicRecording: false
        )
        XCTAssertTrue(camDecision.shouldNotify)
        XCTAssertEqual(camDecision.kind, .camera)
        XCTAssertEqual(camDecision.title, "FaceTime is using your Camera")

        policy.resetCooldown()
        let bothDecision = policy.evaluate(
            snapshot: SystemMediaUsageSnapshot(micActive: true, cameraActive: true, activeAppName: "Microsoft Teams", timestampMs: 120_000),
            config: config,
            isVaultRecording: false,
            isLocalMicRecording: false
        )
        XCTAssertTrue(bothDecision.shouldNotify)
        XCTAssertEqual(bothDecision.kind, .microphoneAndCamera)
        XCTAssertEqual(bothDecision.title, "Microsoft Teams is using Mic & Camera")
        XCTAssertEqual(bothDecision.suggestedMeetingTitle, "Microsoft Teams Meeting")
    }

    func testMediaAlertSuppressesWhenRecordingSnoozedOrCoolingDown() {
        var policy = MediaUsageAlertPolicy()
        let config = MediaUsageAlertConfig(notifyOnMicrophone: true, notifyOnCamera: true, cooldownSeconds: 600)
        let snap = SystemMediaUsageSnapshot(micActive: true, cameraActive: true, activeAppName: "Zoom", timestampMs: 1_000_000)

        let vaultActive = policy.evaluate(snapshot: snap, config: config, isVaultRecording: true, isLocalMicRecording: false)
        XCTAssertFalse(vaultActive.shouldNotify)
        XCTAssertEqual(vaultActive.suppressionReason, "vault_already_recording")

        let localActive = policy.evaluate(snapshot: snap, config: config, isVaultRecording: false, isLocalMicRecording: true)
        XCTAssertFalse(localActive.shouldNotify)
        XCTAssertEqual(localActive.suppressionReason, "local_mic_recording")

        policy.snooze(untilMs: 1_500_000)
        let snoozed = policy.evaluate(snapshot: snap, config: config, isVaultRecording: false, isLocalMicRecording: false)
        XCTAssertFalse(snoozed.shouldNotify)
        XCTAssertEqual(snoozed.suppressionReason, "snoozed")

        policy.clearSnooze()
        let firstAllowed = policy.evaluate(snapshot: snap, config: config, isVaultRecording: false, isLocalMicRecording: false)
        XCTAssertTrue(firstAllowed.shouldNotify)

        let withinCooldown = policy.evaluate(
            snapshot: SystemMediaUsageSnapshot(micActive: true, cameraActive: false, activeAppName: "Slack", timestampMs: 1_300_000),
            config: config,
            isVaultRecording: false,
            isLocalMicRecording: false
        )
        XCTAssertFalse(withinCooldown.shouldNotify)
        XCTAssertEqual(withinCooldown.suppressionReason, "cooldown_active")

        let afterCooldown = policy.evaluate(
            snapshot: SystemMediaUsageSnapshot(micActive: true, cameraActive: false, activeAppName: "Slack", timestampMs: 1_650_000),
            config: config,
            isVaultRecording: false,
            isLocalMicRecording: false
        )
        XCTAssertTrue(afterCooldown.shouldNotify)
    }

    func testTaskReminderPlanDeduplicatesSchedulesLeadAndDueAndGroupsOverdue() {
        let nowMs: Int64 = 1_700_000_000_000
        let minute: Int64 = 60_000

        let openTask = RemoteTaskDto(
            taskId: "t1",
            sourceTranscriptId: "tr1",
            title: "Send Q4 deck",
            notes: "",
            dueAtMs: nowMs + 30 * minute,
            dueLabel: "In 30m",
            statusName: "OPEN",
            createdAtMs: nowMs - 60 * minute,
            priority: 2
        )
        let completedTask = RemoteTaskDto(
            taskId: "t_done",
            sourceTranscriptId: "tr2",
            title: "Already finished",
            notes: "",
            dueAtMs: nowMs + 15 * minute,
            statusName: "COMPLETED",
            createdAtMs: nowMs - 60 * minute,
            priority: 1
        )
        let overdueTask = RemoteTaskDto(
            taskId: "t_overdue",
            sourceTranscriptId: "tr3",
            title: "Approve budget",
            notes: "",
            dueAtMs: nowMs - 20 * minute,
            statusName: "OPEN",
            createdAtMs: nowMs - 120 * minute,
            priority: 2
        )
        let duplicateCommitment = RemoteCommitmentDto(
            commitmentId: "c_dup",
            ownerName: "Maya",
            actionText: "Send Q4 deck",
            dueAtMs: nowMs + 30 * minute,
            statusName: "PENDING",
            linkedTaskId: "t1",
            sessionId: "s1",
            sourceTranscriptId: "tr1"
        )
        let standaloneCommitment = RemoteCommitmentDto(
            commitmentId: "c_solo",
            ownerName: "Sam",
            actionText: "Follow up on legal redlines",
            dueAtMs: nowMs + 60 * minute,
            statusName: "PENDING",
            linkedTaskId: nil,
            sessionId: "s2",
            sourceTranscriptId: "tr4"
        )
        let linkedToCompleted = RemoteCommitmentDto(
            commitmentId: "c_done_link",
            ownerName: "Alex",
            actionText: "Already finished",
            dueAtMs: nowMs + 15 * minute,
            statusName: "PENDING",
            linkedTaskId: "t_done",
            sessionId: "s1",
            sourceTranscriptId: "tr2"
        )

        let plan = TaskReminderPlanBuilder.build(
            tasks: [openTask, completedTask, overdueTask],
            commitments: [duplicateCommitment, standaloneCommitment, linkedToCompleted],
            nowMs: nowMs,
            leadMinutes: 10,
            showTitles: true
        )

        XCTAssertEqual(plan.overdueItems.map(\.id), ["t_overdue"])
        XCTAssertEqual(plan.overdueDigest?.overdueCount, 1)
        XCTAssertEqual(plan.overdueDigest?.title, "1 Overdue Meeting Task")
        XCTAssertEqual(plan.overdueDigest?.body, "Approve budget")

        let ids = plan.upcomingSchedules.map(\.identifier)
        XCTAssertEqual(ids, [
            "sunbo-mac-task-t1-lead",
            "sunbo-mac-task-t1-due",
            "sunbo-mac-task-c_solo-lead",
            "sunbo-mac-task-c_solo-due"
        ])
        XCTAssertEqual(plan.upcomingSchedules.first?.fireAtMs, nowMs + 20 * minute)
        XCTAssertEqual(plan.upcomingSchedules[2].body, "Sam: Follow up on legal redlines")

        // Verify privacy redaction
        let redacted = TaskReminderPlanBuilder.build(
            tasks: [openTask, overdueTask],
            commitments: [],
            nowMs: nowMs,
            leadMinutes: 10,
            showTitles: false
        )
        XCTAssertFalse(redacted.upcomingSchedules.contains { $0.body.contains("Q4 deck") })
        XCTAssertFalse(redacted.overdueDigest?.body.contains("Approve budget") ?? false)
    }

    func testNotificationPermissionAdvisorCoversAllStatesAndMacBannersOff() {
        let authMac = NotificationPermissionAdvisor.evaluate(state: .authorized, bannersDisabled: false, isMacOS: true)
        XCTAssertTrue(authMac.canDeliverSystemAlerts)
        XCTAssertEqual(authMac.badgeLabel, "Allowed")
        XCTAssertEqual(authMac.primaryAction, .none)
        XCTAssertNil(authMac.primaryActionLabel)

        let bannersOffMac = NotificationPermissionAdvisor.evaluate(state: .authorized, bannersDisabled: true, isMacOS: true)
        XCTAssertFalse(bannersOffMac.canDeliverSystemAlerts)
        XCTAssertEqual(bannersOffMac.badgeLabel, "Banners Off")
        XCTAssertEqual(bannersOffMac.primaryAction, .openSystemSettings)
        XCTAssertEqual(bannersOffMac.primaryActionLabel, "Enable Banners in Settings")
        XCTAssertTrue(bannersOffMac.detailMessage.contains("macOS System Settings"))

        let quietIos = NotificationPermissionAdvisor.evaluate(state: .provisional, bannersDisabled: false, isMacOS: false)
        XCTAssertTrue(quietIos.canDeliverSystemAlerts)
        XCTAssertEqual(quietIos.badgeLabel, "Quiet")
        XCTAssertEqual(quietIos.primaryAction, .openSystemSettings)

        let notDet = NotificationPermissionAdvisor.evaluate(state: .notDetermined, bannersDisabled: false, isMacOS: false)
        XCTAssertFalse(notDet.canDeliverSystemAlerts)
        XCTAssertEqual(notDet.badgeLabel, "Not Requested")
        XCTAssertEqual(notDet.primaryAction, .requestSystemPrompt)
        XCTAssertEqual(notDet.primaryActionLabel, "Allow Notifications")

        let denied = NotificationPermissionAdvisor.evaluate(state: .denied, bannersDisabled: false, isMacOS: true)
        XCTAssertFalse(denied.canDeliverSystemAlerts)
        XCTAssertEqual(denied.badgeLabel, "Denied")
        XCTAssertEqual(denied.primaryAction, .openSystemSettings)
        XCTAssertEqual(denied.primaryActionLabel, "Open Notification Settings")

        let unavail = NotificationPermissionAdvisor.evaluate(state: .unavailable, bannersDisabled: false, isMacOS: true)
        XCTAssertFalse(unavail.canDeliverSystemAlerts)
        XCTAssertEqual(unavail.badgeLabel, "Unavailable")
        XCTAssertEqual(unavail.primaryAction, .none)
    }

    func testMediaAlertResetsAfterCleanIdleGapAndStaysSilentDuringMeetingCapture() {
        var policy = MediaUsageAlertPolicy()
        let config = MediaUsageAlertConfig(notifyOnMicrophone: true, notifyOnCamera: true, cooldownSeconds: 900)

        // While Meeting capture is ongoing, stays silent and does NOT burn cooldown.
        let whileRecording = policy.evaluate(
            snapshot: SystemMediaUsageSnapshot(micActive: true, cameraActive: true, activeAppName: "Zoom", timestampMs: 100_000),
            config: config,
            isVaultRecording: true,
            isLocalMicRecording: false,
            commitCooldown: false
        )
        XCTAssertFalse(whileRecording.shouldNotify)
        XCTAssertEqual(whileRecording.suppressionReason, "vault_already_recording")
        XCTAssertNil(policy.lastAlertMs)

        // Once meeting capture ends, alert fires cleanly.
        let afterStop = policy.evaluate(
            snapshot: SystemMediaUsageSnapshot(micActive: true, cameraActive: false, activeAppName: "Zoom", timestampMs: 105_000),
            config: config,
            isVaultRecording: false,
            isLocalMicRecording: false,
            commitCooldown: false
        )
        XCTAssertTrue(afterStop.shouldNotify)
        XCTAssertNil(policy.lastAlertMs) // Not committed until OS delivery succeeds.

        // Confirm delivery -> cooldown active.
        policy.recordAlertDelivered(kind: .microphone, timestampMs: 105_000)
        XCTAssertEqual(policy.lastAlertMs, 105_000)

        // Brief 2s idle flicker keeps cooldown active.
        policy.recordSensorsIdle(atMs: 110_000)
        let flicker = policy.evaluate(
            snapshot: SystemMediaUsageSnapshot(micActive: true, cameraActive: false, activeAppName: "Zoom", timestampMs: 112_000),
            config: config,
            isVaultRecording: false,
            isLocalMicRecording: false,
            commitCooldown: false
        )
        XCTAssertFalse(flicker.shouldNotify)
        XCTAssertEqual(flicker.suppressionReason, "cooldown_active")

        // Clean idle gap >= 10s resets cooldown so the next call triggers immediately.
        policy.recordSensorsIdle(atMs: 120_000)
        let freshCall = policy.evaluate(
            snapshot: SystemMediaUsageSnapshot(micActive: true, cameraActive: true, activeAppName: "FaceTime", timestampMs: 135_000),
            config: config,
            isVaultRecording: false,
            isLocalMicRecording: false,
            commitCooldown: false
        )
        XCTAssertTrue(freshCall.shouldNotify)
        XCTAssertEqual(freshCall.kind, .microphoneAndCamera)
    }

    func testAutoCaptureSensorPolicyStartsStopsAfterIdleDelayAndIgnoresManualCaptures() {
        var policy = AutoCaptureSensorPolicy()

        // Disabled -> never triggers
        XCTAssertEqual(
            policy.evaluate(micActive: true, cameraActive: false, notifyOnMic: true, notifyOnCam: true, autoCaptureEnabled: false, isVaultReady: true, isMeetingOngoing: false, isSnoozed: false, nowMs: 1_000),
            .none
        )

        // Vault offline -> notifyVaultOffline
        XCTAssertEqual(
            policy.evaluate(micActive: true, cameraActive: false, notifyOnMic: true, notifyOnCam: true, autoCaptureEnabled: true, isVaultReady: false, isMeetingOngoing: false, isSnoozed: false, nowMs: 2_000),
            .notifyVaultOffline
        )
        XCTAssertFalse(policy.autoStartedActive)

        // Vault ready + sensor active -> startMeeting
        XCTAssertEqual(
            policy.evaluate(micActive: true, cameraActive: true, notifyOnMic: true, notifyOnCam: true, autoCaptureEnabled: true, isVaultReady: true, isMeetingOngoing: false, isSnoozed: false, nowMs: 3_000),
            .startMeeting
        )
        XCTAssertTrue(policy.autoStartedActive)

        // While active & ongoing -> stay silent (.none)
        XCTAssertEqual(
            policy.evaluate(micActive: true, cameraActive: false, notifyOnMic: true, notifyOnCam: true, autoCaptureEnabled: true, isVaultReady: true, isMeetingOngoing: true, isSnoozed: false, nowMs: 4_000),
            .none
        )

        // Sensors go idle -> wait stopIdleDelayMs (20s) before stopping
        XCTAssertEqual(
            policy.evaluate(micActive: false, cameraActive: false, notifyOnMic: true, notifyOnCam: true, autoCaptureEnabled: true, isVaultReady: true, isMeetingOngoing: true, isSnoozed: false, nowMs: 10_000, stopIdleDelayMs: 20_000),
            .none
        )
        XCTAssertEqual(
            policy.evaluate(micActive: false, cameraActive: false, notifyOnMic: true, notifyOnCam: true, autoCaptureEnabled: true, isVaultReady: true, isMeetingOngoing: true, isSnoozed: false, nowMs: 25_000, stopIdleDelayMs: 20_000),
            .none
        )
        XCTAssertEqual(
            policy.evaluate(micActive: false, cameraActive: false, notifyOnMic: true, notifyOnCam: true, autoCaptureEnabled: true, isVaultReady: true, isMeetingOngoing: true, isSnoozed: false, nowMs: 30_000, stopIdleDelayMs: 20_000),
            .stopMeeting
        )
        XCTAssertFalse(policy.autoStartedActive)
    }

    func testAutoCaptureSensorPolicyStopsImmediatelyWhenDelayIsZero() {
        var policy = AutoCaptureSensorPolicy()

        // Manual capture ongoing -> never stopped even when delay is 0
        XCTAssertEqual(
            policy.evaluate(micActive: false, cameraActive: false, notifyOnMic: true, notifyOnCam: true, autoCaptureEnabled: true, isVaultReady: true, isMeetingOngoing: true, isSnoozed: false, nowMs: 1_000, stopIdleDelayMs: 0),
            .none
        )

        // Auto-started capture -> stops immediately on very first idle sample
        XCTAssertEqual(
            policy.evaluate(micActive: true, cameraActive: false, notifyOnMic: true, notifyOnCam: true, autoCaptureEnabled: true, isVaultReady: true, isMeetingOngoing: false, isSnoozed: false, nowMs: 2_000, stopIdleDelayMs: 0),
            .startMeeting
        )
        XCTAssertTrue(policy.autoStartedActive)

        XCTAssertEqual(
            policy.evaluate(micActive: false, cameraActive: false, notifyOnMic: true, notifyOnCam: true, autoCaptureEnabled: true, isVaultReady: true, isMeetingOngoing: true, isSnoozed: false, nowMs: 2_500, stopIdleDelayMs: 0),
            .stopMeeting
        )
        XCTAssertFalse(policy.autoStartedActive)
        XCTAssertFalse(policy.autoStartedActive)

        // Manually started meeting (autoStartedActive == false) is never auto-stopped
        XCTAssertEqual(
            policy.evaluate(micActive: false, cameraActive: false, notifyOnMic: true, notifyOnCam: true, autoCaptureEnabled: true, isVaultReady: true, isMeetingOngoing: true, isSnoozed: false, nowMs: 80_000, stopIdleDelayMs: 20_000),
            .none
        )
    }
}
