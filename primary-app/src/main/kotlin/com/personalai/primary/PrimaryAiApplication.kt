package com.personalai.primary

import android.app.Application
import android.content.Context
import com.google.android.play.core.splitcompat.SplitCompat
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.ai.runtime.DeviceTierManager
import com.personalai.primary.ai.runtime.NightBriefWorker
import com.personalai.primary.ai.runtime.RollingBatchExtractionWorker
import com.personalai.primary.audio.AudioRetentionManager
import com.personalai.primary.data.prefs.AppDeviceRole
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.sync.PrimarySyncService
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class PrimaryAiApplication : Application() {

    @Inject
    lateinit var audioRetentionManager: AudioRetentionManager

    @Inject
    lateinit var settingsRepo: PrimarySettingsRepository

    @Inject
    lateinit var modelRegistry: LocalModelRegistry

    @Inject
    lateinit var deviceTierManager: DeviceTierManager

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        SplitCompat.install(this)
    }

    override fun onCreate() {
        super.onCreate()
        com.personalai.primary.security.BiometricAppLockManager.init(this)
        audioRetentionManager.schedulePeriodicCleanup()
        NightBriefWorker.schedule(this)
        appScope.launch {
            runCatching {
                modelRegistry.refresh()
                val settings = settingsRepo.getSettings()
                RollingBatchExtractionWorker.schedule(this@PrimaryAiApplication, settings.rollingBatchIntervalMinutes)
                deviceTierManager.refreshTelemetry()
                if (settings.autoLoadAllModels) {
                    deviceTierManager.triggerAutoLoadAllAsync("App startup")
                }
                when (settingsRepo.getDeviceRole()) {
                    AppDeviceRole.PRIMARY -> {
                        audioRetentionManager.enforceRetentionPolicy()
                        PrimarySyncService.enqueueOfflineProcessingFallback(this@PrimaryAiApplication)
                    }
                    AppDeviceRole.SOVEREIGN_VAULT -> {
                        audioRetentionManager.enforceRetentionPolicy()
                    }
                    else -> Unit
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::deviceTierManager.isInitialized) {
            deviceTierManager.onTrimMemory(level)
        }
    }
}
