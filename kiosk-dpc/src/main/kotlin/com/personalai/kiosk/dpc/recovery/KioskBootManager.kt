package com.personalai.kiosk.dpc.recovery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.util.Log
import com.personalai.kiosk.dpc.KioskDpcApp
import com.personalai.kiosk.dpc.device.KioskDeviceCapabilities
import com.personalai.kiosk.dpc.launcher.KioskHomeActivity

/**
 * Direct-Boot-aware lifecycle receiver handling:
 * - LOCKED_BOOT_COMPLETED (never touches CE storage or Sunbo DB/keys)
 * - BOOT_COMPLETED / USER_UNLOCKED (reconciles policy and launches HOME recovery)
 * - MY_PACKAGE_REPLACED / Sunbo PACKAGE_REPLACED (re-applies policies & relaunches)
 */
class KioskBootManager : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext as? KioskDpcApp ?: return
        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        val isUnlocked = userManager?.isUserUnlocked == true

        when (action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> {
                Log.i(TAG, "LOCKED_BOOT_COMPLETED (unlocked=$isUnlocked)")
                if (app.policyManager.isDeviceOwner()) {
                    // Stay inside safe DE-only waiting screen until user unlocks CE storage.
                    launchHome(context)
                }
            }

            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_USER_UNLOCKED -> {
                Log.i(TAG, "$action received (unlocked=$isUnlocked)")
                if (!isUnlocked) return
                if (!app.policyManager.isDeviceOwner()) return
                val sunboPkg = app.appLauncher.resolveInstalledSunboPackage() ?: return
                if (!app.policyManager.isMaintenanceMode() && !app.recoveryManager.isHalted()) {
                    app.policyManager.applyProductionKioskPolicies(
                        sunboPackage = sunboPkg,
                        pinConfigured = app.adminManager.isPinConfigured()
                    )
                    app.diagnosticsManager.recordSafeEvent("BOOT_RECONCILE", "action=$action pkg=$sunboPkg")
                    launchHome(context)
                }
            }

            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Log.i(TAG, "DPC updated")
                if (!isUnlocked || !app.policyManager.isDeviceOwner()) return
                val sunboPkg = app.appLauncher.resolveInstalledSunboPackage() ?: return
                if (!app.policyManager.isMaintenanceMode()) {
                    app.policyManager.applyProductionKioskPolicies(
                        sunboPackage = sunboPkg,
                        pinConfigured = app.adminManager.isPinConfigured()
                    )
                    app.diagnosticsManager.recordSafeEvent("DPC_UPDATED", "reconciled")
                    launchHome(context)
                }
            }

            Intent.ACTION_PACKAGE_REPLACED -> {
                val replacedPkg = intent.data?.schemeSpecificPart ?: return
                if (replacedPkg != KioskDeviceCapabilities.SUNBO_RELEASE_PACKAGE &&
                    replacedPkg != KioskDeviceCapabilities.SUNBO_DEBUG_PACKAGE
                ) {
                    return
                }
                Log.i(TAG, "Sunbo package replaced: $replacedPkg")
                if (!isUnlocked || !app.policyManager.isDeviceOwner()) return
                app.recoveryManager.resetAfterAdminIntervention()
                if (!app.policyManager.isMaintenanceMode()) {
                    app.policyManager.applyProductionKioskPolicies(
                        sunboPackage = replacedPkg,
                        pinConfigured = app.adminManager.isPinConfigured()
                    )
                    app.diagnosticsManager.recordSafeEvent("SUNBO_UPDATED", "pkg=$replacedPkg")
                    launchHome(context)
                }
            }
        }
    }

    private fun launchHome(context: Context) {
        val homeIntent = Intent(context, KioskHomeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { context.startActivity(homeIntent) }
            .onFailure { Log.w(TAG, "Unable to launch KioskHomeActivity from receiver: ${it.message}") }
    }

    companion object {
        private const val TAG = "KioskBootManager"
    }
}
