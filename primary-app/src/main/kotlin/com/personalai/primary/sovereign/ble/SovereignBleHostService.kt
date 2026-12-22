package com.personalai.primary.sovereign.ble

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.personalai.primary.MainActivity
import com.personalai.primary.kiosk.SovereignNotificationIds
import com.personalai.primary.sovereign.SovereignSettingsRepository
import com.personalai.primary.sync.PrimarySyncService
import com.personalai.protocol.BleConnectionState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Independent `connectedDevice` Foreground Service hosting Sovereign Vault's encrypted Bluetooth
 * server for Primary phone remote control. Strictly decoupled from [SovereignVaultService]
 * (`microphone` FGS) so BLE reconnects never interrupt mic recording and stopping the mic never
 * interrupts remote Ask Sunbo or 2nd Mind access.
 */
@AndroidEntryPoint
class SovereignBleHostService : LifecycleService() {

    @Inject lateinit var hostManager: SovereignBleHostManager
    @Inject lateinit var sovereignSettingsRepo: SovereignSettingsRepository

    private var notifObserverJob: Job? = null
    private var failedDuringStartup = false

    override fun onCreate() {
        super.onCreate()
        isHostRunning = true
        failedDuringStartup = false
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            failedDuringStartup = false
            lifecycleScope.launch { sovereignSettingsRepo.setRemoteBleHostEnabled(false) }
            hostManager.stopHosting(preserveError = false)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        failedDuringStartup = false
        if (PrimarySyncService.isServiceRunning) {
            PrimarySyncService.stop(this)
        }

        val initial = buildNotification(
            hostState = hostManager.hostState.value,
            pairing = hostManager.pairingState.value
        )
        try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, initial, fgsType)
        } catch (t: Throwable) {
            failedDuringStartup = true
            val msg = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && t is ForegroundServiceStartNotAllowedException ->
                    "Android blocked background BLE service start — open Sunbo and retry."
                t is SecurityException ->
                    "Bluetooth foreground service permission denied (${t.message ?: "grant Nearby Devices"})."
                else ->
                    "Unable to start BLE service: ${t.message ?: t.javaClass.simpleName}"
            }
            Log.w(TAG, msg)
            hostManager.reportHostError(msg)
            stopSelf()
            return START_NOT_STICKY
        }

        val startRes = hostManager.startHosting()
        if (startRes.isFailure) {
            failedDuringStartup = true
            Log.w(TAG, "SovereignBleHostManager failed to start: ${startRes.exceptionOrNull()?.message}")
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        lifecycleScope.launch { sovereignSettingsRepo.setRemoteBleHostEnabled(true) }
        observeNotifications()
        return START_STICKY
    }

    private fun observeNotifications() {
        notifObserverJob?.cancel()
        notifObserverJob = lifecycleScope.launch {
            combine(hostManager.hostState, hostManager.pairingState) { host, pairing ->
                host to pairing
            }.collect { (host, pairing) ->
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification(host, pairing))
            }
        }
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Sovereign Remote Link",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Hosts encrypted Bluetooth control so your Primary phone can access Ask Sunbo, 2nd Mind, and Live controls"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(
        hostState: SovereignBleHostRuntimeState,
        pairing: SovereignBlePairingUiState
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            3101,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            3102,
            Intent(this, SovereignBleHostService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = when (hostState.bleState) {
            BleConnectionState.READY -> "Sovereign Vault • Primary Linked"
            BleConnectionState.AUTHENTICATING, BleConnectionState.CONNECTING -> "Sovereign Vault • Connecting Primary..."
            else -> if (pairing.pairingWindowOpen) "Sovereign Vault • Pairing Window Open" else "Sovereign Vault • Remote Link Ready"
        }
        val detail = when {
            hostState.bleState == BleConnectionState.READY ->
                "Connected to ${hostState.connectedDeviceAddress ?: pairing.pairedClientName ?: "Companion"} • Encrypted BLE control active"
            pairing.isPaired ->
                "Waiting for ${pairing.pairedClientName ?: "Primary Phone"} to reconnect"
            else ->
                "Open Pairing Window in Sovereign Settings to link a Primary phone"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Remote Host", stopIntent)
            .build()
    }

    override fun onDestroy() {
        isHostRunning = false
        notifObserverJob?.cancel()
        hostManager.stopHosting(preserveError = failedDuringStartup)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SovereignBleHostSvc"
        private const val CHANNEL_ID = "sovereign_ble_host_channel"
        private const val NOTIFICATION_ID = SovereignNotificationIds.BLE_HOST

        const val ACTION_START = "com.personalai.primary.sovereign.ble.ACTION_START"
        const val ACTION_STOP = "com.personalai.primary.sovereign.ble.ACTION_STOP"

        @Volatile
        var isHostRunning: Boolean = false
            private set

        fun start(context: Context): Result<Unit> {
            val intent = Intent(context, SovereignBleHostService::class.java).apply {
                action = ACTION_START
            }
            return runCatching {
                context.startForegroundService(intent)
                Unit
            }.onFailure { Log.w(TAG, "Failed starting SovereignBleHostService: ${it.message}") }
        }

        fun stop(context: Context) {
            if (!isHostRunning) return
            val intent = Intent(context, SovereignBleHostService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
