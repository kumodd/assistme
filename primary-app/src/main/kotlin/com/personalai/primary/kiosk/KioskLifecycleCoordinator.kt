package com.personalai.primary.kiosk

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.personalai.primary.data.db.SpeakerMeetingDao
import com.personalai.primary.security.PrimaryEncryptedAudioStorage
import com.personalai.primary.sovereign.SovereignSettingsRepository
import com.personalai.primary.sovereign.SovereignVaultService
import com.personalai.primary.sovereign.ble.SovereignBleHostService
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates kiosk startup hygiene, stale session reconciliation, BLE auto-start, and
 * foreground-safe microphone standby arming (`PAUSED_STANDBY`).
 */
@Singleton
class KioskLifecycleCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val kioskModeManager: KioskModeManager,
    private val sovereignSettingsRepo: SovereignSettingsRepository,
    private val speakerMeetingDao: SpeakerMeetingDao
) {
    /**
     * Executed once on application startup:
     * - Shreds orphaned temporary plaintext whisper WAVs in `cacheDir`.
     * - Cleans stale `.wav.part` staging files older than 24 hours.
     * - Reconciles `conversation_sessions` left in `RECORDING` after an unclean process exit.
     */
    suspend fun onAppStartup() {
        cleanupOrphanedTempFiles()
        if (!SovereignVaultService.isServiceRunning) {
            runCatching {
                val fixed = speakerMeetingDao.markStaleRecordingSessionsInterrupted()
                if (fixed > 0) {
                    Log.i(TAG, "Reconciled $fixed stale RECORDING session(s) to INTERRUPTED")
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed reconciling stale sessions: ${err.message}")
            }
        }
    }

    /**
     * Invoked from `MainActivity` when Sovereign Vault is visibly resumed in the foreground.
     * Satisfies Android 14+ foreground-visibility requirements for starting microphone FGS.
     */
    suspend fun onSovereignForegroundResume() {
        kioskModeManager.refresh()
        if (!kioskModeManager.isKioskMode()) return

        if (kioskModeManager.shouldAutoStartBleHost() &&
            !SovereignBleHostService.isHostRunning &&
            hasBleHostPermissions()
        ) {
            Log.i(TAG, "Auto-starting SovereignBleHostService in kiosk mode")
            SovereignBleHostService.start(context)
        }

        if (kioskModeManager.shouldAutoArmStandbyMic() &&
            !SovereignVaultService.isServiceRunning &&
            hasMicPermission()
        ) {
            val svSettings = sovereignSettingsRepo.getSettings()
            if (!svSettings.privacyKillSwitch) {
                Log.i(TAG, "Auto-arming SovereignVaultService in PAUSED_STANDBY (foreground visible)")
                SovereignVaultService.startStandby(context)
            }
        }
    }

    private fun cleanupOrphanedTempFiles() {
        val nowMs = System.currentTimeMillis()
        runCatching {
            context.cacheDir.listFiles { f ->
                f.isFile && f.name.startsWith("whisper_tmp_") && f.name.endsWith(".wav")
            }?.forEach { file ->
                PrimaryEncryptedAudioStorage.secureShredFile(file)
            }
        }
        runCatching {
            val stagingDir = File(context.filesDir, "sync_staging")
            if (stagingDir.isDirectory) {
                stagingDir.listFiles { f ->
                    f.isFile && f.name.endsWith(".wav.part") && (nowMs - f.lastModified()) > STALE_STAGING_MS
                }?.forEach { file ->
                    PrimaryEncryptedAudioStorage.secureShredFile(file)
                }
            }
        }
    }

    private fun hasBleHostPermissions(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "KioskLifecycleCoord"
        private const val STALE_STAGING_MS = 24L * 60L * 60L * 1_000L
    }
}
