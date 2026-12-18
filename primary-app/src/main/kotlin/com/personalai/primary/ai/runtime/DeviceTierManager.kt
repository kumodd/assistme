package com.personalai.primary.ai.runtime

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.util.Log
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.data.prefs.DeviceTierOverride
import com.personalai.primary.data.prefs.PrimaryAppSettings
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.speaker.SpeakerEmbeddingService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

enum class DeviceTierProfile(
    val label: String,
    val isModeA: Boolean,
    val softPssBudgetMb: Int,
    val hardPssLimitMb: Int,
    val keepLlmResident: Boolean,
    val keepEmbeddingResident: Boolean,
    val allowsTrueSimultaneousGpuLlmAndCpuAsr: Boolean
) {
    MODE_B_12GB_VALIDATION(
        label = "Mode B • 12GB Validation (<3.8GB PSS)",
        isModeA = false,
        softPssBudgetMb = 3_200,
        hardPssLimitMb = 3_750,
        keepLlmResident = false,
        keepEmbeddingResident = false,
        allowsTrueSimultaneousGpuLlmAndCpuAsr = false
    ),
    MODE_A_16GB_FLAGSHIP(
        label = "Mode A • 16GB Flagship",
        isModeA = true,
        softPssBudgetMb = 5_800,
        hardPssLimitMb = 6_800,
        keepLlmResident = true,
        keepEmbeddingResident = false,
        allowsTrueSimultaneousGpuLlmAndCpuAsr = true
    ),
    MODE_A_24GB_FLAGSHIP(
        label = "Mode A • 24GB Flagship",
        isModeA = true,
        softPssBudgetMb = 8_500,
        hardPssLimitMb = 10_500,
        keepLlmResident = true,
        keepEmbeddingResident = true,
        allowsTrueSimultaneousGpuLlmAndCpuAsr = true
    )
}

data class RuntimeResidencySnapshot(
    val detectedRamGb: Float = 12f,
    val availableRamMb: Long = 0L,
    val activeProfile: DeviceTierProfile = DeviceTierProfile.MODE_B_12GB_VALIDATION,
    val tierOverride: DeviceTierOverride = DeviceTierOverride.AUTO,
    val totalPssMb: Int = 0,
    val thermalStatus: Int = 0,
    val thermalLabel: String = "Nominal",
    val batteryPct: Int = -1,
    val isCharging: Boolean = false,
    val asrResident: Boolean = false,
    val activeAsrBackend: AsrBackendId? = null,
    val llmResident: Boolean = false,
    val activeLlmModelId: String? = null,
    val embeddingResident: Boolean = false,
    val activeEmbeddingModelId: String? = null,
    val speakerResident: Boolean = false,
    val nightBriefActive: Boolean = false,
    val lastTrimReason: String? = null,
    val statusLabel: String = "Standby"
)

/**
 * Pure JVM hardware-tier classification & trim policy helper for unit testing and residency planning.
 */
object TierPolicyResolver {
    const val MODE_B_MAX_TOTAL_BYTES = 13L * 1024L * 1024L * 1024L
    const val MODE_A_16GB_MAX_TOTAL_BYTES = 20L * 1024L * 1024L * 1024L

    fun resolveProfile(totalMemBytes: Long, override: DeviceTierOverride): DeviceTierProfile {
        return when (override) {
            DeviceTierOverride.MODE_B_12GB -> DeviceTierProfile.MODE_B_12GB_VALIDATION
            DeviceTierOverride.MODE_A_16GB -> DeviceTierProfile.MODE_A_16GB_FLAGSHIP
            DeviceTierOverride.MODE_A_24GB -> DeviceTierProfile.MODE_A_24GB_FLAGSHIP
            DeviceTierOverride.AUTO -> when {
                totalMemBytes <= MODE_B_MAX_TOTAL_BYTES -> DeviceTierProfile.MODE_B_12GB_VALIDATION
                totalMemBytes <= MODE_A_16GB_MAX_TOTAL_BYTES -> DeviceTierProfile.MODE_A_16GB_FLAGSHIP
                else -> DeviceTierProfile.MODE_A_24GB_FLAGSHIP
            }
        }
    }

    fun shouldEvictTransientOnTrim(
        profile: DeviceTierProfile,
        trimLevel: Int,
        currentPssMb: Int
    ): Boolean {
        if (trimLevel >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            trimLevel == ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        ) {
            return true
        }
        if (!profile.isModeA && trimLevel >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            return true
        }
        if (currentPssMb >= profile.hardPssLimitMb) {
            return true
        }
        if (!profile.isModeA && trimLevel >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && currentPssMb >= profile.softPssBudgetMb) {
            return true
        }
        return false
    }

