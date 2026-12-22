package com.personalai.primary.kiosk

import android.bluetooth.le.AdvertiseSettings
import android.os.PowerManager
import com.personalai.primary.ai.models.ModelCategory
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
    fun tierResolverIncludesLowRam4GbCompactProfileAndMemoryChecks() {
        val mb = 1024L * 1024L
        val gb = 1024L * mb
        val low4 = TierPolicyResolver.resolveProfile(4L * gb, DeviceTierOverride.AUTO)
        assertEquals(DeviceTierProfile.LOW_RAM_4GB_COMPACT, low4)
        assertTrue(low4.allowModelInference)
        assertTrue(low4.isLowRamCompact)
        assertFalse(low4.preferGpuLlm)
        assertFalse(low4.allowMtp)
        assertFalse(low4.allowLlmAudioEncoder)
        assertEquals(2_048, low4.maxLlmContextTokens)
        assertEquals(650, low4.maxSingleModelFileMb)

        // Compact 328 MB model fits with 1,000 MB free
        val okCheck = TierPolicyResolver.checkModelFitsMemory(
            profile = low4,
            modelSizeBytes = 328L * mb,
            category = ModelCategory.LLM,
            availMemBytes = 1_000L * mb,
            totalMemBytes = 4L * gb,
            displayName = "Qwen3 0.6B INT4"
        )
        assertTrue(okCheck.allowed)

        // Oversized Gemma 4 E2B (2,468 MB) and Qwen3 1.7B (932 MB) are blocked
        assertFalse(
            TierPolicyResolver.checkModelFitsMemory(
                profile = low4,
                modelSizeBytes = 2_468L * mb,
                category = ModelCategory.LLM,
                availMemBytes = 1_800L * mb,
                totalMemBytes = 4L * gb,
                displayName = "Gemma 4 E2B"
            ).allowed
        )
        assertFalse(
            TierPolicyResolver.checkModelFitsMemory(
                profile = low4,
                modelSizeBytes = 932L * mb,
                category = ModelCategory.LLM,
                availMemBytes = 1_800L * mb,
                totalMemBytes = 4L * gb,
                displayName = "Qwen3 1.7B"
            ).allowed
        )

        // 585 MB model blocked when only 500 MB free
        assertFalse(
            TierPolicyResolver.checkModelFitsMemory(
                profile = low4,
                modelSizeBytes = 585L * mb,
                category = ModelCategory.LLM,
                availMemBytes = 500L * mb,
                totalMemBytes = 4L * gb,
                displayName = "Qwen3 0.6B INT8"
            ).allowed
        )

        // All 4 compact categories (1 per type) pass memory check with realistic remaining free RAM
        assertTrue(
            TierPolicyResolver.checkModelFitsMemory(low4, 328L * mb, ModelCategory.LLM, 1_400L * mb, 4L * gb, "Qwen3 0.6B INT4").allowed
        )
        assertTrue(
            TierPolicyResolver.checkModelFitsMemory(low4, 57L * mb, ModelCategory.ASR, 900L * mb, 4L * gb, "Whisper Base").allowed
        )
        assertTrue(
            TierPolicyResolver.checkModelFitsMemory(low4, 129L * mb, ModelCategory.EMBEDDINGS, 760L * mb, 4L * gb, "Multilingual-E5-Small").allowed
        )
        assertTrue(
            TierPolicyResolver.checkModelFitsMemory(low4, 28L * mb, ModelCategory.SPEAKER, 540L * mb, 4L * gb, "CAM++ Speaker").allowed
        )

        val ram8 = TierPolicyResolver.resolveProfile(8L * gb, DeviceTierOverride.AUTO)
        assertEquals(DeviceTierProfile.MODE_B_12GB_VALIDATION, ram8)
        assertTrue(ram8.allowModelInference)
        assertFalse(ram8.isLowRamCompact)

        val ram16 = TierPolicyResolver.resolveProfile(16L * gb, DeviceTierOverride.AUTO)
        assertEquals(DeviceTierProfile.MODE_A_16GB_FLAGSHIP, ram16)

        val ram24 = TierPolicyResolver.resolveProfile(24L * gb, DeviceTierOverride.AUTO)
        assertEquals(DeviceTierProfile.MODE_A_24GB_FLAGSHIP, ram24)
    }
}
