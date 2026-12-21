import Foundation
import Observation
import SunboProtocol

/// Background-capable encrypted Bluetooth audio upload queue manager for iPhone-originated
/// Voice Journal and Quick Capture recordings.
///
/// Transport: **100% Bluetooth Only (zero Wi-Fi/LAN/cloud)**
/// 1. Registers session & pending segment descriptors via encrypted BLE GATT (`SV_REGISTER_IPHONE_AUDIO`)
/// 2. Primary path: opens AES-256-GCM + HMAC-SHA256 authenticated BLE L2CAP CoC push stream (`REQ_PUSH_AUDIO_AUTH`)
/// 3. Automatic fallback: chunked AES-256-GCM BLE GATT (`SV_PUSH_AUDIO_CHUNK_GATT` + `SV_COMMIT_IPHONE_SEGMENT`)
/// 4. Strict audio safety: NEVER deletes local iPhone WAV files until Android explicitly returns SHA-256 verified ACK
@Observable
@MainActor
public final class IphoneAudioTransferManager {
    private let database: IosAudioSessionDatabase
    private let recordingManager: IosRecordingSessionManager
    private let bleManager: SovereignBleCentralManager
    private let credentialsStore: KeychainCredentialsStore

    public private(set) var isTransferring: Bool = false
    public private(set) var activeTransferSegmentId: String?
    public private(set) var activeTransferSegmentIds: Set<String> = []
    public private(set) var activeParallelChannelCount: Int = 0
    public private(set) var activeProgressBySegment: [String: Float] = [:]
    public private(set) var lastTransferError: String?
    public private(set) var lastCompletedTransferAt: Date?

    private static let maxParallelL2capChannels = 3

    private struct PendingUploadJob: Sendable {
        let sessionId: String
        let seg: IosLocalSegmentRecord
        let psm: Int?
        let resumeOffset: Int64
        let wavURL: URL
    }

    private final class UploadJobPool: @unchecked Sendable {
        private let lock = NSLock()
        private var queue: [PendingUploadJob]
        private var l2capFailed: [PendingUploadJob] = []
        private var anyCommitted = false
        private var lastError: String?

        init(jobs: [PendingUploadJob]) {
            self.queue = jobs
        }

        func next() -> PendingUploadJob? {
            lock.lock()
            defer { lock.unlock() }
            guard !queue.isEmpty else { return nil }
            return queue.removeFirst()
        }

        func requeue(_ job: PendingUploadJob) {
            lock.lock()
            queue.insert(job, at: 0)
            lock.unlock()
        }

        func markL2capFailed(_ job: PendingUploadJob, error: String) {
            lock.lock()
            l2capFailed.append(job)
            lastError = error
            lock.unlock()
        }

        func markCommitted() {
            lock.lock()
            anyCommitted = true
            lock.unlock()
        }

        func snapshot() -> (failed: [PendingUploadJob], anyCommitted: Bool, lastError: String?) {
            lock.lock()
            defer { lock.unlock() }
            return (l2capFailed, anyCommitted, lastError)
        }
    }

    public var onTransferCompletedDeltaSyncNeeded: (() async -> Void)?

    private var transferTask: Task<Void, Never>?
    private var retryTask: Task<Void, Never>?
    private var pendingRescan: Bool = false
    private var isBleReady: Bool = false

    public init(
        database: IosAudioSessionDatabase,
        recordingManager: IosRecordingSessionManager,
        bleManager: SovereignBleCentralManager,
        credentialsStore: KeychainCredentialsStore
    ) {
        self.database = database
        self.recordingManager = recordingManager
        self.bleManager = bleManager
        self.credentialsStore = credentialsStore
    }

    public func onBleConnectionStateChanged(_ state: BleConnectionState) {
        let readyNow = (state == .ready || state == .synchronizing)
        let becameReady = readyNow && !isBleReady
        isBleReady = readyNow
        if !readyNow {
            retryTask?.cancel()
            retryTask = nil
            return
        }
        if becameReady || (readyNow && transferTask == nil && recordingManager.queuedUploadCount > 0) {
            triggerUploadDrain()
        }
    }

