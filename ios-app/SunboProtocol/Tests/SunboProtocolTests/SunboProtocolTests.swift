import CryptoKit
import Foundation
import XCTest
@testable import SunboProtocol

final class SunboProtocolTests: XCTestCase {

    func testCoreBluetoothManufacturerBeaconParsingMatchesAndroid() {
        let tag8 = ProtocolCrypto.deviceTag8Bytes(deviceId: "sv-android-001")
        XCTAssertEqual(tag8.count, 8)

        // CoreBluetooth prepends 2-byte Little-Endian company ID (0x7D2E -> 0x2E, 0x7D)
        var cbData = Data([0x2E, 0x7D])
        cbData.append(BleProtocolConstants.encodeManufacturerPayload(role: .sovereignVault, deviceTag8: tag8))
        XCTAssertEqual(cbData.count, 11)

        let parsed = BleProtocolConstants.parseCoreBluetoothManufacturerData(cbData)
        XCTAssertNotNil(parsed)
        XCTAssertEqual(parsed?.role, .sovereignVault)
        XCTAssertEqual(parsed?.deviceTagHex, tag8.hexEncodedString())

        // Legacy 8-byte Secondary Recorder beacon
        var secData = Data([0x2E, 0x7D])
        secData.append(BleProtocolConstants.encodeManufacturerPayload(role: .secondaryRecorder, deviceTag8: tag8))
        XCTAssertEqual(secData.count, 10)
        let parsedSec = BleProtocolConstants.parseCoreBluetoothManufacturerData(secData)
        XCTAssertEqual(parsedSec?.role, .secondaryRecorder)
        XCTAssertEqual(parsedSec?.deviceTagHex, tag8.hexEncodedString())
    }

    func testEcdhSpkiDerMasterKeySasAndSessionKeysMatchBetweenPeers() throws {
        let clientKey = ProtocolCrypto.generateEcKeyPair()
        let serverKey = ProtocolCrypto.generateEcKeyPair()

        // Verify X.509 SPKI DER encoding is exactly 91 bytes (matching Java X509EncodedKeySpec)
        let clientB64 = ProtocolCrypto.encodePublicKeyBase64(clientKey.publicKey)
        let serverB64 = ProtocolCrypto.encodePublicKeyBase64(serverKey.publicKey)
        XCTAssertEqual(Data(base64Encoded: clientB64)?.count, 91)
        XCTAssertEqual(Data(base64Encoded: serverB64)?.count, 91)

        let decodedServerPub = try ProtocolCrypto.decodePublicKeyBase64(serverB64)
        let decodedClientPub = try ProtocolCrypto.decodePublicKeyBase64(clientB64)

        let clientSecret = try ProtocolCrypto.computeEcdhSharedSecret(privateKey: clientKey, peerPublicKey: decodedServerPub)
        let serverSecret = try ProtocolCrypto.computeEcdhSharedSecret(privateKey: serverKey, peerPublicKey: decodedClientPub)
        XCTAssertEqual(clientSecret, serverSecret)
        XCTAssertEqual(clientSecret.count, 32)

        let masterClient = ProtocolCrypto.deriveMasterKey(sharedSecret: clientSecret, clientDeviceId: "ios-1", serverDeviceId: "sv-1")
        let masterServer = ProtocolCrypto.deriveMasterKey(sharedSecret: serverSecret, clientDeviceId: "ios-1", serverDeviceId: "sv-1")
        XCTAssertEqual(masterClient, masterServer)
        XCTAssertEqual(masterClient.count, 32)

        let sasClient = ProtocolCrypto.computeSixDigitSas(
            sharedSecret: clientSecret,
            clientPubDer: clientKey.publicKey.derRepresentation,
            serverPubDer: decodedServerPub.derRepresentation,
            serverDeviceId: "sv-1"
        )
        let sasServer = ProtocolCrypto.computeSixDigitSas(
            sharedSecret: serverSecret,
            clientPubDer: decodedClientPub.derRepresentation,
            serverPubDer: serverKey.publicKey.derRepresentation,
            serverDeviceId: "sv-1"
        )
        XCTAssertEqual(sasClient, sasServer)
        XCTAssertEqual(sasClient.count, 6)

        let sNonce = ProtocolCrypto.randomBytes(count: 16)
        let cNonce = ProtocolCrypto.randomBytes(count: 16)
        let keysA = ProtocolCrypto.deriveSessionKeys(masterKey: masterClient, serverNonce: sNonce, clientNonce: cNonce)
        let keysB = ProtocolCrypto.deriveSessionKeys(masterKey: masterServer, serverNonce: sNonce, clientNonce: cNonce)
        XCTAssertEqual(keysA, keysB)
    }

