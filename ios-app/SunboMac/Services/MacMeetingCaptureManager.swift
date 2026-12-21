import AppKit
import AVFoundation
import CoreGraphics
import CoreMedia
import Foundation
import Observation
import os
import ScreenCaptureKit
import SunboProtocol

public enum MacCapturePermissionState: String, Sendable, Equatable {
    case authorized
    case notDetermined
    case denied
}

/// Native macOS dual-stream Meeting capture manager powered by ScreenCaptureKit.
///
/// Exclusively handles **Meeting Mode** on macOS:
/// - Captures **Microphone** and **System Audio** simultaneously as two strictly separate tracks
///   (`audioStreamRole = "MIC"` and `audioStreamRole = "SYSTEM"`).
/// - On macOS 15.0+, uses `SCStream` with `capturesAudio = true` AND `captureMicrophone = true`.
/// - On macOS 14.x, uses `SCStream` for System Audio alongside a separate `AVAudioEngine` mic tap.
/// - Normalizes each stream independently to 16 kHz mono 16-bit PCM WAV, rotates 30s chunks,
///   persists into `IosAudioSessionDatabase` (with SHA-256), and uploads over encrypted BLE L2CAP/GATT
///   into the existing Sovereign Vault transcription, diarization, and LLM insights pipeline.
/// - **Ambient Mode is never handled here** and remains 100% on Sovereign Vault.
@Observable
@MainActor
public final class MacMeetingCaptureManager {
    public private(set) var isCapturing: Bool = false
    public private(set) var isStarting: Bool = false
    public private(set) var lastStoppedAt: Date?
    public private(set) var activeSessionId: String?
    public private(set) var activeTitle: String = ""
    public private(set) var recordingDurationSeconds: TimeInterval = 0
    public private(set) var micLevelDb: Float = -60
    public private(set) var systemAudioLevelDb: Float = -60
    public private(set) var micSpeechActive: Bool = false
    public private(set) var systemSpeechActive: Bool = false
    public private(set) var filteredSilenceSeconds: Int = 0
    public private(set) var micSegmentsQueued: Int = 0
    public private(set) var systemSegmentsQueued: Int = 0
    public private(set) var isCapturingMicStream: Bool = false
    public private(set) var isCapturingSystemStream: Bool = false
    public private(set) var micPermission: MacCapturePermissionState = .notDetermined
    public private(set) var systemAudioPermission: MacCapturePermissionState = .notDetermined
    public private(set) var lastError: String?
    public private(set) var permissionActionNeeded: String?

    public var hasAllPermissions: Bool {
        micPermission == .authorized && systemAudioPermission == .authorized
    }

    private let logger = Logger(subsystem: "com.personalai.sunbo", category: "MacMeetingCapture")
    private let database: IosAudioSessionDatabase
    private let transferManager: IphoneAudioTransferManager
    private let controller: RemoteSovereignController

    private var scStream: SCStream?
    private var streamProxy: ScreenCaptureStreamProxy?
    private var fallbackMicEngine: AVAudioEngine?
    private var micTrack: StreamWavTrackWriter?
    private var systemTrack: StreamWavTrackWriter?
    private let micQueue = DispatchQueue(label: "com.personalai.sunbo.mac.track.mic", qos: .userInitiated)
    private let systemQueue = DispatchQueue(label: "com.personalai.sunbo.mac.track.system", qos: .userInitiated)

    private var micSilenceFilteredSec: Int = 0
    private var sysSilenceFilteredSec: Int = 0
    private var sessionStartedAt: Date?
    private var durationTimer: Timer?
    private var hasAttemptedScreenPermissionRequest: Bool = false
    private var isStopping: Bool = false

    public init(
        database: IosAudioSessionDatabase,
        transferManager: IphoneAudioTransferManager,
        controller: RemoteSovereignController
    ) {
        self.database = database
        self.transferManager = transferManager
        self.controller = controller
        refreshPermissionStatuses()
    }

    // MARK: - Permissions

    public func refreshPermissionStatuses() {
        switch AVCaptureDevice.authorizationStatus(for: .audio) {
        case .authorized:
            micPermission = .authorized
        case .notDetermined:
            micPermission = .notDetermined
        case .denied, .restricted:
            micPermission = .denied
        @unknown default:
            micPermission = .denied
        }

        if CGPreflightScreenCaptureAccess() {
            systemAudioPermission = .authorized
        } else {
            systemAudioPermission = hasAttemptedScreenPermissionRequest ? .denied : .notDetermined
        }
    }

