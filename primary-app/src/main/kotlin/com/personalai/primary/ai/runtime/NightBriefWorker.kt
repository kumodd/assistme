package com.personalai.primary.ai.runtime

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.memory.MemoryCoordinator
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface NightBriefWorkerEntryPoint {
    fun deviceTierManager(): DeviceTierManager
    fun memoryCoordinator(): MemoryCoordinator
}

/**
 * Charging + Idle End-of-Day Deep Brief worker.
 * On 12GB Mode B devices, [DeviceTierManager.runNightDeepBriefMode] temporarily unloads ASR so
 * Gemma 4 E4B can run solo with configurable ThinkingConfig (default 1024 tokens).
 */
class NightBriefWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ep = EntryPointAccessors.fromApplication(applicationContext, NightBriefWorkerEntryPoint::class.java)
        val tierManager = ep.deviceTierManager()
        val memoryCoordinator = ep.memoryCoordinator()

        return runCatching {
            if (!tierManager.canRunBackgroundLlm()) {
                return@runCatching Result.retry()
            }
            val res = tierManager.runNightDeepBriefMode {
                memoryCoordinator.generateEndOfDayDeepBrief()
            }
            if (res.isSuccess) Result.success() else Result.retry()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "sunbo_night_eod_deep_brief_v1"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiresCharging(true)
                .setRequiresDeviceIdle(true)
                .build()
            val req = PeriodicWorkRequestBuilder<NightBriefWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
