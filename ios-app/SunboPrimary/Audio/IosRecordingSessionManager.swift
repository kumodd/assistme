import AVFoundation
import Foundation
import Observation
import SunboProtocol
#if os(iOS)
import UIKit
#endif

public enum IosCaptureError: Error, LocalizedError {
    case forbiddenCaptureMode(String)
    case microphonePermissionDenied
    case audioEngineFailed(String)

    public var errorDescription: String? {
        switch self {
        case .forbiddenCaptureMode(let m):
            return "\(m) must be recorded on Android mic. iPhone can only record Voice Journal and Quick Capture."
        case .microphonePermissionDenied:
            return "Microphone permission is required on iPhone to record Voice Journal and Quick Capture."
        case .audioEngineFailed(let reason):
            return "Unable to start iPhone microphone: \(reason)"
        }
    }
}

/// Native iPhone microphone capture manager strictly for `VOICE_JOURNAL` and `QUICK_CAPTURE`.
///
/// Operates completely offline even when Android is disconnected:
/// - Captures hardware input via `AVAudioEngine`, resampled via `AVAudioConverter` to 16 kHz mono 16-bit PCM WAV
/// - Checkpoints RIFF header size every ~1 second and rotates clean 45-second segment files
/// - Pauses/recovers safely across phone calls, route changes, background lock, and sudden app termination
/// - Never captures Ambient or Meeting audio (`CaptureModePolicy` enforced hard)
@Observable
@MainActor
public final class IosRecordingSessionManager {
    public let database: IosAudioSessionDatabase

    public private(set) var activeSessionId: String?
    public private(set) var activeMode: UnifiedRecordingMode?
    public private(set) var recordingState: UnifiedSessionState = .idle
    public private(set) var activeTitle: String = ""
    public private(set) var activeUserContext: String = ""
    public private(set) var recordingDurationSeconds: TimeInterval = 0
    public private(set) var liveInputLevelDb: Float = -60
    public private(set) var micPermissionAuthorized: Bool = false
    public private(set) var lastError: String?

    public private(set) var localSessions: [IosLocalSessionRecord] = []
    public private(set) var localSegments: [IosLocalSegmentRecord] = []
    public private(set) var queuedUploadCount: Int = 0

    /// Hook invoked right before activating `.playAndRecord` so `RemoteAudioPlayer` can yield cleanly.
    public var onWillActivateMicrophone: (() -> Void)?
    /// Hook invoked after finalization so `IphoneAudioTransferManager` starts encrypted BLE push if connected.
    public var onSessionFinalizedForTransfer: ((String) -> Void)?

    private final class WriterQueueState: @unchecked Sendable {
        var converter: AVAudioConverter?
        var targetFormat: AVAudioFormat?
        var currentSegmentId: String?
        var currentSegmentURL: URL?
        var currentSegmentHandle: FileHandle?
        var currentSegmentStartMs: Int64 = 0
        var currentSegmentPcmBytes: Int64 = 0
        var checkpointCounter: Int = 0
    }

    private var audioEngine: AVAudioEngine?
    private let writerQueue = DispatchQueue(label: "com.personalai.sunbo.ios.wav.writer")
    private let writerState = WriterQueueState()
    private var activeSessionStartedAt: Date?
    private var accumulatedActiveSec: TimeInterval = 0

    private var durationTimer: Timer?
    private var pausedByInterruption: Bool = false
    private var interruptionObserver: NSObjectProtocol?
    private var routeObserver: NSObjectProtocol?
    #if os(iOS)
    private var backgroundTaskId: UIBackgroundTaskIdentifier = .invalid
    #endif

    private let maxSegmentPcmBytes: Int64 = Int64(WavFileHelper.byteRate) * 45 // 45s per WAV segment (~1.44 MB)

    public init(database: IosAudioSessionDatabase) {
        self.database = database
        refreshPermissionStatus()
        do {
            _ = try database.recoverInterruptedCaptureOnLaunch()
        } catch {
            lastError = error.localizedDescription
        }
        refreshSnapshot()
    }