    public func requestMicrophonePermission() async -> Bool {
        let status = AVCaptureDevice.authorizationStatus(for: .audio)
        if status == .authorized {
            micPermission = .authorized
            return true
        }
        if status == .denied || status == .restricted {
            micPermission = .denied
            return false
        }
        let granted = await AVCaptureDevice.requestAccess(for: .audio)
        micPermission = granted ? .authorized : .denied
        return granted
    }

    public func requestSystemAudioPermission() async -> Bool {
        hasAttemptedScreenPermissionRequest = true
        if !CGPreflightScreenCaptureAccess() {
            _ = CGRequestScreenCaptureAccess()
        }
        do {
            _ = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: false)
            systemAudioPermission = .authorized
            return true
        } catch {
            logger.error("ScreenCaptureKit permission check failed: \(error.localizedDescription, privacy: .public)")
            systemAudioPermission = .denied
            return false
        }
    }

    public func openMicrophoneSystemSettings() {
        if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Microphone") {
            NSWorkspace.shared.open(url)
        }
    }

    public func openSystemAudioSystemSettings() {
        if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture") {
            NSWorkspace.shared.open(url)
        }
    }

    public func clearError() {
        lastError = nil
        permissionActionNeeded = nil
    }

    // MARK: - Meeting Lifecycle (Strictly Meeting Mode Only)

    @discardableResult
    public func startMeeting(title: String = "") async -> Bool {
        guard !isCapturing && !isStarting && !isStopping else { return isCapturing }
        isStarting = true
        controller.isLocalMacMeetingActive = true
        defer {
            isStarting = false
            if !isCapturing {
                controller.isLocalMacMeetingActive = false
            }
        }
        lastError = nil
        permissionActionNeeded = nil

        // 1. Verify / request BOTH Microphone and System Audio permissions
        let micOk = await requestMicrophonePermission()
        guard micOk else {
            lastError = "Microphone permission is required for macOS Meeting capture."
            permissionActionNeeded = "MIC"
            controller.showNotice("Enable Microphone access for Sunbo in System Settings to record meetings.")
            return false
        }

        let sysOk = await requestSystemAudioPermission()
        guard sysOk else {
            lastError = "Screen & System Audio permission is required to capture meeting audio on macOS."
            permissionActionNeeded = "SYSTEM"
            controller.showNotice("Enable Screen & System Audio Recording for Sunbo in System Settings, then try again.")
            return false
        }

        // 2. Fetch display for ScreenCaptureKit content filter
        let display: SCDisplay
        do {
            let content = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: false)
            guard let firstDisplay = content.displays.first else {
                lastError = "No active display found for ScreenCaptureKit audio capture."
                return false
            }
            display = firstDisplay
        } catch {
            lastError = "Unable to access ScreenCaptureKit: \(error.localizedDescription)"
            permissionActionNeeded = "SYSTEM"
            return false
        }

        // 3. Create macOS Meeting session in local persistent queue (prefixed `mac_`)
        let sessionId = "mac_mtg_\(UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased().prefix(12))"
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)

        do {
            _ = try database.createSession(
                sessionId: sessionId,
                captureMode: .meeting,
                title: cleanTitle,
                userContext: "macOS ScreenCaptureKit (Mic + System Audio)",
                startTimestampMs: nowMs
            )
        } catch {
            lastError = "Failed creating local meeting queue: \(error.localizedDescription)"
            return false
        }

        // 4. Create two strictly separate WAV track writers (MIC and SYSTEM)
        let onSegReady: @Sendable (String) -> Void = { [weak self] role in
            Task { @MainActor [weak self] in
                guard let self else { return }
                if role == "MIC" {
                    self.micSegmentsQueued += 1
                } else {
                    self.systemSegmentsQueued += 1
                }
                self.transferManager.triggerUploadDrain()
            }
        }
        let micWriter = StreamWavTrackWriter(
            sessionId: sessionId,
            role: "MIC",
            filePrefix: "mac_mic",
            database: database,
            onTelemetryUpdate: { [weak self] db, speechActive, filteredSec in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    self.micLevelDb = db
                    self.micSpeechActive = speechActive
                    self.micSilenceFilteredSec = filteredSec
                    self.filteredSilenceSeconds = self.micSilenceFilteredSec + self.sysSilenceFilteredSec
                }
            },
            onSegmentFinalized: onSegReady
        )
        let sysWriter = StreamWavTrackWriter(
            sessionId: sessionId,
            role: "SYSTEM",
            filePrefix: "mac_sys",
            database: database,
            onTelemetryUpdate: { [weak self] db, speechActive, filteredSec in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    self.systemAudioLevelDb = db
                    self.systemSpeechActive = speechActive
                    self.sysSilenceFilteredSec = filteredSec
                    self.filteredSilenceSeconds = self.micSilenceFilteredSec + self.sysSilenceFilteredSec
                }
            },
            onSegmentFinalized: onSegReady
        )
        self.micTrack = micWriter
        self.systemTrack = sysWriter
        self.micSegmentsQueued = 0
        self.systemSegmentsQueued = 0
        self.micSilenceFilteredSec = 0
        self.sysSilenceFilteredSec = 0
        self.filteredSilenceSeconds = 0
        self.micSpeechActive = false
        self.systemSpeechActive = false

        // 5. Configure SCStream for minimal video overhead + System Audio (+ Mic on macOS 15+)
        let filter = SCContentFilter(display: display, excludingApplications: [], exceptingWindows: [])
        let config = SCStreamConfiguration()
        config.capturesAudio = true
        config.excludesCurrentProcessAudio = true
        config.sampleRate = Int(WavFileHelper.sampleRate)
        config.channelCount = 1
        // Minimal dummy video frame dimensions so ScreenCaptureKit runs reliably with negligible CPU/RAM
        config.width = 2
        config.height = 2
        config.minimumFrameInterval = CMTime(value: 1, timescale: 1)
        config.showsCursor = false
        config.queueDepth = 1

        var usingScKitMic = false
        if #available(macOS 15.0, *) {
            config.captureMicrophone = true
            usingScKitMic = true
        }

        let proxy = ScreenCaptureStreamProxy(
            onSystemAudioBuffer: { sampleBuffer in
                sysWriter.appendSampleBuffer(sampleBuffer)
            },
            onMicrophoneAudioBuffer: { sampleBuffer in
                micWriter.appendSampleBuffer(sampleBuffer)
            },
            onStreamStoppedWithError: { [weak self] err in
                Task { @MainActor [weak self] in
                    guard let self, self.isCapturing else { return }
                    self.logger.error("SCStream stopped unexpectedly: \(err.localizedDescription, privacy: .public)")
                    self.lastError = "ScreenCaptureKit stream stopped: \(err.localizedDescription)"
                    await self.stopMeeting()
                }
            }
        )

        let stream = SCStream(filter: filter, configuration: config, delegate: proxy)
        do {
            try stream.addStreamOutput(proxy, type: .screen, sampleHandlerQueue: systemQueue)
            try stream.addStreamOutput(proxy, type: .audio, sampleHandlerQueue: systemQueue)
            if #available(macOS 15.0, *), usingScKitMic {
                try stream.addStreamOutput(proxy, type: .microphone, sampleHandlerQueue: micQueue)
            }
            try await stream.startCapture()
        } catch {
            logger.error("Failed starting SCStream capture: \(error.localizedDescription, privacy: .public)")
            lastError = "Unable to start ScreenCaptureKit capture: \(error.localizedDescription)"
            try? database.updateSessionState(
                sessionId: sessionId,
                recordingState: .failed,
                transferState: .notApplicable,
                endTimestampMs: Int64(Date().timeIntervalSince1970 * 1000)
            )
            self.micTrack = nil
            self.systemTrack = nil
            return false
        }

        // macOS 14.x fallback: capture Microphone via separate AVAudioEngine tap simultaneously
        if !usingScKitMic {
            do {
                try startFallbackMicEngine(writer: micWriter)
            } catch {
                logger.error("macOS 14 mic fallback failed: \(error.localizedDescription, privacy: .public)")
                lastError = "System audio capturing, but microphone failed: \(error.localizedDescription)"
            }
        }

        self.streamProxy = proxy
        self.scStream = stream
        self.activeSessionId = sessionId
        self.activeTitle = cleanTitle.isEmpty ? "Mac Meeting" : cleanTitle
        self.sessionStartedAt = Date()
        self.recordingDurationSeconds = 0
        self.isCapturingMicStream = usingScKitMic || (fallbackMicEngine != nil)
        self.isCapturingSystemStream = true
        self.isCapturing = true
        self.controller.isLocalMacMeetingActive = true
        startDurationTimer()
        logger.info("Started dual-stream macOS Meeting capture session=\(sessionId, privacy: .public) scKitMic=\(usingScKitMic)")
        return true
    }

    @discardableResult
    public func stopMeeting() async -> String? {
        guard isCapturing || scStream != nil || activeSessionId != nil else { return nil }
        guard !isStopping else { return nil }
        isStopping = true
        defer { isStopping = false }

        durationTimer?.invalidate()
        durationTimer = nil

        let stream = scStream
        self.scStream = nil
        self.streamProxy = nil
        if let stream {
            try? await stream.stopCapture()
        }

        if let engine = fallbackMicEngine {
            engine.inputNode.removeTap(onBus: 0)
            engine.stop()
            fallbackMicEngine = nil
        }

        let sid = activeSessionId
        let micWriter = micTrack
        let sysWriter = systemTrack
        self.micTrack = nil
        self.systemTrack = nil

        // Flush & finalize both separate tracks off MainActor
        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            let group = DispatchGroup()
            if let micWriter {
                group.enter()
                micQueue.async {
                    micWriter.finalizeAndClose()
                    group.leave()
                }
            }
            if let sysWriter {
                group.enter()
                systemQueue.async {
                    sysWriter.finalizeAndClose()
                    group.leave()
                }
            }
            group.notify(queue: .main) {
                cont.resume()
            }
        }

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        if let sid {
            try? database.updateSessionState(
                sessionId: sid,
                recordingState: .savedLocally,
                transferState: .queued,
                endTimestampMs: nowMs
            )
        }

        isCapturing = false
        isCapturingMicStream = false
        isCapturingSystemStream = false
        let stoppedNow = Date()
        lastStoppedAt = stoppedNow
        controller.lastLocalMacMeetingEndedAt = stoppedNow
        controller.isLocalMacMeetingActive = false
        activeSessionId = nil
        activeTitle = ""
        sessionStartedAt = nil
        recordingDurationSeconds = 0
        micLevelDb = -60
        systemAudioLevelDb = -60
        micSpeechActive = false
        systemSpeechActive = false

        if let sid {
            await transferManager.notifySessionFinalized(sessionId: sid)
            logger.info("Finalized dual-stream macOS Meeting session=\(sid, privacy: .public)")
        }
        return sid
    }

    // MARK: - macOS 14 Mic Fallback

    private func startFallbackMicEngine(writer: StreamWavTrackWriter) throws {
        let engine = AVAudioEngine()
        let inputNode = engine.inputNode
        let hwFormat = inputNode.outputFormat(forBus: 0)
        guard hwFormat.sampleRate > 0, hwFormat.channelCount > 0 else {
            throw IosCaptureError.audioEngineFailed("No Mac microphone input route detected.")
        }
        inputNode.installTap(onBus: 0, bufferSize: 2_048, format: hwFormat) { [weak self] buffer, _ in
            guard let self else { return }
            self.micQueue.async {
                writer.appendPcmBuffer(buffer)
            }
        }
        try engine.start()
        fallbackMicEngine = engine
    }

    private func startDurationTimer() {
        durationTimer?.invalidate()
        durationTimer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, let start = self.sessionStartedAt else { return }
                self.recordingDurationSeconds = Date().timeIntervalSince(start)
            }
        }
    }
}

