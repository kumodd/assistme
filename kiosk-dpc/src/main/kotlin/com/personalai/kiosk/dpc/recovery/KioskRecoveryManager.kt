package com.personalai.kiosk.dpc.recovery

import android.content.Context

data class RecoverySnapshot(
    val recentLaunchesInWindow: Int,
    val haltedCrashLoop: Boolean,
    val nextBackoffMs: Long,
    val lastLaunchTimestampMs: Long,
    val lastError: String?
)

/**
 * Pure JVM sliding-window crash-loop detector with exponential backoff.
 * Never recommends or triggers clearing Sunbo user data.
 */
class CrashLoopTracker(
    private val maxRapidLaunches: Int = 5,
    private val windowMs: Long = 120_000L,
    private val stableRunThresholdMs: Long = 30_000L,
    private val backoffScheduleMs: List<Long> = listOf(1_000L, 3_000L, 8_000L, 20_000L)
) {
    data class Decision(
        val allowLaunch: Boolean,
        val delayMs: Long,
        val haltedCrashLoop: Boolean,
        val recentCount: Int,
        val updatedTimestamps: List<Long>
    )

    fun evaluateLaunchAttempt(
        previousTimestamps: List<Long>,
        lastLaunchMs: Long,
        nowMs: Long
    ): Decision {
        // If previous run stayed alive longer than stableRunThresholdMs, clear prior crash history.
        val baseline = if (lastLaunchMs > 0L && (nowMs - lastLaunchMs) >= stableRunThresholdMs) {
            emptyList()
        } else {
            previousTimestamps
        }

        val pruned = baseline.filter { (nowMs - it) in 0L..windowMs }
        val updated = pruned + nowMs
        val count = updated.size

        if (count >= maxRapidLaunches) {
            return Decision(
                allowLaunch = false,
                delayMs = 0L,
                haltedCrashLoop = true,
                recentCount = count,
                updatedTimestamps = updated
            )
        }

        val delayIdx = (count - 2).coerceAtLeast(0).coerceAtMost(backoffScheduleMs.lastIndex)
        val delayMs = if (count <= 1) 0L else backoffScheduleMs[delayIdx]
        return Decision(
            allowLaunch = true,
            delayMs = delayMs,
            haltedCrashLoop = false,
            recentCount = count,
            updatedTimestamps = updated
        )
    }
}

class KioskRecoveryManager(context: Context) {
    private val tracker = CrashLoopTracker()
    private val prefs by lazy {
        // Device-protected storage keeps crash-loop protection active across Direct Boot/reboots.
        val deCtx = context.createDeviceProtectedStorageContext()
        deCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun evaluateBeforeLaunch(nowMs: Long = System.currentTimeMillis()): CrashLoopTracker.Decision {
        val timestamps = readTimestamps()
        val lastLaunchMs = prefs.getLong(KEY_LAST_LAUNCH_MS, 0L)
        val decision = tracker.evaluateLaunchAttempt(timestamps, lastLaunchMs, nowMs)
        prefs.edit()
            .putString(KEY_LAUNCH_TIMESTAMPS, decision.updatedTimestamps.joinToString(","))
            .putLong(KEY_LAST_LAUNCH_MS, if (decision.allowLaunch) nowMs else lastLaunchMs)
            .putBoolean(KEY_HALTED, decision.haltedCrashLoop)
            .apply()
        return decision
    }

    fun recordLaunchError(message: String?) {
        prefs.edit().putString(KEY_LAST_ERROR, message?.take(240)).apply()
    }

    fun isHalted(): Boolean = prefs.getBoolean(KEY_HALTED, false)

    fun resetAfterAdminIntervention() {
        prefs.edit()
            .remove(KEY_LAUNCH_TIMESTAMPS)
            .putLong(KEY_LAST_LAUNCH_MS, 0L)
            .putBoolean(KEY_HALTED, false)
            .remove(KEY_LAST_ERROR)
            .apply()
    }

    fun snapshot(nowMs: Long = System.currentTimeMillis()): RecoverySnapshot {
        val timestamps = readTimestamps().filter { (nowMs - it) in 0L..120_000L }
        val halted = prefs.getBoolean(KEY_HALTED, false)
        val backoff = when {
            halted -> 0L
            timestamps.size <= 1 -> 0L
            timestamps.size == 2 -> 1_000L
            timestamps.size == 3 -> 3_000L
            timestamps.size == 4 -> 8_000L
            else -> 20_000L
        }
        return RecoverySnapshot(
            recentLaunchesInWindow = timestamps.size,
            haltedCrashLoop = halted,
            nextBackoffMs = backoff,
            lastLaunchTimestampMs = prefs.getLong(KEY_LAST_LAUNCH_MS, 0L),
            lastError = prefs.getString(KEY_LAST_ERROR, null)
        )
    }

    private fun readTimestamps(): List<Long> {
        val raw = prefs.getString(KEY_LAUNCH_TIMESTAMPS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.toLongOrNull() }
    }

    companion object {
        private const val PREFS_NAME = "kiosk_recovery_prefs"
        private const val KEY_LAUNCH_TIMESTAMPS = "launch_timestamps_csv"
        private const val KEY_LAST_LAUNCH_MS = "last_launch_ms"
        private const val KEY_HALTED = "halted_crash_loop"
        private const val KEY_LAST_ERROR = "last_error"
    }
}
