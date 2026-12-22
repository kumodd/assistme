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
import android.os.SystemClock
import android.util.Log
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.ai.models.LocalModelStatus
import com.personalai.primary.ai.models.ModelCategory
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class LoadAllModelsResult(
    val loadedCount: Int,
    val alreadyLoadedCount: Int,
    val failedMessages: List<String>
)

enum class DeviceTierProfile(
    val label: String,
    val isModeA: Boolean,
    val softPssBudgetMb: Int,
    val hardPssLimitMb: Int,
    val keepLlmResident: Boolean,
    val keepEmbeddingResident: Boolean,
    val allowsTrueSimultaneousGpuLlmAndCpuAsr: Boolean,
    val allowModelInference: Boolean = true,
    val isLowRamCompact: Boolean = false,
    val maxSingleModelFileMb: Int = Int.MAX_VALUE,
    val maxLlmContextTokens: Int = 8_192,
    val preferGpuLlm: Boolean = true,
    val allowMtp: Boolean = true,
    val allowLlmAudioEncoder: Boolean = true
) {
    LOW_RAM_4GB_COMPACT(
        label = "Compact • 4GB RAM (Solo CPU Models)",
        isModeA = false,
        softPssBudgetMb = 850,
        hardPssLimitMb = 1_150,
        keepLlmResident = false,
        keepEmbeddingResident = false,
        allowsTrueSimultaneousGpuLlmAndCpuAsr = false,
        allowModelInference = true,
        isLowRamCompact = true,
        maxSingleModelFileMb = 650,
        maxLlmContextTokens = 2_048,
        preferGpuLlm = false,
        allowMtp = false,
        allowLlmAudioEncoder = false
    ),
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

enum class ThermalThrottleLevel(val label: String) {
    NORMAL("Nominal"),
    DEFER_BACKGROUND_EXTRACTION("Deferring background extraction"),
    PAUSE_BACKGROUND_LLM("Paused background LLM"),
    SUSPEND_NON_INTERACTIVE_AI("Suspended non-interactive AI")
}

/**
 * Pure JVM conservative thermal governor: reacts to Android thermal status without
 * interfering with OS thermal protection.
 */
object ThermalGovernor {
    fun evaluate(thermalStatus: Int): ThermalThrottleLevel = when {
        thermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL -> ThermalThrottleLevel.SUSPEND_NON_INTERACTIVE_AI
        thermalStatus == PowerManager.THERMAL_STATUS_SEVERE -> ThermalThrottleLevel.PAUSE_BACKGROUND_LLM
        thermalStatus == PowerManager.THERMAL_STATUS_MODERATE -> ThermalThrottleLevel.DEFER_BACKGROUND_EXTRACTION
        else -> ThermalThrottleLevel.NORMAL
    }

    fun canRunBackgroundExtraction(level: ThermalThrottleLevel): Boolean =
        level == ThermalThrottleLevel.NORMAL

    fun canRunBackgroundLlm(level: ThermalThrottleLevel): Boolean =
        level == ThermalThrottleLevel.NORMAL || level == ThermalThrottleLevel.DEFER_BACKGROUND_EXTRACTION

    fun canLoadInteractiveModel(level: ThermalThrottleLevel): Boolean =
        level != ThermalThrottleLevel.SUSPEND_NON_INTERACTIVE_AI
}

data class RuntimeResidencySnapshot(
    val detectedRamGb: Float = 12f,
    val availableRamMb: Long = 0L,
    val activeProfile: DeviceTierProfile = DeviceTierProfile.MODE_B_12GB_VALIDATION,
    val tierOverride: DeviceTierOverride = DeviceTierOverride.AUTO,
    val totalPssMb: Int = 0,
    val thermalStatus: Int = 0,
    val thermalLabel: String = "Nominal",
    val thermalThrottleLevel: ThermalThrottleLevel = ThermalThrottleLevel.NORMAL,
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

data class ModelMemoryCheck(
    val allowed: Boolean,
    val estimatedFootprintMb: Long,
    val reason: String? = null
)

/**
 * Pure JVM hardware-tier classification & trim policy helper for unit testing and residency planning.
 */
object TierPolicyResolver {
    const val LOW_RAM_4GB_MAX_TOTAL_BYTES = 6_200_000_000L
    const val MODE_B_MAX_TOTAL_BYTES = 13L * 1024L * 1024L * 1024L
    const val MODE_A_16GB_MAX_TOTAL_BYTES = 20L * 1024L * 1024L * 1024L

    fun minAutoLoadAvailRamMb(profile: DeviceTierProfile): Long =
        if (profile.isLowRamCompact) 450L else 900L

    fun resolveProfile(totalMemBytes: Long, override: DeviceTierOverride): DeviceTierProfile {
        return when (override) {
            DeviceTierOverride.MODE_B_12GB -> DeviceTierProfile.MODE_B_12GB_VALIDATION
            DeviceTierOverride.MODE_A_16GB -> DeviceTierProfile.MODE_A_16GB_FLAGSHIP
            DeviceTierOverride.MODE_A_24GB -> DeviceTierProfile.MODE_A_24GB_FLAGSHIP
            DeviceTierOverride.AUTO -> when {
                totalMemBytes in 1L..LOW_RAM_4GB_MAX_TOTAL_BYTES -> DeviceTierProfile.LOW_RAM_4GB_COMPACT
                totalMemBytes <= MODE_B_MAX_TOTAL_BYTES -> DeviceTierProfile.MODE_B_12GB_VALIDATION
                totalMemBytes <= MODE_A_16GB_MAX_TOTAL_BYTES -> DeviceTierProfile.MODE_A_16GB_FLAGSHIP
                else -> DeviceTierProfile.MODE_A_24GB_FLAGSHIP
            }
        }
    }

    fun checkModelFitsMemory(
        profile: DeviceTierProfile,
        modelSizeBytes: Long,
        category: ModelCategory,
        availMemBytes: Long,
        totalMemBytes: Long,
        displayName: String
    ): ModelMemoryCheck {
        val fileMb = if (modelSizeBytes <= 0L) 1L else (modelSizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
        val estimatedMb = when (category) {
            ModelCategory.LLM -> if (profile.isLowRamCompact) {
                (fileMb * 1.45 + 160).toLong()
            } else {
                (fileMb * 1.55 + 250).toLong()
            }
            ModelCategory.ASR -> (fileMb * 1.4 + 90).toLong()
            ModelCategory.EMBEDDINGS -> (fileMb * 1.35 + 100).toLong()
            ModelCategory.SPEAKER -> (fileMb * 1.3 + 40).toLong()
        }
        if (fileMb > profile.maxSingleModelFileMb) {
            return ModelMemoryCheck(
                allowed = false,
                estimatedFootprintMb = estimatedMb,
                reason = "$displayName (~${fileMb} MB) exceeds the ${profile.maxSingleModelFileMb} MB per-model limit for ${profile.label}. Use a compact model such as Qwen3 0.6B INT4 (~328 MB) or Whisper Base/Tiny."
            )
        }
        if (totalMemBytes > 0L && availMemBytes > 0L) {
            val availMb = availMemBytes / (1024L * 1024L)
            val headroomMb = if (profile.isLowRamCompact) 220L else 350L
            if (availMb - headroomMb < estimatedMb) {
                return ModelMemoryCheck(
                    allowed = false,
                    estimatedFootprintMb = estimatedMb,
                    reason = "Not enough free RAM for $displayName (needs ~${estimatedMb} MB, ${availMb} MB available). Unload other models or use a smaller model."
                )
            }
        }
        return ModelMemoryCheck(allowed = true, estimatedFootprintMb = estimatedMb, reason = null)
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
        if (isNightDeepBrief && !profile.isLowRamCompact) {
            return listOf("gemma-4-e4b", "gemma-4-e2b", "qwen3-1.7b", "lfm3-1.7b", "qwen3-0.6b-q8", "qwen3-0.6b-int4", "gemma-3-1b", "gemma-3-270m")
        }
        val explicit = settings.preferredLlmModelId.takeIf { it != "auto" && it.isNotBlank() }
        val tierDefaults = when {
            profile.isLowRamCompact -> listOf("qwen3-0.6b-int4", "gemma-3-270m", "functiongemma-270m", "gemma-3-1b", "qwen3-0.6b-q8")
            profile.isModeA -> listOf("gemma-4-e4b", "gemma-4-e2b", "qwen3-1.7b", "lfm3-1.7b", "functiongemma-270m", "qwen3-0.6b-q8", "qwen3-0.6b-int4", "gemma-3-1b", "gemma-3-270m")
            else -> listOf("gemma-4-e2b", "gemma-4-e4b", "qwen3-1.7b", "lfm3-1.7b", "functiongemma-270m", "qwen3-0.6b-q8", "qwen3-0.6b-int4", "gemma-3-1b", "gemma-3-270m")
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
    private var autoLoadWatchdogJob: Job? = null
    private var postTrimRecoveryJob: Job? = null
    private val loadAllInFlight = AtomicBoolean(false)
    private val failedAutoLoadBackoffUntilMs = ConcurrentHashMap<String, Long>()
    private val failedAutoLoadAttempts = ConcurrentHashMap<String, Int>()

    private val _isLoadingAllModels = MutableStateFlow(false)
    val isLoadingAllModels: StateFlow<Boolean> = _isLoadingAllModels.asStateFlow()

    private val _loadingModelIds = MutableStateFlow<Set<String>>(emptySet())
    val loadingModelIds: StateFlow<Set<String>> = _loadingModelIds.asStateFlow()

    private val _loadingStatusText = MutableStateFlow<String?>(null)
    val loadingStatusText: StateFlow<String?> = _loadingStatusText.asStateFlow()

    private val _snapshot = MutableStateFlow(RuntimeResidencySnapshot())
    val snapshot: StateFlow<RuntimeResidencySnapshot> = _snapshot.asStateFlow()

    private suspend fun <T> withLoadingModel(
        modelId: String,
        statusLabel: String,
        block: suspend () -> T
    ): T {
        _loadingModelIds.value = _loadingModelIds.value + modelId
        _loadingStatusText.value = statusLabel
        return try {
            block()
        } finally {
            val remaining = _loadingModelIds.value - modelId
            _loadingModelIds.value = remaining
            if (remaining.isEmpty()) {
                _loadingStatusText.value = null
            }
        }
    }

    init {
        scope.launch {
            refreshTelemetry()
        }
        scope.launch {
            settingsRepo.settingsFlow
                .map { it.autoLoadAllModels }
                .distinctUntilChanged()
                .collect { enabled ->
                    if (enabled) {
                        idleUnloadJob?.cancel()
                        startAutoLoadWatchdog()
                        triggerAutoLoadAllAsync("Auto-load enabled")
                    } else {
                        autoLoadWatchdogJob?.cancel()
                        autoLoadWatchdogJob = null
                        postTrimRecoveryJob?.cancel()
                        postTrimRecoveryJob = null
                    }
                }
        }
    }

    private fun startAutoLoadWatchdog() {
        if (autoLoadWatchdogJob?.isActive == true) return
        autoLoadWatchdogJob = scope.launch {
            while (isActive) {
                delay(AUTO_LOAD_WATCHDOG_INTERVAL_MS)
                val settings = settingsRepo.getSettings()
                if (!settings.autoLoadAllModels) break
                val snap = refreshTelemetry()
                if (hasAnyUnloadedInstalledCoreModel(settings, snap)) {
                    ensureAllInstalledModelsLoaded(reason = "Auto-reload watchdog", isAutomatic = true)
                }
            }
        }
    }

    private fun hasAnyUnloadedInstalledCoreModel(
        settings: PrimaryAppSettings,
        snap: RuntimeResidencySnapshot
    ): Boolean {
        if (snap.activeProfile.isLowRamCompact) {
            if (snap.llmResident || snap.asrResident || snap.embeddingResident || snap.speakerResident) {
                return false
            }
            val compactLlmAvailable = TierPolicyResolver.preferredLlmModelOrder(snap.activeProfile, settings, false).any {
                val st = modelRegistry.getStatus(it) ?: return@any false
                val file = st.resolvedFile ?: return@any false
                val sizeMb = ((st.sizeBytes.takeIf { b -> b > 0L } ?: computePathSizeBytes(file)) / (1024L * 1024L)).coerceAtLeast(1L)
                st.isPresent && sizeMb <= snap.activeProfile.maxSingleModelFileMb
            } && !isInBackoff("LLM")

            val compactAsrAvailable = hasInstalledCompactLocalAsr(settings, snap.activeProfile.maxSingleModelFileMb) &&
                !isInBackoff("ASR")

            return compactLlmAvailable || compactAsrAvailable
        }

        val llmMissingLoad = !llmEngine.isLoaded() &&
            TierPolicyResolver.preferredLlmModelOrder(snap.activeProfile, settings, false).any {
                modelRegistry.getStatus(it)?.let { st -> st.isPresent && st.resolvedFile != null } == true
            } &&
            !isInBackoff("LLM")

        val asrMissingLoad = !asrEngine.activeBackendLoaded() &&
            hasInstalledLocalAsr(settings) &&
            !isInBackoff("ASR")

        val embMissingLoad = settings.embeddingBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK &&
            !(embeddingEngine.isLoaded() && embeddingEngine.activeBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK) &&
            hasInstalledNeuralEmbedding() &&
            !isInBackoff("EMBEDDINGS")

        val speakerMissingLoad = !speakerEmbeddingService.isLoaded() &&
            modelRegistry.resolveModelFile(SpeakerEmbeddingService.EMBEDDING_MODEL_ID) != null &&
            !isInBackoff("SPEAKER")

        return llmMissingLoad || asrMissingLoad || embMissingLoad || speakerMissingLoad
    }

    private fun hasInstalledCompactLocalAsr(settings: PrimaryAppSettings, maxFileMb: Int): Boolean {
        val candidates = buildList {
            if (settings.asrBackendId != AsrBackendId.ANDROID_ON_DEVICE_FALLBACK &&
                settings.asrBackendId != AsrBackendId.GEMMA4_NATIVE_AUDIO
            ) {
                add(settings.asrBackendId)
            }
            addAll(AsrBackendId.LOCAL_PRIORITY_ORDER.filterNot { it == AsrBackendId.GEMMA4_NATIVE_AUDIO })
        }.distinct()
        return candidates.any { backend ->
            val f = modelRegistry.resolveModelFile(backend.wireId) ?: return@any false
            val sizeMb = (computePathSizeBytes(f) / (1024L * 1024L)).coerceAtLeast(1L)
            sizeMb <= maxFileMb
        }
    }

    private fun hasInstalledLocalAsr(settings: PrimaryAppSettings): Boolean {
        if (settings.asrBackendId != AsrBackendId.ANDROID_ON_DEVICE_FALLBACK &&
            modelRegistry.resolveModelFile(settings.asrBackendId.wireId) != null
        ) {
            return true
        }
        return AsrBackendId.LOCAL_PRIORITY_ORDER.any { modelRegistry.resolveModelFile(it.wireId) != null }
    }

    private fun hasInstalledNeuralEmbedding(): Boolean = listOf(
        EmbeddingBackendId.EMBEDDING_GEMMA_2,
        EmbeddingBackendId.MULTILINGUAL_E5_SMALL
    ).any { modelRegistry.resolveModelFile(it.wireId) != null }

    private fun isInBackoff(categoryKey: String): Boolean {
        val until = failedAutoLoadBackoffUntilMs[categoryKey] ?: return false
        return SystemClock.elapsedRealtime() < until
    }

    private fun recordCategoryFailure(categoryKey: String) {
        val attempts = (failedAutoLoadAttempts[categoryKey] ?: 0) + 1
        failedAutoLoadAttempts[categoryKey] = attempts
        val cooldownMs = if (attempts <= 1) 60_000L else 300_000L
        failedAutoLoadBackoffUntilMs[categoryKey] = SystemClock.elapsedRealtime() + cooldownMs
    }

    private fun clearCategoryBackoff(categoryKey: String) {
        failedAutoLoadAttempts.remove(categoryKey)
        failedAutoLoadBackoffUntilMs.remove(categoryKey)
    }

    fun triggerAutoLoadAllAsync(reason: String) {
        scope.launch {
            ensureAllInstalledModelsLoaded(reason = reason, isAutomatic = true)
        }
    }

    /**
     * Loads all installed core models in optimal order: Text LLM -> Speech ASR -> Search Embeddings -> Speaker.
     * When [isAutomatic] is true, enforces thermal, night-brief, available-RAM, and failure-backoff guards
     * so auto-reload never loops or causes OOM pressure. Manual button taps clear backoff first.
     */
    suspend fun ensureAllInstalledModelsLoaded(
        reason: String,
        isAutomatic: Boolean = false
    ): LoadAllModelsResult {
        if (!loadAllInFlight.compareAndSet(false, true)) {
            return LoadAllModelsResult(loadedCount = 0, alreadyLoadedCount = 0, failedMessages = emptyList())
        }
        _isLoadingAllModels.value = true
        var loadedCount = 0
        var alreadyLoadedCount = 0
        val failedMessages = mutableListOf<String>()

        try {
            if (!isAutomatic) {
                failedAutoLoadBackoffUntilMs.clear()
                failedAutoLoadAttempts.clear()
            }

            if (modelRegistry.models.value.isEmpty()) {
                runCatching { modelRegistry.refresh() }
            }

            val settings = settingsRepo.getSettings()
            val memInfo = readActivityMemoryInfo()
            val availMemMb = memInfo.availMem / (1024L * 1024L)
            val thermal = readThermalStatus()
            val profile = TierPolicyResolver.resolveProfile(memInfo.totalMem, settings.deviceTierOverride)

            if (isAutomatic) {
                if (_snapshot.value.nightBriefActive) {
                    return LoadAllModelsResult(0, 0, emptyList())
                }
                if (thermal >= PowerManager.THERMAL_STATUS_SEVERE) {
                    Log.w(TAG, "Skipping auto-load ($reason): thermal=$thermal")
                    return LoadAllModelsResult(0, 0, emptyList())
                }
                val minAvailMb = TierPolicyResolver.minAutoLoadAvailRamMb(profile)
                if (availMemMb < minAvailMb) {
                    Log.w(TAG, "Skipping auto-load ($reason): low avail RAM=${availMemMb}MB (need ${minAvailMb}MB)")
                    return LoadAllModelsResult(0, 0, emptyList())
                }
            }

            Log.i(TAG, "ensureAllInstalledModelsLoaded(reason=$reason, auto=$isAutomatic, availRam=${availMemMb}MB, profile=${profile.name})")

            if (profile.isLowRamCompact) {
                val anyLoaded = llmEngine.isLoaded() ||
                    asrEngine.activeBackendLoaded() ||
                    (embeddingEngine.isLoaded() && embeddingEngine.activeBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK) ||
                    speakerEmbeddingService.isLoaded()
                if (anyLoaded) {
                    alreadyLoadedCount++
                } else {
                    val hasCompactLlm = TierPolicyResolver.preferredLlmModelOrder(profile, settings, false).any {
                        val st = modelRegistry.getStatus(it) ?: return@any false
                        val sizeMb = (st.sizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
                        st.isPresent && st.resolvedFile != null && sizeMb <= profile.maxSingleModelFileMb
                    }
                    if (hasCompactLlm && (!isAutomatic || !isInBackoff("LLM"))) {
                        ensureLlmReady(isNightDeepBrief = false)
                            .onSuccess {
                                loadedCount++
                                clearCategoryBackoff("LLM")
                            }
                            .onFailure { err ->
                                recordCategoryFailure("LLM")
                                failedMessages.add("Text LLM: ${err.message ?: "load failed"}")
                                Log.w(TAG, "Compact auto-load LLM failed: ${err.message}")
                            }
                    } else if (hasInstalledCompactLocalAsr(settings, profile.maxSingleModelFileMb) && (!isAutomatic || !isInBackoff("ASR"))) {
                        ensureAsrResident()
                            .onSuccess {
                                loadedCount++
                                clearCategoryBackoff("ASR")
                            }
                            .onFailure { err ->
                                recordCategoryFailure("ASR")
                                failedMessages.add("Speech ASR: ${err.message ?: "load failed"}")
                                Log.w(TAG, "Compact auto-load ASR failed: ${err.message}")
                            }
                    }
                }
                refreshTelemetry()
                return LoadAllModelsResult(
                    loadedCount = loadedCount,
                    alreadyLoadedCount = alreadyLoadedCount,
                    failedMessages = failedMessages
                )
            }

            // 1. Text LLM first
            val hasInstalledLlm = TierPolicyResolver.preferredLlmModelOrder(profile, settings, false).any {
                modelRegistry.getStatus(it)?.let { st -> st.isPresent && st.resolvedFile != null } == true
            }
            if (llmEngine.isLoaded()) {
                alreadyLoadedCount++
                clearCategoryBackoff("LLM")
            } else if (hasInstalledLlm && (!isAutomatic || !isInBackoff("LLM"))) {
                ensureLlmReady(isNightDeepBrief = false)
                    .onSuccess {
                        loadedCount++
                        clearCategoryBackoff("LLM")
                    }
                    .onFailure { err ->
                        recordCategoryFailure("LLM")
                        failedMessages.add("Text LLM: ${err.message ?: "load failed"}")
                        Log.w(TAG, "Auto-load LLM failed: ${err.message}")
                    }
            }

            // 2. Speech ASR
            if (asrEngine.activeBackendLoaded()) {
                alreadyLoadedCount++
                clearCategoryBackoff("ASR")
            } else if (hasInstalledLocalAsr(settings) && (!isAutomatic || !isInBackoff("ASR"))) {
                ensureAsrResident()
                    .onSuccess {
                        loadedCount++
                        clearCategoryBackoff("ASR")
                    }
                    .onFailure { err ->
                        recordCategoryFailure("ASR")
                        failedMessages.add("Speech ASR: ${err.message ?: "load failed"}")
                        Log.w(TAG, "Auto-load ASR failed: ${err.message}")
                    }
            }

            // 3. Search Embeddings
            val embResident = embeddingEngine.isLoaded() && embeddingEngine.activeBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK
            if (embResident) {
                alreadyLoadedCount++
                clearCategoryBackoff("EMBEDDINGS")
            } else if (
                settings.embeddingBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK &&
                hasInstalledNeuralEmbedding() &&
                (!isAutomatic || !isInBackoff("EMBEDDINGS"))
            ) {
                ensureEmbeddingReady()
                    .onSuccess {
                        loadedCount++
                        clearCategoryBackoff("EMBEDDINGS")
                    }
                    .onFailure { err ->
                        recordCategoryFailure("EMBEDDINGS")
                        failedMessages.add("Embeddings: ${err.message ?: "load failed"}")
                        Log.w(TAG, "Auto-load Embeddings failed: ${err.message}")
                    }
            }

            // 4. Speaker Embedding (optional if installed)
            val hasSpeaker = modelRegistry.resolveModelFile(SpeakerEmbeddingService.EMBEDDING_MODEL_ID) != null
            if (speakerEmbeddingService.isLoaded()) {
                alreadyLoadedCount++
                clearCategoryBackoff("SPEAKER")
            } else if (hasSpeaker && (!isAutomatic || !isInBackoff("SPEAKER"))) {
                speakerEmbeddingService.preload()
                    .onSuccess {
                        loadedCount++
                        clearCategoryBackoff("SPEAKER")
                    }
                    .onFailure { err ->
                        recordCategoryFailure("SPEAKER")
                        failedMessages.add("Speaker: ${err.message ?: "load failed"}")
                        Log.w(TAG, "Auto-load Speaker failed: ${err.message}")
                    }
            }

            refreshTelemetry()
            return LoadAllModelsResult(
                loadedCount = loadedCount,
                alreadyLoadedCount = alreadyLoadedCount,
                failedMessages = failedMessages
            )
        } finally {
            _isLoadingAllModels.value = false
            loadAllInFlight.set(false)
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
            thermalThrottleLevel = ThermalGovernor.evaluate(thermal),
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

    suspend fun canRunBackgroundExtraction(): Boolean {
        val snap = refreshTelemetry()
        return snap.activeProfile.allowModelInference &&
            ThermalGovernor.canRunBackgroundExtraction(snap.thermalThrottleLevel)
    }

    suspend fun canRunBackgroundLlm(): Boolean {
        val snap = refreshTelemetry()
        return snap.activeProfile.allowModelInference &&
            ThermalGovernor.canRunBackgroundLlm(snap.thermalThrottleLevel)
    }

    /**
     * Safely loads a single user-selected model, enforcing per-model size caps,
     * solo residency on 4 GB compact devices, thermal limits, and available-RAM headroom.
     */
    suspend fun loadSpecificModelSafely(
        status: LocalModelStatus,
        enableMtpOverride: Boolean? = null
    ): Result<Long> = residencyMutex.withLock {
        val file = status.resolvedFile
            ?: return@withLock Result.failure(IllegalStateException("${status.spec.displayName} is not downloaded yet."))
        if (!file.exists()) {
            return@withLock Result.failure(IllegalStateException("Model file missing: ${file.name}"))
        }

        val settings = settingsRepo.getSettings()
        val throttle = ThermalGovernor.evaluate(readThermalStatus())
        if (!ThermalGovernor.canLoadInteractiveModel(throttle)) {
            return@withLock Result.failure(
                IllegalStateException("Device thermal status is critical — non-essential AI paused temporarily.")
            )
        }

        var memInfo = readActivityMemoryInfo()
        val profile = TierPolicyResolver.resolveProfile(memInfo.totalMem, settings.deviceTierOverride)
        if (!profile.allowModelInference) {
            return@withLock Result.failure(
                IllegalStateException("${profile.label} — local AI models are disabled on this tier.")
            )
        }

        val modelSizeBytes = status.sizeBytes.takeIf { it > 0L } ?: computePathSizeBytes(file)

        // Fail fast on static per-model size caps before evicting any currently working model.
        val staticCheck = TierPolicyResolver.checkModelFitsMemory(
            profile = profile,
            modelSizeBytes = modelSizeBytes,
            category = status.spec.category,
            availMemBytes = 0L,
            totalMemBytes = 0L,
            displayName = status.spec.displayName
        )
        if (!staticCheck.allowed) {
            return@withLock Result.failure(IllegalStateException(staticCheck.reason))
        }

        if (profile.isLowRamCompact) {
            unloadOtherCategoriesLocked(keep = status.spec.category)
            memInfo = readActivityMemoryInfo()
        }

        val runtimeCheck = TierPolicyResolver.checkModelFitsMemory(
            profile = profile,
            modelSizeBytes = modelSizeBytes,
            category = status.spec.category,
            availMemBytes = memInfo.availMem,
            totalMemBytes = memInfo.totalMem,
            displayName = status.spec.displayName
        )
        if (!runtimeCheck.allowed) {
            return@withLock Result.failure(IllegalStateException(runtimeCheck.reason))
        }

        val result: Result<Long> = withLoadingModel(
            modelId = status.spec.id,
            statusLabel = "Loading ${status.spec.displayName}…"
        ) {
            when (status.spec.category) {
                ModelCategory.LLM -> {
                    val maxTokens = minOf(status.spec.defaultContextTokens, profile.maxLlmContextTokens)
                    llmEngine.loadModel(
                        modelId = status.spec.id,
                        modelFile = file,
                        preferGpu = profile.preferGpuLlm,
                        enableMtp = (enableMtpOverride ?: settings.enableMtp) && profile.allowMtp,
                        maxTokens = maxTokens,
                        enableAudioEncoder = profile.allowLlmAudioEncoder && status.spec.supportsAudioEncoder
                    ).onSuccess {
                        settingsRepo.setPreferredLlmModelId(status.spec.id)
                    }
                }
                ModelCategory.ASR -> {
                    val backend = AsrBackendId.fromWireId(status.spec.id)
                    if (backend == AsrBackendId.GEMMA4_NATIVE_AUDIO) {
                        if (!profile.allowLlmAudioEncoder) {
                            Result.failure(
                                IllegalStateException("Gemma 4 Native Audio encoder is disabled on ${profile.label}. Use Whisper Base or Tiny instead.")
                            )
                        } else {
                            ensureLlmLoadedLocked(settings = settings, isNightDeepBrief = false, requireAudioEncoder = true)
                                .map { 0L }
                                .onSuccess { settingsRepo.setAsrBackendId(backend) }
                        }
                    } else {
                        asrEngine.preloadBackend(backend).onSuccess {
                            settingsRepo.setAsrBackendId(backend)
                        }
                    }
                }
                ModelCategory.EMBEDDINGS -> {
                    val backend = EmbeddingBackendId.fromWireId(status.spec.id)
                    embeddingEngine.load(backend, file).onSuccess {
                        settingsRepo.setEmbeddingBackendId(backend)
                    }
                }
                ModelCategory.SPEAKER -> {
                    if (status.spec.id == SpeakerEmbeddingService.EMBEDDING_MODEL_ID) {
                        speakerEmbeddingService.preload()
                    } else {
                        Result.success(0L)
                    }
                }
            }
        }
        refreshTelemetry()
        result
    }

    /**
     * Unloads a specific model category safely under [residencyMutex] so UI unloads never race loads.
     */
    suspend fun unloadSpecificModelSafely(status: LocalModelStatus): Result<Unit> = residencyMutex.withLock {
        withLoadingModel(
            modelId = status.spec.id,
            statusLabel = "Unloading ${status.spec.displayName}…"
        ) {
            runCatching {
                when (status.spec.category) {
                    ModelCategory.LLM -> {
                        llmEngine.cancelActiveGeneration()
                        if (llmEngine.isLoaded()) {
                            llmEngine.unload()
                        }
                    }
                    ModelCategory.ASR -> asrEngine.unloadStandbyBackends(except = null)
                    ModelCategory.EMBEDDINGS -> embeddingEngine.unload()
                    ModelCategory.SPEAKER -> speakerEmbeddingService.unload()
                }
                refreshTelemetry()
                Unit
            }
        }
    }

    private fun computePathSizeBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private suspend fun unloadOtherCategoriesLocked(keep: ModelCategory?) {
        var unloadedAny = false
        if (keep != ModelCategory.LLM && llmEngine.isLoaded()) {
            llmEngine.cancelActiveGeneration()
            llmEngine.unload()
            unloadedAny = true
        }
        if (keep != ModelCategory.ASR && asrEngine.activeBackendLoaded()) {
            asrEngine.unloadStandbyBackends(except = null)
            unloadedAny = true
        }
        if (keep != ModelCategory.EMBEDDINGS &&
            embeddingEngine.activeBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK
        ) {
            embeddingEngine.unload()
            unloadedAny = true
        }
        if (keep != ModelCategory.SPEAKER && speakerEmbeddingService.isLoaded()) {
            speakerEmbeddingService.unload()
            unloadedAny = true
        }
        if (unloadedAny) {
            System.gc()
        }
    }

    suspend fun ensureAsrResident(): Result<Unit> = residencyMutex.withLock {
        val settings = settingsRepo.getSettings()
        var memInfo = readActivityMemoryInfo()
        val profile = TierPolicyResolver.resolveProfile(memInfo.totalMem, settings.deviceTierOverride)
        if (!profile.allowModelInference) {
            return@withLock Result.failure(
                IllegalStateException("${profile.label} — local AI models are disabled to preserve stability.")
            )
        }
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
            if (!profile.allowLlmAudioEncoder) {
                return@withLock Result.failure(
                    IllegalStateException("Gemma 4 Native Audio encoder is disabled on ${profile.label}.")
                )
            }
            return@withLock ensureLlmLoadedLocked(
                settings = settings,
                isNightDeepBrief = false,
                requireAudioEncoder = true
            ).map { Unit }
        }
        if (profile.isLowRamCompact && targetBackend != AsrBackendId.ANDROID_ON_DEVICE_FALLBACK) {
            val modelFile = modelRegistry.resolveModelFile(targetBackend.wireId)
            if (modelFile != null) {
                val sizeBytes = computePathSizeBytes(modelFile)
                val staticCheck = TierPolicyResolver.checkModelFitsMemory(
                    profile = profile,
                    modelSizeBytes = sizeBytes,
                    category = ModelCategory.ASR,
                    availMemBytes = 0L,
                    totalMemBytes = 0L,
                    displayName = targetBackend.displayName
                )
                if (!staticCheck.allowed) {
                    return@withLock Result.failure(IllegalStateException(staticCheck.reason))
                }
                unloadOtherCategoriesLocked(keep = ModelCategory.ASR)
                memInfo = readActivityMemoryInfo()
                val runtimeCheck = TierPolicyResolver.checkModelFitsMemory(
                    profile = profile,
                    modelSizeBytes = sizeBytes,
                    category = ModelCategory.ASR,
                    availMemBytes = memInfo.availMem,
                    totalMemBytes = memInfo.totalMem,
                    displayName = targetBackend.displayName
                )
                if (!runtimeCheck.allowed) {
                    return@withLock Result.failure(IllegalStateException(runtimeCheck.reason))
                }
            }
        }
        val res = withLoadingModel(
            modelId = targetBackend.wireId,
            statusLabel = "Loading ${targetBackend.displayName}…"
        ) {
            asrEngine.preloadBackend(targetBackend)
        }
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
        var memInfo = readActivityMemoryInfo()
        val profile = TierPolicyResolver.resolveProfile(memInfo.totalMem, settings.deviceTierOverride)
        if (profile.isLowRamCompact) {
            val sizeBytes = computePathSizeBytes(resolvedPair.second)
            val staticCheck = TierPolicyResolver.checkModelFitsMemory(
                profile = profile,
                modelSizeBytes = sizeBytes,
                category = ModelCategory.EMBEDDINGS,
                availMemBytes = 0L,
                totalMemBytes = 0L,
                displayName = resolvedPair.first.displayName
            )
            if (!staticCheck.allowed) {
                return@withLock Result.failure(IllegalStateException(staticCheck.reason))
            }
            unloadOtherCategoriesLocked(keep = ModelCategory.EMBEDDINGS)
            memInfo = readActivityMemoryInfo()
            val runtimeCheck = TierPolicyResolver.checkModelFitsMemory(
                profile = profile,
                modelSizeBytes = sizeBytes,
                category = ModelCategory.EMBEDDINGS,
                availMemBytes = memInfo.availMem,
                totalMemBytes = memInfo.totalMem,
                displayName = resolvedPair.first.displayName
            )
            if (!runtimeCheck.allowed) {
                return@withLock Result.failure(IllegalStateException(runtimeCheck.reason))
            }
        }
        val res = withLoadingModel(
            modelId = resolvedPair.first.wireId,
            statusLabel = "Loading ${resolvedPair.first.displayName}…"
        ) {
            embeddingEngine.load(resolvedPair.first, resolvedPair.second)
        }
        refreshTelemetry()
        res.map { Unit }
    }

    suspend fun onUserInteractionFinished() {
        val settings = settingsRepo.getSettings()
        val snap = refreshTelemetry()
        if (settings.autoLoadAllModels) {
            idleUnloadJob?.cancel()
            return
        }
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
                if (settingsRepo.getSettings().autoLoadAllModels) {
                    postTrimRecoveryJob?.cancel()
                    postTrimRecoveryJob = scope.launch {
                        delay(POST_TRIM_AUTO_RELOAD_DELAY_MS)
                        if (settingsRepo.getSettings().autoLoadAllModels) {
                            ensureAllInstalledModelsLoaded(reason = "Post-trim recovery", isAutomatic = true)
                        }
                    }
                }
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
            if (settings.autoLoadAllModels) {
                triggerAutoLoadAllAsync("Post-night-brief restore")
            }
        }
    }

    private suspend fun ensureLlmLoadedLocked(
        settings: PrimaryAppSettings,
        isNightDeepBrief: Boolean,
        requireAudioEncoder: Boolean
    ): Result<String> {
        var memInfo = readActivityMemoryInfo()
        val profile = TierPolicyResolver.resolveProfile(memInfo.totalMem, settings.deviceTierOverride)
        if (!profile.allowModelInference) {
            return Result.failure(
                IllegalStateException("${profile.label} — LLM inference is disabled.")
            )
        }
        val throttle = ThermalGovernor.evaluate(readThermalStatus())
        if (!ThermalGovernor.canLoadInteractiveModel(throttle)) {
            return Result.failure(
                IllegalStateException("Device thermal status is critical — non-essential AI paused temporarily.")
            )
        }
        val pssMb = readTotalPssMb()

        // Guard 12GB PSS budget before loading heavy LLM weights
        if (!profile.isModeA && !profile.isLowRamCompact && pssMb >= profile.softPssBudgetMb &&
            embeddingEngine.activeBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK
        ) {
            embeddingEngine.unload()
        }

        val order = TierPolicyResolver.preferredLlmModelOrder(profile, settings, isNightDeepBrief)
        val resolved = order.firstNotNullOfOrNull { candidateId ->
            val st = modelRegistry.getStatus(candidateId)?.takeIf { it.isPresent && it.resolvedFile != null }
                ?: return@firstNotNullOfOrNull null
            if (profile.isLowRamCompact) {
                val sizeBytes = st.sizeBytes.takeIf { it > 0L } ?: computePathSizeBytes(st.resolvedFile!!)
                val sizeMb = (sizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
                if (sizeMb > profile.maxSingleModelFileMb) return@firstNotNullOfOrNull null
            }
            st
        } ?: return Result.failure(
            IllegalStateException(
                if (profile.isLowRamCompact) {
                    "No compact .litertlm LLM (≤${profile.maxSingleModelFileMb} MB) installed. Download Qwen3 0.6B INT4 (~328 MB) from Models → LLM."
                } else {
                    "No .litertlm LLM model found in models/llm/. Sideload gemma-4-E2B-it.litertlm or gemma-4-E4B-it.litertlm."
                }
            )
        )

        val spec = resolved.spec
        val targetFile = resolved.resolvedFile!!
        if (llmEngine.isLoaded() && llmEngine.activeModelId() == spec.id) {
            return Result.success(spec.id)
        }

        val modelSizeBytes = resolved.sizeBytes.takeIf { it > 0L } ?: computePathSizeBytes(targetFile)
        if (profile.isLowRamCompact) {
            unloadOtherCategoriesLocked(keep = ModelCategory.LLM)
            memInfo = readActivityMemoryInfo()
        }
        val memCheck = TierPolicyResolver.checkModelFitsMemory(
            profile = profile,
            modelSizeBytes = modelSizeBytes,
            category = ModelCategory.LLM,
            availMemBytes = memInfo.availMem,
            totalMemBytes = memInfo.totalMem,
            displayName = spec.displayName
        )
        if (!memCheck.allowed) {
            return Result.failure(IllegalStateException(memCheck.reason))
        }

        val targetCtx = when {
            profile.isLowRamCompact -> profile.maxLlmContextTokens
            profile.isModeA || isNightDeepBrief -> 8_192
            else -> 6_144
        }
        val ctxTokens = minOf(targetCtx, spec.defaultContextTokens, profile.maxLlmContextTokens)

        return withLoadingModel(
            modelId = spec.id,
            statusLabel = "Loading ${spec.displayName}…"
        ) {
            llmEngine.loadModel(
                modelId = spec.id,
                modelFile = targetFile,
                preferGpu = profile.preferGpuLlm,
                enableMtp = settings.enableMtp && profile.allowMtp,
                maxTokens = ctxTokens,
                enableAudioEncoder = profile.allowLlmAudioEncoder && (requireAudioEncoder || spec.supportsAudioEncoder)
            ).map { spec.id }
        }
    }

    private fun scheduleIdleLlmUnload(delayMs: Long) {
        idleUnloadJob?.cancel()
        idleUnloadJob = scope.launch {
            delay(delayMs)
            if (settingsRepo.getSettings().autoLoadAllModels) return@launch
            val snap = refreshTelemetry()
            if (!snap.activeProfile.keepLlmResident && llmEngine.isLoaded()) {
                residencyMutex.withLock {
                    if (llmEngine.isLoaded() && !settingsRepo.getSettings().autoLoadAllModels) {
                        llmEngine.unload()
                    }
                }
                refreshTelemetry()
                Unit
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
        val prefix = when {
            profile.isLowRamCompact -> "4GB Compact"
            profile.isModeA -> "Mode A"
            else -> "Mode B"
        }
        return "$prefix • $active"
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
        private const val MODE_B_IDLE_UNLOAD_DELAY_MS = 300_000L
        private const val AUTO_LOAD_WATCHDOG_INTERVAL_MS = 10_000L
        private const val POST_TRIM_AUTO_RELOAD_DELAY_MS = 45_000L
        private const val MIN_AUTO_LOAD_AVAIL_RAM_MB = 900L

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
