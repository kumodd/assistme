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
        XCTAssertTrue(CaptureModePolicy.canMacosCapture(modeName: "MEETING"))
        XCTAssertFalse(CaptureModePolicy.canMacosCapture(modeName: "AMBIENT"))
        XCTAssertFalse(CaptureModePolicy.canMacosCapture(modeName: "VOICE_JOURNAL"))
        XCTAssertTrue(CaptureModePolicy.canCompanionPushAudio(modeName: "MEETING", captureDeviceName: "MACOS"))
        XCTAssertTrue(CaptureModePolicy.canCompanionPushAudio(modeName: "MEETING", sourceDeviceId: "mac_123"))
        XCTAssertFalse(CaptureModePolicy.canCompanionPushAudio(modeName: "AMBIENT", captureDeviceName: "MACOS"))
        XCTAssertFalse(CaptureModePolicy.canCompanionPushAudio(modeName: "MEETING", captureDeviceName: "IPHONE"))

        let macSeg = IphoneAudioSegmentDescriptor(
            segmentId: "mac_sys_1",
            sessionId: "mac_mtg_1",
            sequenceNumber: 2,
            startTimestampMs: 1_000,
            endTimestampMs: 2_000,
            durationMs: 1_000,
            wavSizeBytes: 32_044,
            sha256Checksum: "def",
            audioStreamRole: "SYSTEM"
        )
        let macReq = RegisterIphoneAudioSessionRequestPayload(
            sessionId: "mac_mtg_1",
            captureModeName: "MEETING",
            sourceDeviceId: "mac_cli1",
            startTimestampMs: 1_000,
            segments: [macSeg],
            captureDeviceName: "MACOS"
        )
        let macDecoded = try JSONDecoder().decode(RegisterIphoneAudioSessionRequestPayload.self, from: JSONEncoder().encode(macReq))
        XCTAssertEqual(macDecoded.captureDeviceName, "MACOS")
        XCTAssertEqual(macDecoded.segments.first?.audioStreamRole, "SYSTEM")

        // Legacy JSON without captureDeviceName/audioStreamRole still decodes cleanly
        let legacyJson = #"{"sessionId":"ip_1","captureModeName":"VOICE_JOURNAL","sourceDeviceId":"ip_dev","startTimestampMs":10,"segments":[{"segmentId":"s1","sessionId":"ip_1","sequenceNumber":1,"startTimestampMs":10,"endTimestampMs":20,"durationMs":10,"wavSizeBytes":44,"sha256Checksum":"00"}]}"#
        let legacyDecoded = try JSONDecoder().decode(RegisterIphoneAudioSessionRequestPayload.self, from: Data(legacyJson.utf8))
        XCTAssertNil(legacyDecoded.captureDeviceName)
        XCTAssertNil(legacyDecoded.segments.first?.audioStreamRole)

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

    func testThinkingTelemetryFieldsRoundTripAndDecodeLegacyJson() throws {
        let req = SovereignAskRequestPayload(
            queryId: "q-think",
            question: "Compare Q3 and Q4 pipeline risks",
            thinkingBudget: 512,
            preferredModelId: "qwen3-1.7b"
        )
        let reqDecoded = try JSONDecoder().decode(SovereignAskRequestPayload.self, from: try JSONEncoder().encode(req))
        XCTAssertEqual(reqDecoded.thinkingBudget, 512)
        XCTAssertEqual(reqDecoded.preferredModelId, "qwen3-1.7b")

        let ev = SovereignAskStreamEventPayload(
            queryId: "q-think",
            deltaText: "",
            isFinal: false,
            stageLabel: "Thinking…",
            stageCode: "THINKING",
            activeModelId: "qwen3-1.7b",
            activeToolName: "search_commitments",
            thinkingTokens: 96,
            thinkingDurationMs: 3_400,
            elapsedMs: 5_200
        )
        let evDecoded = try JSONDecoder().decode(SovereignAskStreamEventPayload.self, from: try JSONEncoder().encode(ev))
        XCTAssertEqual(evDecoded.stageCode, "THINKING")
        XCTAssertEqual(evDecoded.activeModelId, "qwen3-1.7b")
        XCTAssertEqual(evDecoded.activeToolName, "search_commitments")
        XCTAssertEqual(evDecoded.thinkingTokens, 96)
        XCTAssertEqual(evDecoded.thinkingDurationMs, 3_400)
        XCTAssertEqual(evDecoded.elapsedMs, 5_200)

        let model = RemoteModelItemDto(
            modelId: "qwen3-1.7b",
            categoryName: "LLM",
            displayName: "Qwen3 1.7B",
            recommendedTier: "Tier 0",
            isPresent: true,
            isLoaded: true,
            sizeBytes: 931_900_000,
            approxDownloadMb: 932,
            supportsThinking: true
        )
        let modelDecoded = try JSONDecoder().decode(RemoteModelItemDto.self, from: try JSONEncoder().encode(model))
        XCTAssertTrue(modelDecoded.supportsThinking)

        let legacyReq = try JSONDecoder().decode(
            SovereignAskRequestPayload.self,
            from: Data(#"{"queryId":"q-legacy","question":"Hi"}"#.utf8)
        )
        XCTAssertNil(legacyReq.thinkingBudget)
        XCTAssertNil(legacyReq.preferredModelId)

        let legacyEv = try JSONDecoder().decode(
            SovereignAskStreamEventPayload.self,
            from: Data(#"{"queryId":"q-legacy","deltaText":"Hi","isFinal":true}"#.utf8)
        )
        XCTAssertNil(legacyEv.stageCode)
        XCTAssertNil(legacyEv.activeModelId)
        XCTAssertNil(legacyEv.activeToolName)
        XCTAssertEqual(legacyEv.thinkingTokens, 0)
        XCTAssertEqual(legacyEv.thinkingDurationMs, 0)
        XCTAssertEqual(legacyEv.elapsedMs, 0)

        let legacyModel = try JSONDecoder().decode(
            RemoteModelItemDto.self,
            from: Data(#"{"modelId":"gemma-3-1b","categoryName":"LLM","displayName":"Gemma 3 1B","recommendedTier":"Tier 0","isPresent":true,"isLoaded":false,"sizeBytes":0,"approxDownloadMb":600}"#.utf8)
        )
        XCTAssertFalse(legacyModel.supportsThinking)
    }

    func testVaultModelAdvisorCoversAllDecisionStatesAndRamProfiles() {
        let qwen = RemoteModelItemDto(
            modelId: "qwen3-1.7b",
            categoryName: "LLM",
            displayName: "Qwen3 1.7B",
            recommendedTier: "Tier 0 (6GB)",
            isPresent: false,
            isLoaded: false,
            sizeBytes: 0,
            approxDownloadMb: 932,
            supportsThinking: true
        )
        let gemmaE2b = RemoteModelItemDto(
            modelId: "gemma-4-e2b",
            categoryName: "LLM",
            displayName: "Gemma 4 E2B",
            recommendedTier: "Tier 1 (12GB)",
            isPresent: false,
            isLoaded: false,
            sizeBytes: 0,
            approxDownloadMb: 2468,
            supportsThinking: true
        )
        let gemmaE4b = RemoteModelItemDto(
            modelId: "gemma-4-e4b",
            categoryName: "LLM",
            displayName: "Gemma 4 E4B",
            recommendedTier: "Tier 2 (16GB)",
            isPresent: false,
            isLoaded: false,
            sizeBytes: 0,
            approxDownloadMb: 4200,
            supportsThinking: true
        )

        func makeState(ram: Float, models: [RemoteModelItemDto]) -> SovereignModelsStatePayload {
            SovereignModelsStatePayload(
                activeProfileLabel: "Test",
                tierOverrideName: "AUTO",
                detectedRamGb: ram,
                totalPssMb: 400,
                hardPssLimitMb: 3750,
                freeStorageBytes: 20_000_000_000,
                preferredLlmModelId: "auto",
                activeAsrBackendId: "whisper_tiny",
                activeEmbeddingBackendId: "multilingual-e5-small",
                models: models
            )
        }

        // 1. Offline
        if case .offline = VaultModelAdvisor.evaluate(prompt: "Hi", modelsState: makeState(ram: 5.3, models: [qwen]), isBleReady: false) {
            // ok
        } else {
            XCTFail("Expected .offline when BLE not ready")
        }

        // 2. Not downloaded — 5 GB recommends Qwen3 1.7B
        if case .notDownloaded(let rec, _, _, _) = VaultModelAdvisor.evaluate(prompt: "Compare options", modelsState: makeState(ram: 5.3, models: [qwen, gemmaE2b, gemmaE4b]), isBleReady: true) {
            XCTAssertEqual(rec?.modelId, "qwen3-1.7b")
        } else {
            XCTFail("Expected .notDownloaded recommending qwen3-1.7b on 5.3 GB")
        }

        // Not downloaded — 12 GB recommends Gemma 4 E2B
        if case .notDownloaded(let rec, _, _, _) = VaultModelAdvisor.evaluate(prompt: "Analyze tradeoffs", modelsState: makeState(ram: 12.0, models: [qwen, gemmaE2b, gemmaE4b]), isBleReady: true) {
            XCTAssertEqual(rec?.modelId, "gemma-4-e2b")
        } else {
            XCTFail("Expected .notDownloaded recommending gemma-4-e2b on 12 GB")
        }

        // Not downloaded — 16 GB recommends Gemma 4 E4B
        if case .notDownloaded(let rec, _, _, _) = VaultModelAdvisor.evaluate(prompt: "Analyze tradeoffs", modelsState: makeState(ram: 16.0, models: [qwen, gemmaE2b, gemmaE4b]), isBleReady: true) {
            XCTAssertEqual(rec?.modelId, "gemma-4-e4b")
        } else {
            XCTFail("Expected .notDownloaded recommending gemma-4-e4b on 16 GB")
        }

        // 3. Downloading
        let qwenDownloading = RemoteModelItemDto(
            modelId: "qwen3-1.7b",
            categoryName: "LLM",
            displayName: "Qwen3 1.7B",
            recommendedTier: "Tier 0",
            isPresent: false,
            isLoaded: false,
            sizeBytes: 0,
            approxDownloadMb: 932,
            downloadState: "DOWNLOADING",
            downloadProgress: 0.45,
            supportsThinking: true
        )
        if case .downloading(let m, _, let prog, _) = VaultModelAdvisor.evaluate(prompt: "Summarize today", modelsState: makeState(ram: 5.3, models: [qwenDownloading]), isBleReady: true) {
            XCTAssertEqual(m.modelId, "qwen3-1.7b")
            XCTAssertEqual(prog, 0.45, accuracy: 0.01)
        } else {
            XCTFail("Expected .downloading")
        }

        // 4. Downloaded but not loaded
        let qwenPresent = RemoteModelItemDto(
            modelId: "qwen3-1.7b",
            categoryName: "LLM",
            displayName: "Qwen3 1.7B",
            recommendedTier: "Tier 0",
            isPresent: true,
            isLoaded: false,
            sizeBytes: 931_900_000,
            approxDownloadMb: 932,
            supportsThinking: true
        )
        if case .downloadedNotLoaded(let m, _, _, _) = VaultModelAdvisor.evaluate(prompt: "Summarize meeting", modelsState: makeState(ram: 5.3, models: [qwenPresent]), isBleReady: true) {
            XCTAssertEqual(m.modelId, "qwen3-1.7b")
        } else {
            XCTFail("Expected .downloadedNotLoaded")
        }

        // 5. Ready loaded
        let qwenLoaded = RemoteModelItemDto(
            modelId: "qwen3-1.7b",
            categoryName: "LLM",
            displayName: "Qwen3 1.7B",
            recommendedTier: "Tier 0",
            isPresent: true,
            isLoaded: true,
            sizeBytes: 931_900_000,
            approxDownloadMb: 932,
            supportsThinking: true
        )
        if case .readyLoaded(let m, let profile, _, _) = VaultModelAdvisor.evaluate(prompt: "Why did revenue drop and compare plans?", modelsState: makeState(ram: 5.3, models: [qwenLoaded]), isBleReady: true) {
            XCTAssertEqual(m.modelId, "qwen3-1.7b")
            XCTAssertEqual(profile, AskTaskProfile.multiStepComparison)
            XCTAssertEqual(ThinkingModePreference.auto.resolvedBudget(for: m, profile: profile), 256)
            XCTAssertEqual(ThinkingModePreference.off.resolvedBudget(for: m, profile: profile), 0)
            XCTAssertEqual(ThinkingModePreference.deep.resolvedBudget(for: m, profile: profile), 512)
        } else {
            XCTFail("Expected .readyLoaded")
        }

        XCTAssertTrue(VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: "What day, date, and time is it right now?"))
        XCTAssertTrue(VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: "hi"))
        XCTAssertTrue(VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: "Hey Sunbo!"))
        XCTAssertTrue(VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: "What can you do?"))
        XCTAssertTrue(VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: "Vault status"))
        XCTAssertTrue(VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: "What tasks do I have?"))
        XCTAssertTrue(VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: "List my meetings this week"))
        XCTAssertFalse(VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: "Summarize my last meeting"))
        XCTAssertFalse(VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: "Analyze why Q4 revenue dropped"))
    }

    func testSovereignVaultDiscoveryDeduplicatorHandlesRpaRotationAndStalePruning() {
        var dedup = SovereignVaultDiscoveryDeduplicator()
        let uuid1 = UUID(uuidString: "11111111-1111-1111-1111-111111111111")!
        let uuid2 = UUID(uuidString: "22222222-2222-2222-2222-222222222222")!
        let uuid3 = UUID(uuidString: "33333333-3333-3333-3333-333333333333")!
        let otherUuid = UUID(uuidString: "44444444-4444-4444-4444-444444444444")!

        // Initial discovery with specific name
        let r1 = dedup.upsert(peripheralUuid: uuid1, name: "Motorola Vault", rssi: -68, deviceTagHex: "AABBCCDDEEFF0011", nowMs: 1_000)
        XCTAssertNil(r1.replacedPeripheralUuid)
        XCTAssertTrue(r1.changedStructure)

        // Android rotates RPA MAC (uuid2), emits generic fallback name + sentinel RSSI 127
        let r2 = dedup.upsert(peripheralUuid: uuid2, name: "Sunbo Sovereign Vault", rssi: 127, deviceTagHex: "aabbccddeeff0011", nowMs: 2_000)
        XCTAssertEqual(r2.replacedPeripheralUuid, uuid1)
        XCTAssertTrue(r2.changedStructure)

        // Android rotates RPA MAC again (uuid3) with valid stronger RSSI
        let r3 = dedup.upsert(peripheralUuid: uuid3, name: "", rssi: -55, deviceTagHex: "AABBCCDDEEFF0011", nowMs: 3_000)
        XCTAssertEqual(r3.replacedPeripheralUuid, uuid2)
        XCTAssertTrue(r3.changedStructure)

        // Distinct second Vault with weaker RSSI
        dedup.upsert(peripheralUuid: otherUuid, name: "Office Vault", rssi: -79, deviceTagHex: "9988776655443322", nowMs: 18_000)

        let results = dedup.sortedResults()
        XCTAssertEqual(results.count, 2)
        XCTAssertEqual(results[0].peripheralUuid, uuid3)
        XCTAssertEqual(results[0].name, "Motorola Vault")
        XCTAssertEqual(results[0].rssi, -55)
        XCTAssertEqual(results[1].peripheralUuid, otherUuid)
        XCTAssertEqual(results[1].name, "Office Vault")

        // Prune stale (>15s old) -> first Vault removed, second remains
        let pruned = dedup.pruneStale(nowMs: 20_000, maxAgeMs: 15_000)
        XCTAssertEqual(pruned, [uuid3])
        XCTAssertEqual(dedup.sortedResults().map(\.peripheralUuid), [otherUuid])
    }

    func testMarkdownBlockParserCoversRichBlocksAndStreamingCodeFence() {
        let md = """
        # Executive Recap
        Key summary line one.
        Continued summary line two.

        - Top bullet [S1]
          - Nested bullet [01:15]
        1. First step
        2. Second step
        - [ ] Open task
        - [x] Done task

        > Important quote line 1
        > Important quote line 2

        | Owner | Item |
        | --- | --- |
        | Maya | Ship build |
        | Sam | Verify BLE |

        ---

        ```swift
        let x = 42
        ```

        ```json
        {"streaming": true
        """

        let blocks = MarkdownBlockParser.parse(md)
        XCTAssertTrue(blocks.contains(.heading(level: 1, text: "Executive Recap")))
        XCTAssertTrue(blocks.contains(.paragraph(text: "Key summary line one.\nContinued summary line two.")))
        XCTAssertTrue(blocks.contains(.bullet(indent: 0, text: "Top bullet [S1]")))
        XCTAssertTrue(blocks.contains(.bullet(indent: 1, text: "Nested bullet [01:15]")))
        XCTAssertTrue(blocks.contains(.numbered(index: "1", indent: 0, text: "First step")))
        XCTAssertTrue(blocks.contains(.numbered(index: "2", indent: 0, text: "Second step")))
        XCTAssertTrue(blocks.contains(.checkbox(checked: false, indent: 0, text: "Open task")))
        XCTAssertTrue(blocks.contains(.checkbox(checked: true, indent: 0, text: "Done task")))
        XCTAssertTrue(blocks.contains(.blockquote(text: "Important quote line 1\nImportant quote line 2")))
        XCTAssertTrue(blocks.contains(.table(headers: ["Owner", "Item"], rows: [["Maya", "Ship build"], ["Sam", "Verify BLE"]])))
        XCTAssertTrue(blocks.contains(.divider))
        XCTAssertTrue(blocks.contains(.codeBlock(language: "swift", code: "let x = 42")))
        XCTAssertTrue(blocks.contains(.codeBlock(language: "json", code: "{\"streaming\": true")))

        let citations = MarkdownBlockParser.extractCitationTokens(from: md)
        XCTAssertEqual(citations, ["S1", "01:15"])
    }

    func testTimelineAiPromptsClassifyAndRenderStructuredMarkdown() {
        let gemma = RemoteModelItemDto(
            modelId: "gemma-4-e2b",
            categoryName: "LLM",
            displayName: "Gemma 4 E2B",
            recommendedTier: "Mode B",
            isPresent: true,
            isLoaded: true,
            sizeBytes: 2_300_000_000,
            approxDownloadMb: 2300,
            supportsThinking: false
        )
        let qwen = RemoteModelItemDto(
            modelId: "qwen3-1.7b",
            categoryName: "LLM",
            displayName: "Qwen3 1.7B",
            recommendedTier: "Tier 0",
            isPresent: true,
            isLoaded: false,
            sizeBytes: 932_000_000,
            approxDownloadMb: 932,
            supportsThinking: true
        )
        let state = SovereignModelsStatePayload(
            activeProfileLabel: "Mode B",
            tierOverrideName: "AUTO",
            detectedRamGb: 7.6,
            totalPssMb: 877,
            hardPssLimitMb: 3750,
            freeStorageBytes: 32_000_000_000,
            preferredLlmModelId: "gemma-4-e2b",
            activeAsrBackendId: "whisper_base",
            activeEmbeddingBackendId: "minilm",
            models: [gemma, qwen]
        )

        let prompts: [(String, AskTaskProfile)] = [
            ("Summarize key takeaways from all transcripts in crisp Markdown bullets with headings.", .summary),
            ("List all action items, owners, and deadlines from all transcripts as a Markdown checklist or table.", .summary),
            ("Separate confirmed decisions from tentative ideas in all transcripts.", .fastFact),
            ("Highlight risks, objections, and unresolved blockers mentioned in all transcripts.", .summary),
            ("Draft a concise follow-up email summarizing all transcripts and next steps.", .fastFact)
        ]

        for (prompt, expectedProfile) in prompts {
            XCTAssertFalse(VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: prompt), "Prompt should hit LLM: \(prompt)")
            if case .readyLoaded(let model, let profile, _, _) = VaultModelAdvisor.evaluate(prompt: prompt, modelsState: state, isBleReady: true) {
                XCTAssertEqual(model.modelId, "gemma-4-e2b")
                XCTAssertEqual(profile, expectedProfile)
            } else {
                XCTFail("Expected .readyLoaded for \(prompt)")
            }
        }
        XCTAssertTrue(VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: "Vault status"))

        // Verify realistic Summary + Action Items Markdown parses cleanly
        let aiSummary = """
        ### Key Takeaways
        - Shipped BLE deduplication across RPA rotations [S1]
        - Reduced Qwen3 CPU summarize latency to 34s [S2]

        ### Action Items
        - [ ] Verify iPhone pairing flow on hardware
        - [x] Fix notification shedding on Android

        | Owner | Task | Due |
        | --- | --- | --- |
        | Maya | Test Timeline AI | Today |
        | Sam | Confirm BLE reconnect | Mon |
        """
        let parsed = MarkdownBlockParser.parse(aiSummary)
        XCTAssertTrue(parsed.contains(.heading(level: 3, text: "Key Takeaways")))
        XCTAssertTrue(parsed.contains(.checkbox(checked: false, indent: 0, text: "Verify iPhone pairing flow on hardware")))
        XCTAssertTrue(parsed.contains(.checkbox(checked: true, indent: 0, text: "Fix notification shedding on Android")))
        XCTAssertTrue(parsed.contains(.table(headers: ["Owner", "Task", "Due"], rows: [["Maya", "Test Timeline AI", "Today"], ["Sam", "Confirm BLE reconnect", "Mon"]])))
        XCTAssertEqual(MarkdownBlockParser.extractCitationTokens(from: aiSummary), ["S1", "S2"])
    }

    func testPacketReassemblerHandlesLargeMarkdownOverMinAttMtu() throws {
        let encKey = ProtocolCrypto.randomBytes(count: 32)
        let hmacKey = ProtocolCrypto.randomBytes(count: 32)
        let ctx = Data("ble-summary-ctx".utf8)
        let largeBody = String(repeating: "- Action item owner Maya due Friday with detailed evidence [S1].\n", count: 40)
        XCTAssertGreaterThan(largeBody.utf8.count, 2_500)

        let ev = SovereignAskStreamEventPayload(
            queryId: "q-large-summary",
            chunkSeq: 12,
            deltaText: "",
            isFinal: true,
            fullAnswer: largeBody,
            providerUsed: "LiteRT-LM (gemma-4-e2b)",
            grounded: true
        )
        let payload = try JSONEncoder().encode(ev)
        let wire = try ProtocolEnvelope(
            flags: ProtocolEnvelope.flagAuthenticated,
            msgType: .statusEvent,
            opCode: StatusEventType.svAskStreamEvent.rawValue,
            commandId: UUID().uuidString.lowercased(),
            sequenceNumber: 0,
            timestampMs: 1_700_000_000_000,
            ttlMs: 30_000,
            payload: payload
        )
        .encryptPayload(sessionEncryptionKey: encKey)
        .signedWith(hmacKey: hmacKey, sessionContext: ctx)
        .encode()

        let frames = BleChunkFraming.split(messageBytes: wire, maxWriteBytes: BleChunkFraming.minAttMtu - 3, msgId: 99)
        XCTAssertGreaterThan(frames.count, 100)

        let reassembler = PacketReassembler()
        var out: Data?
        let baseMs: Int64 = 1_000_000
        // Simulate slow delivery across 20s (exceeds old 15s timeout, passes new 45s timeout)
        for (idx, frame) in frames.enumerated() {
            out = reassembler.acceptFrame(frame, nowMs: baseMs + Int64(idx) * 150)
        }
        XCTAssertEqual(out, wire)
        let decoded = try ProtocolEnvelope.decode(try XCTUnwrap(out))
        XCTAssertTrue(decoded.verifyHmac(hmacKey: hmacKey, sessionContext: ctx))
        let decrypted = try decoded.decryptPayload(sessionEncryptionKey: encKey)
        let roundTrip = try JSONDecoder().decode(SovereignAskStreamEventPayload.self, from: decrypted.payload)
        XCTAssertEqual(roundTrip.fullAnswer, largeBody)
    }

    func testVaultModelStationSummaryOneClickLoadAllAndRamRecommendations() {
        let llm = RemoteModelItemDto(
            modelId: "qwen3-1.7b",
            categoryName: "LLM",
            displayName: "Qwen3 1.7B",
            recommendedTier: "Tier 0",
            isPresent: true,
            isLoaded: false,
            sizeBytes: 931_900_000,
            approxDownloadMb: 1100,
            supportsThinking: true
        )
        let asr = RemoteModelItemDto(
            modelId: "whisper_base",
            categoryName: "ASR",
            displayName: "Whisper Base",
            recommendedTier: "Tier 0",
            isPresent: true,
            isLoaded: false,
            sizeBytes: 140_000_000,
            approxDownloadMb: 140
        )
        let emb = RemoteModelItemDto(
            modelId: "minilm",
            categoryName: "EMBEDDINGS",
            displayName: "MiniLM",
            recommendedTier: "Tier 0",
            isPresent: false,
            isLoaded: false,
            sizeBytes: 0,
            approxDownloadMb: 90
        )
        let state = SovereignModelsStatePayload(
            activeProfileLabel: "Balanced",
            tierOverrideName: "AUTO",
            detectedRamGb: 6.0,
            totalPssMb: 500,
            hardPssLimitMb: 3500,
            freeStorageBytes: 4 * 1024 * 1024 * 1024,
            preferredLlmModelId: "qwen3-1.7b",
            activeAsrBackendId: "whisper_base",
            activeEmbeddingBackendId: "minilm",
            models: [asr, emb, llm]
        )

        let station = VaultModelAdvisor.summarizeStation(modelsState: state)
        XCTAssertFalse(station.allCoreLoaded)
        XCTAssertTrue(station.canOneClickLoadAll)
        // Strictly Text (LLM) first!
        XCTAssertEqual(station.unloadedDownloadedModelsTextFirst.map(\.modelId), ["qwen3-1.7b", "whisper_base"])
        XCTAssertEqual(station.missingCategories.map(\.categoryName), ["EMBEDDINGS"])
        XCTAssertEqual(station.missingCategories.first?.recommendedDownload?.modelId, "minilm")
        XCTAssertTrue(station.capacitySummaryLabel.contains("6.0 GB RAM"))
        XCTAssertTrue(station.capacitySummaryLabel.contains("4.0 GB free"))

        // With 2 downloaded LLMs -> canOneClickLoadAll becomes false (user picks)
        let llm2 = RemoteModelItemDto(
            modelId: "gemma-4-e2b",
            categoryName: "LLM",
            displayName: "Gemma 4 E2B",
            recommendedTier: "Tier 1",
            isPresent: true,
            isLoaded: false,
            sizeBytes: 2_000_000_000,
            approxDownloadMb: 2000
        )
        let multiState = SovereignModelsStatePayload(
            activeProfileLabel: "Balanced",
            tierOverrideName: "AUTO",
            detectedRamGb: 8.0,
            totalPssMb: 500,
            hardPssLimitMb: 3500,
            freeStorageBytes: 4 * 1024 * 1024 * 1024,
            preferredLlmModelId: "qwen3-1.7b",
            activeAsrBackendId: "whisper_base",
            activeEmbeddingBackendId: "minilm",
            models: [llm, llm2, asr, emb]
        )
        XCTAssertFalse(VaultModelAdvisor.summarizeStation(modelsState: multiState).canOneClickLoadAll)
    }

    func testLiveStatusLoadedModelFlagsBackwardsCompatibilityAndRoundTrip() throws {
        // Legacy payload without new model-loaded fields decodes with safe false/nil defaults
        let legacyJson = #"{"captureStateName":"IDLE"}"#
        let legacy = try JSONDecoder().decode(SovereignLiveStatusPayload.self, from: Data(legacyJson.utf8))
        XCTAssertFalse(legacy.textModelLoaded)
        XCTAssertNil(legacy.loadedTextModelId)
        XCTAssertFalse(legacy.asrModelLoaded)
        XCTAssertFalse(legacy.embeddingModelLoaded)

        // New payload round-trips all 4 flags and isEquivalentIgnoringTimestamp respects changes
        let loaded = SovereignLiveStatusPayload(
            captureStateName: "IDLE",
            timestampMs: 100,
            textModelLoaded: true,
            loadedTextModelId: "qwen3-1.7b",
            asrModelLoaded: true,
            embeddingModelLoaded: false
        )
        let encoded = try JSONEncoder().encode(loaded)
        let decoded = try JSONDecoder().decode(SovereignLiveStatusPayload.self, from: encoded)
        XCTAssertTrue(decoded.textModelLoaded)
        XCTAssertEqual(decoded.loadedTextModelId, "qwen3-1.7b")
        XCTAssertTrue(decoded.asrModelLoaded)
        XCTAssertFalse(decoded.embeddingModelLoaded)

        let unloaded = SovereignLiveStatusPayload(
            captureStateName: "IDLE",
            timestampMs: 200,
            textModelLoaded: false,
            loadedTextModelId: nil,
            asrModelLoaded: true,
            embeddingModelLoaded: false
        )
        XCTAssertFalse(loaded.isEquivalentIgnoringTimestamp(to: unloaded))
    }

    func testSpeechAudioCodecImaAdpcmCompressionRatioAndSnr() {
        let sr = 16_000
        let count = sr * 2
        let pcm: [Int16] = (0..<count).map { i in
            let t = Double(i) / Double(sr)
            let v = 0.35 * sin(2.0 * .pi * 440.0 * t) + 0.20 * sin(2.0 * .pi * 1150.0 * t)
            return Int16(max(-32768.0, min(32767.0, v * 32_767.0)))
        }
        let rawWav = SpeechAudioCodec.encodePcm16Wav(samples: pcm, sampleRateHz: sr)
        let compressed = SpeechAudioCodec.encodePcm16ToImaAdpcmWav(samples: pcm, sampleRateHz: sr)

        XCTAssertTrue(SpeechAudioCodec.isImaAdpcmWav(compressed))
        XCTAssertFalse(SpeechAudioCodec.isImaAdpcmWav(rawWav))
        XCTAssertLessThan(Double(compressed.count), Double(rawWav.count) * 0.28)
        XCTAssertEqual(SpeechAudioCodec.durationMs(forWavData: compressed), 2_000)

        guard let (decoded, outSr) = SpeechAudioCodec.decodeImaAdpcmWavToPcm16(compressed) else {
            return XCTFail("IMA-ADPCM decode returned nil")
        }
        XCTAssertEqual(outSr, sr)
        XCTAssertEqual(decoded.count, count)

        var sigPower = 0.0
        var noisePower = 0.0
        for i in 0..<count {
            let s = Double(pcm[i])
            let e = s - Double(decoded[i])
            sigPower += s * s
            noisePower += e * e
        }
        let snrDb = 10.0 * log10(sigPower / max(1.0, noisePower))
        XCTAssertGreaterThan(snrDb, 30.0)
    }

    func testSpeechActivityDetectorFiltersSilenceAndExtractsUtterances() {
        let sr = 16_000
        let vad = SpeechActivityDetector()

        let silence3s = [Int16](repeating: 0, count: sr * 3)
        let speech2s: [Int16] = (0..<(sr * 2)).map { i in
            let t = Double(i) / Double(sr)
            let v = 0.18 * sin(2.0 * .pi * 520.0 * t) + 0.10 * sin(2.0 * .pi * 1240.0 * t)
            return Int16(v * 32_767.0)
        }
        let silence2s = [Int16](repeating: 0, count: sr * 2)
        // Low-level constant ambient hiss (~ -58 dBFS)
        let lowNoise1s: [Int16] = (0..<sr).map { i in
            Int16((i % 3 == 0 ? 1 : -1) * 40)
        }

        var utterances: [SpeechUtterance] = []
        utterances.append(contentsOf: vad.process(samples: silence3s, chunkEndTimestampMs: 3_000))
        utterances.append(contentsOf: vad.process(samples: speech2s, chunkEndTimestampMs: 5_000))
        utterances.append(contentsOf: vad.process(samples: silence2s, chunkEndTimestampMs: 7_000))
        utterances.append(contentsOf: vad.process(samples: lowNoise1s, chunkEndTimestampMs: 8_000))
        if let tail = vad.flush(endTimestampMs: 8_000) {
            utterances.append(tail)
        }

        XCTAssertGreaterThan(vad.filteredSilentFrames, 150)
        XCTAssertEqual(utterances.count, 1)
        if let first = utterances.first {
            // Includes ~0.36s pre-roll + 2s speech + ~0.9s hangover (excludes >4.5s of dead silence)
            XCTAssertGreaterThanOrEqual(first.durationMs, 1_900)
            XCTAssertLessThanOrEqual(first.durationMs, 3_600)
        }
    }

    func testAutoLoadAllModelsActionsAndLegacyStateDecoding() throws {
        let loadAllReq = SovereignModelActionRequestPayload(action: .loadAllModels)
        let toggleReq = SovereignModelActionRequestPayload(action: .setAutoLoadAllModels, value: "true")
        XCTAssertEqual(try JSONDecoder().decode(SovereignModelActionRequestPayload.self, from: JSONEncoder().encode(loadAllReq)), loadAllReq)
        XCTAssertEqual(try JSONDecoder().decode(SovereignModelActionRequestPayload.self, from: JSONEncoder().encode(toggleReq)), toggleReq)

        let state = SovereignModelsStatePayload(
            activeProfileLabel: "Mode B",
            tierOverrideName: "AUTO",
            detectedRamGb: 12.0,
            totalPssMb: 1200,
            hardPssLimitMb: 4200,
            freeStorageBytes: 8_000_000_000,
            preferredLlmModelId: "qwen3-1.7b",
            activeAsrBackendId: "whisper_base",
            activeEmbeddingBackendId: "minilm",
            autoLoadAllModels: true
        )
        let decoded = try JSONDecoder().decode(SovereignModelsStatePayload.self, from: JSONEncoder().encode(state))
        XCTAssertTrue(decoded.autoLoadAllModels)

        let legacyJson = #"{"activeProfileLabel":"Mode B","tierOverrideName":"AUTO","detectedRamGb":12.0,"totalPssMb":100,"hardPssLimitMb":4000,"freeStorageBytes":1000,"preferredLlmModelId":"auto","activeAsrBackendId":"whisper_base","activeEmbeddingBackendId":"minilm"}"#
        let legacyDecoded = try JSONDecoder().decode(SovereignModelsStatePayload.self, from: Data(legacyJson.utf8))
        XCTAssertFalse(legacyDecoded.autoLoadAllModels)
    }

    func testRenameSessionAndVaultTabEnabledPrivacyFlagAndNoiseEquivalence() throws {
        let rename = SovereignVaultMutationPayload(
            type: .renameSession,
            title: "Board Sync",
            sessionId: "sess-42"
        )
        XCTAssertEqual(try JSONDecoder().decode(SovereignVaultMutationPayload.self, from: JSONEncoder().encode(rename)), rename)

        let status = SovereignLiveStatusPayload(captureStateName: "IDLE", vaultTabEnabled: false)
        XCTAssertFalse(try JSONDecoder().decode(SovereignLiveStatusPayload.self, from: JSONEncoder().encode(status)).vaultTabEnabled)

        let legacyStatus = try JSONDecoder().decode(SovereignLiveStatusPayload.self, from: Data(#"{"captureStateName":"IDLE"}"#.utf8))
        XCTAssertTrue(legacyStatus.vaultTabEnabled)
        XCTAssertFalse(status.isEquivalentIgnoringTimestamp(to: legacyStatus))

        let cfg = SovereignConfigUpdatePayload(vaultTabEnabled: false)
        XCTAssertEqual(try JSONDecoder().decode(SovereignConfigUpdatePayload.self, from: JSONEncoder().encode(cfg)).vaultTabEnabled, false)

        let m1 = SovereignModelsStatePayload(
            activeProfileLabel: "Mode B",
            tierOverrideName: "AUTO",
            detectedRamGb: 12,
            totalPssMb: 1200,
            hardPssLimitMb: 4200,
            freeStorageBytes: 8_000_000_000,
            preferredLlmModelId: "qwen3-1.7b",
            activeAsrBackendId: "whisper_base",
            activeEmbeddingBackendId: "minilm",
            timestampMs: 100
        )
        let m2 = SovereignModelsStatePayload(
            activeProfileLabel: "Mode B",
            tierOverrideName: "AUTO",
            detectedRamGb: 12,
            totalPssMb: 1218,
            hardPssLimitMb: 4200,
            freeStorageBytes: 7_999_000_000,
            preferredLlmModelId: "qwen3-1.7b",
            activeAsrBackendId: "whisper_base",
            activeEmbeddingBackendId: "minilm",
            timestampMs: 999
        )
        let m3 = SovereignModelsStatePayload(
            activeProfileLabel: "Mode B",
            tierOverrideName: "AUTO",
            detectedRamGb: 12,
            totalPssMb: 1260,
            hardPssLimitMb: 4200,
            freeStorageBytes: 8_000_000_000,
            preferredLlmModelId: "qwen3-1.7b",
            activeAsrBackendId: "whisper_base",
            activeEmbeddingBackendId: "minilm",
            timestampMs: 999
        )
        XCTAssertTrue(m1.isEquivalentIgnoringTelemetryNoise(to: m2))
        XCTAssertFalse(m1.isEquivalentIgnoringTelemetryNoise(to: m3))
    }
}
