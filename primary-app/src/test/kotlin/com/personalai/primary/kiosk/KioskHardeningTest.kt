package com.personalai.primary.kiosk

import android.bluetooth.le.AdvertiseSettings
import android.os.PowerManager
import com.personalai.primary.ai.models.ModelDownloadUtils
import com.personalai.primary.ai.runtime.DeviceTierProfile
import com.personalai.primary.ai.runtime.ThermalGovernor
import com.personalai.primary.ai.runtime.ThermalThrottleLevel
import com.personalai.primary.ai.runtime.TierPolicyResolver
import com.personalai.primary.data.prefs.DeviceTierOverride
import com.personalai.primary.sovereign.ble.BleAdvertisingPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KioskHardeningTest {

    @Test
    fun notificationIdsHaveZeroCollisions() {
        val ids = SovereignNotificationIds.ALL_IDS
        assertEquals(ids.size, ids.distinct().size)
    }

    @Test
    fun internalArmMicTokenRejectsExternalOrForgedCallers() {
        val valid = InternalArmMicToken.currentToken()
        assertTrue(InternalArmMicToken.verify(valid))
        assertFalse(InternalArmMicToken.verify(null))
        assertFalse(InternalArmMicToken.verify(""))
        assertFalse(InternalArmMicToken.verify("forged_token_value"))
    }

    @Test
    fun adaptiveBleAdvertisingUsesBalancedIdleAndLowLatencyPairing() {
        val idle = BleAdvertisingPolicy.resolve(pairingWindowOpen = false)
        assertEquals(AdvertiseSettings.ADVERTISE_MODE_BALANCED, idle.advertiseMode)
        assertEquals(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM, idle.txPowerLevel)

        val pairing = BleAdvertisingPolicy.resolve(pairingWindowOpen = true)
        assertEquals(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY, pairing.advertiseMode)
        assertEquals(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH, pairing.txPowerLevel)
    }

    @Test
    fun modelDownloadAllowlistEnforcesTrustedHttpsHosts() {
        assertTrue(ModelDownloadUtils.validateHttpsUrl("https://huggingface.co/model/file.bin").isSuccess)
        assertTrue(ModelDownloadUtils.validateHttpsUrl("https://objects.githubusercontent.com/a/b.tar.bz2").isSuccess)
        assertTrue(ModelDownloadUtils.validateHttpsUrl("http://huggingface.co/model/file.bin").isFailure)
        assertTrue(ModelDownloadUtils.validateHttpsUrl("https://evil.example.com/model.bin").isFailure)
        assertTrue(ModelDownloadUtils.validateHttpsUrl("https://127.0.0.1/model.bin").isFailure)
    }

    @Test
    fun thermalGovernorThrottlesAndRecoversConservatively() {
        assertEquals(ThermalThrottleLevel.NORMAL, ThermalGovernor.evaluate(PowerManager.THERMAL_STATUS_NONE))
        assertEquals(ThermalThrottleLevel.NORMAL, ThermalGovernor.evaluate(PowerManager.THERMAL_STATUS_LIGHT))
        val mod = ThermalGovernor.evaluate(PowerManager.THERMAL_STATUS_MODERATE)
        assertEquals(ThermalThrottleLevel.DEFER_BACKGROUND_EXTRACTION, mod)
        assertFalse(ThermalGovernor.canRunBackgroundExtraction(mod))
        assertTrue(ThermalGovernor.canRunBackgroundLlm(mod))

        val sev = ThermalGovernor.evaluate(PowerManager.THERMAL_STATUS_SEVERE)
        assertEquals(ThermalThrottleLevel.PAUSE_BACKGROUND_LLM, sev)
        assertFalse(ThermalGovernor.canRunBackgroundLlm(sev))
        assertTrue(ThermalGovernor.canLoadInteractiveModel(sev))

        val crit = ThermalGovernor.evaluate(PowerManager.THERMAL_STATUS_CRITICAL)
        assertEquals(ThermalThrottleLevel.SUSPEND_NON_INTERACTIVE_AI, crit)
        assertFalse(ThermalGovernor.canLoadInteractiveModel(crit))
    }

    @Test
    fun tierResolverIncludesTemp4GbNoModelsProfile() {
        val temp4 = TierPolicyResolver.resolveProfile(4L * 1024 * 1024 * 1024, DeviceTierOverride.AUTO)
        assertEquals(DeviceTierProfile.TEMP_TEST_4GB_NO_MODELS, temp4)
        assertFalse(temp4.allowModelInference)

        val ram8 = TierPolicyResolver.resolveProfile(8L * 1024 * 1024 * 1024, DeviceTierOverride.AUTO)
        assertEquals(DeviceTierProfile.MODE_B_12GB_VALIDATION, ram8)
        assertTrue(ram8.allowModelInference)

        val ram16 = TierPolicyResolver.resolveProfile(16L * 1024 * 1024 * 1024, DeviceTierOverride.AUTO)
        assertEquals(DeviceTierProfile.MODE_A_16GB_FLAGSHIP, ram16)

        val ram24 = TierPolicyResolver.resolveProfile(24L * 1024 * 1024 * 1024, DeviceTierOverride.AUTO)
        assertEquals(DeviceTierProfile.MODE_A_24GB_FLAGSHIP, ram24)
    }
}
