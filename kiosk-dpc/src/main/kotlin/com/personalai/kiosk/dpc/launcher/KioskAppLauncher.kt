package com.personalai.kiosk.dpc.launcher

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.personalai.kiosk.dpc.device.KioskDeviceCapabilities

data class LaunchResult(
    val launched: Boolean,
    val targetPackage: String?,
    val usedLockTaskOption: Boolean,
    val error: String? = null
)

class KioskAppLauncher(private val context: Context) {

    fun resolveInstalledSunboPackage(): String? {
        val pm = context.packageManager
        val candidates = listOf(
            KioskDeviceCapabilities.SUNBO_RELEASE_PACKAGE,
            KioskDeviceCapabilities.SUNBO_DEBUG_PACKAGE
        )
        return candidates.firstOrNull { pkg ->
            runCatching {
                pm.getPackageInfo(pkg, 0)
                pm.getLaunchIntentForPackage(pkg) != null
            }.getOrDefault(false)
        }
    }

    fun getInstalledSunboVersion(pkg: String?): String? {
        if (pkg == null) return null
        return runCatching {
            val info = context.packageManager.getPackageInfo(pkg, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            "${info.versionName ?: "unknown"} ($code)"
        }.getOrNull()
    }

    fun launchSunbo(
        lockTaskEnabled: Boolean,
        openMaintenanceHint: Boolean = false
    ): LaunchResult {
        val pkg = resolveInstalledSunboPackage()
            ?: return LaunchResult(
                launched = false,
                targetPackage = null,
                usedLockTaskOption = false,
                error = "Sunbo Android Vault APK (${KioskDeviceCapabilities.SUNBO_RELEASE_PACKAGE}) is not installed."
            )

        val baseIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            if (openMaintenanceHint) {
                putExtra("com.personalai.primary.EXTRA_ADMIN_MAINTENANCE_OPEN", true)
            }
        } ?: return LaunchResult(
            launched = false,
            targetPackage = pkg,
            usedLockTaskOption = false,
            error = "No launchable Activity found for $pkg."
        )

        var usedLockTask = false
        val optionsBundle = if (lockTaskEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            usedLockTask = true
            ActivityOptions.makeBasic().setLockTaskEnabled(true).toBundle()
        } else {
            null
        }

        return runCatching {
            context.startActivity(baseIntent, optionsBundle)
            LaunchResult(launched = true, targetPackage = pkg, usedLockTaskOption = usedLockTask)
        }.recoverCatching { firstErr ->
            // API-safe fallback if OEM rejects LockTask ActivityOptions while not yet whitelisted.
            if (optionsBundle != null) {
                usedLockTask = false
                context.startActivity(baseIntent)
                LaunchResult(
                    launched = true,
                    targetPackage = pkg,
                    usedLockTaskOption = false,
                    error = "Lock Task launch option rejected (${firstErr.message}); launched normally."
                )
            } else {
                throw firstErr
            }
        }.getOrElse { err ->
            LaunchResult(
                launched = false,
                targetPackage = pkg,
                usedLockTaskOption = false,
                error = err.message ?: "Failed launching $pkg"
            )
        }
    }

    fun isPackageInstalled(pkg: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
        true
    }.getOrDefault(false)
}
