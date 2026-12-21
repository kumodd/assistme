package com.personalai.kiosk.dpc.policy

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import com.personalai.kiosk.dpc.admin.KioskDeviceAdminReceiver
import com.personalai.kiosk.dpc.launcher.KioskHomeActivity

enum class KioskPolicyProfile(val label: String) {
    STAGING_SAFE("Staging Safe (Allows ADB/USB recovery)"),
    PRODUCTION_HARDENED("Production Hardened (Locks USB/ADB/Safe Boot/Reset)")
}

enum class RebootSecurityMode(val label: String) {
    SECURE_REBOOT("Secure Reboot (Requires device unlock before Vault resumes)"),
    UNATTENDED_KIOSK("Unattended Kiosk (Keyguard disabled — physical security required)")
}

/**
 * Pure JVM policy helper for unit testing Lock Task allowlists, permission sets, and user restrictions.
 */
object KioskPolicyPlanner {
    fun buildLockTaskAllowlist(dpcPackage: String, sunboPackage: String): List<String> {
        require(dpcPackage.isNotBlank()) { "DPC package must not be blank" }
        require(sunboPackage.isNotBlank()) { "Sunbo package must not be blank" }
        return listOf(dpcPackage, sunboPackage).distinct()
    }

    fun requiredRuntimePermissionsForApi(apiLevel: Int): List<String> {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (apiLevel >= Build.VERSION_CODES.S) {
            perms += Manifest.permission.BLUETOOTH_SCAN
            perms += Manifest.permission.BLUETOOTH_CONNECT
            perms += Manifest.permission.BLUETOOTH_ADVERTISE
        } else {
            perms += Manifest.permission.ACCESS_FINE_LOCATION
        }
        if (apiLevel >= Build.VERSION_CODES.TIRAMISU) {
            perms += Manifest.permission.POST_NOTIFICATIONS
        }
        return perms
    }

    /**
     * Never returns DISALLOW_BLUETOOTH or DISALLOW_CONFIG_BLUETOOTH so BLE recovery stays intact.
     */
    fun userRestrictionsForProfile(profile: KioskPolicyProfile): Set<String> = when (profile) {
        KioskPolicyProfile.STAGING_SAFE -> emptySet()
        KioskPolicyProfile.PRODUCTION_HARDENED -> setOf(
            UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_USB_FILE_TRANSFER,
            UserManager.DISALLOW_DEBUGGING_FEATURES
        )
    }

    fun allManagedUserRestrictionKeys(): Set<String> =
        userRestrictionsForProfile(KioskPolicyProfile.PRODUCTION_HARDENED)
}

data class PermissionCheckResult(
    val permission: String,
    val granted: Boolean
)

