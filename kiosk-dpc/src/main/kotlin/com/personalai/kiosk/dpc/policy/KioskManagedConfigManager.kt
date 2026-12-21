package com.personalai.kiosk.dpc.policy

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Bundle
import com.personalai.kiosk.dpc.admin.KioskDeviceAdminReceiver
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Canonical Managed Configuration contract between `:kiosk-dpc` and `:primary-app`.
 * Keys must match `primary-app/src/main/res/xml/app_restrictions.xml` exactly.
 */
object KioskManagedConfigKeys {
    const val KIOSK_MODE_ENABLED = "kiosk_mode_enabled"
    const val LOCKED_DEVICE_ROLE = "locked_device_role"
    const val AUTO_START_BLE_HOST = "auto_start_ble_host"
    const val AUTO_ARM_STANDBY_MIC = "auto_arm_standby_mic"
    const val ALLOW_ROLE_SWITCH = "allow_role_switch"
    const val ALLOW_EXTERNAL_INTENTS = "allow_external_intents"
    const val ALLOW_MODEL_DOWNLOADS = "allow_model_downloads"
    const val ALLOW_DESTRUCTIVE_ACTIONS = "allow_destructive_actions"
    const val SECURE_SCREEN = "secure_screen"
    const val ADMIN_MAINTENANCE_ENABLED = "admin_maintenance_enabled"

    const val REQUIRED_ROLE_SOVEREIGN_VAULT = "SOVEREIGN_VAULT"
}

@Serializable
data class KioskManagedConfig(
    val kioskModeEnabled: Boolean = true,
    val lockedDeviceRole: String = KioskManagedConfigKeys.REQUIRED_ROLE_SOVEREIGN_VAULT,
    val autoStartBleHost: Boolean = true,
    val autoArmStandbyMic: Boolean = false,
    val allowRoleSwitch: Boolean = false,
    val allowExternalIntents: Boolean = false,
    val allowModelDownloads: Boolean = false,
    val allowDestructiveActions: Boolean = false,
    val secureScreen: Boolean = true,
    val adminMaintenanceEnabled: Boolean = false
) {
    /**
     * Enforces invariant defaults: in kiosk mode, lockedDeviceRole is always coerced to SOVEREIGN_VAULT
     * and unauthorized role switching cannot be silently left enabled outside maintenance.
     */
    fun validated(): KioskManagedConfig {
        val role = if (kioskModeEnabled) {
            KioskManagedConfigKeys.REQUIRED_ROLE_SOVEREIGN_VAULT
        } else {
            lockedDeviceRole.ifBlank { KioskManagedConfigKeys.REQUIRED_ROLE_SOVEREIGN_VAULT }
        }
        return copy(
            lockedDeviceRole = role,
            allowRoleSwitch = if (kioskModeEnabled && !adminMaintenanceEnabled) false else allowRoleSwitch
        )
    }

    fun toBundle(): Bundle {
        val v = validated()
        return Bundle().apply {
            putBoolean(KioskManagedConfigKeys.KIOSK_MODE_ENABLED, v.kioskModeEnabled)
            putString(KioskManagedConfigKeys.LOCKED_DEVICE_ROLE, v.lockedDeviceRole)
            putBoolean(KioskManagedConfigKeys.AUTO_START_BLE_HOST, v.autoStartBleHost)
            putBoolean(KioskManagedConfigKeys.AUTO_ARM_STANDBY_MIC, v.autoArmStandbyMic)
            putBoolean(KioskManagedConfigKeys.ALLOW_ROLE_SWITCH, v.allowRoleSwitch)
            putBoolean(KioskManagedConfigKeys.ALLOW_EXTERNAL_INTENTS, v.allowExternalIntents)
            putBoolean(KioskManagedConfigKeys.ALLOW_MODEL_DOWNLOADS, v.allowModelDownloads)
            putBoolean(KioskManagedConfigKeys.ALLOW_DESTRUCTIVE_ACTIONS, v.allowDestructiveActions)
            putBoolean(KioskManagedConfigKeys.SECURE_SCREEN, v.secureScreen)
            putBoolean(KioskManagedConfigKeys.ADMIN_MAINTENANCE_ENABLED, v.adminMaintenanceEnabled)
        }
    }

    fun toMap(): Map<String, Any> {
        val v = validated()
        return linkedMapOf(
            KioskManagedConfigKeys.KIOSK_MODE_ENABLED to v.kioskModeEnabled,
            KioskManagedConfigKeys.LOCKED_DEVICE_ROLE to v.lockedDeviceRole,
            KioskManagedConfigKeys.AUTO_START_BLE_HOST to v.autoStartBleHost,
            KioskManagedConfigKeys.AUTO_ARM_STANDBY_MIC to v.autoArmStandbyMic,
            KioskManagedConfigKeys.ALLOW_ROLE_SWITCH to v.allowRoleSwitch,
            KioskManagedConfigKeys.ALLOW_EXTERNAL_INTENTS to v.allowExternalIntents,
            KioskManagedConfigKeys.ALLOW_MODEL_DOWNLOADS to v.allowModelDownloads,
            KioskManagedConfigKeys.ALLOW_DESTRUCTIVE_ACTIONS to v.allowDestructiveActions,
            KioskManagedConfigKeys.SECURE_SCREEN to v.secureScreen,
            KioskManagedConfigKeys.ADMIN_MAINTENANCE_ENABLED to v.adminMaintenanceEnabled
        )
    }

    companion object {
        fun productionDefaults(
            autoStartBleHost: Boolean = true,
            autoArmStandbyMic: Boolean = false,
            secureScreen: Boolean = true
        ): KioskManagedConfig = KioskManagedConfig(
            kioskModeEnabled = true,
            lockedDeviceRole = KioskManagedConfigKeys.REQUIRED_ROLE_SOVEREIGN_VAULT,
            autoStartBleHost = autoStartBleHost,
            autoArmStandbyMic = autoArmStandbyMic,
            allowRoleSwitch = false,
            allowExternalIntents = false,
            allowModelDownloads = false,
            allowDestructiveActions = false,
            secureScreen = secureScreen,
            adminMaintenanceEnabled = false
        )

        fun maintenanceOverlay(
            base: KioskManagedConfig,
            allowModelDownloads: Boolean = false,
            allowDestructiveActions: Boolean = false,
            allowExternalIntents: Boolean = false,
            allowRoleSwitch: Boolean = false
        ): KioskManagedConfig = base.copy(
            kioskModeEnabled = true,
            lockedDeviceRole = KioskManagedConfigKeys.REQUIRED_ROLE_SOVEREIGN_VAULT,
            allowRoleSwitch = allowRoleSwitch,
            allowExternalIntents = allowExternalIntents,
            allowModelDownloads = allowModelDownloads,
            allowDestructiveActions = allowDestructiveActions,
            adminMaintenanceEnabled = true
        ).validated()

        fun fromBundle(bundle: Bundle?): KioskManagedConfig {
            if (bundle == null || bundle.isEmpty) return productionDefaults()
            val rawRole = bundle.getString(KioskManagedConfigKeys.LOCKED_DEVICE_ROLE)
                ?.trim()
                ?.takeIf { it == KioskManagedConfigKeys.REQUIRED_ROLE_SOVEREIGN_VAULT }
                ?: KioskManagedConfigKeys.REQUIRED_ROLE_SOVEREIGN_VAULT
            return KioskManagedConfig(
                kioskModeEnabled = bundle.getBoolean(KioskManagedConfigKeys.KIOSK_MODE_ENABLED, true),
                lockedDeviceRole = rawRole,
                autoStartBleHost = bundle.getBoolean(KioskManagedConfigKeys.AUTO_START_BLE_HOST, true),
                autoArmStandbyMic = bundle.getBoolean(KioskManagedConfigKeys.AUTO_ARM_STANDBY_MIC, false),
                allowRoleSwitch = bundle.getBoolean(KioskManagedConfigKeys.ALLOW_ROLE_SWITCH, false),
                allowExternalIntents = bundle.getBoolean(KioskManagedConfigKeys.ALLOW_EXTERNAL_INTENTS, false),
                allowModelDownloads = bundle.getBoolean(KioskManagedConfigKeys.ALLOW_MODEL_DOWNLOADS, false),
                allowDestructiveActions = bundle.getBoolean(KioskManagedConfigKeys.ALLOW_DESTRUCTIVE_ACTIONS, false),
                secureScreen = bundle.getBoolean(KioskManagedConfigKeys.SECURE_SCREEN, true),
                adminMaintenanceEnabled = bundle.getBoolean(KioskManagedConfigKeys.ADMIN_MAINTENANCE_ENABLED, false)
            ).validated()
        }
    }
}

