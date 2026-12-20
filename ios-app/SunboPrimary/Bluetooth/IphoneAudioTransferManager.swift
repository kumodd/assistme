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
    public private(set) var activeProgressBySegment: [String: Float] = [:]
    public private(set) var lastTransferError: String?
    public private(set) var lastCompletedTransferAt: Date?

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

        for (sessionId, segs) in groupedBySession.sorted(by: { $0.key < $1.key }) {
            if Task.isCancelled || !isBleReady { break }
            guard let sess = try? database.fetchSession(sessionId: sessionId) else { continue }
            guard CaptureModePolicy.isDeviceAllowedForNewSession(mode: sess.captureMode, device: .iphone) else {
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
                    sha256Checksum: seg.sha256Hex
                )
            }

            let regReq = RegisterIphoneAudioSessionRequestPayload(
                sessionId: sess.sessionId,
                captureModeName: sess.captureMode.rawValue,
                sourceDeviceId: deviceId,
                title: sess.title,
                userContext: sess.userContext,
                startTimestampMs: sess.startTimestampMs,
                endTimestampMs: sess.endTimestampMs,
                segments: descriptors,
                preferL2cap: true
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

            var l2capSucceeded = false
            if regResp.transportMode == .l2capCoc,
               let psm = regResp.l2capPsm,
               let encKey = bleManager.getSessionEncryptionKey(),
               let hmacKey = bleManager.getSessionHmacKey() {
                do {
                    var pushItems: [SovereignL2capClient.PushAudioItem] = []
                    for seg in remaining {
                        let url = database.wavFileURL(relativePath: seg.wavRelativePath)
                        let wavData = try Data(contentsOf: url)
                        let hint = regResp.resumeOffsets[seg.segmentId] ?? seg.uploadedBytes
                        try? database.updateSegmentTransferProgress(segmentId: seg.segmentId, uploadedBytes: hint, state: .transferring)
                        pushItems.append(
                            SovereignL2capClient.PushAudioItem(
                                segmentId: seg.segmentId,
                                wavData: wavData,
                                sha256Hex: seg.sha256Hex,
                                resumeOffsetHint: hint
                            )
                        )
                    }

                    let channelBox = try await bleManager.openL2capChannel(psm: psm, timeoutSeconds: 15)
                    try await SovereignL2capClient.pushAudioSegments(
                        channel: channelBox.channel,
                        sessionId: sessionId,
                        items: pushItems,
                        sessionEncryptionKey: encKey,
                        sessionHmacKey: hmacKey,
                        sessionContext: bleManager.getSessionContext(),
                        timeoutSeconds: 240,
                        onSegmentProgress: { [weak self] segId, progress in
                            Task { @MainActor [weak self] in
                                guard let self else { return }
                                if self.activeTransferSegmentId != segId {
                                    self.activeTransferSegmentId = segId
                                }
                                let prev = self.activeProgressBySegment[segId] ?? -1
                                if abs(prev - progress) >= 0.02 || progress >= 1.0 {
                                    self.activeProgressBySegment[segId] = progress
                                }
                            }
                        },
                        onSegmentCommitted: { [weak self] segId, committedBytes in
                            guard let self else { return }
                            try? self.database.markSegmentCommittedOnAndroid(segmentId: segId, wavSizeBytes: committedBytes)
                            Task { @MainActor [weak self] in
                                self?.activeProgressBySegment[segId] = 1.0
                                self?.recordingManager.refreshSnapshot()
                            }
                        }
                    )
                    l2capSucceeded = true
                    uploadedAny = true
                } catch {
                    lastTransferError = "L2CAP upload paused, retrying over GATT: \(error.localizedDescription)"
                }
            }

            if !l2capSucceeded && isBleReady {
                // Encrypted BLE GATT chunked fallback
                for seg in remaining {
                    if Task.isCancelled || !isBleReady { break }
                    let ok = await pushSegmentViaGatt(seg: seg, initialResumeOffset: regResp.resumeOffsets[seg.segmentId] ?? seg.uploadedBytes)
                    if ok {
                        uploadedAny = true
                    }
                }
            }

            // Recompute session transfer state from DB truth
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