    func testEnvelopeEncryptThenMacAndChunkReassembly() throws {
        let encKey = ProtocolCrypto.randomBytes(count: 32)
        let hmacKey = ProtocolCrypto.randomBytes(count: 32)
        let ctx = Data("session-context-bytes".utf8)
        let req = SovereignAskRequestPayload(queryId: "q-101", question: "What did we decide about the iOS launch?")
        let payload = try JSONEncoder().encode(req)

        let plain = ProtocolEnvelope(
            flags: ProtocolEnvelope.flagRequiresAck | ProtocolEnvelope.flagAuthenticated,
            msgType: .command,
            opCode: CommandType.svAskQuestion.opCode,
            commandId: "A1B2C3D4-E5F6-4789-ABCD-EF0123456789", // Uppercase input must normalize to lowercase!
            sequenceNumber: 12,
            timestampMs: 1_700_000_000_000,
            ttlMs: 30_000,
            payload: payload
        )
        XCTAssertEqual(plain.commandId, "a1b2c3d4-e5f6-4789-abcd-ef0123456789")

        let wire = try plain
            .encryptPayload(sessionEncryptionKey: encKey)
            .signedWith(hmacKey: hmacKey, sessionContext: ctx)
            .encode()

        // Split across 40-byte chunks & reassemble
        let frames = BleChunkFraming.split(messageBytes: wire, maxWriteBytes: 40, msgId: 7)
        XCTAssertGreaterThan(frames.count, 2)
        let reassembler = PacketReassembler()
        var reassembled: Data?
        for f in frames {
            reassembled = reassembler.acceptFrame(f)
        }
        XCTAssertEqual(reassembled, wire)

        let decoded = try ProtocolEnvelope.decode(try XCTUnwrap(reassembled))
        XCTAssertTrue(decoded.verifyHmac(hmacKey: hmacKey, sessionContext: ctx))
        XCTAssertTrue(decoded.isPayloadEncrypted)

        let decrypted = try decoded.decryptPayload(sessionEncryptionKey: encKey)
        XCTAssertFalse(decrypted.isPayloadEncrypted)
        let decodedReq = try JSONDecoder().decode(SovereignAskRequestPayload.self, from: decrypted.payload)
        XCTAssertEqual(decodedReq, req)

        // Tamper 1 byte in ciphertext and ensure AES-GCM rejects
        var tamperedPayload = decoded.payload
        tamperedPayload[tamperedPayload.count - 1] ^= 0xFF
        let tampered = ProtocolEnvelope(
            protocolVersion: decoded.protocolVersion,
            flags: decoded.flags,
            msgType: decoded.msgType,
            opCode: decoded.opCode,
            commandId: decoded.commandId,
            sequenceNumber: decoded.sequenceNumber,
            timestampMs: decoded.timestampMs,
            ttlMs: decoded.ttlMs,
            payload: tamperedPayload,
            hmacTag: decoded.hmacTag
        )
        XCTAssertThrowsError(try tampered.decryptPayload(sessionEncryptionKey: encKey))
    }

