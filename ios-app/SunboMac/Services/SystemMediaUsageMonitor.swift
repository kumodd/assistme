import AppKit
import CoreAudio
import CoreMediaIO
import Foundation
import Observation
import os
import SunboProtocol

/// Watches macOS CoreAudio input devices and CoreMediaIO cameras in real time via HAL property
/// listeners, firing debounced meeting-capture prompt decisions when any app engages mic/camera.
@Observable
@MainActor
public final class SystemMediaUsageMonitor {
    public private(set) var isMicActive: Bool = false
    public private(set) var isCameraActive: Bool = false
    public private(set) var activeMicDeviceName: String?
    public private(set) var activeCameraDeviceName: String?
    public private(set) var detectedAppName: String?
    public private(set) var snoozedUntil: Date?
    public private(set) var lastAlertAt: Date?
    public private(set) var lastAlertSummary: String?
    public private(set) var lastGuardStatus: String = "Watching sensors"
    public private(set) var lastSuppressionReason: String?
    public private(set) var isAutoCaptureSessionOwned: Bool = false

    public var onMeetingDetected: ((MediaUsageAlertDecision) -> Void)?
    public var onAutoCaptureStartRequested: ((String) -> Void)?
    public var onAutoCaptureStopRequested: (() -> Void)?
    public var onAutoCaptureVaultOffline: ((String) -> Void)?

    private let mediaLog = Logger(subsystem: "com.personalai.sunbo", category: "MediaGuard")
    private let preferences: MacCompanionPreferences
    private let controller: RemoteSovereignController
    private var policy = MediaUsageAlertPolicy()
    private var autoCapturePolicy = AutoCaptureSensorPolicy()
    private var lastAutoOfflineAlertMs: Int64?
    private var debounceTask: Task<Void, Never>?
    private var pollFallbackTask: Task<Void, Never>?
    private var isMonitoring = false

    private let listenerQueue = DispatchQueue(label: "com.personalai.sunbo.mac.media.guard", qos: .utility)
    private var trackedAudioDeviceIds: [AudioDeviceID] = []
    private var audioDeviceListListener: AudioObjectPropertyListenerBlock?
    private var audioProcessListListener: AudioObjectPropertyListenerBlock?
    private var audioRunningListeners: [AudioDeviceID: AudioObjectPropertyListenerBlock] = [:]
    private var audioInputRunningListeners: [AudioDeviceID: AudioObjectPropertyListenerBlock] = [:]

    private var trackedCameraIds: [CMIOObjectID] = []
    private var cameraListListener: CMIOObjectPropertyListenerBlock?
    private var cameraRunningListeners: [CMIOObjectID: CMIOObjectPropertyListenerBlock] = [:]

    private static let ignoredAudioDaemonPrefixes: [String] = [
        "com.personalai.sunbo",
        "com.apple.replayd",
        "com.apple.screencaptureui",
        "com.apple.audiomxd",
        "com.apple.corespeech",
        "com.apple.siri",
        "com.apple.assistantd",
        "com.apple.heard",
        "com.apple.accessibility",
        "com.apple.voicetrigger",
        "com.apple.universalaccessd",
        "com.apple.controlcenter",
        "com.apple.cmio.continuitycaptureagent",
        "com.apple.powerchime",
        "com.apple.loginwindow",
        "com.apple.mediaremoted",
        "com.apple.audio."
    ]