class KioskManagedConfigManager(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs by lazy {
        // Store desired kiosk flags in device-protected storage so HOME recovery can read them safely;
        // no encryption keys, pairing secrets, or PINs are ever stored here.
        val deCtx = context.createDeviceProtectedStorageContext()
        deCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun getDesiredBaseConfig(): KioskManagedConfig {
        val raw = prefs.getString(KEY_BASE_CONFIG, null) ?: return KioskManagedConfig.productionDefaults()
        return runCatching { json.decodeFromString<KioskManagedConfig>(raw).validated() }
            .getOrDefault(KioskManagedConfig.productionDefaults())
    }

    fun saveDesiredBaseConfig(config: KioskManagedConfig) {
        val clean = config.copy(
            allowRoleSwitch = false,
            allowExternalIntents = false,
            allowModelDownloads = false,
            allowDestructiveActions = false,
            adminMaintenanceEnabled = false
        ).validated()
        prefs.edit().putString(KEY_BASE_CONFIG, json.encodeToString(clean)).apply()
    }

    fun getActiveConfig(): KioskManagedConfig {
        val raw = prefs.getString(KEY_ACTIVE_CONFIG, null) ?: return getDesiredBaseConfig()
        return runCatching { json.decodeFromString<KioskManagedConfig>(raw).validated() }
            .getOrDefault(getDesiredBaseConfig())
    }

    fun pushToSunbo(targetPackage: String, config: KioskManagedConfig): Result<KioskManagedConfig> {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return Result.failure(IllegalStateException("DevicePolicyManager unavailable"))
        if (!dpm.isDeviceOwnerApp(context.packageName)) {
            return Result.failure(IllegalStateException("DPC is not Device Owner; cannot push managed configuration."))
        }
        val validated = config.validated()
        return runCatching {
            val admin = KioskDeviceAdminReceiver.componentName(context)
            dpm.setApplicationRestrictions(admin, targetPackage, validated.toBundle())
            prefs.edit().putString(KEY_ACTIVE_CONFIG, json.encodeToString(validated)).apply()
            validated
        }
    }

    companion object {
        private const val PREFS_NAME = "kiosk_managed_config_prefs"
        private const val KEY_BASE_CONFIG = "base_config_json"
        private const val KEY_ACTIVE_CONFIG = "active_config_json"
    }
}