// MARK: - ScreenCaptureKit Delegate Proxy

private final class ScreenCaptureStreamProxy: NSObject, SCStreamOutput, SCStreamDelegate, @unchecked Sendable {
    private let onSystemAudioBuffer: (CMSampleBuffer) -> Void
    private let onMicrophoneAudioBuffer: (CMSampleBuffer) -> Void
    private let onStreamStoppedWithError: (Error) -> Void

    init(
        onSystemAudioBuffer: @escaping (CMSampleBuffer) -> Void,
        onMicrophoneAudioBuffer: @escaping (CMSampleBuffer) -> Void,
        onStreamStoppedWithError: @escaping (Error) -> Void
    ) {
        self.onSystemAudioBuffer = onSystemAudioBuffer
        self.onMicrophoneAudioBuffer = onMicrophoneAudioBuffer
        self.onStreamStoppedWithError = onStreamStoppedWithError
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sampleBuffer: CMSampleBuffer, of type: SCStreamOutputType) {
        guard sampleBuffer.isValid, CMSampleBufferDataIsReady(sampleBuffer) else { return }
        if type == .audio {
            onSystemAudioBuffer(sampleBuffer)
        } else if #available(macOS 15.0, *), type == .microphone {
            onMicrophoneAudioBuffer(sampleBuffer)
        }
        // `.screen` frames are intentionally ignored immediately (no pixel readback).
    }

    func stream(_ stream: SCStream, didStopWithError error: Error) {
        onStreamStoppedWithError(error)
    }
}

