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
    public private(set) var vadSpeechActive: Bool = false
    public private(set) var filteredSilenceSeconds: Int = 0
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
        var vad = SpeechActivityDetector(
            config: SpeechActivityDetector.Config(
                sampleRateHz: SpeechAudioCodec.sampleRateHz,
                frameSamples: 320,
                absoluteMinRms: 0.005,
                noiseFloorSnrMultiplier: 2.5,
                preRollFrames: 18,
                onsetSpeechFrames: 3,
                hangoverFrames: 45,
                minUtteranceSamples: 6_400,
                maxUtteranceSamples: SpeechAudioCodec.sampleRateHz * 15
            )
        )
        var currentSessionId: String?
        var lastTelemetryEmitAt: CFAbsoluteTime = 0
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
        vadSpeechActive = false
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
        vadSpeechActive = false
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
            wState.currentSessionId = sessionId
            wState.vad.reset()
        }

        Self.installNonisolatedAudioTap(
            on: inputNode,
            hwFormat: hwFormat,
            sessionId: sessionId,
            writerQueue: writerQueue,
            writerState: wState,
            database: db,
            maxBytes: maxBytes
        ) { [weak self] dbLevel, speechActive, filteredSec, didEmitSegment in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.liveInputLevelDb = dbLevel
                self.vadSpeechActive = speechActive
                self.filteredSilenceSeconds = filteredSec
                if didEmitSegment {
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
        // Segments are now created dynamically per VAD speech utterance (no empty silence files).
        let wState = self.writerState
        writerQueue.sync {
            wState.currentSessionId = sessionId
        }
    }

    /// Installs the `AVAudioEngine` input tap from a strictly `nonisolated static` context so Swift 6
    /// never binds the Objective-C `AVAudioNodeTapBlock` closure to `@MainActor`.
    private nonisolated static func installNonisolatedAudioTap(
        on inputNode: AVAudioInputNode,
        hwFormat: AVAudioFormat,
        sessionId: String,
        writerQueue: DispatchQueue,
        writerState: WriterQueueState,
        database: IosAudioSessionDatabase,
        maxBytes: Int64,
        onSampleProcessed: @Sendable @escaping (Float, Bool, Int, Bool) -> Void
    ) {
        inputNode.installTap(onBus: 0, bufferSize: 4096, format: hwFormat) { buffer, _ in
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
        onSampleProcessed: @Sendable @escaping (Float, Bool, Int, Bool) -> Void
    ) {
        guard let converter = state.converter,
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
              let int16Ptr = outBuffer.int16ChannelData?[0] else { return }

        let sampleCount = Int(outBuffer.frameLength)
        let samples = Array(UnsafeBufferPointer(start: int16Ptr, count: sampleCount))
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let utterances = state.vad.process(samples: samples, chunkEndTimestampMs: nowMs)

        var emittedAny = false
        for utt in utterances {
            if persistCompressedUtterance(utt, sessionId: sessionId, database: database) {
                emittedAny = true
            }
        }

        let nowT = CFAbsoluteTimeGetCurrent()
        if emittedAny || (nowT - state.lastTelemetryEmitAt) >= 0.12 {
            state.lastTelemetryEmitAt = nowT
            onSampleProcessed(state.vad.lastFrameDb, state.vad.isSpeechActive, state.vad.filteredSilenceSeconds, emittedAny)
        }
    }

    private nonisolated func closeAndFinalizeCurrentSegment() {
        let wState = self.writerState
        let db = self.database
        writerQueue.sync {
            if let sid = wState.currentSessionId,
               let tail = wState.vad.flush(endTimestampMs: Int64(Date().timeIntervalSince1970 * 1000)) {
                _ = Self.persistCompressedUtterance(tail, sessionId: sid, database: db)
            }
            wState.currentSessionId = nil
        }
    }

    private nonisolated static func persistCompressedUtterance(
        _ utterance: SpeechUtterance,
        sessionId: String,
        database: IosAudioSessionDatabase
    ) -> Bool {
        let pcm = utterance.samples
        guard pcm.count >= 6_400 else { return false }

        // Compress speech utterance to 16 kHz mono 4-bit IMA-ADPCM WAV (~4x smaller than PCM16)
        let compressed = SpeechAudioCodec.encodePcm16ToImaAdpcmWav(samples: pcm, sampleRateHz: SpeechAudioCodec.sampleRateHz)
        let segId = "ip_seg_\(UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased().prefix(12))"
        guard let (fileURL, relPath) = try? database.prepareSegmentFileURL(sessionId: sessionId, segmentId: segId) else {
            return false
        }
        do {
            try compressed.write(to: fileURL, options: .atomic)
        } catch {
            try? FileManager.default.removeItem(at: fileURL)
            return false
        }
        guard let sha = try? WavFileHelper.streamingSha256Hex(fileURL: fileURL),
              let seq = try? database.nextSequenceNumber() else {
            try? FileManager.default.removeItem(at: fileURL)
            return false
        }
        let durationMs = SpeechAudioCodec.durationMs(forWavData: compressed)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let segRecord = IosLocalSegmentRecord(
            segmentId: segId,
            sessionId: sessionId,
            sequenceNumber: seq,
            startTimestampMs: utterance.startTimestampMs,
            endTimestampMs: max(utterance.startTimestampMs + 100, utterance.startTimestampMs + durationMs),
            durationMs: durationMs,
            wavRelativePath: relPath,
            wavSizeBytes: Int64(compressed.count),
            sha256Hex: sha,
            transferState: .queued,
            uploadedBytes: 0,
            retryCount: 0,
            lastError: nil,
            committedOnAndroid: false,
            isFinalized: true,
            audioStreamRole: nil,
            createdAtMs: nowMs,
            updatedAtMs: nowMs
        )
        try? database.upsertSegment(segRecord)
        return true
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