    func testL2capGzipPlusAesGcmDeltaBundleRoundTrip() throws {
        let key = ProtocolCrypto.randomBytes(count: 32)
        let bundle = SovereignSyncDeltaBundle(
            latestRevision: 77,
            fullSnapshot: true,
            serverTimeMs: 1_700_000_000_000,
            memories: [
                RemoteMemoryDto(
                    memoryId: "m-ios-1",
                    categoryName: "DECISION",
                    title: "Ship iOS Primary Companion",
                    content: "Connect iPhone 15 over encrypted CoreBluetooth GATT + L2CAP to Android Sovereign Vault.",
                    sourceTranscriptId: "t-1",
                    sourceSegmentId: "s-1",
                    sessionId: "sess-1",
                    sourceTimestampMs: 1_700_000_000_000,
                    confidence: 0.96,
                    certaintyLevelName: "EXPLICIT",
                    entitiesCsv: "iPhone,Sovereign Vault,Gemma 4",
                    extractedAtMs: 1_700_000_000_000,
                    isArchived: false,
                    isPinned: true,
                    updatedAtMs: 1_700_000_000_500
                )
            ],
            tombstones: [RemoteTombstoneDto(entityType: "MEMORY", entityId: "m-deleted", revision: 76, deletedAtMs: 1_699_999_000_000)]
        )

        let rawJson = try JSONEncoder().encode(bundle)
        let gzipped = try SovereignL2capFraming.gzipCompress(rawJson)
        let encodedStream = try SovereignL2capFraming.encodeEncryptedResponse(
            aadContext: "sv_delta|10",
            payloadBytes: gzipped,
            sessionEncryptionKey: key
        )

        var cursor = 0
        let receivedGzip = try SovereignL2capFraming.receiveEncryptedPayload(
            readExact: { n in
                guard cursor + n <= encodedStream.count else { throw SovereignL2capError.streamClosedPrematurely }
                let slice = encodedStream.subdata(in: cursor..<(cursor + n))
                cursor += n
                return slice
            },
            aadContext: "sv_delta|10",
            sessionEncryptionKey: key
        )
        XCTAssertEqual(receivedGzip, gzipped)
        let unzipped = try SovereignL2capFraming.gzipDecompress(receivedGzip)
        let decodedBundle = try JSONDecoder().decode(SovereignSyncDeltaBundle.self, from: unzipped)
        XCTAssertEqual(decodedBundle, bundle)
    }

