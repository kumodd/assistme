package com.personalai.primary.sovereign.ble

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SovereignBleMultiCompanionTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun `legacy single paired client deserializes and coexists with newly paired Mac`() {
        val legacyJson = """
            {
              "serverDeviceId": "vault-1",
              "serverDeviceName": "Sunbo Vault",
              "pairedClientDeviceId": "iphone-1",
              "pairedClientName": "iPhone 16 Pro",
              "pairedClientAddress": "AA:BB:CC:DD:EE:FF",
              "masterKeyBase64": "aXBob25lLWtleQ==",
              "pairedAtMs": 1700000000000
            }
        """.trimIndent()

        val decoded = json.decodeFromString<SovereignBleKeyBundle>(legacyJson)
        assertEquals(1, effectivePairedClients(decoded).size)
        assertEquals("aXBob25lLWtleQ==", resolveMasterKeyBase64(decoded, "iphone-1"))

        val macRecord = PairedCompanionRecord(
            clientDeviceId = "mac-1",
            clientName = "MacBook Pro",
            clientAddress = "11:22:33:44:55:66",
            masterKeyBase64 = "bWFjLWtleQ==",
            pairedAtMs = 1700000050000
        )
        val mergedClients = upsertPairedClient(decoded, macRecord)
        val updated = decoded.copy(
            pairedClientDeviceId = macRecord.clientDeviceId,
            pairedClientName = macRecord.clientName,
            pairedClientAddress = macRecord.clientAddress,
            masterKeyBase64 = macRecord.masterKeyBase64,
            pairedAtMs = macRecord.pairedAtMs,
            pairedClients = mergedClients
        )

        val roundTripped = json.decodeFromString<SovereignBleKeyBundle>(json.encodeToString(updated))
        assertEquals(2, effectivePairedClients(roundTripped).size)
        assertEquals("aXBob25lLWtleQ==", resolveMasterKeyBase64(roundTripped, "iphone-1"))
        assertEquals("bWFjLWtleQ==", resolveMasterKeyBase64(roundTripped, "mac-1"))
        assertNull(resolveMasterKeyBase64(roundTripped, "unknown-device"))
    }
}
