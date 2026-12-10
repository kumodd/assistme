package com.personalai.primary.remote

import com.personalai.protocol.BleProtocolConstants
import com.personalai.protocol.CommandType
import com.personalai.protocol.PeerRoleType
import com.personalai.protocol.ProtocolCrypto
import com.personalai.protocol.RemoteModelItemDto
import com.personalai.protocol.SovereignAskStreamEventPayload
import com.personalai.protocol.SovereignCaptureAction
import com.personalai.protocol.SovereignCaptureControlPayload
import com.personalai.protocol.SovereignCitedSourceDto
import com.personalai.protocol.SovereignConfigUpdatePayload
import com.personalai.protocol.SovereignModelAction
import com.personalai.protocol.SovereignModelActionRequestPayload
import com.personalai.protocol.SovereignModelsStatePayload
import com.personalai.protocol.SovereignMutationType
import com.personalai.protocol.SovereignVaultMutationPayload
import com.personalai.protocol.StatusEventType
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSovereignSyncTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun `peer role parses safely and defaults unknown values to SECONDARY_RECORDER`() {
        assertEquals(PeerRoleType.SOVEREIGN_VAULT, PeerRoleType.parseOrDefault("SOVEREIGN_VAULT"))
        assertEquals(PeerRoleType.SOVEREIGN_VAULT, PeerRoleType.parseOrDefault(" sovereign_vault "))
        assertEquals(PeerRoleType.SECONDARY_RECORDER, PeerRoleType.parseOrDefault("SECONDARY_RECORDER"))
        assertEquals(PeerRoleType.SECONDARY_RECORDER, PeerRoleType.parseOrDefault(null))
        assertEquals(PeerRoleType.SECONDARY_RECORDER, PeerRoleType.parseOrDefault("unknown"))
    }

    @Test
    fun `sovereign command opcodes are uniquely flagged and resolvable`() {
        val sovereignCmds = CommandType.entries.filter { it.isSovereignCommand }
        assertTrue(sovereignCmds.size >= 10)
        assertFalse(CommandType.START_RECORDING.isSovereignCommand)
        assertFalse(CommandType.SYNC_DATA.isSovereignCommand)
        assertTrue(CommandType.SV_ASK_QUESTION.isSovereignCommand)
        assertTrue(CommandType.SV_SYNC_DELTA.isSovereignCommand)

        val uniqueOpCodes = CommandType.entries.map { it.opCode }.toSet()
        assertEquals(CommandType.entries.size, uniqueOpCodes.size)
        for (cmd in sovereignCmds) {
            assertEquals(cmd, CommandType.fromOpCode(cmd.opCode))
        }
    }

    @Test
    fun `sovereign Ask stream chunks reassemble accurately with citations`() {
        val qid = "ask-42"
        val events = listOf(
            SovereignAskStreamEventPayload(queryId = qid, chunkSeq = 1, deltaText = "We decided to "),
            SovereignAskStreamEventPayload(queryId = qid, chunkSeq = 2, deltaText = "launch Sovereign Remote [S1]."),
            SovereignAskStreamEventPayload(
                queryId = qid,
                chunkSeq = 3,
                isFinal = true,
                fullAnswer = "We decided to launch Sovereign Remote [S1].",
                citedSources = listOf(
                    SovereignCitedSourceDto(
                        sourceIndex = 1,
                        ownerType = "DECISION",
                        transcriptId = "tr-99",
                        memoryId = "mem-99",
                        title = "S1",
                        snippet = "Confirmed Sovereign Remote BLE launch.",
                        timestampMs = 1_700_000_000_000L
                    )
                ),
                providerUsed = "Sovereign Vault • Gemma 4",
                grounded = true,
                vaultRevision = 12L
            )
        )

        val streamAccum = StringBuilder()
        var finalEvent: SovereignAskStreamEventPayload? = null
        for (raw in events.map { json.encodeToString(it) }) {
            val ev = json.decodeFromString<SovereignAskStreamEventPayload>(raw)
            if (!ev.isFinal) streamAccum.append(ev.deltaText) else finalEvent = ev
        }

        assertEquals("We decided to launch Sovereign Remote [S1].", streamAccum.toString())
        assertEquals(1, finalEvent?.citedSources?.size)
        assertEquals("tr-99", finalEvent?.citedSources?.first()?.transcriptId)
        assertEquals(12L, finalEvent?.vaultRevision)
    }

    @Test
    fun `sovereign config and mutation payloads round-trip cleanly`() {
        val capture = SovereignCaptureControlPayload(SovereignCaptureAction.PAUSE_STANDBY)
        assertEquals(capture, json.decodeFromString<SovereignCaptureControlPayload>(json.encodeToString(capture)))

        val cfg = SovereignConfigUpdatePayload(
            vadThreshold = 0.55f,
            useStreamingAsr = true,
            asrBackendId = "maya_transcribe"
        )
        val decodedCfg = json.decodeFromString<SovereignConfigUpdatePayload>(json.encodeToString(cfg))
        assertEquals(0.55f, decodedCfg.vadThreshold!!, 0.0001f)
        assertEquals("maya_transcribe", decodedCfg.asrBackendId)

        val mut = SovereignVaultMutationPayload(
            mutationId = "mut-1",
            type = SovereignMutationType.CAPTURE_MANUAL_MEMORY,
            title = "Quarterly Roadmap",
            content = "Ship remote BLE control",
            categoryName = "DECISION",
            pinned = true,
            createTask = true,
            clientTimestampMs = 1_700_000_000_000L
        )
        assertEquals(mut, json.decodeFromString<SovereignVaultMutationPayload>(json.encodeToString(mut)))

        // Confirm Sovereign beacon fits in 31-byte BLE scan response alongside 15B name
        val tag = ProtocolCrypto.deviceTag8Bytes("sv-id-test")
        val beacon = BleProtocolConstants.encodeManufacturerBeacon(PeerRoleType.SOVEREIGN_VAULT, tag)
        assertTrue(beacon.size + 4 + 2 + BleProtocolConstants.MAX_SAFE_SOVEREIGN_ADV_NAME_UTF8_BYTES <= BleProtocolConstants.MAX_LEGACY_BLE_ADV_BYTES)
    }

    @Test
    fun `remote model management opcodes and payloads round-trip cleanly`() {
        assertEquals(0x3A.toByte(), CommandType.SV_GET_MODELS_STATE.opCode)
        assertEquals(0x3B.toByte(), CommandType.SV_MANAGE_MODEL.opCode)
        assertEquals(0x44.toByte(), StatusEventType.SV_MODELS_STATE_PUSH.opCode)
        assertTrue(CommandType.SV_GET_MODELS_STATE.isSovereignCommand)
        assertTrue(CommandType.SV_MANAGE_MODEL.isSovereignCommand)

        val actionReq = SovereignModelActionRequestPayload(
            action = SovereignModelAction.DOWNLOAD_MODEL,
            modelId = "gemma-4-e2b",
            categoryName = "LLM",
            value = null
        )
        assertEquals(actionReq, json.decodeFromString<SovereignModelActionRequestPayload>(json.encodeToString(actionReq)))

        val statePayload = SovereignModelsStatePayload(
            activeProfileLabel = "Mode B • 12GB Validation",
            tierOverrideName = "AUTO",
            detectedRamGb = 12.0f,
            totalPssMb = 820,
            hardPssLimitMb = 3750,
            freeStorageBytes = 32_000_000_000L,
            preferredLlmModelId = "gemma-4-e2b",
            activeAsrBackendId = "maya_transcribe",
            activeEmbeddingBackendId = "embeddinggemma-2-740m",
            hasHfToken = false,
            activeDownloadCount = 1,
            models = listOf(
                RemoteModelItemDto(
                    modelId = "gemma-4-e2b",
                    categoryName = "LLM",
                    displayName = "Gemma 4 E2B-IT",
                    recommendedTier = "Tier 1 (12GB)",
                    isPresent = true,
                    isLoaded = true,
                    sizeBytes = 2_588_000_000L,
                    approxDownloadMb = 2468,
                    downloadState = "COMPLETED",
                    downloadProgress = 1.0f
                )
            ),
            timestampMs = 1_700_000_000_000L
        )
        assertEquals(statePayload, json.decodeFromString<SovereignModelsStatePayload>(json.encodeToString(statePayload)))
    }
}
