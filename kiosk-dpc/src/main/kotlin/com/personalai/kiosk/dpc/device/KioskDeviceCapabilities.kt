package com.personalai.kiosk.dpc.device

import android.app.ActivityManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import java.util.Locale

enum class KioskRamTier(
    val displayName: String,
    val supportsLocalModels: Boolean,
    val advisory: String
) {
    UNSUPPORTED_UNDER_4GB(
        displayName = "Unsupported (<4 GB RAM)",
        supportsLocalModels = false,
        advisory = "Insufficient memory for Sunbo kiosk deployment."
    ),
    TEMP_TEST_4GB_NO_MODELS(
        displayName = "Temp Test (4–7 GB RAM, No Models)",
        supportsLocalModels = false,
        advisory = "Allowed temporarily for kiosk/BLE testing without loading LLM or heavy AI models."
    ),
    BASELINE_8GB_TO_12GB(
        displayName = "Baseline (8–12 GB RAM, Mode B)",
        supportsLocalModels = true,
        advisory = "Keep VAD + ASR resident; load LLM and embeddings on demand."
    ),
    FLAGSHIP_16GB(
        displayName = "Flagship (16 GB RAM, Mode A)",
        supportsLocalModels = true,
        advisory = "Supports GPU LLM + CPU ASR residency when memory headroom allows; embeddings on demand."
    ),
    ULTRA_24GB_PLUS(
        displayName = "Ultra (24+ GB RAM, Mode A+)",
        supportsLocalModels = true,
        advisory = "Supports broader model residency with continuous memory pressure and thermal monitoring."
    )
}

data class KioskCapabilitiesSnapshot(
    val totalRamBytes: Long,
    val availableRamMb: Long,
    val memoryClassMb: Int,
    val ramTier: KioskRamTier,
    val supportedAbis: List<String>,
    val hasArm64V8a: Boolean,
    val apiLevel: Int,
    val meetsMinSdk: Boolean,
    val hasBle: Boolean,
    val hasBlePeripheralAdvertising: Boolean,
    val hasMicrophone: Boolean,
    val thermalStatus: Int,
    val thermalLabel: String,
    val availableStorageMb: Long,
    val supportsDeviceAdmin: Boolean,
    val isBatteryOptimizationIgnored: Boolean,
    val manufacturer: String,
    val model: String,
    val oemAdvisories: List<String>,
    val blockingIssues: List<String>,
    val isKioskEligible: Boolean
) {
    val totalRamGb: Float get() = totalRamBytes / (1024f * 1024f * 1024f)
}

/**
 * Pure JVM capability classifier so RAM tiers, ABI checks, and eligibility rules can be unit-tested.
 */
object KioskCapabilityClassifier {
    const val MIN_SUPPORTED_API = 29
    const val RAM_4GB_MIN_BYTES = 3_500_000_000L
    const val RAM_8GB_MIN_BYTES = 7_500_000_000L
    const val RAM_16GB_MIN_BYTES = 13L * 1024L * 1024L * 1024L
    const val RAM_24GB_MIN_BYTES = 20L * 1024L * 1024L * 1024L

    fun classifyRamTier(totalRamBytes: Long): KioskRamTier = when {
        totalRamBytes < RAM_4GB_MIN_BYTES -> KioskRamTier.UNSUPPORTED_UNDER_4GB
        totalRamBytes < RAM_8GB_MIN_BYTES -> KioskRamTier.TEMP_TEST_4GB_NO_MODELS
        totalRamBytes < RAM_16GB_MIN_BYTES -> KioskRamTier.BASELINE_8GB_TO_12GB
        totalRamBytes < RAM_24GB_MIN_BYTES -> KioskRamTier.FLAGSHIP_16GB
        else -> KioskRamTier.ULTRA_24GB_PLUS
    }

    fun evaluateBlockingIssues(
        apiLevel: Int,
        ramTier: KioskRamTier,
        hasArm64V8a: Boolean,
        hasBle: Boolean,
        hasMicrophone: Boolean,
        supportsDeviceAdmin: Boolean
    ): List<String> {
        val issues = mutableListOf<String>()
        if (apiLevel < MIN_SUPPORTED_API) {
            issues += "Android 10 (API $MIN_SUPPORTED_API) or newer is required (detected API $apiLevel)."
        }
        if (ramTier == KioskRamTier.UNSUPPORTED_UNDER_4GB) {
            issues += "Minimum 8 GB RAM required for production (4 GB temporary test mode allowed without models)."
        }
        if (!hasArm64V8a) {
            issues += "64-bit ARM (arm64-v8a) ABI is required for Sunbo native AI libraries."
        }
        if (!hasBle) {
            issues += "Bluetooth Low Energy hardware feature is missing."
        }
        if (!hasMicrophone) {
            issues += "Microphone hardware feature is missing."
        }
        if (!supportsDeviceAdmin) {
            issues += "Android Device Administration feature is missing."
        }
        return issues
    }