    private static let knownMeetingApps: [(bundleId: String, name: String)] = [
        ("us.zoom.xos", "Zoom"),
        ("com.microsoft.teams2", "Microsoft Teams"),
        ("com.microsoft.teams", "Microsoft Teams"),
        ("com.apple.FaceTime", "FaceTime"),
        ("com.tinyspeck.slackmacgap", "Slack"),
        ("net.whatsapp.WhatsApp", "WhatsApp"),
        ("com.hnc.Discord", "Discord"),
        ("com.cisco.webexmeetingsapp", "Webex"),
        ("ru.keepcoder.Telegram", "Telegram"),
        ("org.whispersystems.signal-desktop", "Signal"),
        ("com.skype.skype", "Skype"),
        ("com.loom.desktop", "Loom"),
        ("com.obsproject.obs-studio", "OBS"),
        ("com.apple.QuickTimePlayerX", "QuickTime"),
        ("com.apple.VoiceMemos", "Voice Memos"),
        ("com.google.Chrome", "Chrome"),
        ("company.thebrowser.Browser", "Arc"),
        ("com.microsoft.edgemac", "Edge"),
        ("org.mozilla.firefox", "Firefox"),
        ("com.brave.Browser", "Brave"),
        ("com.apple.Safari", "Safari")
    ]

    public init(preferences: MacCompanionPreferences, controller: RemoteSovereignController) {
        self.preferences = preferences
        self.controller = controller
    }