    public func triggerUploadDrain(force: Bool = false) {
        retryTask?.cancel()
        retryTask = nil
        if transferTask != nil && !force {
            pendingRescan = true
            return
        }
        if force {
            transferTask?.cancel()
            transferTask = nil
        }
        pendingRescan = false
        transferTask = Task { [weak self] in
            guard let self else { return }
            defer {
                self.isTransferring = false
                self.activeTransferSegmentId = nil
                self.activeTransferSegmentIds = []
                self.activeParallelChannelCount = 0
                self.transferTask = nil
                self.recordingManager.refreshSnapshot()
                if self.isBleReady && self.recordingManager.queuedUploadCount > 0 {
                    self.scheduleRetryIfNeeded()
                }
            }
            repeat {
                self.pendingRescan = false
                await self.runDrainLoop()
            } while self.pendingRescan && self.isBleReady && !Task.isCancelled
        }
    }

    public func notifySessionFinalized(sessionId: String) async {
        triggerUploadDrain()
        guard isBleReady,
              let sess = try? database.fetchSession(sessionId: sessionId),
              sess.endTimestampMs != nil else {
            return
        }
        let segs = (try? database.fetchSegments(sessionId: sessionId)) ?? []
        let pending = segs.filter { $0.isFinalized && !$0.committedOnAndroid && $0.transferState != .failed }
        guard pending.isEmpty, !segs.isEmpty else {
            return
        }
        let isMacSession = sessionId.hasPrefix("mac_")
        let deviceId = credentialsStore.getOrCreateIdentity().clientDeviceId
        let regReq = RegisterIphoneAudioSessionRequestPayload(
            sessionId: sess.sessionId,
            captureModeName: sess.captureMode.rawValue,
            sourceDeviceId: isMacSession ? "mac_\(deviceId)" : deviceId,
            title: sess.title,
            userContext: sess.userContext,
            startTimestampMs: sess.startTimestampMs,
            endTimestampMs: sess.endTimestampMs,
            segments: [],
            preferL2cap: true,
            captureDeviceName: isMacSession ? CaptureDeviceType.macos.rawValue : CaptureDeviceType.iphone.rawValue
        )
        guard let regJsonData = try? JSONEncoder().encode(regReq),
              let regJson = String(data: regJsonData, encoding: .utf8) else {
            return
        }
        _ = await bleManager.sendSovereignCommand(
            type: .svRegisterIphoneAudio,
            payloadJson: regJson,
            timeoutSeconds: 15,
            retries: 1
        )
        await onTransferCompletedDeltaSyncNeeded?()
    }