    fun buildOemAdvisories(
        manufacturer: String,
        hasBlePeripheralAdvertising: Boolean,
        isBatteryOptimizationIgnored: Boolean,
        apiLevel: Int
    ): List<String> {
        val advisories = mutableListOf<String>()
        val oem = manufacturer.lowercase(Locale.US)
        if (!hasBlePeripheralAdvertising) {
            advisories += "BLE peripheral advertising is unavailable or disabled (enable Bluetooth to re-verify)."
        }
        if (!isBatteryOptimizationIgnored) {
            advisories += "Battery optimization exemption is not granted; aggressive Doze may delay BLE reconnection."
        }
        if (apiLevel >= 34) {
            advisories += "Android 14+ restricts background microphone FGS starts; DPC launches Sunbo visibly after unlock to arm PAUSED_STANDBY."
        }
        when {
            oem.contains("samsung") -> advisories += "Samsung OEM: verify Device Care 'Sleeping apps' / 'Auto optimization' exclusions for Sunbo."
            oem.contains("xiaomi") || oem.contains("redmi") || oem.contains("poco") ->
                advisories += "MIUI/HyperOS: verify Autostart and 'No restrictions' battery policy; OEM killers may bypass standard exemptions."
            oem.contains("oneplus") || oem.contains("oppo") || oem.contains("realme") ->
                advisories += "ColorOS/OxygenOS: verify background app freezing and auto-launch settings for Sunbo."
            oem.contains("vivo") || oem.contains("iqoo") ->
                advisories += "FuntouchOS/OriginOS: verify high background power consumption allowlist for Sunbo."
            oem.contains("huawei") || oem.contains("honor") ->
                advisories += "EMUI/MagicOS: verify App Launch manual management (auto-launch, secondary launch, run in background)."
        }
        return advisories
    }

    fun formatThermalStatus(status: Int): String = when (status) {
        0 -> "Nominal"
        1 -> "Light"
        2 -> "Moderate"
        3 -> "Severe"
        4 -> "Critical"
        5 -> "Emergency"
        6 -> "Shutdown"
        else -> "Status $status"
    }
}

class KioskDeviceCapabilities(private val context: Context) {

    fun inspect(): KioskCapabilitiesSnapshot {
        val pm = context.packageManager
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalRamBytes = memInfo.totalMem
        val availableRamMb = memInfo.availMem / (1024L * 1024L)
        val memoryClassMb = am?.memoryClass ?: 0
        val ramTier = KioskCapabilityClassifier.classifyRamTier(totalRamBytes)

        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        val hasArm64 = abis.any { it.equals("arm64-v8a", ignoreCase = true) }
        val apiLevel = Build.VERSION.SDK_INT
        val meetsMinSdk = apiLevel >= KioskCapabilityClassifier.MIN_SUPPORTED_API

        val hasBle = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val hasBlePeripheral = runCatching {
            val btMgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = btMgr?.adapter
            hasBle && (adapter?.isMultipleAdvertisementSupported == true || adapter?.bluetoothLeAdvertiser != null)
        }.getOrDefault(false)

        val hasMic = pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
        val supportsDeviceAdmin = pm.hasSystemFeature(PackageManager.FEATURE_DEVICE_ADMIN)

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val thermalStatus = if (apiLevel >= Build.VERSION_CODES.Q) {
            runCatching { powerManager?.currentThermalStatus ?: 0 }.getOrDefault(0)
        } else 0
        val batteryIgnored = runCatching {
            powerManager?.isIgnoringBatteryOptimizations(SUNBO_RELEASE_PACKAGE) == true ||
                powerManager?.isIgnoringBatteryOptimizations(SUNBO_DEBUG_PACKAGE) == true
        }.getOrDefault(false)

        val availableStorageMb = runCatching {
            StatFs(context.filesDir.absolutePath).availableBytes / (1024L * 1024L)
        }.getOrDefault(0L)

        val blocking = KioskCapabilityClassifier.evaluateBlockingIssues(
            apiLevel = apiLevel,
            ramTier = ramTier,
            hasArm64V8a = hasArm64,
            hasBle = hasBle,
            hasMicrophone = hasMic,
            supportsDeviceAdmin = supportsDeviceAdmin
        )
        val advisories = KioskCapabilityClassifier.buildOemAdvisories(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            hasBlePeripheralAdvertising = hasBlePeripheral,
            isBatteryOptimizationIgnored = batteryIgnored,
            apiLevel = apiLevel
        )

        return KioskCapabilitiesSnapshot(
            totalRamBytes = totalRamBytes,
            availableRamMb = availableRamMb,
            memoryClassMb = memoryClassMb,
            ramTier = ramTier,
            supportedAbis = abis,
            hasArm64V8a = hasArm64,
            apiLevel = apiLevel,
            meetsMinSdk = meetsMinSdk,
            hasBle = hasBle,
            hasBlePeripheralAdvertising = hasBlePeripheral,
            hasMicrophone = hasMic,
            thermalStatus = thermalStatus,
            thermalLabel = KioskCapabilityClassifier.formatThermalStatus(thermalStatus),
            availableStorageMb = availableStorageMb,
            supportsDeviceAdmin = supportsDeviceAdmin,
            isBatteryOptimizationIgnored = batteryIgnored,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            oemAdvisories = advisories,
            blockingIssues = blocking,
            isKioskEligible = blocking.isEmpty()
        )
    }

    companion object {
        const val SUNBO_RELEASE_PACKAGE = "com.personalai.primary"
        const val SUNBO_DEBUG_PACKAGE = "com.personalai.primary.debug"
    }
}
