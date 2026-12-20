package com.personalai.primary.ai.models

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
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ModelDownloadServiceEntryPoint {
    fun modelDownloadManager(): ModelDownloadManager
}

/**
 * Foreground DataSync service keeping multi-GB HTTPS model weight downloads alive cleanly when the
 * user switches apps, and stopping itself immediately once no downloads remain active.
 */
class ModelDownloadService : LifecycleService() {

    private var observerJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val initial = buildNotification(title = "Sunbo Model Download", detail = "Preparing HTTPS transfer...", progressPct = 0, indeterminate = true)
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                initial,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
            )
        }.onFailure { err ->
            Log.w(TAG, "Unable to promote ModelDownloadService to foreground: ${err.javaClass.simpleName}: ${err.message}")
            stopSelf()
        }.isSuccess
        if (!started) return START_NOT_STICKY

        if (observerJob == null) {
            val manager = EntryPointAccessors.fromApplication(applicationContext, ModelDownloadServiceEntryPoint::class.java)
                .modelDownloadManager()
            observerJob = lifecycleScope.launch {
                manager.downloads.collect { map ->
                    val active = map.values.firstOrNull { it.state == ModelDownloadState.DOWNLOADING || it.state == ModelDownloadState.EXTRACTING }
                        ?: map.values.firstOrNull { it.state == ModelDownloadState.QUEUED }
                    if (active == null) {
                        delay(600L)
                        if (manager.downloads.value.values.none { it.state.isActive }) {
                            ServiceCompat.stopForeground(this@ModelDownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    } else {
                        val pct = (active.progressFraction * 100f).toInt().coerceIn(0, 100)
                        val title = when (active.state) {
                            ModelDownloadState.EXTRACTING -> "Extracting ${active.modelId}"
                            ModelDownloadState.QUEUED -> "Queued ${active.modelId}"
                            else -> "Downloading ${active.modelId} ($pct%)"
                        }
                        val detail = if (active.speedBytesPerSec > 0L) {
                            val mbSec = "%.1f MB/s".format(active.speedBytesPerSec / (1024.0 * 1024.0))
                            "${active.currentFileName} • $mbSec"
                        } else {
                            active.currentFileName
                        }
                        val nm = getSystemService(NotificationManager::class.java)
                        nm.notify(
                            NOTIFICATION_ID,
                            buildNotification(
                                title = title,
                                detail = detail,
                                progressPct = pct,
                                indeterminate = active.state != ModelDownloadState.DOWNLOADING || active.totalBytes <= 0L
                            )
                        )
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "ModelDownloadService hit Android FGS dataSync timeout (startId=$startId, fgsType=$fgsType); stopping cleanly.")
        observerJob?.cancel()
        observerJob = null
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf(startId)
    }

    override fun onDestroy() {
        observerJob?.cancel()
        observerJob = null
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        runCatching { getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Model Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "One-time offline AI model downloads"
                    }
                )
            }
        }
    }

    private fun buildNotification(
        title: String,
        detail: String,
        progressPct: Int,
        indeterminate: Boolean
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .setProgress(100, progressPct, indeterminate)
            .build()
    }

    companion object {
        private const val TAG = "ModelDownloadService"
        private const val CHANNEL_ID = "sunbo_model_downloads_v1"
        private const val NOTIFICATION_ID = 4108
        private const val ACTION_STOP = "com.personalai.primary.action.STOP_MODEL_DOWNLOAD"

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context, ModelDownloadService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { Log.w(TAG, "Unable to start ModelDownloadService: ${it.message}") }
        }

        fun stopIfIdle(context: Context) {
            runCatching {
                context.stopService(Intent(context, ModelDownloadService::class.java))
            }
        }
    }
}
