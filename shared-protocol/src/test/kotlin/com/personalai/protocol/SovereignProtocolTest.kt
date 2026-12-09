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
}