class KioskPolicyManager(
    private val context: Context,
    private val managedConfigManager: KioskManagedConfigManager
) {
    private val dpm: DevicePolicyManager?
        get() = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager

    private val admin: ComponentName
        get() = KioskDeviceAdminReceiver.componentName(context)

    private val prefs by lazy {
        val deCtx = context.createDeviceProtectedStorageContext()
        deCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun isDeviceOwner(): Boolean =
        runCatching { dpm?.isDeviceOwnerApp(context.packageName) == true }.getOrDefault(false)

    fun isMaintenanceMode(): Boolean = prefs.getBoolean(KEY_MAINTENANCE_MODE, false)

    fun getPolicyProfile(): KioskPolicyProfile {
        val raw = prefs.getString(KEY_POLICY_PROFILE, KioskPolicyProfile.STAGING_SAFE.name)
        return runCatching { KioskPolicyProfile.valueOf(raw.orEmpty()) }
            .getOrDefault(KioskPolicyProfile.STAGING_SAFE)
    }

    fun getRebootSecurityMode(): RebootSecurityMode {
        val raw = prefs.getString(KEY_REBOOT_MODE, RebootSecurityMode.SECURE_REBOOT.name)
        return runCatching { RebootSecurityMode.valueOf(raw.orEmpty()) }
            .getOrDefault(RebootSecurityMode.SECURE_REBOOT)
    }

    fun isStayOnWhilePluggedIn(): Boolean = prefs.getBoolean(KEY_STAY_ON_CHARGING, false)

    fun applyProductionKioskPolicies(
        sunboPackage: String,
        pinConfigured: Boolean
    ): Result<Unit> {
        val manager = dpm ?: return Result.failure(IllegalStateException("DevicePolicyManager unavailable."))
        if (!isDeviceOwner()) {
            return Result.failure(IllegalStateException("DPC is not Device Owner. No device policies were changed."))
        }
        return runCatching {
            val allowlist = KioskPolicyPlanner.buildLockTaskAllowlist(context.packageName, sunboPackage)
            manager.setLockTaskPackages(admin, allowlist.toTypedArray())

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                // Keep global power/emergency actions accessible while blocking Home/Recents/Notifications/Keyguard bypass.
                val features = DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or
                    DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO
                manager.setLockTaskFeatures(admin, features)
            }

            // Set DPC KioskHomeActivity as persistent HOME launcher.
            val homeFilter = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            val homeComponent = ComponentName(context, KioskHomeActivity::class.java)
            manager.addPersistentPreferredActivity(admin, homeFilter, homeComponent)

            // Prevent ordinary users from uninstalling Sunbo Vault.
            manager.setUninstallBlocked(admin, sunboPackage, true)

            // Apply screen-capture restriction according to managed config.
            val baseConfig = managedConfigManager.getDesiredBaseConfig()
            manager.setScreenCaptureDisabled(admin, baseConfig.secureScreen)

            // Auto-grant runtime permissions via Device Owner policy.
            provisionRuntimePermissions(sunboPackage)

            // Push locked-down managed configuration to Sunbo.
            managedConfigManager.pushToSunbo(sunboPackage, baseConfig).getOrThrow()

            // Apply stay-on-while-charging policy safely.
            applyStayOnWhileCharging(manager, isStayOnWhilePluggedIn())

            // Apply keyguard policy ONLY when admin explicitly chose UNATTENDED_KIOSK.
            val unattended = getRebootSecurityMode() == RebootSecurityMode.UNATTENDED_KIOSK
            runCatching { manager.setKeyguardDisabled(admin, unattended) }

            // Apply hard production restrictions ONLY when profile is PRODUCTION_HARDENED AND admin PIN exists.
            val targetProfile = if (pinConfigured) getPolicyProfile() else KioskPolicyProfile.STAGING_SAFE
            applyUserRestrictions(manager, targetProfile)

            prefs.edit().putBoolean(KEY_MAINTENANCE_MODE, false).apply()
        }
    }

    fun setPolicyProfile(profile: KioskPolicyProfile, pinConfigured: Boolean, sunboPackage: String): Result<Unit> {
        if (!isDeviceOwner()) {
            return Result.failure(IllegalStateException("DPC is not Device Owner."))
        }
        if (profile == KioskPolicyProfile.PRODUCTION_HARDENED && !pinConfigured) {
            return Result.failure(IllegalStateException("Configure an admin PIN before enabling Production Hardened profile."))
        }
        prefs.edit().putString(KEY_POLICY_PROFILE, profile.name).apply()
        val manager = dpm ?: return Result.failure(IllegalStateException("DevicePolicyManager unavailable."))
        return runCatching {
            if (!isMaintenanceMode()) {
                applyUserRestrictions(manager, profile)
            }
            managedConfigManager.pushToSunbo(sunboPackage, managedConfigManager.getActiveConfig()).getOrThrow()
        }
    }

    fun setRebootSecurityMode(mode: RebootSecurityMode): Result<Unit> {
        if (!isDeviceOwner()) {
            return Result.failure(IllegalStateException("DPC is not Device Owner."))
        }
        prefs.edit().putString(KEY_REBOOT_MODE, mode.name).apply()
        val manager = dpm ?: return Result.failure(IllegalStateException("DevicePolicyManager unavailable."))
        return runCatching {
            manager.setKeyguardDisabled(admin, mode == RebootSecurityMode.UNATTENDED_KIOSK)
        }
    }

    fun setStayOnWhilePluggedIn(enabled: Boolean): Result<Unit> {
        if (!isDeviceOwner()) {
            return Result.failure(IllegalStateException("DPC is not Device Owner."))
        }
        prefs.edit().putBoolean(KEY_STAY_ON_CHARGING, enabled).apply()
        val manager = dpm ?: return Result.failure(IllegalStateException("DevicePolicyManager unavailable."))
        return runCatching {
            applyStayOnWhileCharging(manager, enabled)
        }
    }

    fun provisionRuntimePermissions(sunboPackage: String): List<PermissionCheckResult> {
        val manager = dpm
        val perms = KioskPolicyPlanner.requiredRuntimePermissionsForApi(Build.VERSION.SDK_INT)
        if (manager != null && isDeviceOwner()) {
            runCatching {
                manager.setPermissionPolicy(admin, DevicePolicyManager.PERMISSION_POLICY_AUTO_GRANT)
            }
            perms.forEach { perm ->
                runCatching {
                    manager.setPermissionGrantState(
                        admin,
                        sunboPackage,
                        perm,
                        DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
                    )
                }
            }
        }
        return verifyRuntimePermissions(sunboPackage)
    }

    fun verifyRuntimePermissions(sunboPackage: String): List<PermissionCheckResult> {
        val pm = context.packageManager
        return KioskPolicyPlanner.requiredRuntimePermissionsForApi(Build.VERSION.SDK_INT).map { perm ->
            val granted = pm.checkPermission(perm, sunboPackage) == PackageManager.PERMISSION_GRANTED
            PermissionCheckResult(permission = perm, granted = granted)
        }
    }

    fun enterMaintenanceMode(
        sunboPackage: String?,
        allowModelDownloads: Boolean = false,
        allowDestructiveActions: Boolean = false,
        allowExternalIntents: Boolean = false,
        allowRoleSwitch: Boolean = false
    ): Result<Unit> {
        val manager = dpm ?: return Result.failure(IllegalStateException("DevicePolicyManager unavailable."))
        if (!isDeviceOwner()) {
            return Result.failure(IllegalStateException("DPC is not Device Owner."))
        }
        return runCatching {
            prefs.edit().putBoolean(KEY_MAINTENANCE_MODE, true).apply()
            // Relax ADB/USB/safe-boot/factory-reset restrictions during authenticated maintenance.
            KioskPolicyPlanner.allManagedUserRestrictionKeys().forEach { key ->
                runCatching { manager.clearUserRestriction(admin, key) }
            }
            // Truly release kiosk lockdown so admin can open Android Settings, Wi-Fi, Developer Options, and launcher.
            runCatching { manager.clearPackagePersistentPreferredActivities(admin, context.packageName) }
            runCatching { manager.setLockTaskPackages(admin, emptyArray()) }

            if (!sunboPackage.isNullOrBlank()) {
                val overlay = KioskManagedConfig.maintenanceOverlay(
                    base = managedConfigManager.getDesiredBaseConfig(),
                    allowModelDownloads = allowModelDownloads,
                    allowDestructiveActions = allowDestructiveActions,
                    allowExternalIntents = allowExternalIntents,
                    allowRoleSwitch = allowRoleSwitch
                )
                managedConfigManager.pushToSunbo(sunboPackage, overlay).getOrThrow()
            }
        }
    }

    fun exitMaintenanceModeAndRestoreKiosk(
        sunboPackage: String,
        pinConfigured: Boolean
    ): Result<Unit> {
        prefs.edit().putBoolean(KEY_MAINTENANCE_MODE, false).apply()
        return applyProductionKioskPolicies(sunboPackage, pinConfigured)
    }

    private fun applyUserRestrictions(manager: DevicePolicyManager, profile: KioskPolicyProfile) {
        val target = KioskPolicyPlanner.userRestrictionsForProfile(profile)
        KioskPolicyPlanner.allManagedUserRestrictionKeys().forEach { key ->
            if (key in target) {
                runCatching { manager.addUserRestriction(admin, key) }
            } else {
                runCatching { manager.clearUserRestriction(admin, key) }
            }
        }
    }

    private fun applyStayOnWhileCharging(manager: DevicePolicyManager, enabled: Boolean) {
        val flags = if (enabled) {
            BatteryManager.BATTERY_PLUGGED_AC or BatteryManager.BATTERY_PLUGGED_USB or BatteryManager.BATTERY_PLUGGED_WIRELESS
        } else {
            0
        }
        runCatching {
            manager.setGlobalSetting(admin, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, flags.toString())
        }
    }

    companion object {
        private const val PREFS_NAME = "kiosk_policy_prefs"
        private const val KEY_MAINTENANCE_MODE = "maintenance_mode_active"
        private const val KEY_POLICY_PROFILE = "policy_profile"
        private const val KEY_REBOOT_MODE = "reboot_security_mode"
        private const val KEY_STAY_ON_CHARGING = "stay_on_while_charging"
    }
}
