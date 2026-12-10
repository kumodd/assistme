package com.personalai.primary.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultBackupCryptoTest {

    @Test
    fun `backup encrypt and decrypt round-trip preserves payload and rejects wrong passphrase or tampering`() {
        val sampleJson = """{"schemaVersion":1,"transcripts":["Sensitive board discussion"],"commitments":["Send deck"]}"""
        val plainBytes = sampleJson.toByteArray(Charsets.UTF_8)

        val encrypted = VaultBackupCrypto.encrypt(plainBytes, "StrongPass#2026")
        assertTrue(encrypted.isNotEmpty())
        assertFalse(encrypted.decodeToString().contains("Sensitive board discussion"))

        val decrypted = VaultBackupCrypto.decrypt(encrypted, "StrongPass#2026")
        assertArrayEquals(plainBytes, decrypted)
        assertEquals(
            VaultBackupCrypto.sha256Hex(plainBytes),
            VaultBackupCrypto.sha256Hex(decrypted)
        )

        var wrongPassFailed = false
        try {
            VaultBackupCrypto.decrypt(encrypted, "WrongPass#123")
        } catch (_: IllegalArgumentException) {
            wrongPassFailed = true
        }
        assertTrue("Decrypting with wrong passphrase must fail cleanly", wrongPassFailed)

        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xFF).toByte()
        var tamperFailed = false
        try {
            VaultBackupCrypto.decrypt(tampered, "StrongPass#2026")
        } catch (_: IllegalArgumentException) {
            tamperFailed = true
        }
        assertTrue("Tampered ciphertext must fail GCM authentication", tamperFailed)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `short backup passphrase is rejected`() {
        VaultBackupCrypto.encrypt("data".toByteArray(), "123")
    }
}
