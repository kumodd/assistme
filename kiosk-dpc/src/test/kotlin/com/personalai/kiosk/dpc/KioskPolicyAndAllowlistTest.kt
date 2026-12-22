package com.personalai.kiosk.dpc

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.os.Build
import android.os.UserManager
import com.personalai.kiosk.dpc.policy.KioskPolicyPlanner
import com.personalai.kiosk.dpc.policy.KioskPolicyProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KioskPolicyAndAllowlistTest {

    @Test
    fun allowlistContainsOnlyDpcAndSunbo() {
        val list = KioskPolicyPlanner.buildLockTaskAllowlist(
            dpcPackage = "com.personalai.kiosk.dpc",
            sunboPackage = "com.personalai.primary"
        )
        assertEquals(listOf("com.personalai.kiosk.dpc", "com.personalai.primary"), list)
        assertFalse(list.contains("com.android.settings"))
        assertFalse(list.contains("com.android.documentsui"))
    }

    @Test
    fun allowlistDeduplicatesPackages() {
        val list = KioskPolicyPlanner.buildLockTaskAllowlist("pkg.a", "pkg.a")
        assertEquals(listOf("pkg.a"), list)
    }

    @Test(expected = IllegalArgumentException::class)
    fun allowlistRejectsBlankPackage() {
        KioskPolicyPlanner.buildLockTaskAllowlist("com.personalai.kiosk.dpc", "  ")
    }

    @Test
    fun permissionsMatchApiLevels() {
        val api29 = KioskPolicyPlanner.requiredRuntimePermissionsForApi(Build.VERSION_CODES.Q)
        assertTrue(api29.contains(Manifest.permission.RECORD_AUDIO))
        assertTrue(api29.contains(Manifest.permission.ACCESS_FINE_LOCATION))
        assertFalse(api29.contains(Manifest.permission.BLUETOOTH_SCAN))
        assertFalse(api29.contains(Manifest.permission.POST_NOTIFICATIONS))

        val api31 = KioskPolicyPlanner.requiredRuntimePermissionsForApi(Build.VERSION_CODES.S)
        assertTrue(api31.contains(Manifest.permission.BLUETOOTH_SCAN))
        assertTrue(api31.contains(Manifest.permission.BLUETOOTH_CONNECT))
        assertTrue(api31.contains(Manifest.permission.BLUETOOTH_ADVERTISE))
        assertFalse(api31.contains(Manifest.permission.ACCESS_FINE_LOCATION))
        assertFalse(api31.contains(Manifest.permission.POST_NOTIFICATIONS))

        val api33 = KioskPolicyPlanner.requiredRuntimePermissionsForApi(Build.VERSION_CODES.TIRAMISU)
        assertTrue(api33.contains(Manifest.permission.POST_NOTIFICATIONS))
    }

    @Test
    fun lockTaskFeaturesExcludeStatusBarAndNotifications() {
        val features = KioskPolicyPlanner.lockTaskFeatures()
        assertTrue((features and DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS) != 0)
        assertEquals(0, features and DevicePolicyManager.LOCK_TASK_FEATURE_NOTIFICATIONS)
        assertEquals(0, features and DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO)
        assertEquals(0, features and DevicePolicyManager.LOCK_TASK_FEATURE_HOME)
        assertEquals(0, features and DevicePolicyManager.LOCK_TASK_FEATURE_OVERVIEW)
    }

    @Test
    fun productionRestrictionsNeverDisableBluetooth() {
        val staging = KioskPolicyPlanner.userRestrictionsForProfile(KioskPolicyProfile.STAGING_SAFE)
        assertTrue(staging.isEmpty())

        val prod = KioskPolicyPlanner.userRestrictionsForProfile(KioskPolicyProfile.PRODUCTION_HARDENED)
        assertTrue(prod.contains(UserManager.DISALLOW_SAFE_BOOT))
        assertTrue(prod.contains(UserManager.DISALLOW_FACTORY_RESET))
        assertTrue(prod.contains(UserManager.DISALLOW_USB_FILE_TRANSFER))
        assertTrue(prod.contains(UserManager.DISALLOW_DEBUGGING_FEATURES))
        assertFalse(prod.contains(UserManager.DISALLOW_BLUETOOTH))
        assertFalse(prod.contains(UserManager.DISALLOW_CONFIG_BLUETOOTH))
    }
}