    /// Proves 100% byte-for-byte wire compatibility against real output produced by Android's
    /// compiled `:shared-protocol` Kotlin JAR (`ProtocolCrypto`, `ProtocolEnvelope`, `SovereignL2capFraming`).
    func testCrossPlatformGoldenVectorsGeneratedByAndroidKotlinJar() throws {
        let sharedSecret = Data((1...32).map { UInt8($0) })
        let cPub = Data((0..<91).map { UInt8(0xA0 + ($0 % 16)) })
        let sPub = Data((0..<91).map { UInt8(0xB0 + ($0 % 16)) })
        let sNonce = Data((0..<16).map { UInt8(0x10 + $0) })
        let cNonce = Data((0..<16).map { UInt8(0x20 + $0) })

        let master = ProtocolCrypto.deriveMasterKey(
            sharedSecret: sharedSecret,
            clientDeviceId: "ios-client-1",
            serverDeviceId: "android-vault-1"
        )
        XCTAssertEqual(master.hexEncodedString(), "25f2038e7278b4a6c6a291ed7474f68e3f34f1a5e1ce4cc7ef52d1237a85789f")

        let sas = ProtocolCrypto.computeSixDigitSas(
            sharedSecret: sharedSecret,
            clientPubDer: cPub,
            serverPubDer: sPub,
            serverDeviceId: "android-vault-1"
        )
        XCTAssertEqual(sas, "125105")

        let sk = ProtocolCrypto.deriveSessionKeys(masterKey: master, serverNonce: sNonce, clientNonce: cNonce)
        XCTAssertEqual(sk.hmacKey.hexEncodedString(), "ae688c77ea4c43066883cc6d771f05887f684d3976f0dd5a94df8c6746564d1d")
        XCTAssertEqual(sk.encryptionKey.hexEncodedString(), "fe5ed4c2727446061b079f8107c71c036c59c8e94043da9a0d1a54865a49affb")

        let chalResp = ProtocolCrypto.computeChallengeResponse(
            masterKey: master,
            serverNonce: sNonce,
            clientNonce: cNonce,
            clientDeviceId: "ios-client-1"
        )
        XCTAssertEqual(chalResp.hexEncodedString(), "3eb89d5c70d3df20548da700f7ba45dfc8228af463434d5dbab8cd4f13e73b5c")

        let tag8 = ProtocolCrypto.deviceTag8Bytes(deviceId: "android-vault-1")
        XCTAssertEqual(tag8.hexEncodedString(), "3785dfddffb7a4a2")

        // Decode, verify HMAC, and AES-256-GCM decrypt an actual binary ProtocolEnvelope encrypted by Android!
        let androidWireEnv = try XCTUnwrap(Data(hexString: "504d0107013412345678123441238123123456789abc00000000000000090000018bcfe56800000075300000003f1d313e0fab6485e4c7b073f4b5d7080da1be6893496a44eff220761becc47385a062a2dd4230b1284fdc848adde5f3842af97a14761bdff78ea798b1365cd086775b60d90117c0365f1779a5d4731a2dceb0b86d447f7f99c9a29272ced0d5"))
        var ctx = Data()
        ctx.append(sNonce)
        ctx.append(cNonce)

        let decodedEnv = try ProtocolEnvelope.decode(androidWireEnv)
        XCTAssertTrue(decodedEnv.verifyHmac(hmacKey: sk.hmacKey, sessionContext: ctx))
        XCTAssertTrue(decodedEnv.isPayloadEncrypted)
        XCTAssertEqual(decodedEnv.commandId, "12345678-1234-4123-8123-123456789abc")
        let plainEnv = try decodedEnv.decryptPayload(sessionEncryptionKey: sk.encryptionKey)
        XCTAssertEqual(String(data: plainEnv.payload, encoding: .utf8), "{\"queryId\":\"q1\",\"question\":\"hello\"}")

        // Decompress an actual RFC 1952 GZIP stream generated by Java's GZIPOutputStream on Android!
        let androidGzip = try XCTUnwrap(Data(hexString: "1f8b08000000000000ffab56ca48cdc9c957b2522a2ecd4bcad7cdcc2fd64dcc4b29cacf4c51aa05006f20c0d81d000000"))
        let gunzipped = try SovereignL2capFraming.gzipDecompress(androidGzip)
        XCTAssertEqual(String(data: gunzipped, encoding: .utf8), "{\"hello\":\"sunbo-ios-android\"}")
    }

