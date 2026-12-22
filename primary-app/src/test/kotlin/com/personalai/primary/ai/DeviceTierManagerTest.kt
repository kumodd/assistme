package com.personalai.primary.ai

import android.content.ComponentCallbacks2
import com.personalai.primary.ai.runtime.DeviceTierProfile
import com.personalai.primary.ai.runtime.TierPolicyResolver
import com.personalai.primary.data.prefs.DeviceTierOverride
import com.personalai.primary.data.prefs.PrimaryAppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceTierManagerTest {

    private val gb = 1024L * 1024L * 1024L

    @Test
    fun `resolveProfile classifies 12GB and 13GB devices as Mode B validation profile`() {
        assertEquals(
            DeviceTierProfile.MODE_B_12GB_VALIDATION,
            TierPolicyResolver.resolveProfile(12L * gb, DeviceTierOverride.AUTO)
        )
        assertEquals(
            DeviceTierProfile.MODE_B_12GB_VALIDATION,
            TierPolicyResolver.resolveProfile(13L * gb, DeviceTierOverride.AUTO)
        )
        assertFalse(DeviceTierProfile.MODE_B_12GB_VALIDATION.keepLlmResident)
        assertFalse(DeviceTierProfile.MODE_B_12GB_VALIDATION.allowsTrueSimultaneousGpuLlmAndCpuAsr)
    }

    @Test
    fun `resolveProfile classifies 16GB and 24GB flagships as Mode A with simultaneous residency`() {
        val p16 = TierPolicyResolver.resolveProfile(16L * gb, DeviceTierOverride.AUTO)
        assertEquals(DeviceTierProfile.MODE_A_16GB_FLAGSHIP, p16)
        assertTrue(p16.keepLlmResident)
        assertFalse(p16.keepEmbeddingResident)
        assertTrue(p16.allowsTrueSimultaneousGpuLlmAndCpuAsr)

        val p24 = TierPolicyResolver.resolveProfile(24L * gb, DeviceTierOverride.AUTO)
        assertEquals(DeviceTierProfile.MODE_A_24GB_FLAGSHIP, p24)
        assertTrue(p24.keepLlmResident)
        assertTrue(p24.keepEmbeddingResident)
        assertTrue(p24.allowsTrueSimultaneousGpuLlmAndCpuAsr)
    }

    @Test
    fun `developer tier override forces selected profile regardless of hardware RAM`() {
        assertEquals(
            DeviceTierProfile.MODE_B_12GB_VALIDATION,
            TierPolicyResolver.resolveProfile(24L * gb, DeviceTierOverride.MODE_B_12GB)
        )
        assertEquals(
            DeviceTierProfile.MODE_A_24GB_FLAGSHIP,
            TierPolicyResolver.resolveProfile(12L * gb, DeviceTierOverride.MODE_A_24GB)
        )
    }

    @Test
    fun `shouldEvictTransientOnTrim triggers on RUNNING_LOW for 12GB Mode B and CRITICAL for all tiers`() {
        assertTrue(
            TierPolicyResolver.shouldEvictTransientOnTrim(
                DeviceTierProfile.MODE_B_12GB_VALIDATION,
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                2_400
            )
        )
        assertFalse(
            TierPolicyResolver.shouldEvictTransientOnTrim(
                DeviceTierProfile.MODE_A_16GB_FLAGSHIP,
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                2_400
            )
        )
        assertTrue(
            TierPolicyResolver.shouldEvictTransientOnTrim(
                DeviceTierProfile.MODE_A_24GB_FLAGSHIP,
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                3_000
            )
        )
        assertTrue(
            TierPolicyResolver.shouldEvictTransientOnTrim(
                DeviceTierProfile.MODE_B_12GB_VALIDATION,
                ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
                3_800
            )
        )
    }

    @Test
    fun `preferredLlmModelOrder picks E2B for Mode B and E4B for Night Brief or Mode A`() {
        val defaultSettings = PrimaryAppSettings(preferredLlmModelId = "auto")
        assertEquals(
            "gemma-4-e2b",
            TierPolicyResolver.preferredLlmModelOrder(
                DeviceTierProfile.MODE_B_12GB_VALIDATION,
                defaultSettings,
                isNightDeepBrief = false
            ).first()
        )
        assertEquals(
            "gemma-4-e4b",
            TierPolicyResolver.preferredLlmModelOrder(
                DeviceTierProfile.MODE_B_12GB_VALIDATION,
                defaultSettings,
                isNightDeepBrief = true
            ).first()
        )
        assertEquals(
            "gemma-4-e4b",
            TierPolicyResolver.preferredLlmModelOrder(
                DeviceTierProfile.MODE_A_16GB_FLAGSHIP,
                defaultSettings,
                isNightDeepBrief = false
            ).first()
        )
    }

    @Test
    fun `preferredLlmModelOrder picks Qwen3 0_6B INT4 first for 4GB compact profile`() {
        val defaultSettings = PrimaryAppSettings(preferredLlmModelId = "auto")
        assertEquals(
            "qwen3-0.6b-int4",
            TierPolicyResolver.preferredLlmModelOrder(
                DeviceTierProfile.LOW_RAM_4GB_COMPACT,
                defaultSettings,
                isNightDeepBrief = false
            ).first()
        )
        assertEquals(
            "qwen3-0.6b-int4",
            TierPolicyResolver.preferredLlmModelOrder(
                DeviceTierProfile.LOW_RAM_4GB_COMPACT,
                defaultSettings,
                isNightDeepBrief = true
            ).first()
        )
    }

    @Test
    fun `minAutoLoadAvailRamMb uses lower threshold on 4GB compact profile`() {
        assertEquals(450L, TierPolicyResolver.minAutoLoadAvailRamMb(DeviceTierProfile.LOW_RAM_4GB_COMPACT))
        assertEquals(900L, TierPolicyResolver.minAutoLoadAvailRamMb(DeviceTierProfile.MODE_B_12GB_VALIDATION))
        assertEquals(900L, TierPolicyResolver.minAutoLoadAvailRamMb(DeviceTierProfile.MODE_A_16GB_FLAGSHIP))
        assertEquals(900L, TierPolicyResolver.minAutoLoadAvailRamMb(DeviceTierProfile.MODE_A_24GB_FLAGSHIP))
    }
}
