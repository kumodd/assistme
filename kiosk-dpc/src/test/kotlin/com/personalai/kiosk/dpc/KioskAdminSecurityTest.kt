package com.personalai.kiosk.dpc

import com.personalai.kiosk.dpc.diagnostics.KioskDiagnosticsManager
import com.personalai.kiosk.dpc.security.PinHasher
import com.personalai.kiosk.dpc.security.PinRateLimiter
import com.personalai.kiosk.dpc.security.TapSequenceGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KioskAdminSecurityTest {

    @Test
    fun pinFormatValidation() {
        assertTrue(PinHasher.validatePinFormat("12345").isFailure)
        assertTrue(PinHasher.validatePinFormat("123 456").isFailure)
        assertTrue(PinHasher.validatePinFormat("1".repeat(17)).isFailure)
        assertTrue(PinHasher.validatePinFormat("839204").isSuccess)
    }

    @Test
    fun pbkdf2UsesUniqueSaltsAndVerifiesCorrectly() {
        val r1 = PinHasher.hashSecret("839204", iterations = 10_000)
        val r2 = PinHasher.hashSecret("839204", iterations = 10_000)
        assertNotEquals(r1.saltBase64, r2.saltBase64)
        assertNotEquals(r1.hashBase64, r2.hashBase64)
        assertTrue(PinHasher.verifySecret("839204", r1))
        assertFalse(PinHasher.verifySecret("839205", r1))
    }

    @Test
    fun recoveryCodeFormatIsGrouped() {
        val code = PinHasher.generateRecoveryCode()
        assertTrue(code.matches(Regex("[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}")))
    }

    @Test
    fun rateLimiterAppliesExponentialLockoutAndResetsOnSuccess() {
        val limiter = PinRateLimiter(maxFreeAttempts = 3, lockoutScheduleMs = listOf(30_000L, 120_000L))
        var state = PinRateLimiter.State()

        state = limiter.onFailure(state, 1_000L)
        assertEquals(0L, limiter.remainingLockoutMs(state, 1_000L))
        state = limiter.onFailure(state, 2_000L)
        assertEquals(0L, limiter.remainingLockoutMs(state, 2_000L))

        state = limiter.onFailure(state, 3_000L)
        assertEquals(30_000L, limiter.remainingLockoutMs(state, 3_000L))

        state = limiter.onFailure(state, 34_000L)
        assertEquals(120_000L, limiter.remainingLockoutMs(state, 34_000L))

        state = limiter.onSuccess()
        assertEquals(0, state.failedAttempts)
        assertEquals(0L, limiter.remainingLockoutMs(state, 34_000L))
    }

    @Test
    fun diagnosticsRedactorMasksSecrets() {
        val raw = "login attempt pin=123456 token:abc999 key=deadbeef"
        val redacted = KioskDiagnosticsManager.redactPotentialSecrets(raw)
        assertFalse(redacted.contains("123456"))
        assertFalse(redacted.contains("abc999"))
        assertFalse(redacted.contains("deadbeef"))
    }

    @Test
    fun tapSequenceGateTriggersOnSeventhTapAndResetsAfterWindow() {
        val gate = TapSequenceGate(requiredTaps = 7, windowMs = 4_000L)
        repeat(6) { idx ->
            assertFalse(gate.registerTap(nowMs = 1_000L + idx * 400L))
        }
        assertTrue(gate.registerTap(nowMs = 3_800L))
        // Resets immediately after firing
        assertFalse(gate.registerTap(nowMs = 3_900L))

        // Window expiration resets sequence count
        repeat(5) { idx ->
            assertFalse(gate.registerTap(nowMs = 10_000L + idx * 200L))
        }
        assertFalse(gate.registerTap(nowMs = 15_500L))
    }
}