    func testRemoteModelManagementOpcodesAndPayloadsRoundTrip() throws {
        XCTAssertEqual(CommandType.svGetModelsState.opCode, 0x3A)
        XCTAssertEqual(CommandType.svManageModel.opCode, 0x3B)
        XCTAssertEqual(StatusEventType.svModelsStatePush.rawValue, 0x44)
        XCTAssertTrue(CommandType.svGetModelsState.isSovereignCommand)
        XCTAssertTrue(CommandType.svManageModel.isSovereignCommand)

        let req = SovereignModelActionRequestPayload(
            action: .loadModel,
            modelId: "gemma-4-e2b",
            categoryName: "LLM"
        )
        let encodedReq = try JSONEncoder().encode(req)
        XCTAssertEqual(try JSONDecoder().decode(SovereignModelActionRequestPayload.self, from: encodedReq), req)

        let state = SovereignModelsStatePayload(
            activeProfileLabel: "Mode B • 12GB Validation",
            tierOverrideName: "AUTO",
            detectedRamGb: 12.0,
            totalPssMb: 820,
            hardPssLimitMb: 3750,
            freeStorageBytes: 32_000_000_000,
            preferredLlmModelId: "gemma-4-e2b",
            activeAsrBackendId: "maya_transcribe",
            activeEmbeddingBackendId: "embeddinggemma-2-740m",
            hasHfToken: true,
            activeDownloadCount: 1,
            models: [
                RemoteModelItemDto(
                    modelId: "gemma-4-e2b",
                    categoryName: "LLM",
                    displayName: "Gemma 4 E2B-IT",
                    recommendedTier: "Tier 1 (12GB)",
                    isPresent: true,
                    isLoaded: true,
                    sizeBytes: 2_588_000_000,
                    approxDownloadMb: 2468,
                    downloadState: "COMPLETED",
                    downloadProgress: 1.0
                )
            ],
            timestampMs: 1_700_000_000_000
        )
        let encodedState = try JSONEncoder().encode(state)
        XCTAssertEqual(try JSONDecoder().decode(SovereignModelsStatePayload.self, from: encodedState), state)
    }

