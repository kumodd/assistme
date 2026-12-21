package com.personalai.primary.kiosk

import android.os.Bundle

/**
 * Managed Configuration contract matching `res/xml/app_restrictions.xml` and `:kiosk-dpc`.
 * When the DPC is absent or restrictions are empty, defaults preserve full standalone Sunbo behavior.
 */
data class KioskRestrictions(
    val kioskModeEnabled: Boolean = false,
    val lockedDeviceRole: String = ROLE_SOVEREIGN_VAULT,
    val autoStartBleHost: Boolean = false,
    val autoArmStandbyMic: Boolean = false,
    val allowRoleSwitch: Boolean = true,
    val allowExternalIntents: Boolean = true,
    val allowModelDownloads: Boolean = true,
    val allowDestructiveActions: Boolean = true,
    val secureScreen: Boolean = false,
    val adminMaintenanceEnabled: Boolean = false
) {
    companion object {
        const val KEY_KIOSK_MODE_ENABLED = "kiosk_mode_enabled"
        const val KEY_LOCKED_DEVICE_ROLE = "locked_device_role"
        const val KEY_AUTO_START_BLE_HOST = "auto_start_ble_host"
        const val KEY_AUTO_ARM_STANDBY_MIC = "auto_arm_standby_mic"
        const val KEY_ALLOW_ROLE_SWITCH = "allow_role_switch"
        const val KEY_ALLOW_EXTERNAL_INTENTS = "allow_external_intents"
        const val KEY_ALLOW_MODEL_DOWNLOADS = "allow_model_downloads"
        const val KEY_ALLOW_DESTRUCTIVE_ACTIONS = "allow_destructive_actions"
        const val KEY_SECURE_SCREEN = "secure_screen"
        const val KEY_ADMIN_MAINTENANCE_ENABLED = "admin_maintenance_enabled"

        const val ROLE_SOVEREIGN_VAULT = "SOVEREIGN_VAULT"

        fun standaloneDefaults(): KioskRestrictions = KioskRestrictions()

        fun fromBundle(bundle: Bundle?): KioskRestrictions {
            if (bundle == null || bundle.isEmpty) return standaloneDefaults()
            val kioskEnabled = bundle.getBoolean(KEY_KIOSK_MODE_ENABLED, false)
            if (!kioskEnabled) {
                return standaloneDefaults()
            }
            val rawRole = bundle.getString(KEY_LOCKED_DEVICE_ROLE)?.trim()
            val validatedRole = if (rawRole == ROLE_SOVEREIGN_VAULT) rawRole else ROLE_SOVEREIGN_VAULT
            val maintenance = bundle.getBoolean(KEY_ADMIN_MAINTENANCE_ENABLED, false)
            // When kiosk mode is enabled, fail closed on privileged actions if keys are omitted.
            return KioskRestrictions(
                kioskModeEnabled = true,
                lockedDeviceRole = validatedRole,
                autoStartBleHost = bundle.getBoolean(KEY_AUTO_START_BLE_HOST, true),
                autoArmStandbyMic = bundle.getBoolean(KEY_AUTO_ARM_STANDBY_MIC, false),
                allowRoleSwitch = maintenance && bundle.getBoolean(KEY_ALLOW_ROLE_SWITCH, false),
                allowExternalIntents = bundle.getBoolean(KEY_ALLOW_EXTERNAL_INTENTS, false),
                allowModelDownloads = bundle.getBoolean(KEY_ALLOW_MODEL_DOWNLOADS, false),
                allowDestructiveActions = bundle.getBoolean(KEY_ALLOW_DESTRUCTIVE_ACTIONS, false),
                secureScreen = bundle.getBoolean(KEY_SECURE_SCREEN, true),
                adminMaintenanceEnabled = maintenance
            )
        }
    }
}
