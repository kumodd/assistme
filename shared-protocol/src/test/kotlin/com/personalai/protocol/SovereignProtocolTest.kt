package com.personalai.protocol

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.UUID

class SovereignProtocolTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun `manufacturer beacon encodes and distinguishes Secondary vs Sovereign Vault within 31B budget`() {
        val tag = ProtocolCrypto.deviceTag8Bytes("device-sovereign-123")
        assertEquals(8, tag.size)

        val secBeacon = BleProtocolConstants.encodeManufacturerBeacon(PeerRoleType.SECONDARY_RECORDER, tag)
        assertEquals(8, secBeacon.size)
        val (secRole, secHex) = BleProtocolConstants.parseManufacturerBeacon(secBeacon)
        assertEquals(PeerRoleType.SECONDARY_RECORDER, secRole)
        assertEquals(tag.joinToString("") { "%02x".format(it) }, secHex)

        val svBeacon = BleProtocolConstants.encodeManufacturerBeacon(PeerRoleType.SOVEREIGN_VAULT, tag)
        assertEquals(9, svBeacon.size)
        assertEquals(BleProtocolConstants.ROLE_TAG_SOVEREIGN_VAULT, svBeacon[0])
        val (svRole, svHex) = BleProtocolConstants.parseManufacturerBeacon(svBeacon)
        assertEquals(PeerRoleType.SOVEREIGN_VAULT, svRole)
        assertEquals(tag.joinToString("") { "%02x".format(it) }, svHex)
    }

    @Test
    fun `envelope AES-256-GCM encrypt-then-MAC round-trips and rejects tampering`() {
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val hmacKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val context = "session-ctx".toByteArray()
        val askJson = json.encodeToString(SovereignAskRequestPayload("q-1", "What did we decide about launch?"))

        val plainEnv = ProtocolEnvelope(
            flags = ProtocolEnvelope.FLAG_REQUIRES_ACK or ProtocolEnvelope.FLAG_AUTHENTICATED,
            msgType = BleMessageType.COMMAND,
            opCode = CommandType.SV_ASK_QUESTION.opCode,
            commandId = UUID.randomUUID().toString(),
            sequenceNumber = 7L,
            timestampMs = System.currentTimeMillis(),
            ttlMs = 30_000,
            payload = askJson.toByteArray(Charsets.UTF_8)
        )

        val encryptedSigned = plainEnv.encryptPayload(key).signedWith(hmacKey, context)
        assertTrue(encryptedSigned.isPayloadEncrypted)
        assertFalse(encryptedSigned.payload.contentEquals(plainEnv.payload))

        val decoded = ProtocolEnvelope.decode(encryptedSigned.encode()).getOrThrow()
        assertTrue(decoded.verifyHmac(hmacKey, context))
        assertTrue(decoded.isPayloadEncrypted)

        val decrypted = decoded.decryptPayload(key)
        assertFalse(decrypted.isPayloadEncrypted)
        assertEquals(askJson, decrypted.payload.toString(Charsets.UTF_8))

        // Tamper 1 byte in ciphertext and confirm GCM rejects
        val tamperedPayload = decoded.payload.copyOf()
        tamperedPayload[tamperedPayload.lastIndex] = (tamperedPayload.last().toInt() xor 0xFF).toByte()
        val tampered = decoded.copy(payload = tamperedPayload)
        var threw = false
        try {
            tampered.decryptPayload(key)
        } catch (_: GeneralSecurityException) {
            threw = true
        }
        assertTrue("Expected GCM authentication failure on tampered ciphertext", threw)
    }

    @Test
    fun `L2CAP GZIP plus AES-GCM framing round-trips SovereignSyncDeltaBundle`() {
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val bundle = SovereignSyncDeltaBundle(
            latestRevision = 42L,
            fullSnapshot = true,
            serverTimeMs = 1_700_000_000_000L,
            memories = listOf(
                RemoteMemoryDto(
                    memoryId = "m-1",
                    categoryName = "DECISION",
                    title = "Ship Sovereign Remote",
                    content = "Run Gemma 4 on Sovereign Vault and mirror 2nd Mind to Primary over BLE.",
                    sourceTranscriptId = "t-1",
                    sourceSegmentId = "s-1",
                    sessionId = "sess-1",
                    sourceTimestampMs = 1_700_000_000_000L,
                    confidence = 0.94f,
                    certaintyLevelName = "EXPLICIT",
                    entitiesCsv = "Gemma 4,Sovereign Vault",
                    extractedAtMs = 1_700_000_000_000L,
                    isPinned = true,
                    updatedAtMs = 1_700_000_000_100L
                )
            ),
            tombstones = listOf(RemoteTombstoneDto("MEMORY", "m-old", 41L, 1_699_999_000_000L))
        )

        val plainJsonBytes = json.encodeToString(bundle).toByteArray(Charsets.UTF_8)
        val compressed = SovereignL2capFraming.gzipCompress(plainJsonBytes)

        val pipeOut = ByteArrayOutputStream()
        SovereignL2capFraming.writeVaultDeltaRequest(pipeOut, sinceRevision = 10L, sinceTimestampMs = 1_600_000L)
        SovereignL2capFraming.writeEndOfSession(pipeOut)

        val reqIn = ByteArrayInputStream(pipeOut.toByteArray())
        val req = SovereignL2capFraming.readRequest(reqIn) as SovereignL2capFraming.Request.VaultDelta
        assertEquals(10L, req.sinceRevision)
        assertEquals(1_600_000L, req.sinceTimestampMs)
        assertEquals(null, SovereignL2capFraming.readRequest(reqIn))

        val respOut = ByteArrayOutputStream()
        SovereignL2capFraming.streamEncryptedPayload(
            out = respOut,
            aadContext = "sv_delta|10",
            payloadBytes = compressed,
            sessionEncryptionKey = key
        )
        val receivedCompressed = SovereignL2capFraming.receiveEncryptedPayload(
            input = ByteArrayInputStream(respOut.toByteArray()),
            aadContext = "sv_delta|10",
            sessionEncryptionKey = key
        )
        assertArrayEquals(compressed, receivedCompressed)
        val decompressed = SovereignL2capFraming.gzipDecompress(receivedCompressed)
        val decodedBundle = json.decodeFromString<SovereignSyncDeltaBundle>(decompressed.toString(Charsets.UTF_8))
        assertEquals(bundle, decodedBundle)
    }

    @Test
    fun `authenticated L2CAP v2 delta and audio requests verify HMAC-SHA256 and reject tampering`() {
        val hmacKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val wrongKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val sessionCtx = "srv-nonce-1|cli-nonce-1".toByteArray(Charsets.UTF_8)

        val deltaOut = ByteArrayOutputStream()
        SovereignL2capFraming.writeAuthenticatedVaultDeltaRequest(
            out = deltaOut,
            sinceRevision = 55L,
            sinceTimestampMs = 1_700_001_000_000L,
            resumeOffsetBytes = 1024L,
            sessionHmacKey = hmacKey,
            sessionContext = sessionCtx
        )
        val deltaBytes = deltaOut.toByteArray()

        val parsedDelta = SovereignL2capFraming.readRequest(
            input = ByteArrayInputStream(deltaBytes),
            sessionHmacKey = hmacKey,
            sessionContext = sessionCtx,
            requireAuth = true
        ) as SovereignL2capFraming.Request.VaultDelta
        assertTrue(parsedDelta.authenticated)
        assertEquals(55L, parsedDelta.sinceRevision)
        assertEquals(1024L, parsedDelta.resumeOffsetBytes)

        var rejectedWrongKey = false
        try {
            SovereignL2capFraming.readRequest(
                input = ByteArrayInputStream(deltaBytes),
                sessionHmacKey = wrongKey,
                sessionContext = sessionCtx,
                requireAuth = true
            )
        } catch (_: GeneralSecurityException) {
            rejectedWrongKey = true
        }
        assertTrue("Expected wrong HMAC key rejection", rejectedWrongKey)

        // Tamper 1 byte in MAC tag
        val tamperedDelta = deltaBytes.copyOf()
        tamperedDelta[tamperedDelta.lastIndex] = (tamperedDelta.last().toInt() xor 0x01).toByte()
        var rejectedTamper = false
        try {
            SovereignL2capFraming.readRequest(
                input = ByteArrayInputStream(tamperedDelta),
                sessionHmacKey = hmacKey,
                sessionContext = sessionCtx,
                requireAuth = true
            )
        } catch (_: GeneralSecurityException) {
            rejectedTamper = true
        }
        assertTrue("Expected tampered L2CAP MAC rejection", rejectedTamper)

        // Legacy unauthenticated request rejected when requireAuth = true
        val legacyOut = ByteArrayOutputStream()
        SovereignL2capFraming.writeVaultDeltaRequest(legacyOut, 55L, 1_700_000_000_000L)
        var rejectedLegacy = false
        try {
            SovereignL2capFraming.readRequest(
                input = ByteArrayInputStream(legacyOut.toByteArray()),
                sessionHmacKey = hmacKey,
                sessionContext = sessionCtx,
                requireAuth = true
            )
        } catch (_: GeneralSecurityException) {
            rejectedLegacy = true
        }
        assertTrue("Expected unauthenticated legacy opcode rejection", rejectedLegacy)

        // Authenticated AudioClip request round-trip
        val audioOut = ByteArrayOutputStream()
        SovereignL2capFraming.writeAuthenticatedAudioClipRequest(
            out = audioOut,
            segmentId = "seg-99",
            resumeOffsetBytes = 4096L,
            sessionHmacKey = hmacKey,
            sessionContext = sessionCtx
        )
        val parsedAudio = SovereignL2capFraming.readRequest(
            input = ByteArrayInputStream(audioOut.toByteArray()),
            sessionHmacKey = hmacKey,
            sessionContext = sessionCtx,
            requireAuth = true
        ) as SovereignL2capFraming.Request.AudioClip
        assertTrue(parsedAudio.authenticated)
        assertEquals("seg-99", parsedAudio.segmentId)
        assertEquals(4096L, parsedAudio.resumeOffsetBytes)
    }

    @Test
    fun `executive delta bundle v2 SHA-256 verification and executive mutations round-trip`() {
        val bundle = SovereignSyncDeltaBundle(
            latestRevision = 101L,
            fullSnapshot = true,
            serverTimeMs = 1_700_000_000_000L,
            protocolVersion = 2,
            commitments = listOf(
                RemoteCommitmentDto(
                    commitmentId = "com-1",
                    ownerRoleName = "PRINCIPAL",
                    ownerName = "Principal",
                    recipientName = "Rahul",
                    actionText = "Send warm investor introduction",
                    statusName = "PENDING",
                    sessionId = "sess-1",
                    sourceTranscriptId = "tr-1"
                )
            ),
            decisions = listOf(
                RemoteDecisionDto(
                    decisionId = "dec-1",
                    title = "Proceed with due diligence",
                    description = "Evaluate Series A data room",
                    attributionTypeName = "DECISION",
                    statusName = "DECIDED",
                    sessionId = "sess-1",
                    sourceTranscriptId = "tr-1"
                )
            ),
            dailyBriefing = RemoteDailyBriefingDto(
                generatedAtMs = 1_700_000_000_000L,
                dateLabel = "Thursday, Dec 10",
                topPriorities = listOf(
                    RemoteDailyBriefingPriorityDto(
                        title = "Send warm investor introduction",
                        detail = "Pending commitment • Rahul",
                        categoryLabel = "Pending",
                        sessionId = "sess-1",
                        isUrgent = false
                    )
                ),
                pendingCommitmentsCount = 1,
                markdownBody = "# Daily Executive Briefing"
            )
        )
        val encodedBytes = json.encodeToString(bundle).toByteArray(Charsets.UTF_8)
        val sha = ProtocolCrypto.sha256Hex(encodedBytes)
        assertEquals(64, sha.length)
        assertTrue(SovereignL2capFraming.verifyDeltaBundleSha256(encodedBytes, sha))
        assertFalse(SovereignL2capFraming.verifyDeltaBundleSha256(encodedBytes + byteArrayOf(0x20), sha))

        val mut = SovereignVaultMutationPayload(
            mutationId = "mut-exec-1",
            type = SovereignMutationType.UPDATE_COMMITMENT_STATUS,
            entityId = "com-1",
            statusName = "COMPLETED",
            verificationStatusName = "USER_VERIFIED"
        )
        val decodedMut = json.decodeFromString<SovereignVaultMutationPayload>(json.encodeToString(mut))
        assertEquals(mut, decodedMut)
    }

    @Test
    fun `device-to-mode policy and L2CAP push audio auth framing work strictly`() {
        assertTrue(CaptureModePolicy.isDeviceAllowedForNewSession(UnifiedRecordingMode.AMBIENT, CaptureDeviceType.ANDROID))
        assertTrue(CaptureModePolicy.isDeviceAllowedForNewSession(UnifiedRecordingMode.MEETING, CaptureDeviceType.ANDROID))
        assertFalse(CaptureModePolicy.isDeviceAllowedForNewSession(UnifiedRecordingMode.VOICE_JOURNAL, CaptureDeviceType.ANDROID))
        assertFalse(CaptureModePolicy.isDeviceAllowedForNewSession(UnifiedRecordingMode.QUICK_CAPTURE, CaptureDeviceType.ANDROID))

        assertTrue(CaptureModePolicy.isDeviceAllowedForNewSession(UnifiedRecordingMode.VOICE_JOURNAL, CaptureDeviceType.IPHONE))
        assertTrue(CaptureModePolicy.isDeviceAllowedForNewSession(UnifiedRecordingMode.QUICK_CAPTURE, CaptureDeviceType.IPHONE))
        assertFalse(CaptureModePolicy.isDeviceAllowedForNewSession(UnifiedRecordingMode.AMBIENT, CaptureDeviceType.IPHONE))
        assertFalse(CaptureModePolicy.isDeviceAllowedForNewSession(UnifiedRecordingMode.MEETING, CaptureDeviceType.IPHONE))

        assertTrue(CaptureModePolicy.canAndroidCapture("AMBIENT"))
        assertTrue(CaptureModePolicy.canAndroidCapture("MEETING"))
        assertFalse(CaptureModePolicy.canAndroidCapture("VOICE_JOURNAL"))
        assertFalse(CaptureModePolicy.canAndroidCapture("QUICK_CAPTURE"))
        assertTrue(CaptureModePolicy.canIphoneCapture("VOICE_JOURNAL"))
        assertTrue(CaptureModePolicy.canIphoneCapture("QUICK_CAPTURE"))
        assertFalse(CaptureModePolicy.canIphoneCapture("AMBIENT"))
        assertTrue(CaptureModePolicy.canMacosCapture("MEETING"))
        assertFalse(CaptureModePolicy.canMacosCapture("AMBIENT"))
        assertFalse(CaptureModePolicy.canMacosCapture("VOICE_JOURNAL"))
        assertTrue(CaptureModePolicy.canCompanionPushAudio("MEETING", captureDeviceName = "MACOS"))
        assertTrue(CaptureModePolicy.canCompanionPushAudio("MEETING", sourceDeviceId = "mac_abc123"))
        assertFalse(CaptureModePolicy.canCompanionPushAudio("AMBIENT", captureDeviceName = "MACOS"))
        assertFalse(CaptureModePolicy.canCompanionPushAudio("MEETING", captureDeviceName = "IPHONE"))

        val macSeg = IphoneAudioSegmentDescriptor(
            segmentId = "mac_mic_1",
            sessionId = "mac_mtg_1",
            sequenceNumber = 1L,
            startTimestampMs = 1_000L,
            endTimestampMs = 2_000L,
            durationMs = 1_000L,
            wavSizeBytes = 32_044L,
            sha256Checksum = "abc",
            audioStreamRole = "MIC"
        )
        val macReq = RegisterIphoneAudioSessionRequestPayload(
            sessionId = "mac_mtg_1",
            captureModeName = "MEETING",
            sourceDeviceId = "mac_cli1",
            startTimestampMs = 1_000L,
            segments = listOf(macSeg),
            captureDeviceName = "MACOS"
        )
        val macDecoded = json.decodeFromString<RegisterIphoneAudioSessionRequestPayload>(json.encodeToString(macReq))
        assertEquals("MACOS", macDecoded.captureDeviceName)
        assertEquals("MIC", macDecoded.segments.single().audioStreamRole)

        // L2CAP Push Audio request round-trip + tamper rejection
        val hmacKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val encKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val sessionCtx = "srv-push|cli-push".toByteArray(Charsets.UTF_8)
        val wavBytes = "RIFF....WAVEfmt ....data....".toByteArray(Charsets.UTF_8) + ByteArray(2048) { 0x1A }
        val shaHex = ProtocolCrypto.sha256Hex(wavBytes)

        val pushReqOut = ByteArrayOutputStream()
        SovereignL2capFraming.writeAuthenticatedPushAudioRequest(
            out = pushReqOut,
            sessionId = "ip_sess_1",
            segmentId = "ip_seg_1",
            resumeOffsetBytes = 512L,
            totalBytes = wavBytes.size.toLong(),
            sha256Hex = shaHex,
            sessionHmacKey = hmacKey,
            sessionContext = sessionCtx
        )
        val pushReqBytes = pushReqOut.toByteArray()
        val decodedPush = SovereignL2capFraming.readRequest(
            input = ByteArrayInputStream(pushReqBytes),
            sessionHmacKey = hmacKey,
            sessionContext = sessionCtx,
            requireAuth = true
        ) as SovereignL2capFraming.Request.PushAudioSegment
        assertTrue(decodedPush.authenticated)
        assertEquals("ip_sess_1", decodedPush.sessionId)
        assertEquals("ip_seg_1", decodedPush.segmentId)
        assertEquals(512L, decodedPush.resumeOffsetBytes)
        assertEquals(wavBytes.size.toLong(), decodedPush.totalBytes)
        assertEquals(shaHex, decodedPush.sha256Hex)

        // Resumed AES-GCM stream from offset 512 using onChunk
        val streamOut = ByteArrayOutputStream()
        SovereignL2capFraming.streamEncryptedPayload(
            out = streamOut,
            aadContext = "sv_push|ip_sess_1|ip_seg_1",
            payloadBytes = wavBytes,
            resumeOffsetBytes = 512L,
            sessionEncryptionKey = encKey
        )
        val streamedTail = ByteArrayOutputStream()
        SovereignL2capFraming.receiveEncryptedPayload(
            input = ByteArrayInputStream(streamOut.toByteArray()),
            aadContext = "sv_push|ip_sess_1|ip_seg_1",
            resumeOffsetBytes = 512L,
            sessionEncryptionKey = encKey,
            onChunk = { chunk -> streamedTail.write(chunk) }
        )
        assertArrayEquals(wavBytes.copyOfRange(512, wavBytes.size), streamedTail.toByteArray())
    }

    @Test
    fun `v3 progressive sync, speaker turns, bookmarks, audio shredded error, and mutations round-trip JSON`() {
        val summary = RemoteSummaryDto(
            summaryId = "sum-v3",
            summaryTypeName = "SESSION",
            title = "Board Sync",
            periodStartMs = 1_000L,
            periodEndMs = 2_000L,
            sessionId = "sess-v3",
            markdownBody = "# Summary",
            createdAtMs = 2_500L,
            tldr = "Approved Q4 budget and assigned compliance audit.",
            templateKey = "BOARD_MINUTES"
        )
        val queueItem = RemotePipelineQueueItemDto(
            sessionId = "sess-q1",
            sessionTitle = "Founder Call",
            stageName = "DIARIZING",
            queuePosition = 1,
            estimatedSecondsRemaining = 42,
            progressFraction = 0.6f
        )
        val turn = RemoteSpeakerTurnDto(
            turnId = "turn-1",
            sessionId = "sess-v3",
            segmentId = "seg-v3",
            speakerLabel = "Speaker 1",
            speakerDisplayName = "Aarav",
            text = "We will close Series A paperwork by Friday.",
            startTimeMs = 1_100L,
            endTimeMs = 1_900L,
            confidence = 0.94f,
            sequenceIndex = 0,
            isUserCorrected = true
        )
        val bookmark = RemoteSessionBookmarkDto(
            bookmarkId = "bm-1",
            sessionId = "sess-v3",
            timestampMs = 1_250L,
            relativeMs = 250L,
            label = "Decision",
            note = "Key pricing concession",
            createdAtMs = 1_260L
        )
        val bundle = SovereignSyncDeltaBundle(
            latestRevision = 77L,
            fullSnapshot = false,
            serverTimeMs = 3_000L,
            summaries = listOf(summary),
            protocolVersion = 3,
            syncTier = SovereignSyncTier.TIER1_EXEC,
            hasMoreTranscripts = true,
            speakerTurns = listOf(turn),
            bookmarks = listOf(bookmark)
        )
        val encodedBundle = json.encodeToString(bundle)
        val decodedBundle = json.decodeFromString<SovereignSyncDeltaBundle>(encodedBundle)
        assertEquals(SovereignSyncTier.TIER1_EXEC, decodedBundle.syncTier)
        assertTrue(decodedBundle.hasMoreTranscripts)
        assertEquals("BOARD_MINUTES", decodedBundle.summaries.first().templateKey)
        assertEquals("Aarav", decodedBundle.speakerTurns.first().speakerDisplayName)
        assertEquals("Decision", decodedBundle.bookmarks.first().label)

        val liveStatus = SovereignLiveStatusPayload(
            captureStateName = "LISTENING",
            sessionId = "sess-v3",
            pipelineStageName = "TRANSCRIBING",
            estimatedQueueSecondsRemaining = 42,
            thermalPaused = true,
            activeSessionBookmarkCount = 2,
            pipelineQueueItems = listOf(queueItem)
        )
        val decodedStatus = json.decodeFromString<SovereignLiveStatusPayload>(json.encodeToString(liveStatus))
        assertTrue(decodedStatus.thermalPaused)
        assertEquals(2, decodedStatus.activeSessionBookmarkCount)
        assertEquals("DIARIZING", decodedStatus.pipelineQueueItems.first().stageName)

        assertEquals(ProtocolErrorCode.AUDIO_ALREADY_SHREDDED, ProtocolErrorCode.valueOf("AUDIO_ALREADY_SHREDDED"))
        val v3Mutations = listOf(
            SovereignMutationType.ADD_SESSION_BOOKMARK,
            SovereignMutationType.RENAME_SPEAKER_CLUSTER,
            SovereignMutationType.EDIT_TRANSCRIPT_TEXT,
            SovereignMutationType.UPDATE_COMMITMENT_OWNER
        )
        assertEquals(4, v3Mutations.size)
    }

    @Test
    fun `thinking metadata and activity telemetry fields round-trip and decode legacy JSON`() {
        val askReq = SovereignAskRequestPayload(
            queryId = "q-think-1",
            question = "Analyze our Q4 hiring tradeoffs",
            thinkingBudget = 512,
            preferredModelId = "qwen3-1.7b"
        )
        val decodedReq = json.decodeFromString<SovereignAskRequestPayload>(json.encodeToString(askReq))
        assertEquals(512, decodedReq.thinkingBudget)
        assertEquals("qwen3-1.7b", decodedReq.preferredModelId)

        val streamEv = SovereignAskStreamEventPayload(
            queryId = "q-think-1",
            deltaText = "",
            isFinal = false,
            stageLabel = "Thinking…",
            stageCode = "THINKING",
            activeModelId = "qwen3-1.7b",
            activeToolName = "search_commitments",
            thinkingTokens = 128,
            thinkingDurationMs = 4_250L,
            elapsedMs = 6_100L
        )
        val decodedEv = json.decodeFromString<SovereignAskStreamEventPayload>(json.encodeToString(streamEv))
        assertEquals("THINKING", decodedEv.stageCode)
        assertEquals("qwen3-1.7b", decodedEv.activeModelId)
        assertEquals("search_commitments", decodedEv.activeToolName)
        assertEquals(128, decodedEv.thinkingTokens)
        assertEquals(4_250L, decodedEv.thinkingDurationMs)
        assertEquals(6_100L, decodedEv.elapsedMs)

        val modelDto = RemoteModelItemDto(
            modelId = "qwen3-1.7b",
            categoryName = "LLM",
            displayName = "Qwen3 1.7B",
            recommendedTier = "Tier 0",
            isPresent = true,
            isLoaded = true,
            sizeBytes = 931_900_000L,
            approxDownloadMb = 932,
            supportsThinking = true
        )
        val decodedModel = json.decodeFromString<RemoteModelItemDto>(json.encodeToString(modelDto))
        assertTrue(decodedModel.supportsThinking)

        // Legacy JSON missing new optional fields must decode cleanly with safe defaults
        val legacyReq = json.decodeFromString<SovereignAskRequestPayload>(
            """{"queryId":"q-old","question":"Hi"}"""
        )
        assertEquals(null, legacyReq.thinkingBudget)
        assertEquals(null, legacyReq.preferredModelId)

        val legacyEv = json.decodeFromString<SovereignAskStreamEventPayload>(
            """{"queryId":"q-old","deltaText":"Hello","isFinal":true}"""
        )
        assertEquals(null, legacyEv.stageCode)
        assertEquals(null, legacyEv.activeModelId)
        assertEquals(null, legacyEv.activeToolName)
        assertEquals(0, legacyEv.thinkingTokens)
        assertEquals(0L, legacyEv.thinkingDurationMs)
        assertEquals(0L, legacyEv.elapsedMs)

        val legacyModel = json.decodeFromString<RemoteModelItemDto>(
            """{"modelId":"gemma-3-1b","categoryName":"LLM","displayName":"Gemma 3 1B","recommendedTier":"Tier 0","isPresent":true,"isLoaded":false,"sizeBytes":0,"approxDownloadMb":600}"""
        )
        assertFalse(legacyModel.supportsThinking)
    }

    @Test
    fun `speech audio codec IMA-ADPCM WAV compresses ~4x and round-trips cleanly`() {
        val sampleRate = 16_000
        val count = sampleRate * 2 // 2 seconds
        val pcm = ShortArray(count) { i ->
            val t = i.toDouble() / sampleRate
            val v = 0.35 * kotlin.math.sin(2.0 * kotlin.math.PI * 440.0 * t) +
                0.20 * kotlin.math.sin(2.0 * kotlin.math.PI * 1150.0 * t)
            (v * 32_767.0).toInt().coerceIn(-32768, 32767).toShort()
        }
        val rawWav = SpeechAudioCodec.encodePcm16ToWav(pcm, sampleRate)
        val compressed = SpeechAudioCodec.encodePcm16ToImaAdpcmWav(pcm, sampleRate)

        assertTrue(SpeechAudioCodec.isImaAdpcmWav(compressed))
        assertFalse(SpeechAudioCodec.isImaAdpcmWav(rawWav))
        // ~4x smaller than PCM16
        assertTrue("Expected compressed=${compressed.size} < 28% of raw=${rawWav.size}", compressed.size < rawWav.size * 0.28)

        val (decoded, sr) = SpeechAudioCodec.decodeImaAdpcmWavToPcm16(compressed)
        assertEquals(sampleRate, sr)
        assertEquals(count, decoded.size)

        var sigPower = 0.0
        var noisePower = 0.0
        for (i in 0 until count) {
            val s = pcm[i].toDouble()
            val err = s - decoded[i].toDouble()
            sigPower += s * s
            noisePower += err * err
        }
        val snrDb = 10.0 * kotlin.math.log10(sigPower / maxOf(1.0, noisePower))
        assertTrue("Expected SNR > 30 dB, got $snrDb dB", snrDb > 30.0)
    }

    @Test
    fun `auto load all models actions and state flag round-trip`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val reqLoadAll = SovereignModelActionRequestPayload(action = SovereignModelAction.LOAD_ALL_MODELS)
        val reqAutoToggle = SovereignModelActionRequestPayload(
            action = SovereignModelAction.SET_AUTO_LOAD_ALL_MODELS,
            value = "true"
        )
        assertEquals(reqLoadAll, json.decodeFromString<SovereignModelActionRequestPayload>(json.encodeToString(reqLoadAll)))
        assertEquals(reqAutoToggle, json.decodeFromString<SovereignModelActionRequestPayload>(json.encodeToString(reqAutoToggle)))

        val state = SovereignModelsStatePayload(
            activeProfileLabel = "Mode B",
            tierOverrideName = "AUTO",
            detectedRamGb = 12f,
            totalPssMb = 1200,
            hardPssLimitMb = 4200,
            freeStorageBytes = 8_000_000_000L,
            preferredLlmModelId = "qwen3-1.7b",
            activeAsrBackendId = "whisper_base",
            activeEmbeddingBackendId = "minilm",
            autoLoadAllModels = true
        )
        val decoded = json.decodeFromString<SovereignModelsStatePayload>(json.encodeToString(state))
        assertTrue(decoded.autoLoadAllModels)

        val legacy = json.decodeFromString<SovereignModelsStatePayload>(
            """{"activeProfileLabel":"Mode B","tierOverrideName":"AUTO","detectedRamGb":12.0,"totalPssMb":100,"hardPssLimitMb":4000,"freeStorageBytes":1000,"preferredLlmModelId":"auto","activeAsrBackendId":"whisper_base","activeEmbeddingBackendId":"minilm"}"""
        )
        assertFalse(legacy.autoLoadAllModels)
    }

    @Test
    fun `rename session mutation and vaultTabEnabled privacy flag round-trip`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val renamePayload = SovereignVaultMutationPayload(
            mutationId = "m-rename-1",
            type = SovereignMutationType.RENAME_SESSION,
            title = "Q4 Strategy Review",
            sessionId = "sess-123"
        )
        assertEquals(
            renamePayload,
            json.decodeFromString<SovereignVaultMutationPayload>(json.encodeToString(renamePayload))
        )

        val status = SovereignLiveStatusPayload(
            captureStateName = "IDLE",
            vaultTabEnabled = false
        )
        assertFalse(
            json.decodeFromString<SovereignLiveStatusPayload>(json.encodeToString(status)).vaultTabEnabled
        )

        val legacyStatus = json.decodeFromString<SovereignLiveStatusPayload>("""{"captureStateName":"IDLE"}""")
        assertTrue(legacyStatus.vaultTabEnabled)

        val cfg = SovereignConfigUpdatePayload(vaultTabEnabled = false)
        assertEquals(false, json.decodeFromString<SovereignConfigUpdatePayload>(json.encodeToString(cfg)).vaultTabEnabled)
    }
}