// MARK: - Independent Single-Stream WAV Track Writer

private final class StreamWavTrackWriter: @unchecked Sendable {
    private let sessionId: String
    private let role: String
    private let filePrefix: String
    private let database: IosAudioSessionDatabase
    private let onTelemetryUpdate: (Float, Bool, Int) -> Void
    private let onSegmentFinalized: (String) -> Void

    private let targetFormat = AVAudioFormat(
        commonFormat: .pcmFormatInt16,
        sampleRate: Double(SpeechAudioCodec.sampleRateHz),
        channels: AVAudioChannelCount(SpeechAudioCodec.channels),
        interleaved: true
    )!
    private let vad: SpeechActivityDetector
    private var converter: AVAudioConverter?
    private var converterSourceSignature: String = ""
    private var lastTelemetryEmitAt: CFAbsoluteTime = 0

    init(
        sessionId: String,
        role: String,
        filePrefix: String,
        database: IosAudioSessionDatabase,
        onTelemetryUpdate: @escaping (Float, Bool, Int) -> Void,
        onSegmentFinalized: @escaping (String) -> Void
    ) {
        self.sessionId = sessionId
        self.role = role
        self.filePrefix = filePrefix
        self.database = database
        self.onTelemetryUpdate = onTelemetryUpdate
        self.onSegmentFinalized = onSegmentFinalized
        // Tune VAD slightly more sensitive on soft built-in MacBook mics, standard on system audio.
        self.vad = SpeechActivityDetector(
            config: SpeechActivityDetector.Config(
                sampleRateHz: SpeechAudioCodec.sampleRateHz,
                frameSamples: 320,
                absoluteMinRms: role == "MIC" ? 0.0045 : 0.006,
                noiseFloorSnrMultiplier: role == "MIC" ? 2.4 : 2.8,
                preRollFrames: 18,
                onsetSpeechFrames: 3,
                hangoverFrames: 45,
                minUtteranceSamples: 6_400,
                maxUtteranceSamples: SpeechAudioCodec.sampleRateHz * 15
            )
        )
    }