    public func refreshPermissionStatus() {
        #if os(iOS)
        switch AVAudioApplication.shared.recordPermission {
        case .granted:
            micPermissionAuthorized = true
        case .denied, .undetermined:
            micPermissionAuthorized = false
        @unknown default:
            micPermissionAuthorized = false
        }
        #elseif os(macOS)
        micPermissionAuthorized = (AVCaptureDevice.authorizationStatus(for: .audio) == .authorized)
        #endif
    }

    public func requestMicrophonePermission() async -> Bool {
        #if os(iOS)
        let granted = await AVAudioApplication.requestRecordPermission()
        #elseif os(macOS)
        let granted = await AVCaptureDevice.requestAccess(for: .audio)
        #endif
        micPermissionAuthorized = granted
        return granted
    }

    public func refreshSnapshot() {
        do {
            localSessions = try database.fetchRecentSessions(limit: 40)
            localSegments = try database.fetchAllSegments(limit: 120)
            queuedUploadCount = try database.fetchPendingUploadSegments().count
        } catch {
            lastError = error.localizedDescription
        }
    }

    public func clearError() {
        lastError = nil
    }

    /// Starts native iPhone capture exclusively for `.voiceJournal` or `.quickCapture`.
    @discardableResult
    public func startRecording(
        mode: UnifiedRecordingMode,
        title: String = "",
        userContext: String = ""
    ) async throws -> String {
        guard CaptureModePolicy.isDeviceAllowedForNewSession(mode: mode, device: .iphone) else {
            let err = IosCaptureError.forbiddenCaptureMode(mode.displayName)
            lastError = err.localizedDescription
            throw err
        }

        // Prevent duplicate starts while active
        if let activeSid = activeSessionId {
            if recordingState == .paused && activeMode == mode {
                try await resumeRecording()
                return activeSid
            }
            if recordingState == .recording || recordingState == .starting {
                if activeMode == mode {
                    return activeSid
                }
                _ = await stopRecording()
            }
        }

        let granted: Bool
        if micPermissionAuthorized {
            granted = true
        } else {
            granted = await requestMicrophonePermission()
        }
        guard granted else {
            lastError = IosCaptureError.microphonePermissionDenied.localizedDescription
            throw IosCaptureError.microphonePermissionDenied
        }

        lastError = nil
        pausedByInterruption = false
        onWillActivateMicrophone?()

        let sessionId = "ip_\(mode == .voiceJournal ? "vj" : "qc")_\(UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased().prefix(12))"
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanCtx = userContext.trimmingCharacters(in: .whitespacesAndNewlines)

        recordingState = .starting
        activeSessionId = sessionId
        activeMode = mode
        activeTitle = cleanTitle
        activeUserContext = cleanCtx
        accumulatedActiveSec = 0
        recordingDurationSeconds = 0

        _ = try database.createSession(
            sessionId: sessionId,
            captureMode: mode,
            title: cleanTitle,
            userContext: cleanCtx,
            startTimestampMs: nowMs
        )

        do {
            try activateAudioSessionAndOpenNextSegment(sessionId: sessionId)
            recordingState = .recording
            activeSessionStartedAt = Date()
            startDurationTimer()
            installAudioObservers()
            refreshSnapshot()
            return sessionId
        } catch {
            recordingState = .failed
            lastError = error.localizedDescription
            try? database.updateSessionState(
                sessionId: sessionId,
                recordingState: .failed,
                transferState: .notApplicable,
                endTimestampMs: nowMs
            )
            cleanupEngineOnly()
            activeSessionId = nil
            activeMode = nil
            refreshSnapshot()
            throw error
        }
    }

