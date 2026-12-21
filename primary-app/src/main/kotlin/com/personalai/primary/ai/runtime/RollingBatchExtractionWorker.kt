package com.personalai.primary.ai.runtime

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.personalai.primary.data.prefs.AppDeviceRole
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.memory.MemoryCoordinator
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface RollingBatchEntryPoint {
    fun settingsRepository(): PrimarySettingsRepository
    fun memoryCoordinator(): MemoryCoordinator
    fun deviceTierManager(): DeviceTierManager
}

/**
 * Mode B rolling batch window (15–30 min): loads Gemma 4 E2B + EmbeddingGemma 2 briefly to
 * extract structured memories & index 5–10 min transcript chunks, then immediately releases RAM.
 */
class RollingBatchExtractionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ep = EntryPointAccessors.fromApplication(applicationContext, RollingBatchEntryPoint::class.java)
        return runCatching {
            val role = ep.settingsRepository().getDeviceRole()
            if (role == AppDeviceRole.PRIMARY || role == AppDeviceRole.SOVEREIGN_VAULT) {
                if (!ep.deviceTierManager().canRunBackgroundExtraction()) {
                    return@runCatching Result.success()
                }
                val settings = ep.settingsRepository().getSettings()
                if (settings.autoExtractMemory) {
                    ep.memoryCoordinator().extractPendingTranscripts()
                    ep.memoryCoordinator().summarizeUnsummarizedChunks(maxChunks = 2)
                }
                ep.deviceTierManager().onUserInteractionFinished()
            }
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "sunbo_rolling_batch_extraction_v1"

        fun schedule(context: Context, intervalMinutes: Int = 20) {
            val clamped = intervalMinutes.coerceIn(15, 30).toLong()
            val req = PeriodicWorkRequestBuilder<RollingBatchExtractionWorker>(clamped, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
