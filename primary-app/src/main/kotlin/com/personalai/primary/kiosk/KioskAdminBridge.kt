package com.personalai.primary.kiosk

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure tap-window detector for hidden administrator console entry.
 * Opening the DPC admin Activity only presents the PIN challenge; it never bypasses Lock Task Mode.
 */
class HiddenAdminGestureDetector(
    private val requiredTaps: Int = 7,
    private val windowMs: Long = 4_000L
) {
    private val tapTimestamps = mutableListOf<Long>()

    @Synchronized
    fun onTap(nowMs: Long): Boolean {
        tapTimestamps.removeAll { nowMs - it > windowMs || nowMs < it }
        tapTimestamps.add(nowMs)
        return if (tapTimestamps.size >= requiredTaps) {
            tapTimestamps.clear()
            true
        } else {
            false
        }
    }
}

@Singleton
class KioskAdminBridge @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val detector = HiddenAdminGestureDetector()

    fun onVersionLabelTap(
        activity: Activity? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!detector.onTap(nowMs)) return false
        return openAdminMaintenanceConsole(activity)
    }

    fun openAdminMaintenanceConsole(activity: Activity? = null): Boolean {
        val intent = Intent(ACTION_OPEN_ADMIN_MAINTENANCE).apply {
            component = ComponentName(DPC_PACKAGE, DPC_ADMIN_ACTIVITY)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (activity == null) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return runCatching {
            if (activity != null) {
                activity.startActivity(intent)
            } else {
                context.startActivity(intent)
            }
            true
        }.onFailure { err ->
            Log.w(TAG, "DPC Admin console unavailable: ${err.message}")
        }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "KioskAdminBridge"
        const val DPC_PACKAGE = "com.personalai.kiosk.dpc"
        const val DPC_ADMIN_ACTIVITY = "com.personalai.kiosk.dpc.maintenance.KioskAdminActivity"
        const val ACTION_OPEN_ADMIN_MAINTENANCE = "com.personalai.kiosk.dpc.ACTION_OPEN_ADMIN_MAINTENANCE"
    }
}