    public func start() {
        guard !isMonitoring else { return }
        isMonitoring = true
        installAudioHardwareListener()
        installCameraHardwareListener()
        refreshNow(triggerAlertIfNeeded: false)
        // Delayed initial check (2s) catches sensors already active at launch once Notification Center settles.
        Task { [weak self] in
            try? await Task.sleep(for: .seconds(2))
            guard let self, self.isMonitoring else { return }
            self.refreshNow(triggerAlertIfNeeded: true)
        }
        // Lightweight safety poll (3s) catches virtual/continuity cameras that skip CMIO callbacks.
        pollFallbackTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(3))
                guard let self, self.isMonitoring else { break }
                self.refreshNow(triggerAlertIfNeeded: true)
            }
        }
    }

    public func stop() {
        isMonitoring = false
        debounceTask?.cancel()
        debounceTask = nil
        pollFallbackTask?.cancel()
        pollFallbackTask = nil
        removeAllListeners()
    }

    public func snooze(minutes: Int) {
        let untilDate = Date().addingTimeInterval(TimeInterval(max(1, minutes) * 60))
        snoozedUntil = untilDate
        policy.snooze(untilMs: Int64(untilDate.timeIntervalSince1970 * 1000))
        lastSuppressionReason = "snoozed"
        lastGuardStatus = "Snoozed for \(max(1, minutes))m"
    }

    public func clearSnooze() {
        snoozedUntil = nil
        policy.clearSnooze()
        lastSuppressionReason = nil
        lastGuardStatus = "Watching sensors"
        if isMicActive || isCameraActive {
            refreshNow(triggerAlertIfNeeded: true)
        }
    }

    public func resetCooldown() {
        policy.resetCooldown()
        lastAlertAt = nil
        lastSuppressionReason = nil
        lastGuardStatus = "Watching sensors"
        if isMicActive || isCameraActive {
            refreshNow(triggerAlertIfNeeded: true)
        }
    }

    public func confirmAlertDelivered(kind: SystemMediaKind, atMs: Int64) {
        policy.recordAlertDelivered(kind: kind, timestampMs: atMs)
        lastAlertAt = Date(timeIntervalSince1970: Double(atMs) / 1000.0)
        mediaLog.info("Confirmed live sensor notification delivery kind=\(kind.rawValue, privacy: .public)")
    }

    public func isSnoozed(now: Date = Date()) -> Bool {
        if let snoozedUntil, now < snoozedUntil { return true }
        return false
    }

    public func simulateMeetingTrigger(kind: SystemMediaKind = .microphoneAndCamera, appName: String = "Zoom") {
        let prev = policy
        policy.resetCooldown()
        policy.clearSnooze()
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let decision = policy.evaluate(
            snapshot: SystemMediaUsageSnapshot(
                micActive: kind == .microphone || kind == .microphoneAndCamera,
                cameraActive: kind == .camera || kind == .microphoneAndCamera,
                activeAppName: appName,
                timestampMs: nowMs
            ),
            config: MediaUsageAlertConfig(notifyOnMicrophone: true, notifyOnCamera: true, cooldownSeconds: 0),
            isVaultRecording: false,
            isLocalMicRecording: false
        )
        policy = prev
        if decision.shouldNotify {
            lastAlertAt = Date()
            lastAlertSummary = decision.title
            onMeetingDetected?(decision)
        }
    }

    private func scheduleDebouncedEvaluation() {
        debounceTask?.cancel()
        let delaySec = preferences.mediaAlertConfig.debounceSeconds
        debounceTask = Task { [weak self] in
            if delaySec > 0 {
                try? await Task.sleep(for: .milliseconds(Int(delaySec * 1000)))
            }
            guard !Task.isCancelled else { return }
            self?.refreshNow(triggerAlertIfNeeded: true)
        }
    }

    private func refreshNow(triggerAlertIfNeeded: Bool) {
        let micDeviceState = Self.queryActiveMicrophoneDevice()
        let micProcessState = Self.queryActiveInputProcess()
        // On macOS 14.2+, use CoreAudio process-level input detection as primary so Sunbo itself
        // and ScreenCaptureKit (`com.apple.replayd`) never cause self-triggers or block Auto-Stop.
        let micActive: Bool
        if #available(macOS 14.2, *) {
            micActive = micProcessState.isActive
        } else {
            micActive = controller.isLocalMacMeetingActive ? false : micDeviceState.isActive
        }
        let camState = Self.queryActiveCameraDevice()
        let nowActive = micActive || camState.isActive
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let meetingCaptureOngoing = controller.isAnyMeetingCaptureOngoing

        isMicActive = micActive
        activeMicDeviceName = micDeviceState.name
        isCameraActive = camState.isActive
        activeCameraDeviceName = camState.name
        detectedAppName = nowActive ? (micProcessState.appName ?? Self.guessActiveMeetingAppName()) : nil

        // Ignore brief CoreAudio/ScreenCaptureKit teardown residue right after stopping a Mac meeting.
        if !meetingCaptureOngoing,
           let endedAt = controller.lastLocalMacMeetingEndedAt,
           Date().timeIntervalSince(endedAt) < 4.0 {
            lastGuardStatus = "Cooldown after meeting stop"
            return
        }

        if triggerAlertIfNeeded && preferences.autoCaptureMeetingOnSensor {
            let suggestedTitle = detectedAppName.map { "\($0) Meeting" } ?? "Meeting Capture"
            let autoAction = autoCapturePolicy.evaluate(
                micActive: micActive,
                cameraActive: camState.isActive,
                notifyOnMic: preferences.notifyOnMicUsage,
                notifyOnCam: preferences.notifyOnCameraUsage,
                autoCaptureEnabled: true,
                isVaultReady: controller.isReady,
                isMeetingOngoing: meetingCaptureOngoing,
                isSnoozed: isSnoozed(),
                nowMs: nowMs,
                stopIdleDelayMs: Int64(max(0, preferences.autoStopIdleSeconds)) * 1000
            )
            isAutoCaptureSessionOwned = autoCapturePolicy.autoStartedActive
            switch autoAction {
            case .startMeeting:
                lastSuppressionReason = nil
                lastGuardStatus = "Auto-started meeting capture"
                lastAlertAt = Date()
                lastAlertSummary = "Auto-Started: \(suggestedTitle)"
                mediaLog.info("Auto-capture start requested title=\(suggestedTitle, privacy: .public)")
                onAutoCaptureStartRequested?(suggestedTitle)
                return
            case .stopMeeting:
                lastSuppressionReason = nil
                lastGuardStatus = "Auto-stopped meeting capture (sensors idle)"
                lastAlertSummary = "Auto-Stopped: sensors idle"
                mediaLog.info("Auto-capture stop requested (sensors idle)")
                onAutoCaptureStopRequested?()
                return
            case .notifyVaultOffline:
                let cooldownMs = Int64(max(60, preferences.mediaCooldownMinutes * 60)) * 1000
                if lastAutoOfflineAlertMs == nil || (nowMs - (lastAutoOfflineAlertMs ?? 0)) >= cooldownMs {
                    lastAutoOfflineAlertMs = nowMs
                    lastGuardStatus = "Vault offline — cannot auto-capture"
                    onAutoCaptureVaultOffline?(suggestedTitle)
                }
                return
            case .none:
                if meetingCaptureOngoing {
                    lastSuppressionReason = "vault_already_recording"
                    lastGuardStatus = "Silent — Meeting capture ongoing"
                    return
                }
            }
        } else if !preferences.autoCaptureMeetingOnSensor {
            autoCapturePolicy.reset()
            isAutoCaptureSessionOwned = false
        }

        if !nowActive {
            policy.recordSensorsIdle(atMs: nowMs)
            lastAutoOfflineAlertMs = nil
            lastSuppressionReason = nil
            lastGuardStatus = isSnoozed() ? "Snoozed" : "Watching sensors"
            return
        }
        guard triggerAlertIfNeeded else { return }

        let snapshot = SystemMediaUsageSnapshot(
            micActive: micActive,
            cameraActive: camState.isActive,
            activeAppName: detectedAppName,
            timestampMs: nowMs
        )
        let decision = policy.evaluate(
            snapshot: snapshot,
            config: preferences.mediaAlertConfig,
            isVaultRecording: meetingCaptureOngoing,
            isLocalMicRecording: controller.iosRecorder.recordingState == .recording,
            commitCooldown: false
        )
        if decision.shouldNotify {
            lastSuppressionReason = nil
            lastGuardStatus = "Alert triggered: \(decision.title)"
            lastAlertAt = Date()
            lastAlertSummary = decision.title
            mediaLog.info("Live sensor trigger: \(decision.title, privacy: .public)")
            onMeetingDetected?(decision)
        } else {
            lastSuppressionReason = decision.suppressionReason
            switch decision.suppressionReason {
            case "vault_already_recording":
                lastGuardStatus = "Silent — Meeting capture ongoing"
            case "local_mic_recording":
                lastGuardStatus = "Silent — Local recording active"
            case "snoozed":
                lastGuardStatus = "Snoozed"
            case "cooldown_active":
                lastGuardStatus = "Cooldown active"
            case "no_enabled_sensor_active":
                lastGuardStatus = "Alert toggle off for active sensor"
            default:
                lastGuardStatus = "Suppressed"
            }
        }
    }

    // MARK: - CoreAudio Listeners

    private func installAudioHardwareListener() {
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDevices,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let block: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
            Task { @MainActor [weak self] in
                guard let self, self.isMonitoring else { return }
                self.rebindAudioDeviceRunningListeners()
                self.scheduleDebouncedEvaluation()
            }
        }
        audioDeviceListListener = block
        AudioObjectAddPropertyListenerBlock(AudioObjectID(kAudioObjectSystemObject), &address, listenerQueue, block)
        if #available(macOS 14.2, *) {
            var procAddr = AudioObjectPropertyAddress(
                mSelector: kAudioHardwarePropertyProcessObjectList,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            let procBlock: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
                Task { @MainActor [weak self] in
                    guard let self, self.isMonitoring else { return }
                    self.scheduleDebouncedEvaluation()
                }
            }
            audioProcessListListener = procBlock
            AudioObjectAddPropertyListenerBlock(AudioObjectID(kAudioObjectSystemObject), &procAddr, listenerQueue, procBlock)
        }
        rebindAudioDeviceRunningListeners()
    }

    private func rebindAudioDeviceRunningListeners() {
        var runningAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyDeviceIsRunningSomewhere,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var inputRunningAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyDeviceIsRunningSomewhere,
            mScope: kAudioObjectPropertyScopeInput,
            mElement: kAudioObjectPropertyElementMain
        )
        for (id, block) in audioRunningListeners {
            AudioObjectRemovePropertyListenerBlock(id, &runningAddr, listenerQueue, block)
        }
        audioRunningListeners.removeAll()
        for (id, block) in audioInputRunningListeners {
            AudioObjectRemovePropertyListenerBlock(id, &inputRunningAddr, listenerQueue, block)
        }
        audioInputRunningListeners.removeAll()

        trackedAudioDeviceIds = Self.fetchAudioInputDeviceIds()
        for devId in trackedAudioDeviceIds {
            let block: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
                Task { @MainActor [weak self] in
                    self?.scheduleDebouncedEvaluation()
                }
            }
            audioRunningListeners[devId] = block
            AudioObjectAddPropertyListenerBlock(devId, &runningAddr, listenerQueue, block)

            let inputBlock: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
                Task { @MainActor [weak self] in
                    self?.scheduleDebouncedEvaluation()
                }
            }
            if AudioObjectAddPropertyListenerBlock(devId, &inputRunningAddr, listenerQueue, inputBlock) == noErr {
                audioInputRunningListeners[devId] = inputBlock
            }
        }
    }

    // MARK: - CoreMediaIO Listeners

    private func installCameraHardwareListener() {
        // Enable Continuity Camera & virtual/screen-capture cameras in CoreMediaIO.
        var allowProp = CMIOObjectPropertyAddress(
            mSelector: CMIOObjectPropertySelector(kCMIOHardwarePropertyAllowScreenCaptureDevices),
            mScope: CMIOObjectPropertyScope(kCMIOObjectPropertyScopeGlobal),
            mElement: CMIOObjectPropertyElement(kCMIOObjectPropertyElementMain)
        )
        var allow: UInt32 = 1
        CMIOObjectSetPropertyData(
            CMIOObjectID(kCMIOObjectSystemObject),
            &allowProp,
            0,
            nil,
            UInt32(MemoryLayout<UInt32>.size),
            &allow
        )

        var address = CMIOObjectPropertyAddress(
            mSelector: CMIOObjectPropertySelector(kCMIOHardwarePropertyDevices),
            mScope: CMIOObjectPropertyScope(kCMIOObjectPropertyScopeGlobal),
            mElement: CMIOObjectPropertyElement(kCMIOObjectPropertyElementMain)
        )
        let block: CMIOObjectPropertyListenerBlock = { [weak self] _, _ in
            Task { @MainActor [weak self] in
                guard let self, self.isMonitoring else { return }
                self.rebindCameraRunningListeners()
                self.scheduleDebouncedEvaluation()
            }
        }
        cameraListListener = block
        CMIOObjectAddPropertyListenerBlock(CMIOObjectID(kCMIOObjectSystemObject), &address, listenerQueue, block)
        rebindCameraRunningListeners()
    }

    private func rebindCameraRunningListeners() {
        var runningAddr = CMIOObjectPropertyAddress(
            mSelector: CMIOObjectPropertySelector(kCMIODevicePropertyDeviceIsRunningSomewhere),
            mScope: CMIOObjectPropertyScope(kCMIOObjectPropertyScopeGlobal),
            mElement: CMIOObjectPropertyElement(kCMIOObjectPropertyElementMain)
        )
        for (id, block) in cameraRunningListeners {
            CMIOObjectRemovePropertyListenerBlock(id, &runningAddr, listenerQueue, block)
        }
        cameraRunningListeners.removeAll()

        trackedCameraIds = Self.fetchCameraDeviceIds()
        for camId in trackedCameraIds {
            let block: CMIOObjectPropertyListenerBlock = { [weak self] _, _ in
                Task { @MainActor [weak self] in
                    self?.scheduleDebouncedEvaluation()
                }
            }
            cameraRunningListeners[camId] = block
            CMIOObjectAddPropertyListenerBlock(camId, &runningAddr, listenerQueue, block)
        }
    }

    private func removeAllListeners() {
        if let block = audioDeviceListListener {
            var addr = AudioObjectPropertyAddress(
                mSelector: kAudioHardwarePropertyDevices,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            AudioObjectRemovePropertyListenerBlock(AudioObjectID(kAudioObjectSystemObject), &addr, listenerQueue, block)
            audioDeviceListListener = nil
        }
        if let block = audioProcessListListener, #available(macOS 14.2, *) {
            var procAddr = AudioObjectPropertyAddress(
                mSelector: kAudioHardwarePropertyProcessObjectList,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            AudioObjectRemovePropertyListenerBlock(AudioObjectID(kAudioObjectSystemObject), &procAddr, listenerQueue, block)
            audioProcessListListener = nil
        }
        var audioRunAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyDeviceIsRunningSomewhere,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        for (id, block) in audioRunningListeners {
            AudioObjectRemovePropertyListenerBlock(id, &audioRunAddr, listenerQueue, block)
        }
        audioRunningListeners.removeAll()
        var audioInputRunAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyDeviceIsRunningSomewhere,
            mScope: kAudioObjectPropertyScopeInput,
            mElement: kAudioObjectPropertyElementMain
        )
        for (id, block) in audioInputRunningListeners {
            AudioObjectRemovePropertyListenerBlock(id, &audioInputRunAddr, listenerQueue, block)
        }
        audioInputRunningListeners.removeAll()

        if let block = cameraListListener {
            var addr = CMIOObjectPropertyAddress(
                mSelector: CMIOObjectPropertySelector(kCMIOHardwarePropertyDevices),
                mScope: CMIOObjectPropertyScope(kCMIOObjectPropertyScopeGlobal),
                mElement: CMIOObjectPropertyElement(kCMIOObjectPropertyElementMain)
            )
            CMIOObjectRemovePropertyListenerBlock(CMIOObjectID(kCMIOObjectSystemObject), &addr, listenerQueue, block)
            cameraListListener = nil
        }
        var camRunAddr = CMIOObjectPropertyAddress(
            mSelector: CMIOObjectPropertySelector(kCMIODevicePropertyDeviceIsRunningSomewhere),
            mScope: CMIOObjectPropertyScope(kCMIOObjectPropertyScopeGlobal),
            mElement: CMIOObjectPropertyElement(kCMIOObjectPropertyElementMain)
        )
        for (id, block) in cameraRunningListeners {
            CMIOObjectRemovePropertyListenerBlock(id, &camRunAddr, listenerQueue, block)
        }
        cameraRunningListeners.removeAll()
    }

    // MARK: - Low-Level HAL Queries

    private static func fetchAudioInputDeviceIds() -> [AudioDeviceID] {
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDevices,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil, &size) == noErr,
              size > 0 else {
            return []
        }
        let count = Int(size) / MemoryLayout<AudioDeviceID>.size
        var allIds = [AudioDeviceID](repeating: 0, count: count)
        guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil, &size, &allIds) == noErr else {
            return []
        }
        return allIds.filter { deviceHasInputStreams($0) }
    }

    private static func deviceHasInputStreams(_ deviceId: AudioDeviceID) -> Bool {
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyStreams,
            mScope: kAudioDevicePropertyScopeInput,
            mElement: kAudioObjectPropertyElementMain
        )
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(deviceId, &addr, 0, nil, &size) == noErr else {
            return false
        }
        return size > 0
    }

    private static func queryActiveMicrophoneDevice() -> (isActive: Bool, name: String?) {
        for devId in fetchAudioInputDeviceIds() {
            var inputRunAddr = AudioObjectPropertyAddress(
                mSelector: kAudioDevicePropertyDeviceIsRunningSomewhere,
                mScope: kAudioObjectPropertyScopeInput,
                mElement: kAudioObjectPropertyElementMain
            )
            var isRunning: UInt32 = 0
            var size = UInt32(MemoryLayout<UInt32>.size)
            let inputStatus = AudioObjectGetPropertyData(devId, &inputRunAddr, 0, nil, &size, &isRunning)
            if inputStatus == noErr {
                if isRunning != 0 {
                    return (true, fetchAudioDeviceName(devId))
                }
                continue
            }
            var globalRunAddr = AudioObjectPropertyAddress(
                mSelector: kAudioDevicePropertyDeviceIsRunningSomewhere,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            size = UInt32(MemoryLayout<UInt32>.size)
            if AudioObjectGetPropertyData(devId, &globalRunAddr, 0, nil, &size, &isRunning) == noErr, isRunning != 0 {
                return (true, fetchAudioDeviceName(devId))
            }
        }
        return (false, nil)
    }

    private static func fetchAudioDeviceName(_ deviceId: AudioDeviceID) -> String? {
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioObjectPropertyName,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var cfName: Unmanaged<CFString>?
        var size = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
        let status = AudioObjectGetPropertyData(deviceId, &addr, 0, nil, &size, &cfName)
        guard status == noErr, let cfName else { return nil }
        return cfName.takeRetainedValue() as String
    }

    private static func fetchCameraDeviceIds() -> [CMIOObjectID] {
        var addr = CMIOObjectPropertyAddress(
            mSelector: CMIOObjectPropertySelector(kCMIOHardwarePropertyDevices),
            mScope: CMIOObjectPropertyScope(kCMIOObjectPropertyScopeGlobal),
            mElement: CMIOObjectPropertyElement(kCMIOObjectPropertyElementMain)
        )
        var size: UInt32 = 0
        var used: UInt32 = 0
        guard CMIOObjectGetPropertyDataSize(CMIOObjectID(kCMIOObjectSystemObject), &addr, 0, nil, &size) == noErr,
              size > 0 else {
            return []
        }
        let count = Int(size) / MemoryLayout<CMIOObjectID>.size
        var ids = [CMIOObjectID](repeating: 0, count: count)
        guard CMIOObjectGetPropertyData(CMIOObjectID(kCMIOObjectSystemObject), &addr, 0, nil, size, &used, &ids) == noErr else {
            return []
        }
        return ids
    }

    private static func queryActiveCameraDevice() -> (isActive: Bool, name: String?) {
        for camId in fetchCameraDeviceIds() {
            var runAddr = CMIOObjectPropertyAddress(
                mSelector: CMIOObjectPropertySelector(kCMIODevicePropertyDeviceIsRunningSomewhere),
                mScope: CMIOObjectPropertyScope(kCMIOObjectPropertyScopeGlobal),
                mElement: CMIOObjectPropertyElement(kCMIOObjectPropertyElementMain)
            )
            var isRunning: UInt32 = 0
            var used: UInt32 = 0
            let size = UInt32(MemoryLayout<UInt32>.size)
            if CMIOObjectGetPropertyData(camId, &runAddr, 0, nil, size, &used, &isRunning) == noErr, isRunning != 0 {
                return (true, fetchCameraDeviceName(camId))
            }
        }
        return (false, nil)
    }

    private static func fetchCameraDeviceName(_ deviceId: CMIOObjectID) -> String? {
        var addr = CMIOObjectPropertyAddress(
            mSelector: CMIOObjectPropertySelector(kCMIOObjectPropertyName),
            mScope: CMIOObjectPropertyScope(kCMIOObjectPropertyScopeGlobal),
            mElement: CMIOObjectPropertyElement(kCMIOObjectPropertyElementMain)
        )
        var cfName: Unmanaged<CFString>?
        var used: UInt32 = 0
        let size = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
        guard CMIOObjectGetPropertyData(deviceId, &addr, 0, nil, size, &used, &cfName) == noErr,
              let cfName else {
            return nil
        }
        return cfName.takeRetainedValue() as String
    }

    private static func queryActiveInputProcess() -> (isActive: Bool, appName: String?) {
        guard #available(macOS 14.2, *) else {
            return (false, nil)
        }
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyProcessObjectList,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil, &size) == noErr,
              size > 0 else {
            return (false, nil)
        }
        let count = Int(size) / MemoryLayout<AudioObjectID>.size
        var procIds = [AudioObjectID](repeating: 0, count: count)
        guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil, &size, &procIds) == noErr else {
            return (false, nil)
        }

        let ownPid = ProcessInfo.processInfo.processIdentifier
        for procId in procIds {
            var inputRunAddr = AudioObjectPropertyAddress(
                mSelector: kAudioProcessPropertyIsRunningInput,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            var isRunningInput: UInt32 = 0
            var runSize = UInt32(MemoryLayout<UInt32>.size)
            guard AudioObjectGetPropertyData(procId, &inputRunAddr, 0, nil, &runSize, &isRunningInput) == noErr,
                  isRunningInput != 0 else {
                continue
            }

            var pidAddr = AudioObjectPropertyAddress(
                mSelector: kAudioProcessPropertyPID,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            var pid: pid_t = 0
            var pidSize = UInt32(MemoryLayout<pid_t>.size)
            _ = AudioObjectGetPropertyData(procId, &pidAddr, 0, nil, &pidSize, &pid)
            if pid == ownPid { continue }

            var bundleAddr = AudioObjectPropertyAddress(
                mSelector: kAudioProcessPropertyBundleID,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            var cfBundle: Unmanaged<CFString>?
            var bundleSize = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
            let bundleId: String? = (AudioObjectGetPropertyData(procId, &bundleAddr, 0, nil, &bundleSize, &cfBundle) == noErr)
                ? (cfBundle?.takeRetainedValue() as String?)
                : nil

            let lowerBundle = bundleId?.lowercased()
            let ownBundle = Bundle.main.bundleIdentifier?.lowercased()
            if let lowerBundle,
               (lowerBundle == ownBundle || ignoredAudioDaemonPrefixes.contains(where: { lowerBundle.hasPrefix($0) })) {
                continue
            }

            let resolvedName = resolveAppName(bundleId: bundleId, pid: pid)
            return (true, resolvedName)
        }
        return (false, nil)
    }

    private static func resolveAppName(bundleId: String?, pid: pid_t) -> String? {
        if let bundleId, !bundleId.isEmpty {
            let lower = bundleId.lowercased()
            if lower.hasPrefix("com.apple.avconferenced") { return "FaceTime" }
            if lower.hasPrefix("com.apple.telephonyutilities") { return "Phone Call" }
            if let match = knownMeetingApps.first(where: { lower == $0.bundleId.lowercased() || lower.hasPrefix($0.bundleId.lowercased() + ".") }) {
                return match.name
            }
            if lower.hasPrefix("com.apple.webkit") { return "Safari" }
            if lower.contains("chrome") { return "Chrome" }
            if lower.contains("brave") { return "Brave" }
            if lower.contains("teams") { return "Microsoft Teams" }
            if lower.contains("zoom") { return "Zoom" }
        }
        if pid > 0, let name = NSRunningApplication(processIdentifier: pid)?.localizedName, !name.isEmpty {
            return name
        }
        return nil
    }

    private static func guessActiveMeetingAppName() -> String? {
        let running = NSWorkspace.shared.runningApplications
        let ownBundle = Bundle.main.bundleIdentifier?.lowercased()
        // Prefer frontmost known meeting app first, then dedicated call apps.
        if let frontApp = NSWorkspace.shared.frontmostApplication,
           let frontId = frontApp.bundleIdentifier {
            let lowerFront = frontId.lowercased()
            if let match = knownMeetingApps.first(where: { lowerFront == $0.bundleId.lowercased() || lowerFront.hasPrefix($0.bundleId.lowercased() + ".") }) {
                return match.name
            }
            if frontApp.activationPolicy == .regular,
               lowerFront != ownBundle,
               !lowerFront.hasPrefix("com.personalai.sunbo"),
               let name = frontApp.localizedName,
               !name.isEmpty {
                return name
            }
        }
        for candidate in knownMeetingApps.prefix(15) {
            if running.contains(where: { $0.bundleIdentifier == candidate.bundleId }) {
                return candidate.name
            }
        }
        return nil
    }
}
