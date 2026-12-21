package com.personalai.primary.kiosk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.RestrictionsManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reads Android Managed Configurations via [RestrictionsManager] and listens for runtime updates
 * via [Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED]. Safe when DPC is absent.
 */
@Singleton
class KioskPolicyRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val _restrictions = MutableStateFlow(readCurrentRestrictions())
    val restrictions: StateFlow<KioskRestrictions> = _restrictions.asStateFlow()

    @Volatile
    private var receiverRegistered = false

    private val restrictionsReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED) {
                refresh()
            }
        }
    }

    init {
        registerReceiverIfNeeded()
    }

    fun refresh(): KioskRestrictions {
        val next = readCurrentRestrictions()
        _restrictions.value = next
        return next
    }

    private fun readCurrentRestrictions(): KioskRestrictions = runCatching {
        val rm = context.getSystemService(Context.RESTRICTIONS_SERVICE) as? RestrictionsManager
        KioskRestrictions.fromBundle(rm?.applicationRestrictions)
    }.getOrDefault(KioskRestrictions.standaloneDefaults())

    private fun registerReceiverIfNeeded() {
        if (receiverRegistered) return
        runCatching {
            val filter = IntentFilter(Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(restrictionsReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(restrictionsReceiver, filter)
            }
            receiverRegistered = true
        }
    }
}
