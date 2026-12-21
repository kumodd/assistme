package com.personalai.kiosk.dpc

import com.personalai.kiosk.dpc.recovery.CrashLoopTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KioskRecoveryManagerTest {

    @Test
    fun rapidCrashesBackoffThenHalt() {
        val tracker = CrashLoopTracker(
            maxRapidLaunches = 5,
            windowMs = 120_000L,
            stableRunThresholdMs = 30_000L,
            backoffScheduleMs = listOf(1_000L, 3_000L, 8_000L)
        )

        val d1 = tracker.evaluateLaunchAttempt(emptyList(), 0L, 10_000L)
        assertTrue(d1.allowLaunch)
        assertEquals(0L, d1.delayMs)

        val d2 = tracker.evaluateLaunchAttempt(d1.updatedTimestamps, 10_000L, 15_000L)
        assertTrue(d2.allowLaunch)
        assertEquals(1_000L, d2.delayMs)

        val d3 = tracker.evaluateLaunchAttempt(d2.updatedTimestamps, 15_000L, 20_000L)
        assertTrue(d3.allowLaunch)
        assertEquals(3_000L, d3.delayMs)

        val d4 = tracker.evaluateLaunchAttempt(d3.updatedTimestamps, 20_000L, 25_000L)
        assertTrue(d4.allowLaunch)
        assertEquals(8_000L, d4.delayMs)

        val d5 = tracker.evaluateLaunchAttempt(d4.updatedTimestamps, 25_000L, 30_000L)
        assertFalse(d5.allowLaunch)
        assertTrue(d5.haltedCrashLoop)
    }

    @Test
    fun stableRunResetsCrashHistory() {
        val tracker = CrashLoopTracker(maxRapidLaunches = 3, windowMs = 120_000L, stableRunThresholdMs = 30_000L)
        val d = tracker.evaluateLaunchAttempt(
            previousTimestamps = listOf(1_000L, 5_000L),
            lastLaunchMs = 5_000L,
            nowMs = 45_000L
        )
        assertTrue(d.allowLaunch)
        assertFalse(d.haltedCrashLoop)
        assertEquals(1, d.recentCount)
        assertEquals(0L, d.delayMs)
    }
}