    func testLiveStatusAndCaptionSemanticEqualityIgnoresTimestamp() {
        let baseStatus = SovereignLiveStatusPayload(
            captureStateName: "LISTENING",
            sessionId: "sess-1",
            sessionClipsCount: 4,
            inputDeviceName: "Built-in Mic",
            vadBackendLabel: "Silero VAD",
            interruptionReason: nil,
            captureError: nil,
            isTranscribing: false,
            isExtracting: false,
            activeSegmentSequence: nil,
            queuedCount: 0,
            lastProviderUsed: "Maya",
            pipelineBackoffMessage: nil,
            pipelineError: nil,
            localAiStatusLabel: "Mode B · Gemma 4",
            localAiReady: true,
            activeLlmModelName: "gemma-4-e2b",
            asrBackendId: "maya_transcribe",
            asrScriptName: "ROMAN",
            asrLanguageName: "HINGLISH",
            llmProviderName: "GEMMA_LOCAL",
            autoTranscribe: true,
            autoExtractMemory: true,
            audioRetentionPolicyName: "SHRED_60_SECONDS",
            vadThreshold: 0.5,
            silenceTimeoutMs: 1500,
            maxSegmentDurationMs: 30000,
            audioSourceName: "VOICE_RECOGNITION",
            useStreamingAsr: true,
            privacyKillSwitch: false,
            batteryPct: 88,
            isCharging: false,
            thermalStatus: 0,
            freeStorageBytes: 20_000_000_000,
            totalStorageBytes: 64_000_000_000,
            totalClipsCount: 12,
            pendingAsrCount: 0,
            failedAsrCount: 0,
            activeAudioChunkCount: 1,
            activeAudioBytes: 320_000,
            vaultRevision: 42,
            timestampMs: 1_700_000_000_000
        )

        var timestampOnlyChanged = baseStatus
        // Decode modified JSON timestamp to construct copy cleanly without mutating let fields
        let jsonSameExceptTs = """
        {
          "captureStateName": "LISTENING",
          "sessionId": "sess-1",
          "sessionClipsCount": 4,
          "inputDeviceName": "Built-in Mic",
          "vadBackendLabel": "Silero VAD",
          "isTranscribing": false,
          "isExtracting": false,
          "queuedCount": 0,
          "lastProviderUsed": "Maya",
          "localAiStatusLabel": "Mode B · Gemma 4",
          "localAiReady": true,
          "activeLlmModelName": "gemma-4-e2b",
          "asrBackendId": "maya_transcribe",
          "asrScriptName": "ROMAN",
          "asrLanguageName": "HINGLISH",
          "llmProviderName": "GEMMA_LOCAL",
          "autoTranscribe": true,
          "autoExtractMemory": true,
          "audioRetentionPolicyName": "SHRED_60_SECONDS",
          "vadThreshold": 0.5,
          "silenceTimeoutMs": 1500,
          "maxSegmentDurationMs": 30000,
          "audioSourceName": "VOICE_RECOGNITION",
          "useStreamingAsr": true,
          "privacyKillSwitch": false,
          "batteryPct": 88,
          "isCharging": false,
          "thermalStatus": 0,
          "freeStorageBytes": 20000000000,
          "totalStorageBytes": 64000000000,
          "totalClipsCount": 12,
          "pendingAsrCount": 0,
          "failedAsrCount": 0,
          "activeAudioChunkCount": 1,
          "activeAudioBytes": 320000,
          "vaultRevision": 42,
          "timestampMs": 1700000009999
        }
        """
        timestampOnlyChanged = try! JSONDecoder().decode(SovereignLiveStatusPayload.self, from: Data(jsonSameExceptTs.utf8))
        XCTAssertNotEqual(baseStatus, timestampOnlyChanged)
        XCTAssertTrue(baseStatus.isEquivalentIgnoringTimestamp(to: timestampOnlyChanged))

        let stateChanged = SovereignLiveStatusPayload(
            captureStateName: "PAUSED_STANDBY",
            sessionId: baseStatus.sessionId,
            sessionClipsCount: baseStatus.sessionClipsCount,
            inputDeviceName: baseStatus.inputDeviceName,
            vadBackendLabel: baseStatus.vadBackendLabel,
            interruptionReason: baseStatus.interruptionReason,
            captureError: baseStatus.captureError,
            isTranscribing: baseStatus.isTranscribing,
            isExtracting: baseStatus.isExtracting,
            activeSegmentSequence: baseStatus.activeSegmentSequence,
            queuedCount: baseStatus.queuedCount,
            lastProviderUsed: baseStatus.lastProviderUsed,
            pipelineBackoffMessage: baseStatus.pipelineBackoffMessage,
            pipelineError: baseStatus.pipelineError,
            localAiStatusLabel: baseStatus.localAiStatusLabel,
            localAiReady: baseStatus.localAiReady,
            activeLlmModelName: baseStatus.activeLlmModelName,
            asrBackendId: baseStatus.asrBackendId,
            asrScriptName: baseStatus.asrScriptName,
            asrLanguageName: baseStatus.asrLanguageName,
            llmProviderName: baseStatus.llmProviderName,
            autoTranscribe: baseStatus.autoTranscribe,
            autoExtractMemory: baseStatus.autoExtractMemory,
            audioRetentionPolicyName: baseStatus.audioRetentionPolicyName,
            vadThreshold: baseStatus.vadThreshold,
            silenceTimeoutMs: baseStatus.silenceTimeoutMs,
            maxSegmentDurationMs: baseStatus.maxSegmentDurationMs,
            audioSourceName: baseStatus.audioSourceName,
            useStreamingAsr: baseStatus.useStreamingAsr,
            privacyKillSwitch: baseStatus.privacyKillSwitch,
            batteryPct: baseStatus.batteryPct,
            isCharging: baseStatus.isCharging,
            thermalStatus: baseStatus.thermalStatus,
            freeStorageBytes: baseStatus.freeStorageBytes,
            totalStorageBytes: baseStatus.totalStorageBytes,
            totalClipsCount: baseStatus.totalClipsCount,
            pendingAsrCount: baseStatus.pendingAsrCount,
            failedAsrCount: baseStatus.failedAsrCount,
            activeAudioChunkCount: baseStatus.activeAudioChunkCount,
            activeAudioBytes: baseStatus.activeAudioBytes,
            vaultRevision: baseStatus.vaultRevision,
            timestampMs: baseStatus.timestampMs
        )
        XCTAssertFalse(baseStatus.isEquivalentIgnoringTimestamp(to: stateChanged))

        let cap1 = SovereignLiveCaptionPayload(segmentSequence: 5, text: "Hello world", isFinal: false, providerName: "Maya", timestampMs: 1000)
        let cap2 = SovereignLiveCaptionPayload(segmentSequence: 5, text: "Hello world", isFinal: false, providerName: "Maya", timestampMs: 2500)
        let cap3 = SovereignLiveCaptionPayload(segmentSequence: 5, text: "Hello world!", isFinal: true, providerName: "Maya", timestampMs: 2600)
        XCTAssertTrue(cap1.isEquivalentContent(to: cap2))
        XCTAssertFalse(cap1.isEquivalentContent(to: cap3))
    }