    func appendSampleBuffer(_ sampleBuffer: CMSampleBuffer) {
        guard let fmtDesc = CMSampleBufferGetFormatDescription(sampleBuffer),
              let asbdPtr = CMAudioFormatDescriptionGetStreamBasicDescription(fmtDesc) else {
            return
        }
        let numSamples = CMSampleBufferGetNumSamples(sampleBuffer)
        guard numSamples > 0 else { return }

        var asbd = asbdPtr.pointee
        guard let srcFormat = AVAudioFormat(streamDescription: &asbd),
              let pcmBuffer = AVAudioPCMBuffer(pcmFormat: srcFormat, frameCapacity: AVAudioFrameCount(numSamples)) else {
            return
        }
        pcmBuffer.frameLength = AVAudioFrameCount(numSamples)

        let copyStatus = CMSampleBufferCopyPCMDataIntoAudioBufferList(
            sampleBuffer,
            at: 0,
            frameCount: Int32(numSamples),
            into: pcmBuffer.mutableAudioBufferList
        )
        guard copyStatus == noErr else { return }
        appendPcmBuffer(pcmBuffer)
    }

    func appendPcmBuffer(_ buffer: AVAudioPCMBuffer) {
        guard buffer.frameLength > 0 else { return }
        ensureConverter(for: buffer.format)
        guard let converter else { return }

        let ratio = targetFormat.sampleRate / max(1.0, buffer.format.sampleRate)
        let outCap = AVAudioFrameCount(ceil(Double(buffer.frameLength) * ratio) + 64)
        guard let outBuf = AVAudioPCMBuffer(pcmFormat: targetFormat, frameCapacity: outCap) else { return }

        var consumed = false
        var convError: NSError?
        converter.convert(to: outBuf, error: &convError) { _, outStatus in
            if consumed {
                outStatus.pointee = .noDataNow
                return nil
            }
            consumed = true
            outStatus.pointee = .haveData
            return buffer
        }
        guard convError == nil, outBuf.frameLength > 0, let int16Ptr = outBuf.int16ChannelData?[0] else { return }

        let sampleCount = Int(outBuf.frameLength)
        let samples = Array(UnsafeBufferPointer(start: int16Ptr, count: sampleCount))
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let utterances = vad.process(samples: samples, chunkEndTimestampMs: nowMs)

        let nowT = CFAbsoluteTimeGetCurrent()
        if (nowT - lastTelemetryEmitAt) >= 0.12 {
            lastTelemetryEmitAt = nowT
            onTelemetryUpdate(vad.lastFrameDb, vad.isSpeechActive, vad.filteredSilenceSeconds)
        }

        for utt in utterances {
            persistCompressedUtterance(utt)
        }
    }

