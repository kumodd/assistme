package com.personalai.kiosk.dpc

import com.personalai.kiosk.dpc.maintenance.ApkPackageAllowlist
import com.personalai.kiosk.dpc.maintenance.ApkUrlValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KioskApkInstallerTest {

    @Test
    fun urlValidatorAcceptsDirectHttpsAndRejectsHttpLocalhostAndGoogleDrive() {
        assertTrue(
            ApkUrlValidator.validateHttpsUrl(
                "https://github.com/kumodd/assistme/releases/download/sunbo-vault-latest/primary-app-debug.apk"
            ).isSuccess
        )
        assertTrue(ApkUrlValidator.validateHttpsUrl("http://github.com/a/b.apk").isFailure)
        assertTrue(ApkUrlValidator.validateHttpsUrl("https://127.0.0.1/b.apk").isFailure)
        assertTrue(ApkUrlValidator.validateHttpsUrl("https://localhost/b.apk").isFailure)
        assertTrue(
            ApkUrlValidator.validateHttpsUrl(
                "https://drive.google.com/file/d/1ABC123/view?usp=sharing"
            ).isFailure
        )
    }

    @Test
    fun sha256ValidationAcceptsEmptyOr64HexOnly() {
        assertNull(ApkUrlValidator.normalizeOptionalSha256("").getOrThrow())
        assertNull(ApkUrlValidator.normalizeOptionalSha256("   ").getOrThrow())
        val valid = "A".repeat(64)
        assertEquals("a".repeat(64), ApkUrlValidator.normalizeOptionalSha256(valid).getOrThrow())
        assertTrue(ApkUrlValidator.normalizeOptionalSha256("abcd").isFailure)
        assertTrue(ApkUrlValidator.normalizeOptionalSha256("z".repeat(64)).isFailure)
    }

    @Test
    fun packageAllowlistPermitsOnlySunboPackages() {
        assertTrue(ApkPackageAllowlist.isAllowed("com.personalai.primary"))
        assertTrue(ApkPackageAllowlist.isAllowed("com.personalai.primary.debug"))
        assertFalse(ApkPackageAllowlist.isAllowed("com.example.malicious"))
        assertFalse(ApkPackageAllowlist.isAllowed(null))
    }
}