    fun preferredLlmModelOrder(
        profile: DeviceTierProfile,
        settings: PrimaryAppSettings,
        isNightDeepBrief: Boolean
    ): List<String> {
        if (isNightDeepBrief) {
            return listOf("gemma-4-e4b", "gemma-4-e2b", "qwen3-1.7b", "lfm3-1.7b")
        }
        val explicit = settings.preferredLlmModelId.takeIf { it != "auto" && it.isNotBlank() }
        val tierDefaults = if (profile.isModeA) {
            listOf("gemma-4-e4b", "gemma-4-e2b", "qwen3-1.7b", "lfm3-1.7b", "functiongemma-270m")
        } else {
            listOf("gemma-4-e2b", "gemma-4-e4b", "qwen3-1.7b", "lfm3-1.7b", "functiongemma-270m")
        }
        return if (explicit != null) {
            listOf(explicit) + tierDefaults.filterNot { it.equals(explicit, ignoreCase = true) }
        } else {
            tierDefaults
        }
    }
}

/**
 * Hardware-aware memory & model residency controller:
 * - Mode B (12GB Validation <= 13GB): Keeps Silero VAD + ASR always resident (~550–650MB), loads
 *   Gemma 4 E2B & EmbeddingGemma 2 on-demand or in 15–30 min rolling windows, honors `onTrimMemory`,
 *   and swaps ASR out during Charging/Idle Night Mode to run Gemma 4 E4B solo.
 * - Mode A (16GB / 24GB Flagship > 13GB): True simultaneous CPU/NPU ASR + resident GPU Gemma 4 E4B
 *   (MTP enabled) + resident (24GB) or on-demand (16GB) EmbeddingGemma 2.
 */
