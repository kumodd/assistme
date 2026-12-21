package com.personalai.kiosk.dpc

import com.personalai.kiosk.dpc.policy.KioskManagedConfig
import com.personalai.kiosk.dpc.policy.KioskManagedConfigKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KioskManagedConfigTest {

    @Test
    fun productionDefaultsForceVaultRoleAndLockPrivilegedActions() {
        val cfg = KioskManagedConfig.productionDefaults()
        assertTrue(cfg.kioskModeEnabled)
        assertEquals(KioskManagedConfigKeys.REQUIRED_ROLE_SOVEREIGN_VAULT, cfg.lockedDeviceRole)
        assertTrue(cfg.autoStartBleHost)
        assertFalse(cfg.autoArmStandbyMic)
        assertFalse(cfg.allowRoleSwitch)
        assertFalse(cfg.allowExternalIntents)
        assertFalse(cfg.allowModelDownloads)
        assertFalse(cfg.allowDestructiveActions)
        assertTrue(cfg.secureScreen)
        assertFalse(cfg.adminMaintenanceEnabled)
    }

    @Test
    fun validatedCoercesTamperedRoleAndRoleSwitchOutsideMaintenance() {
        val tampered = KioskManagedConfig(
            kioskModeEnabled = true,
            lockedDeviceRole = "PRIMARY",
            allowRoleSwitch = true,
            adminMaintenanceEnabled = false
        ).validated()

        assertEquals(KioskManagedConfigKeys.REQUIRED_ROLE_SOVEREIGN_VAULT, tampered.lockedDeviceRole)
        assertFalse(tampered.allowRoleSwitch)
    }

    @Test
    fun maintenanceOverlayGrantsOnlyRequestedOverrides() {
        val base = KioskManagedConfig.productionDefaults()
        val maint = KioskManagedConfig.maintenanceOverlay(
            base = base,
            allowModelDownloads = true,
            allowDestructiveActions = false,
            allowExternalIntents = false
        )
        assertTrue(maint.adminMaintenanceEnabled)
        assertTrue(maint.allowModelDownloads)
        assertFalse(maint.allowDestructiveActions)
        assertFalse(maint.allowExternalIntents)
        assertFalse(maint.allowRoleSwitch)
        assertEquals(KioskManagedConfigKeys.REQUIRED_ROLE_SOVEREIGN_VAULT, maint.lockedDeviceRole)
    }

    @Test
    fun toMapContainsAllTenContractKeys() {
        val map = KioskManagedConfig.productionDefaults().toMap()
        assertEquals(10, map.size)
        assertTrue(map.containsKey(KioskManagedConfigKeys.KIOSK_MODE_ENABLED))
        assertTrue(map.containsKey(KioskManagedConfigKeys.LOCKED_DEVICE_ROLE))
        assertTrue(map.containsKey(KioskManagedConfigKeys.AUTO_START_BLE_HOST))
        assertTrue(map.containsKey(KioskManagedConfigKeys.AUTO_ARM_STANDBY_MIC))
        assertTrue(map.containsKey(KioskManagedConfigKeys.ALLOW_ROLE_SWITCH))
        assertTrue(map.containsKey(KioskManagedConfigKeys.ALLOW_EXTERNAL_INTENTS))
        assertTrue(map.containsKey(KioskManagedConfigKeys.ALLOW_MODEL_DOWNLOADS))
        assertTrue(map.containsKey(KioskManagedConfigKeys.ALLOW_DESTRUCTIVE_ACTIONS))
        assertTrue(map.containsKey(KioskManagedConfigKeys.SECURE_SCREEN))
        assertTrue(map.containsKey(KioskManagedConfigKeys.ADMIN_MAINTENANCE_ENABLED))
    }
}
