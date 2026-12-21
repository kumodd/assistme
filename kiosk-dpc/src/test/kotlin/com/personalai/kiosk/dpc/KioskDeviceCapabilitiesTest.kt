package com.personalai.kiosk.dpc

import com.personalai.kiosk.dpc.device.KioskCapabilityClassifier
import com.personalai.kiosk.dpc.device.KioskRamTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KioskDeviceCapabilitiesTest {

    @Test
    fun ramTierClassificationCoversTemp4GbThrough24Gb() {
        assertEquals(KioskRamTier.UNSUPPORTED_UNDER_4GB, KioskCapabilityClassifier.classifyRamTier(2L * 1024 * 1024 * 1024))
        assertEquals(KioskRamTier.TEMP_TEST_4GB_NO_MODELS, KioskCapabilityClassifier.classifyRamTier(4L * 1024 * 1024 * 1024))
        assertFalse(KioskRamTier.TEMP_TEST_4GB_NO_MODELS.supportsLocalModels)
        assertEquals(KioskRamTier.BASELINE_8GB_TO_12GB, KioskCapabilityClassifier.classifyRamTier(8L * 1024 * 1024 * 1024))
        assertEquals(KioskRamTier.BASELINE_8GB_TO_12GB, KioskCapabilityClassifier.classifyRamTier(12L * 1024 * 1024 * 1024))
        assertEquals(KioskRamTier.FLAGSHIP_16GB, KioskCapabilityClassifier.classifyRamTier(16L * 1024 * 1024 * 1024))
        assertEquals(KioskRamTier.ULTRA_24GB_PLUS, KioskCapabilityClassifier.classifyRamTier(24L * 1024 * 1024 * 1024))
    }

    @Test
    fun eligibilityChecksBlockingHardwareFeatures() {
        val ok = KioskCapabilityClassifier.evaluateBlockingIssues(
            apiLevel = 34,
            ramTier = KioskRamTier.BASELINE_8GB_TO_12GB,
            hasArm64V8a = true,
            hasBle = true,
            hasMicrophone = true,
            supportsDeviceAdmin = true
        )
        assertTrue(ok.isEmpty())

        val bad = KioskCapabilityClassifier.evaluateBlockingIssues(
            apiLevel = 28,
            ramTier = KioskRamTier.UNSUPPORTED_UNDER_4GB,
            hasArm64V8a = false,
            hasBle = false,
            hasMicrophone = false,
            supportsDeviceAdmin = false
        )
        assertEquals(6, bad.size)
    }

    @Test
    fun oemAdvisoriesFlagKnownManufacturersAndApi34() {
        val advisories = KioskCapabilityClassifier.buildOemAdvisories(
            manufacturer = "Xiaomi",
            hasBlePeripheralAdvertising = false,
            isBatteryOptimizationIgnored = false,
            apiLevel = 35
        )
        assertTrue(advisories.any { it.contains("MIUI") })
        assertTrue(advisories.any { it.contains("Android 14+") })
        assertTrue(advisories.any { it.contains("Battery optimization") })
        assertTrue(advisories.any { it.contains("advertising") })
    }
}
