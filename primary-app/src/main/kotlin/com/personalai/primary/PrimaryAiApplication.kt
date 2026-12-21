package com.personalai.primary

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import com.google.android.play.core.splitcompat.SplitCompat
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.ai.runtime.DeviceTierManager
import com.personalai.primary.ai.runtime.NightBriefWorker
import com.personalai.primary.ai.runtime.RollingBatchExtractionWorker
import com.personalai.primary.audio.AudioRetentionManager
import com.personalai.primary.data.prefs.AppDeviceRole
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.kiosk.KioskLifecycleCoordinator
import com.personalai.primary.kiosk.KioskModeManager
import com.personalai.primary.memory.MemorySearchEngine
import com.personalai.primary.sovereign.ble.SovereignL2capServer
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

    @Inject
    lateinit var kioskLifecycleCoordinator: KioskLifecycleCoordinator

    @Inject
    lateinit var kioskModeManager: KioskModeManager

    @Inject
    lateinit var memorySearchEngine: MemorySearchEngine

    @Inject
    lateinit var sovereignL2capServer: SovereignL2capServer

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
                kioskLifecycleCoordinator.onAppStartup()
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
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            if (::memorySearchEngine.isInitialized) {
                memorySearchEngine.clearVectorCache()
            }
            if (::sovereignL2capServer.isInitialized) {
                sovereignL2capServer.clearPayloadCache()
            }
        }
    }
}