    func testAuthenticatedL2capV2FramingAndSha256IntegrityCheck() throws {
        let hmacKey = ProtocolCrypto.randomBytes(count: 32)
        let sessionCtx = Data("srv-nonce-1|cli-nonce-1".utf8)
        let deltaReq = SovereignL2capFraming.buildAuthenticatedVaultDeltaRequest(
            sinceRevision: 55,
            sinceTimestampMs: 1_700_001_000_000,
            resumeOffsetBytes: 1024,
            sessionHmacKey: hmacKey,
            sessionContext: sessionCtx
        )
        XCTAssertEqual(deltaReq[0], SovereignL2capFraming.reqVaultDeltaAuth)
        XCTAssertEqual(deltaReq.count, 1 + 8 + 8 + 8 + 32)

        let expectedMac = SovereignL2capFraming.computeDeltaRequestMac(
            sinceRevision: 55,
            sinceTimestampMs: 1_700_001_000_000,
            resumeOffsetBytes: 1024,
            sessionHmacKey: hmacKey,
            sessionContext: sessionCtx
        )
        XCTAssertEqual(Data(deltaReq.suffix(32)), expectedMac)

        let audioReq = SovereignL2capFraming.buildAuthenticatedAudioClipRequest(
            segmentId: "seg-99",
            resumeOffsetBytes: 4096,
            sessionHmacKey: hmacKey,
            sessionContext: sessionCtx
        )
        XCTAssertEqual(audioReq[0], SovereignL2capFraming.reqAudioClipAuth)

        let payload = Data("{\"latestRevision\":10}".utf8)
        let sha = ProtocolCrypto.sha256Hex(payload)
        XCTAssertTrue(SovereignL2capFraming.verifyDeltaBundleSha256(plainJsonData: payload, expectedSha256Hex: sha))
        XCTAssertFalse(SovereignL2capFraming.verifyDeltaBundleSha256(plainJsonData: payload + Data([0x20]), expectedSha256Hex: sha))
    }

    func testDeviceModePolicyAndPushAudioAuthFraming() throws {
        XCTAssertTrue(CaptureModePolicy.isDeviceAllowedForNewSession(mode: .ambient, device: .android))
        XCTAssertTrue(CaptureModePolicy.isDeviceAllowedForNewSession(mode: .meeting, device: .android))
        XCTAssertFalse(CaptureModePolicy.isDeviceAllowedForNewSession(mode: .voiceJournal, device: .android))
        XCTAssertFalse(CaptureModePolicy.isDeviceAllowedForNewSession(mode: .quickCapture, device: .android))
        XCTAssertTrue(CaptureModePolicy.isDeviceAllowedForNewSession(mode: .voiceJournal, device: .iphone))
        XCTAssertTrue(CaptureModePolicy.isDeviceAllowedForNewSession(mode: .quickCapture, device: .iphone))
        XCTAssertFalse(CaptureModePolicy.canIphoneCapture(modeName: "MEETING"))
        XCTAssertFalse(CaptureModePolicy.canAndroidCapture(modeName: "VOICE_JOURNAL"))

        let hmacKey = ProtocolCrypto.randomBytes(count: 32)
        let sessionCtx = Data("srv-push|cli-push".utf8)
        let fakeWav = Data(repeating: 0x2B, count: 4096)
        let sha = ProtocolCrypto.sha256Hex(fakeWav)
        let req = SovereignL2capFraming.buildAuthenticatedPushAudioRequest(
            sessionId: "ip_sess_1",
            segmentId: "ip_seg_1",
            resumeOffsetBytes: 512,
            totalBytes: Int64(fakeWav.count),
            sha256Hex: sha,
            sessionHmacKey: hmacKey,
            sessionContext: sessionCtx
        )
        XCTAssertEqual(req[0], SovereignL2capFraming.reqPushAudioAuth)
        let expectedMac = SovereignL2capFraming.computePushAudioRequestMac(
            sessionId: "ip_sess_1",
            segmentId: "ip_seg_1",
            resumeOffsetBytes: 512,
            totalBytes: Int64(fakeWav.count),
            sha256Hex: sha,
            sessionHmacKey: hmacKey,
            sessionContext: sessionCtx
        )
        XCTAssertEqual(Data(req.suffix(32)), expectedMac)
    }