@Singleton
class DeviceTierManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepo: PrimarySettingsRepository,
    private val modelRegistry: LocalModelRegistry,
    private val asrEngine: AsrEngine,
    private val llmEngine: LlmEngine,
    private val embeddingEngine: EmbeddingEngine,
    private val speakerEmbeddingService: SpeakerEmbeddingService
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val residencyMutex = Mutex()
    private var idleUnloadJob: Job? = null

    private val _snapshot = MutableStateFlow(RuntimeResidencySnapshot())
    val snapshot: StateFlow<RuntimeResidencySnapshot> = _snapshot.asStateFlow()

    init {
        scope.launch {
            refreshTelemetry()
        }
    }

    suspend fun refreshTelemetry(): RuntimeResidencySnapshot {
        val settings = settingsRepo.getSettings()
        val memInfo = readActivityMemoryInfo()
        val profile = TierPolicyResolver.resolveProfile(memInfo.totalMem, settings.deviceTierOverride)
        val pssMb = readTotalPssMb()
        val thermal = readThermalStatus()
        val (battPct, charging) = readBatteryState()

        val snap = RuntimeResidencySnapshot(
            detectedRamGb = memInfo.totalMem / (1024f * 1024f * 1024f),
            availableRamMb = memInfo.availMem / (1024L * 1024L),
            activeProfile = profile,
            tierOverride = settings.deviceTierOverride,
            totalPssMb = pssMb,
            thermalStatus = thermal,
            thermalLabel = formatThermalStatus(thermal),
            batteryPct = battPct,
            isCharging = charging,
            asrResident = asrEngine.activeBackendLoaded(),
            activeAsrBackend = asrEngine.activeBackendId(),
            llmResident = llmEngine.isLoaded(),
            activeLlmModelId = llmEngine.activeModelId(),
            embeddingResident = embeddingEngine.isLoaded() && embeddingEngine.activeBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK,
            activeEmbeddingModelId = embeddingEngine.activeModelId,
            speakerResident = speakerEmbeddingService.isLoaded(),
            nightBriefActive = _snapshot.value.nightBriefActive,
            lastTrimReason = _snapshot.value.lastTrimReason,
            statusLabel = buildStatusLabel(profile)
        )
        _snapshot.value = snap
        return snap
    }

    suspend fun ensureAsrResident(): Result<Unit> = residencyMutex.withLock {
        val settings = settingsRepo.getSettings()
        val targetBackend = if (settings.asrBackendId == AsrBackendId.ANDROID_ON_DEVICE_FALLBACK ||
            modelRegistry.resolveModelFile(settings.asrBackendId.wireId) != null
        ) {
            settings.asrBackendId
        } else {
            val resolved = AsrBackendId.LOCAL_PRIORITY_ORDER
                .firstOrNull { modelRegistry.resolveModelFile(it.wireId) != null }
                ?: return@withLock Result.failure(
                    IllegalStateException(
                        "No local ASR model installed. Open Models → ASR to download Whisper Small/Base/Tiny, or select Android On-Device fallback."
                    )
                )
            settingsRepo.setAsrBackendId(resolved)
            resolved
        }

        if (targetBackend == AsrBackendId.GEMMA4_NATIVE_AUDIO) {
            return@withLock ensureLlmLoadedLocked(
                settings = settings,
                isNightDeepBrief = false,
                requireAudioEncoder = true
            ).map { Unit }
        }
        val res = asrEngine.preloadBackend(targetBackend)
        refreshTelemetry()
        res.map { Unit }
    }

    suspend fun ensureLlmReady(
        isNightDeepBrief: Boolean = false,
        requireAudioEncoder: Boolean = false
    ): Result<String> = residencyMutex.withLock {
        idleUnloadJob?.cancel()
        val settings = settingsRepo.getSettings()
        val res = ensureLlmLoadedLocked(settings, isNightDeepBrief, requireAudioEncoder)
        refreshTelemetry()
        res
    }

    suspend fun ensureEmbeddingReady(): Result<Unit> = residencyMutex.withLock {
        val settings = settingsRepo.getSettings()
        val preferred = settings.embeddingBackendId
        if (preferred == EmbeddingBackendId.LOCAL_HASH_FALLBACK) {
            return@withLock Result.success(Unit)
        }
        val resolvedPair = if (modelRegistry.resolveModelFile(preferred.wireId) != null) {
            preferred to modelRegistry.resolveModelFile(preferred.wireId)!!
        } else {
            val fallback = listOf(
                EmbeddingBackendId.EMBEDDING_GEMMA_2,
                EmbeddingBackendId.MULTILINGUAL_E5_SMALL
            ).firstNotNullOfOrNull { candidate ->
                modelRegistry.resolveModelFile(candidate.wireId)?.let { candidate to it }
            } ?: return@withLock Result.success(Unit) // Clean hash fallback if no embedding model installed
            settingsRepo.setEmbeddingBackendId(fallback.first)
            fallback
        }
        val res = embeddingEngine.load(resolvedPair.first, resolvedPair.second)
        refreshTelemetry()
        res.map { Unit }
    }

    suspend fun onUserInteractionFinished() {
        val snap = refreshTelemetry()
        if (!snap.activeProfile.keepEmbeddingResident &&
            embeddingEngine.activeBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK
        ) {
            residencyMutex.withLock {
                embeddingEngine.unload()
            }
            refreshTelemetry()
        }
        if (!snap.activeProfile.keepLlmResident && llmEngine.isLoaded()) {
            scheduleIdleLlmUnload(MODE_B_IDLE_UNLOAD_DELAY_MS)
        }
    }

    suspend fun releaseTransientModelsImmediately(reason: String) = residencyMutex.withLock {
        idleUnloadJob?.cancel()
        llmEngine.cancelActiveGeneration()
        if (llmEngine.isLoaded()) {
            llmEngine.unload()
        }
        if (embeddingEngine.activeBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK) {
            embeddingEngine.unload()
        }
        if (speakerEmbeddingService.isLoaded()) {
            speakerEmbeddingService.unload()
        }
        _snapshot.value = _snapshot.value.copy(lastTrimReason = reason)
        refreshTelemetry()
    }

    /**
     * Memory-pressure callback wired from [PrimaryAiApplication.onTrimMemory].
     * Releases LLM + Embedding models while keeping Silero VAD + ASR recording uninterrupted.
     */
    fun onTrimMemory(level: Int) {
        scope.launch {
            val snap = refreshTelemetry()
            if (TierPolicyResolver.shouldEvictTransientOnTrim(snap.activeProfile, level, snap.totalPssMb)) {
                Log.w(TAG, "onTrimMemory(level=$level, pss=${snap.totalPssMb}MB) — releasing LLM & Embeddings; keeping VAD+ASR alive")
                releaseTransientModelsImmediately("Trim level $level at ${snap.totalPssMb} MB PSS")
            }
        }
    }

    /**
     * Charging/Idle Night Mode: temporarily unloads standalone ASR on 12GB devices, loads Gemma 4 E4B
     * solo to run the high-reasoning End-of-Day Deep Brief, unloads E4B, and restores ASR.
     */
    suspend fun <T> runNightDeepBriefMode(block: suspend () -> Result<T>): Result<T> = residencyMutex.withLock {
        val settings = settingsRepo.getSettings()
        val memInfo = readActivityMemoryInfo()
        val profile = TierPolicyResolver.resolveProfile(memInfo.totalMem, settings.deviceTierOverride)
        val previousAsr = asrEngine.activeBackendId() ?: settings.asrBackendId
        val wasAsrLoaded = asrEngine.activeBackendLoaded()

        _snapshot.value = _snapshot.value.copy(nightBriefActive = true)
        return@withLock try {
            if (!profile.isModeA) {
                if (wasAsrLoaded) {
                    asrEngine.unloadStandbyBackends(except = null)
                }
                if (embeddingEngine.activeBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK) {
                    embeddingEngine.unload()
                }
            }
            val loadRes = ensureLlmLoadedLocked(
                settings = settings,
                isNightDeepBrief = true,
                requireAudioEncoder = false
            )
            if (loadRes.isFailure) {
                return@withLock Result.failure(loadRes.exceptionOrNull()!!)
            }
            refreshTelemetry()
            block()
        } finally {
            if (!profile.isModeA) {
                llmEngine.unload()
                if (wasAsrLoaded && previousAsr != AsrBackendId.GEMMA4_NATIVE_AUDIO) {
                    runCatching { asrEngine.preloadBackend(previousAsr) }
                }
            }
            _snapshot.value = _snapshot.value.copy(nightBriefActive = false)
            refreshTelemetry()
        }
    }

    private suspend fun ensureLlmLoadedLocked(
        settings: PrimaryAppSettings,
        isNightDeepBrief: Boolean,
        requireAudioEncoder: Boolean
    ): Result<String> {
        val memInfo = readActivityMemoryInfo()
        val profile = TierPolicyResolver.resolveProfile(memInfo.totalMem, settings.deviceTierOverride)
        val pssMb = readTotalPssMb()

        // Guard 12GB PSS budget before loading heavy LLM weights
        if (!profile.isModeA && pssMb >= profile.softPssBudgetMb &&
            embeddingEngine.activeBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK
        ) {
            embeddingEngine.unload()
        }

        val order = TierPolicyResolver.preferredLlmModelOrder(profile, settings, isNightDeepBrief)
        val resolved = order.firstNotNullOfOrNull { candidateId ->
            modelRegistry.getStatus(candidateId)?.takeIf { it.isPresent && it.resolvedFile != null }
        } ?: return Result.failure(
            IllegalStateException("No .litertlm LLM model found in models/llm/. Sideload gemma-4-E2B-it.litertlm or gemma-4-E4B-it.litertlm.")
        )

        val spec = resolved.spec
        val targetFile = resolved.resolvedFile!!
        if (llmEngine.isLoaded() && llmEngine.activeModelId() == spec.id) {
            return Result.success(spec.id)
        }

        val ctxTokens = if (profile.isModeA || isNightDeepBrief) {
            spec.defaultContextTokens.coerceAtLeast(8_192)
        } else {
            minOf(maxOf(spec.defaultContextTokens, 6_144), 8_192)
        }

        return llmEngine.loadModel(
            modelId = spec.id,
            modelFile = targetFile,
            preferGpu = true,
            enableMtp = settings.enableMtp,
            maxTokens = ctxTokens,
            enableAudioEncoder = requireAudioEncoder || spec.supportsAudioEncoder
        ).map { spec.id }
    }

    private fun scheduleIdleLlmUnload(delayMs: Long) {
        idleUnloadJob?.cancel()
        idleUnloadJob = scope.launch {
            delay(delayMs)
            val snap = refreshTelemetry()
            if (!snap.activeProfile.keepLlmResident && llmEngine.isLoaded()) {
                residencyMutex.withLock {
                    if (llmEngine.isLoaded()) {
                        llmEngine.unload()
                    }
                }
                refreshTelemetry()
            }
        }
    }

    private fun buildStatusLabel(profile: DeviceTierProfile): String {
        val parts = mutableListOf<String>()
        if (asrEngine.activeBackendLoaded()) parts.add("ASR")
        if (llmEngine.isLoaded()) parts.add("LLM")
        if (embeddingEngine.isLoaded() && embeddingEngine.activeBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK) {
            parts.add("RAG")
        }
        val active = if (parts.isEmpty()) "Standby" else parts.joinToString("+")
        return "${if (profile.isModeA) "Mode A" else "Mode B"} • $active"
    }

    fun readTotalPssMb(): Int {
        return runCatching {
            val mi = Debug.MemoryInfo()
            Debug.getMemoryInfo(mi)
            mi.totalPss / 1024
        }.getOrDefault(0)
    }

    fun readThermalStatus(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return 0
        return runCatching { pm.currentThermalStatus }.getOrDefault(0)
    }

    fun readBatteryState(): Pair<Int, Boolean> {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return -1 to false
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }

    private fun readActivityMemoryInfo(): ActivityManager.MemoryInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        return ActivityManager.MemoryInfo().also { info ->
            am?.getMemoryInfo(info)
        }
    }

    companion object {
        private const val TAG = "DeviceTierManager"
        private const val MODE_B_IDLE_UNLOAD_DELAY_MS = 90_000L

        fun formatThermalStatus(status: Int): String = when (status) {
            PowerManager.THERMAL_STATUS_NONE -> "Nominal"
            PowerManager.THERMAL_STATUS_LIGHT -> "Light"
            PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
            PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
            PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
            else -> "Status $status"
        }
    }
}