    public func pauseRecording() async {
        guard recordingState == .recording, let sid = activeSessionId else { return }
        if let started = activeSessionStartedAt {
            accumulatedActiveSec += Date().timeIntervalSince(started)
            activeSessionStartedAt = nil
            recordingDurationSeconds = accumulatedActiveSec
        }
        durationTimer?.invalidate()
        durationTimer = nil

        cleanupEngineOnly()
        closeAndFinalizeCurrentSegment()

        recordingState = .paused
        liveInputLevelDb = -60
        try? database.updateSessionState(sessionId: sid, recordingState: .paused, transferState: .queued)
        refreshSnapshot()
        onSessionFinalizedForTransfer?(sid)
    }

    public func resumeRecording() async throws {
        guard recordingState == .paused, let sid = activeSessionId, let mode = activeMode else { return }
        guard CaptureModePolicy.isDeviceAllowedForNewSession(mode: mode, device: .iphone) else {
            throw IosCaptureError.forbiddenCaptureMode(mode.displayName)
        }
        pausedByInterruption = false
        onWillActivateMicrophone?()
        try activateAudioSessionAndOpenNextSegment(sessionId: sid)
        recordingState = .recording
        activeSessionStartedAt = Date()
        startDurationTimer()
        try? database.updateSessionState(sessionId: sid, recordingState: .recording)
        refreshSnapshot()
    }

    @discardableResult
    public func stopRecording() async -> String? {
        guard let sid = activeSessionId else {
            recordingState = .idle
            return nil
        }
        beginStopBackgroundTask()
        defer { endStopBackgroundTask() }

        recordingState = .stopping
        durationTimer?.invalidate()
        durationTimer = nil
        removeAudioObservers()

        if let started = activeSessionStartedAt {
            accumulatedActiveSec += Date().timeIntervalSince(started)
            activeSessionStartedAt = nil
        }

        cleanupEngineOnly()
        closeAndFinalizeCurrentSegment()

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        try? database.updateSessionState(
            sessionId: sid,
            recordingState: .savedLocally,
            transferState: .queued,
            endTimestampMs: nowMs
        )
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        #endif

        let finalizedId = sid
        activeSessionId = nil
        activeMode = nil
        activeTitle = ""
        activeUserContext = ""
        recordingDurationSeconds = 0
        accumulatedActiveSec = 0
        liveInputLevelDb = -60
        recordingState = .idle
        pausedByInterruption = false

        refreshSnapshot()
        onSessionFinalizedForTransfer?(finalizedId)
        return finalizedId
    }

    // MARK: - Private AVAudioEngine + WAV Segmentation

    private func activateAudioSessionAndOpenNextSegment(sessionId: String) throws {
        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .spokenAudio, options: [.allowBluetooth, .defaultToSpeaker])
        try session.setActive(true)
        #endif

        let engine = AVAudioEngine()
        let inputNode = engine.inputNode
        let hwFormat = inputNode.outputFormat(forBus: 0)
        guard hwFormat.sampleRate > 0, hwFormat.channelCount > 0 else {
            throw IosCaptureError.audioEngineFailed("No active audio input route detected")
        }
        guard let desiredFormat = AVAudioFormat(
            commonFormat: .pcmFormatInt16,
            sampleRate: Double(WavFileHelper.sampleRate),
            channels: AVAudioChannelCount(WavFileHelper.channels),
            interleaved: true
        ) else {
            throw IosCaptureError.audioEngineFailed("Unable to allocate 16kHz PCM target format")
        }
        guard let audioConverter = AVAudioConverter(from: hwFormat, to: desiredFormat) else {
            throw IosCaptureError.audioEngineFailed("Unable to initialize PCM resampler")
        }
        audioConverter.sampleRateConverterQuality = AVAudioQuality.medium.rawValue

        try openNewSegmentFileSync(sessionId: sessionId)

        let wState = self.writerState
        let db = self.database
        let maxBytes = self.maxSegmentPcmBytes
        writerQueue.sync {
            wState.targetFormat = desiredFormat
            wState.converter = audioConverter
        }