    private func scheduleRetryIfNeeded() {
        retryTask?.cancel()
        retryTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(8))
            guard !Task.isCancelled, let self, self.isBleReady else { return }
            self.recordingManager.refreshSnapshot()
            if self.recordingManager.queuedUploadCount > 0 {
                self.triggerUploadDrain()
            }
        }
    }

    private func runDrainLoop() async {
        guard isBleReady else { return }
        lastTransferError = nil

        let pendingSegments: [IosLocalSegmentRecord]
        do {
            pendingSegments = try database.fetchPendingUploadSegments()
        } catch {
            lastTransferError = error.localizedDescription
            return
        }
        guard !pendingSegments.isEmpty else { return }

        isTransferring = true
        let groupedBySession = Dictionary(grouping: pendingSegments, by: \.sessionId)
        let deviceId = credentialsStore.getOrCreateIdentity().clientDeviceId
        var uploadedAny = false
        var touchedSessions: [String: IosLocalSessionRecord] = [:]
        var l2capJobs: [PendingUploadJob] = []
        var gattFallbackJobs: [PendingUploadJob] = []

        // Phase 1: Register all eligible sessions and gather pending upload jobs.
        for (sessionId, segs) in groupedBySession.sorted(by: { $0.key < $1.key }) {
            if Task.isCancelled || !isBleReady { break }
            guard let sess = try? database.fetchSession(sessionId: sessionId) else { continue }
            let isMacSession = sessionId.hasPrefix("mac_")
            let captureDeviceName = isMacSession ? CaptureDeviceType.macos.rawValue : CaptureDeviceType.iphone.rawValue
            let sessionSourceDeviceId = isMacSession ? "mac_\(deviceId)" : deviceId
            guard CaptureModePolicy.canCompanionPushAudio(
                modeName: sess.captureMode.rawValue,
                captureDeviceName: captureDeviceName,
                sourceDeviceId: sessionSourceDeviceId
            ) else {
                continue
            }

            let sortedSegs = segs.sorted { $0.sequenceNumber < $1.sequenceNumber }
            let descriptors = sortedSegs.map { seg in
                IphoneAudioSegmentDescriptor(
                    segmentId: seg.segmentId,
                    sessionId: seg.sessionId,
                    sequenceNumber: seg.sequenceNumber,
                    startTimestampMs: seg.startTimestampMs,
                    endTimestampMs: seg.endTimestampMs,
                    durationMs: seg.durationMs,
                    wavSizeBytes: seg.wavSizeBytes,
                    sha256Checksum: seg.sha256Hex,
                    audioStreamRole: seg.audioStreamRole
                )
            }

            let regReq = RegisterIphoneAudioSessionRequestPayload(
                sessionId: sess.sessionId,
                captureModeName: sess.captureMode.rawValue,
                sourceDeviceId: sessionSourceDeviceId,
                title: sess.title,
                userContext: sess.userContext,
                startTimestampMs: sess.startTimestampMs,
                endTimestampMs: sess.endTimestampMs,
                segments: descriptors,
                preferL2cap: true,
                captureDeviceName: captureDeviceName
            )
            guard let regJsonData = try? JSONEncoder().encode(regReq),
                  let regJson = String(data: regJsonData, encoding: .utf8) else {
                continue
            }

            let ack = await bleManager.sendSovereignCommand(
                type: .svRegisterIphoneAudio,
                payloadJson: regJson,
                timeoutSeconds: 15,
                retries: 2
            )
            guard let ack, ack.success,
                  let dataStr = ack.dataJson,
                  let regResp = try? JSONDecoder().decode(RegisterIphoneAudioSessionResponsePayload.self, from: Data(dataStr.utf8)),
                  regResp.accepted else {
                let errMsg = ack?.message ?? "Failed registering session on Android"
                lastTransferError = errMsg
                for seg in sortedSegs {
                    try? database.markSegmentTransferFailure(segmentId: seg.segmentId, error: errMsg)
                }
                continue
            }

            touchedSessions[sessionId] = sess
            try? database.updateSessionState(
                sessionId: sessionId,
                recordingState: sess.recordingState,
                transferState: .transferring,
                remoteRegistered: true
            )

            // Mark segments already confirmed on Android idempotently
            let alreadySet = Set(regResp.alreadyCommittedSegmentIds)
            for seg in sortedSegs where alreadySet.contains(seg.segmentId) {
                try? database.markSegmentCommittedOnAndroid(segmentId: seg.segmentId, wavSizeBytes: seg.wavSizeBytes)
                activeProgressBySegment[seg.segmentId] = 1.0
                uploadedAny = true
            }

            let remaining = sortedSegs.filter { !alreadySet.contains($0.segmentId) }
            guard !remaining.isEmpty else {
                try? database.updateSessionState(
                    sessionId: sessionId,
                    recordingState: sess.recordingState,
                    transferState: .transferred,
                    processingState: .pendingAsr
                )
                continue
            }

            for seg in remaining {
                let hint = regResp.resumeOffsets[seg.segmentId] ?? seg.uploadedBytes
                let url = database.wavFileURL(relativePath: seg.wavRelativePath)
                let job = PendingUploadJob(
                    sessionId: sessionId,
                    seg: seg,
                    psm: regResp.transportMode == .l2capCoc ? regResp.l2capPsm : nil,
                    resumeOffset: hint,
                    wavURL: url
                )
                if job.psm != nil {
                    l2capJobs.append(job)
                } else {
                    gattFallbackJobs.append(job)
                }
            }
        }

        // Phase 2: Stream pending segments concurrently over up to 3 parallel L2CAP CoC channels.
        if !l2capJobs.isEmpty,
           let encKey = bleManager.getSessionEncryptionKey(),
           let hmacKey = bleManager.getSessionHmacKey() {
            let sessionContext = bleManager.getSessionContext()
            let pool = UploadJobPool(jobs: l2capJobs)
            let workerCount = min(Self.maxParallelL2capChannels, l2capJobs.count)
            let ble = bleManager

            await withTaskGroup(of: Void.self) { group in
                for workerIndex in 0..<workerCount {
                    group.addTask { [weak self] in
                        guard let self else { return }
                        while !Task.isCancelled {
                            let stillReady = await MainActor.run { self.isBleReady }
                            guard stillReady, let job = pool.next() else { return }
                            guard let psm = job.psm else {
                                pool.markL2capFailed(job, error: "Missing L2CAP PSM")
                                continue
                            }

                            let wavData: Data
                            do {
                                wavData = try Data(contentsOf: job.wavURL)
                            } catch {
                                await MainActor.run {
                                    try? self.database.markSegmentTransferFailure(segmentId: job.seg.segmentId, error: "Local WAV missing")
                                }
                                pool.markL2capFailed(job, error: "Local WAV missing")
                                continue
                            }

                            await MainActor.run {
                                self.activeTransferSegmentIds.insert(job.seg.segmentId)
                                self.activeTransferSegmentId = job.seg.segmentId
                                try? self.database.updateSegmentTransferProgress(
                                    segmentId: job.seg.segmentId,
                                    uploadedBytes: job.resumeOffset,
                                    state: .transferring
                                )
                            }

                            let channelBox: L2capChannelBox
                            do {
                                channelBox = try await ble.openL2capChannel(psm: psm, timeoutSeconds: 15)
                            } catch {
                                await MainActor.run {
                                    self.activeTransferSegmentIds.remove(job.seg.segmentId)
                                    self.activeTransferSegmentId = self.activeTransferSegmentIds.first
                                }
                                if workerIndex > 0 {
                                    // Controller rejected secondary concurrent CoC channel: requeue & gracefully downgrade concurrency.
                                    pool.requeue(job)
                                    return
                                }
                                pool.markL2capFailed(job, error: "L2CAP open failed: \(error.localizedDescription)")
                                continue
                            }

                            await MainActor.run {
                                self.activeParallelChannelCount += 1
                            }

                            do {
                                let committedBytes = try await SovereignL2capClient.pushAudioSegment(
                                    channel: channelBox.channel,
                                    sessionId: job.sessionId,
                                    segmentId: job.seg.segmentId,
                                    wavData: wavData,
                                    sha256Hex: job.seg.sha256Hex,
                                    resumeOffsetHint: job.resumeOffset,
                                    sessionEncryptionKey: encKey,
                                    sessionHmacKey: hmacKey,
                                    sessionContext: sessionContext,
                                    timeoutSeconds: 120,
                                    onProgress: { [weak self] progress in
                                        Task { @MainActor [weak self] in
                                            guard let self else { return }
                                            let prev = self.activeProgressBySegment[job.seg.segmentId] ?? -1
                                            if abs(prev - progress) >= 0.02 || progress >= 1.0 {
                                                self.activeProgressBySegment[job.seg.segmentId] = progress
                                            }
                                        }
                                    }
                                )
                                pool.markCommitted()
                                await MainActor.run {
                                    self.activeParallelChannelCount = max(0, self.activeParallelChannelCount - 1)
                                    self.activeTransferSegmentIds.remove(job.seg.segmentId)
                                    self.activeTransferSegmentId = self.activeTransferSegmentIds.first
                                    self.activeProgressBySegment[job.seg.segmentId] = 1.0
                                    try? self.database.markSegmentCommittedOnAndroid(
                                        segmentId: job.seg.segmentId,
                                        wavSizeBytes: committedBytes
                                    )
                                    self.recordingManager.refreshSnapshot()
                                }
                            } catch {
                                await MainActor.run {
                                    self.activeParallelChannelCount = max(0, self.activeParallelChannelCount - 1)
                                    self.activeTransferSegmentIds.remove(job.seg.segmentId)
                                    self.activeTransferSegmentId = self.activeTransferSegmentIds.first
                                }
                                pool.markL2capFailed(
                                    job,
                                    error: "L2CAP upload paused, retrying over GATT: \(error.localizedDescription)"
                                )
                            }
                        }
                    }
                }
            }

            let result = pool.snapshot()
            if result.anyCommitted {
                uploadedAny = true
            }
            if let lastErr = result.lastError {
                lastTransferError = lastErr
            }
            gattFallbackJobs.append(contentsOf: result.failed)
        } else {
            gattFallbackJobs.append(contentsOf: l2capJobs)
        }

        // Phase 3: Encrypted BLE GATT chunked fallback only for jobs not committed via L2CAP.
        if !gattFallbackJobs.isEmpty && isBleReady {
            for job in gattFallbackJobs {
                if Task.isCancelled || !isBleReady { break }
                let ok = await pushSegmentViaGatt(seg: job.seg, initialResumeOffset: job.resumeOffset)
                if ok {
                    uploadedAny = true
                }
            }
        }

        // Phase 4: Recompute session transfer state from DB truth.
        for (sessionId, sess) in touchedSessions {
            if let freshSegs = try? database.fetchSegments(sessionId: sessionId), !freshSegs.isEmpty {
                let allCommitted = freshSegs.allSatisfy { $0.committedOnAndroid }
                try? database.updateSessionState(
                    sessionId: sessionId,
                    recordingState: sess.recordingState,
                    transferState: allCommitted ? .transferred : .pausedRetry,
                    processingState: allCommitted ? .pendingAsr : sess.processingState
                )
            }
        }

        recordingManager.refreshSnapshot()
        if uploadedAny {
            lastCompletedTransferAt = Date()
            await onTransferCompletedDeltaSyncNeeded?()
        }
    }

    private func pushSegmentViaGatt(seg: IosLocalSegmentRecord, initialResumeOffset: Int64) async -> Bool {
        let url = database.wavFileURL(relativePath: seg.wavRelativePath)
        guard let wavData = try? Data(contentsOf: url), !wavData.isEmpty else {
            try? database.markSegmentTransferFailure(segmentId: seg.segmentId, error: "Local WAV missing")
            return false
        }
        let total = Int64(wavData.count)
        var offset = max(0, min(initialResumeOffset, total))
        let chunkSize = 1_500

        activeTransferSegmentId = seg.segmentId
        try? database.updateSegmentTransferProgress(segmentId: seg.segmentId, uploadedBytes: offset, state: .transferring)

        while offset < total {
            if Task.isCancelled || !isBleReady {
                try? database.markSegmentTransferFailure(segmentId: seg.segmentId, error: "Bluetooth link interrupted", uploadedBytes: offset)
                return false
            }
            let end = min(Int(total), Int(offset) + chunkSize)
            let slice = wavData.subdata(in: Int(offset)..<end)
            let isLast = Int64(end) >= total
            let req = PushAudioChunkGattRequestPayload(
                sessionId: seg.sessionId,
                segmentId: seg.segmentId,
                byteOffset: offset,
                totalBytes: total,
                sha256Checksum: seg.sha256Hex,
                dataBase64: slice.base64EncodedString(),
                isLastChunk: isLast
            )
            guard let jsonBytes = try? JSONEncoder().encode(req),
                  let jsonStr = String(data: jsonBytes, encoding: .utf8) else {
                return false
            }
            let ack = await bleManager.sendSovereignCommand(
                type: .svPushAudioChunkGatt,
                payloadJson: jsonStr,
                timeoutSeconds: 15,
                retries: 2
            )
            guard let ack, ack.success,
                  let dataStr = ack.dataJson,
                  let resp = try? JSONDecoder().decode(PushAudioChunkGattResponsePayload.self, from: Data(dataStr.utf8)) else {
                let err = ack?.message ?? "GATT chunk upload interrupted"
                try? database.markSegmentTransferFailure(segmentId: seg.segmentId, error: err, uploadedBytes: offset)
                lastTransferError = err
                return false
            }

            offset = max(offset + Int64(slice.count), resp.acceptedBytes)
            activeProgressBySegment[seg.segmentId] = min(1.0, Float(offset) / Float(max(1, total)))
            try? database.updateSegmentTransferProgress(segmentId: seg.segmentId, uploadedBytes: offset, state: .transferring)

            if resp.committed {
                try? database.markSegmentCommittedOnAndroid(segmentId: seg.segmentId, wavSizeBytes: total)
                activeProgressBySegment[seg.segmentId] = 1.0
                return true
            }
        }

        // Explicit final SHA-256 verification & commit
        let commitReq = CommitIphoneSegmentRequestPayload(
            sessionId: seg.sessionId,
            segmentId: seg.segmentId,
            expectedSha256: seg.sha256Hex
        )
        guard let commitJsonBytes = try? JSONEncoder().encode(commitReq),
              let commitJsonStr = String(data: commitJsonBytes, encoding: .utf8),
              let ack = await bleManager.sendSovereignCommand(type: .svCommitIphoneSegment, payloadJson: commitJsonStr, timeoutSeconds: 15, retries: 2),
              ack.success,
              let dataStr = ack.dataJson,
              let resp = try? JSONDecoder().decode(CommitIphoneSegmentResponsePayload.self, from: Data(dataStr.utf8)),
              resp.verified else {
            let err = "Android SHA-256 commit unconfirmed — preserving WAV on iPhone"
            try? database.markSegmentTransferFailure(segmentId: seg.segmentId, error: err, uploadedBytes: offset)
            lastTransferError = err
            return false
        }

        try? database.markSegmentCommittedOnAndroid(segmentId: seg.segmentId, wavSizeBytes: total)
        activeProgressBySegment[seg.segmentId] = 1.0
        return true
    }
}
