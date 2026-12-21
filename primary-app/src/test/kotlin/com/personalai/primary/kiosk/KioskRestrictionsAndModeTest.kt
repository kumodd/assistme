package com.personalai.primary.kiosk

import com.personalai.primary.data.prefs.AppDeviceRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KioskRestrictionsAndModeTest {

    @Test
    fun nullBundlePreservesStandaloneDefaults() {
        val r = KioskRestrictions.fromBundle(null)
        assertFalse(r.kioskModeEnabled)
        assertTrue(r.allowRoleSwitch)
        assertTrue(r.allowExternalIntents)
        assertTrue(r.allowModelDownloads)
        assertTrue(r.allowDestructiveActions)
        assertFalse(r.secureScreen)
        assertEquals(AppDeviceRole.PRIMARY, KioskPolicyRules.effectiveRole(AppDeviceRole.PRIMARY, r))
    }

    @Test
    fun kioskModeForcesSovereignVaultAndBlocksPrivilegedActions() {
        val r = KioskRestrictions(
            kioskModeEnabled = true,
            lockedDeviceRole = "SOVEREIGN_VAULT",
            autoStartBleHost = true,
            autoArmStandbyMic = false,
            allowRoleSwitch = false,
            allowExternalIntents = false,
            allowModelDownloads = false,
            allowDestructiveActions = false,
            secureScreen = true,
            adminMaintenanceEnabled = false
        )
        assertEquals(AppDeviceRole.SOVEREIGN_VAULT, KioskPolicyRules.effectiveRole(AppDeviceRole.UNSELECTED, r))
        assertEquals(AppDeviceRole.SOVEREIGN_VAULT, KioskPolicyRules.effectiveRole(AppDeviceRole.PRIMARY, r))
        assertFalse(KioskPolicyRules.canSwitchRole(r))
        assertFalse(KioskPolicyRules.canLaunchExternalIntent(r))
        assertFalse(KioskPolicyRules.canDownloadModels(r))
        assertFalse(KioskPolicyRules.canPerformDestructiveAction(r))
        assertFalse(KioskPolicyRules.canOpenPairingWindow(r))
        assertTrue(KioskPolicyRules.shouldSecureScreen(r))
    }

    @Test
    fun maintenanceEnablesPairingAndExplicitTemporaryOverridesOnly() {
        val r = KioskRestrictions(
            kioskModeEnabled = true,
            allowModelDownloads = true,
            allowDestructiveActions = false,
            allowExternalIntents = false,
            allowRoleSwitch = false,
            adminMaintenanceEnabled = true
        )
        assertTrue(KioskPolicyRules.canOpenPairingWindow(r))
        assertTrue(KioskPolicyRules.canDownloadModels(r))
        assertFalse(KioskPolicyRules.canPerformDestructiveAction(r))
        assertFalse(KioskPolicyRules.canSwitchRole(r))
    }

    @Test
    fun hiddenAdminGestureRequiresSevenTapsInWindow() {
        val detector = HiddenAdminGestureDetector(requiredTaps = 7, windowMs = 4_000L)
        repeat(6) { idx ->
            assertFalse(detector.onTap(1_000L + idx * 300L))
        }
        assertTrue(detector.onTap(3_000L))
        // Resets after triggering
        assertFalse(detector.onTap(3_100L))
    }
}