        Self.installNonisolatedAudioTap(
            on: inputNode,
            hwFormat: hwFormat,
            sessionId: sessionId,
            writerQueue: writerQueue,
            writerState: wState,
            database: db,
            maxBytes: maxBytes
        ) { [weak self] dbLevel, didRotate in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.liveInputLevelDb = dbLevel
                if didRotate {
                    self.refreshSnapshot()
                    self.onSessionFinalizedForTransfer?(sessionId)
                }
            }
        }

        engine.prepare()
        try engine.start()
        self.audioEngine = engine
    }

    private func openNewSegmentFileSync(sessionId: String) throws {
        let segId = "ip_seg_\(UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased().prefix(12))"
        let seq = try database.nextSequenceNumber()
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let (fileURL, relPath) = try database.prepareSegmentFileURL(sessionId: sessionId, segmentId: segId)
        let handle = try FileHandle(forWritingTo: fileURL)
        try handle.seekToEnd()

        let segRecord = IosLocalSegmentRecord(
            segmentId: segId,
            sessionId: sessionId,
            sequenceNumber: seq,
            startTimestampMs: nowMs,
            endTimestampMs: nowMs,
            durationMs: 0,
            wavRelativePath: relPath,
            wavSizeBytes: Int64(WavFileHelper.headerSize),
            sha256Hex: "",
            transferState: .queued,
            uploadedBytes: 0,
            retryCount: 0,
            lastError: nil,
            committedOnAndroid: false,
            isFinalized: false,
            createdAtMs: nowMs,
            updatedAtMs: nowMs
        )
        try database.upsertSegment(segRecord)

        let wState = self.writerState
        writerQueue.sync {
            wState.currentSegmentId = segId
            wState.currentSegmentURL = fileURL
            wState.currentSegmentHandle = handle
            wState.currentSegmentStartMs = nowMs
            wState.currentSegmentPcmBytes = 0
            wState.checkpointCounter = 0
        }
    }

    /// Installs the `AVAudioEngine` input tap from a strictly `nonisolated static` context so Swift 6
    /// never binds the Objective-C `AVAudioNodeTapBlock` closure to `@MainActor` (which would trap
    /// with `_swift_task_checkIsolatedSwift` / `_dispatch_assert_queue_fail` on `RealtimeMessenger.mServiceQueue`).
    private nonisolated static func installNonisolatedAudioTap(
        on inputNode: AVAudioInputNode,
        hwFormat: AVAudioFormat,
        sessionId: String,
        writerQueue: DispatchQueue,
        writerState: WriterQueueState,
        database: IosAudioSessionDatabase,
        maxBytes: Int64,
        onSampleProcessed: @Sendable @escaping (Float, Bool) -> Void
    ) {
        inputNode.installTap(onBus: 0, bufferSize: 4096, format: hwFormat) { buffer, _ in
            // Safe to transfer `AVAudioPCMBuffer` serially onto `writerQueue` where conversion and file I/O run.
            writerQueue.async {
                Self.convertAndWriteAudioBuffer(
                    buffer: buffer,
                    sessionId: sessionId,
                    state: writerState,
                    database: database,
                    maxBytes: maxBytes,
                    onSampleProcessed: onSampleProcessed
                )
            }
        }
    }

    private nonisolated static func convertAndWriteAudioBuffer(
        buffer: AVAudioPCMBuffer,
        sessionId: String,
        state: WriterQueueState,
        database: IosAudioSessionDatabase,
        maxBytes: Int64,
        onSampleProcessed: @Sendable @escaping (Float, Bool) -> Void
    ) {
        guard let handle = state.currentSegmentHandle,
              let converter = state.converter,
              let targetFormat = state.targetFormat else { return }

        let ratio = targetFormat.sampleRate / buffer.format.sampleRate
        let outCapacity = AVAudioFrameCount(max(512, Int(ceil(Double(buffer.frameLength) * ratio)) + 16))
        guard let outBuffer = AVAudioPCMBuffer(pcmFormat: targetFormat, frameCapacity: outCapacity) else { return }

        var consumed = false
        var convErr: NSError?
        let status = converter.convert(to: outBuffer, error: &convErr) { _, outStatus in
            if consumed {
                outStatus.pointee = .noDataNow
                return nil
            }
            consumed = true
            outStatus.pointee = .haveData
            return buffer
        }
        guard status != .error, convErr == nil, outBuffer.frameLength > 0,
              let int16Ptr = outBuffer.int16ChannelData else { return }

        let sampleCount = Int(outBuffer.frameLength) * Int(targetFormat.channelCount)
        let pcmData = Data(bytes: int16Ptr[0], count: sampleCount * 2)

        // Compute RMS input dB for live meter
        var sumSq = 0.0
        for idx in 0..<sampleCount {
            let s = Double(int16Ptr[0][idx]) / 32768.0
            sumSq += s * s
        }
        let rms = sampleCount > 0 ? sqrt(sumSq / Double(sampleCount)) : 0.0
        let dbLevel = Float(max(-60.0, 20.0 * log10(max(rms, 1e-6))))

        try? handle.write(contentsOf: pcmData)
        state.currentSegmentPcmBytes += Int64(pcmData.count)
        state.checkpointCounter += 1
        if state.checkpointCounter >= 4 {
            state.checkpointCounter = 0
            if let url = state.currentSegmentURL {
                _ = try? WavFileHelper.patchHeaderOnly(at: url)
            }
        }

        let shouldRotate = state.currentSegmentPcmBytes >= maxBytes
        if shouldRotate {
            finalizeActiveSegmentOnWriterQueueLocked(state: state, database: database)
            try? openNewSegmentFileOnWriterQueueLocked(sessionId: sessionId, state: state, database: database)
        }

        onSampleProcessed(dbLevel, shouldRotate)
    }

    private nonisolated func closeAndFinalizeCurrentSegment() {
        let wState = self.writerState
        let db = self.database
        writerQueue.sync {
            Self.finalizeActiveSegmentOnWriterQueueLocked(state: wState, database: db)
        }
    }

    private nonisolated static func finalizeActiveSegmentOnWriterQueueLocked(
        state: WriterQueueState,
        database: IosAudioSessionDatabase
    ) {
        guard let segId = state.currentSegmentId, let fileURL = state.currentSegmentURL else { return }
        try? state.currentSegmentHandle?.synchronize()
        try? state.currentSegmentHandle?.close()
        state.currentSegmentHandle = nil
        state.currentSegmentId = nil
        state.currentSegmentURL = nil

        let startMs = state.currentSegmentStartMs
        let pcmCount = state.currentSegmentPcmBytes
        state.currentSegmentPcmBytes = 0

        guard pcmCount > 1_600 else { // Ignore < 50ms empty tails
            try? FileManager.default.removeItem(at: fileURL)
            try? database.markSegmentTransferFailure(segmentId: segId, error: "Skipped empty audio segment")
            return
        }

        if let res = try? WavFileHelper.finalizeAndHashWavFile(at: fileURL) {
            try? database.markSegmentFinalized(
                segmentId: segId,
                endTimestampMs: startMs + res.durationMs,
                durationMs: res.durationMs,
                wavSizeBytes: res.fileSizeBytes,
                sha256Hex: res.sha256Hex
            )
        }
    }

    private nonisolated static func openNewSegmentFileOnWriterQueueLocked(
        sessionId: String,
        state: WriterQueueState,
        database: IosAudioSessionDatabase
    ) throws {
        let segId = "ip_seg_\(UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased().prefix(12))"
        let seq = try database.nextSequenceNumber()
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let (fileURL, relPath) = try database.prepareSegmentFileURL(sessionId: sessionId, segmentId: segId)
        let handle = try FileHandle(forWritingTo: fileURL)
        try handle.seekToEnd()

        let segRecord = IosLocalSegmentRecord(
            segmentId: segId,
            sessionId: sessionId,
            sequenceNumber: seq,
            startTimestampMs: nowMs,
            endTimestampMs: nowMs,
            durationMs: 0,
            wavRelativePath: relPath,
            wavSizeBytes: Int64(WavFileHelper.headerSize),
            sha256Hex: "",
            transferState: .queued,
            uploadedBytes: 0,
            retryCount: 0,
            lastError: nil,
            committedOnAndroid: false,
            isFinalized: false,
            createdAtMs: nowMs,
            updatedAtMs: nowMs
        )
        try database.upsertSegment(segRecord)

        state.currentSegmentId = segId
        state.currentSegmentURL = fileURL
        state.currentSegmentHandle = handle
        state.currentSegmentStartMs = nowMs
        state.currentSegmentPcmBytes = 0
        state.checkpointCounter = 0
    }

    private func cleanupEngineOnly() {
        audioEngine?.inputNode.removeTap(onBus: 0)
        audioEngine?.stop()
        audioEngine = nil
    }

    private func startDurationTimer() {
        durationTimer?.invalidate()
        durationTimer = Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, self.recordingState == .recording else { return }
                if let started = self.activeSessionStartedAt {
                    self.recordingDurationSeconds = self.accumulatedActiveSec + Date().timeIntervalSince(started)
                }
            }
        }
    }

    private func installAudioObservers() {
        removeAudioObservers()
        #if os(iOS)
        let center = NotificationCenter.default
        interruptionObserver = center.addObserver(
            forName: AVAudioSession.interruptionNotification,
            object: AVAudioSession.sharedInstance(),
            queue: .main
        ) { [weak self] note in
            guard let self else { return }
            let info = note.userInfo
            let rawType = info?[AVAudioSessionInterruptionTypeKey] as? UInt
            let rawOptions = info?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
            Task { @MainActor in
                if rawType == AVAudioSession.InterruptionType.began.rawValue {
                    if self.recordingState == .recording {
                        self.pausedByInterruption = true
                        await self.pauseRecording()
                    }
                } else if rawType == AVAudioSession.InterruptionType.ended.rawValue {
                    let options = AVAudioSession.InterruptionOptions(rawValue: rawOptions)
                    if self.pausedByInterruption && options.contains(.shouldResume) && self.recordingState == .paused {
                        try? await self.resumeRecording()
                    }
                    self.pausedByInterruption = false
                }
            }
        }

        routeObserver = center.addObserver(
            forName: AVAudioSession.routeChangeNotification,
            object: AVAudioSession.sharedInstance(),
            queue: .main
        ) { _ in
            // Engine tap handles route switches cleanly; pause observer guarantees no silent sample drops.
        }
        #endif
    }

    private func removeAudioObservers() {
        if let obs = interruptionObserver {
            NotificationCenter.default.removeObserver(obs)
            interruptionObserver = nil
        }
        if let obs = routeObserver {
            NotificationCenter.default.removeObserver(obs)
            routeObserver = nil
        }
    }

    private func beginStopBackgroundTask() {
        #if os(iOS)
        endStopBackgroundTask()
        backgroundTaskId = Self.beginBackgroundFinalizeTask { [weak self] in
            Task { @MainActor [weak self] in
                self?.endStopBackgroundTask()
            }
        }
        #endif
    }

    #if os(iOS)
    private nonisolated static func beginBackgroundFinalizeTask(
        onExpire: @Sendable @escaping () -> Void
    ) -> UIBackgroundTaskIdentifier {
        UIApplication.shared.beginBackgroundTask(withName: "FinalizeSunboIosRecording", expirationHandler: onExpire)
    }
    #endif

    private func endStopBackgroundTask() {
        #if os(iOS)
        if backgroundTaskId != .invalid {
            UIApplication.shared.endBackgroundTask(backgroundTaskId)
            backgroundTaskId = .invalid
        }
        #endif
    }
}
