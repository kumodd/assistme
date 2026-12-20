package com.personalai.primary.sovereign.ble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.personalai.primary.sovereign.SovereignSettingsRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Auto-starts [SovereignBleHostService] after device reboot or app update whenever a companion
 * is paired or Remote BLE Host is enabled, so iPhone & macOS companions reconnect seamlessly.
 */
class SovereignBootReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface BootEntryPoint {
        fun credentialsStore(): SovereignBleCredentialsStore
        fun settingsRepo(): SovereignSettingsRepository
        fun bleHostManager(): SovereignBleHostManager
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val ep = EntryPointAccessors.fromApplication(appContext, BootEntryPoint::class.java)
                val settings = ep.settingsRepo().getSettings()
                val isPaired = ep.credentialsStore().uiState.value.isPaired
                if ((settings.remoteBleHostEnabled || isPaired) &&
                    ep.bleHostManager().hasBleHostPermissions() &&
                    !SovereignBleHostService.isHostRunning
                ) {
                    Log.i(TAG, "Auto-starting SovereignBleHostService after action=$action (paired=$isPaired)")
                    SovereignBleHostService.start(appContext)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed auto-starting SovereignBleHostService on $action: ${t.message}")
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "SovereignBootReceiver"
    }
}