    func finalizeAndClose() {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        if let tail = vad.flush(endTimestampMs: nowMs) {
            persistCompressedUtterance(tail)
        }
        onTelemetryUpdate(-60, false, vad.filteredSilenceSeconds)
        converter = nil
        converterSourceSignature = ""
    }

    private func ensureConverter(for sourceFormat: AVAudioFormat) {
        let sig = "\(sourceFormat.sampleRate)-\(sourceFormat.channelCount)-\(sourceFormat.commonFormat.rawValue)-\(sourceFormat.isInterleaved)"
        if sig == converterSourceSignature && converter != nil { return }
        converterSourceSignature = sig
        let conv = AVAudioConverter(from: sourceFormat, to: targetFormat)
        conv?.sampleRateConverterQuality = AVAudioQuality.medium.rawValue
        converter = conv
    }

    private func persistCompressedUtterance(_ utterance: SpeechUtterance) {
        var pcm = utterance.samples
        guard pcm.count >= 6_400 else { return } // Drop < 0.4s bursts

        // Gentle peak normalization for soft built-in MacBook mics (capped at +12 dB / 4.0x)
        if role == "MIC" {
            var peak: Int32 = 0
            for s in pcm {
                let a = abs(Int32(s))
                if a > peak { peak = a }
            }
            let normPeak = Float(peak) / 32_768.0
            if normPeak >= 0.015 && normPeak < 0.35 {
                let gain = min(4.0, 0.55 / normPeak)
                if gain > 1.15 {
                    for i in 0..<pcm.count {
                        let scaled = max(-32_767.0, min(32_767.0, Float(pcm[i]) * gain))
                        pcm[i] = Int16(scaled)
                    }
                }
            }
        }

        // Compress to 16 kHz mono 4-bit IMA-ADPCM WAV (~8 KB/s, 4x smaller than PCM16)
        let compressedWav = SpeechAudioCodec.encodePcm16ToImaAdpcmWav(samples: pcm, sampleRateHz: SpeechAudioCodec.sampleRateHz)
        let shortId = UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased().prefix(10)
        let segId = "\(filePrefix)_\(shortId)"

        guard let prepared = try? database.prepareSegmentFileURL(sessionId: sessionId, segmentId: segId) else {
            return
        }
        do {
            try compressedWav.write(to: prepared.url, options: .atomic)
        } catch {
            try? FileManager.default.removeItem(at: prepared.url)
            return
        }

        guard let sha = try? WavFileHelper.streamingSha256Hex(fileURL: prepared.url),
              let seq = try? database.nextSequenceNumber() else {
            try? FileManager.default.removeItem(at: prepared.url)
            return
        }

        let durationMs = SpeechAudioCodec.durationMs(forWavData: compressedWav)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let record = IosLocalSegmentRecord(
            segmentId: segId,
            sessionId: sessionId,
            sequenceNumber: seq,
            startTimestampMs: utterance.startTimestampMs,
            endTimestampMs: max(utterance.startTimestampMs + 100, utterance.startTimestampMs + durationMs),
            durationMs: durationMs,
            wavRelativePath: prepared.relativePath,
            wavSizeBytes: Int64(compressedWav.count),
            sha256Hex: sha,
            transferState: .queued,
            uploadedBytes: 0,
            retryCount: 0,
            lastError: nil,
            committedOnAndroid: false,
            isFinalized: true,
            audioStreamRole: role,
            createdAtMs: nowMs,
            updatedAtMs: nowMs
        )
        try? database.upsertSegment(record)
        onSegmentFinalized(role)
    }
}