    func testV3ProtocolModelsAndSyncTierRoundTrip() throws {
        let bundle = SovereignSyncDeltaBundle(
            latestRevision: 88,
            fullSnapshot: false,
            serverTimeMs: 4_000,
            summaries: [
                RemoteSummaryDto(
                    summaryId: "sum-1",
                    summaryTypeName: "SESSION",
                    title: "Board Review",
                    periodStartMs: 1_000,
                    periodEndMs: 2_000,
                    sessionId: "sess-1",
                    markdownBody: "# Brief",
                    createdAtMs: 2_000,
                    tldr: "Board approved budget.",
                    templateKey: "EXECUTIVE_BRIEF"
                )
            ],
            protocolVersion: 3,
            syncTier: .tier1Exec,
            hasMoreTranscripts: true,
            speakerTurns: [
                RemoteSpeakerTurnDto(
                    turnId: "t-1",
                    sessionId: "sess-1",
                    speakerLabel: "Speaker 1",
                    speakerDisplayName: "Meera",
                    text: "Approved.",
                    startTimeMs: 1_000,
                    endTimeMs: 1_500
                )
            ],
            bookmarks: [
                RemoteSessionBookmarkDto(
                    bookmarkId: "bm-1",
                    sessionId: "sess-1",
                    timestampMs: 1_200,
                    relativeMs: 200,
                    label: "Decision"
                )
            ]
        )

        let data = try JSONEncoder().encode(bundle)
        let decoded = try JSONDecoder().decode(SovereignSyncDeltaBundle.self, from: data)
        XCTAssertEqual(decoded.syncTier, .tier1Exec)
        XCTAssertTrue(decoded.hasMoreTranscripts)
        XCTAssertEqual(decoded.summaries.first?.tldr, "Board approved budget.")
        XCTAssertEqual(decoded.speakerTurns.first?.speakerDisplayName, "Meera")
        XCTAssertEqual(decoded.bookmarks.first?.label, "Decision")

        let errData = try JSONEncoder().encode(ProtocolErrorCode.audioAlreadyShredded)
        let errDecoded = try JSONDecoder().decode(ProtocolErrorCode.self, from: errData)
        XCTAssertEqual(errDecoded, .audioAlreadyShredded)

        let mut = SovereignVaultMutationPayload(
            type: .renameSpeakerCluster,
            sessionId: "sess-1",
            speakerLabel: "Speaker 1",
            ownerName: "Meera"
        )
        let mutDecoded = try JSONDecoder().decode(SovereignVaultMutationPayload.self, from: try JSONEncoder().encode(mut))
        XCTAssertEqual(mutDecoded.type, .renameSpeakerCluster)
        XCTAssertEqual(mutDecoded.ownerName, "Meera")
    }
}
