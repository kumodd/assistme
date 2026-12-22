package com.personalai.primary.ui.screens

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personalai.primary.ai.benchmark.AiBenchmarkReport
import com.personalai.primary.ai.benchmark.AiBenchmarkRunner
import com.personalai.primary.ai.benchmark.BenchmarkRunConfig
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.ai.models.LocalModelStatus
import com.personalai.primary.ai.models.ModelCategory
import com.personalai.primary.ai.models.ModelDownloadManager
import com.personalai.primary.ai.models.ModelDownloadProgress
import com.personalai.primary.ai.models.ModelDownloadState
import com.personalai.primary.ai.models.ModelSlotSpec
import com.personalai.primary.ai.runtime.AiRuntimeInstallState
import com.personalai.primary.ai.runtime.DeviceTierManager
import com.personalai.primary.ai.runtime.DynamicAiRuntimeManager
import com.personalai.primary.ai.runtime.RuntimeResidencySnapshot
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.kiosk.KioskModeManager
import com.personalai.primary.security.PrimaryCredentialsStore
import com.personalai.primary.speaker.SpeakerEmbeddingService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class SavedBenchmarkFile(
    val file: File,
    val name: String,
    val sizeBytes: Long,
    val modifiedAtMs: Long
)

data class AiBenchmarkUiState(
    val models: List<LocalModelStatus> = emptyList(),
    val residency: RuntimeResidencySnapshot = RuntimeResidencySnapshot(),
    val sideloadDirectoryHint: String = "",
    val downloads: Map<String, ModelDownloadProgress> = emptyMap(),
    val hasHfToken: Boolean = false,
    val verifyingModelIds: Set<String> = emptySet(),
    val isImportingFile: Boolean = false,
    val isTestingModelLoad: Boolean = false,
    val loadingModelIds: Set<String> = emptySet(),
    val loadingStatusText: String? = null,
    val notice: String? = null,
    // Benchmark Harness state
    val testAudioFiles: List<File> = emptyList(),
    val selectedAudioPath: String? = null,
    val selectedAsrBackend: AsrBackendId = AsrBackendId.MAYA_TRANSCRIBE,
    val selectedLlmModelId: String = "gemma-4-e2b",
    val selectedEmbeddingBackend: EmbeddingBackendId = EmbeddingBackendId.EMBEDDING_GEMMA_2,
    val enableMtp: Boolean = true,
    val thinkingBudget: Int = 0,
    val isRunningBenchmark: Boolean = false,
    val benchmarkStageText: String = "",
    val latestReport: AiBenchmarkReport? = null,
    val savedReports: List<SavedBenchmarkFile> = emptyList(),
    val aiRuntimeState: AiRuntimeInstallState = AiRuntimeInstallState.Checking
)

@HiltViewModel
class AiBenchmarkViewModel @Inject constructor(
    private val modelRegistry: LocalModelRegistry,
    private val deviceTierManager: DeviceTierManager,
    private val downloadManager: ModelDownloadManager,
    private val credentialsStore: PrimaryCredentialsStore,
    private val benchmarkRunner: AiBenchmarkRunner,
    private val settingsRepo: PrimarySettingsRepository,
    private val asrEngine: AsrEngine,
    private val llmEngine: LlmEngine,
    private val embeddingEngine: EmbeddingEngine,
    private val speakerEmbeddingService: SpeakerEmbeddingService,
    private val aiRuntimeManager: DynamicAiRuntimeManager,
    private val kioskModeManager: KioskModeManager
) : ViewModel() {

    private val _hasHfToken = MutableStateFlow(credentialsStore.hasHuggingFaceToken())
    private val _verifyingIds = MutableStateFlow<Set<String>>(emptySet())
    private val _isImporting = MutableStateFlow(false)
    private val _isTestingLoad = MutableStateFlow(false)
    private val _notice = MutableStateFlow<String?>(null)
    private val _testAudioFiles = MutableStateFlow<List<File>>(emptyList())
    private val _selectedAudioPath = MutableStateFlow<String?>(null)
    private val _selectedAsrBackend = MutableStateFlow(AsrBackendId.MAYA_TRANSCRIBE)
    private val _selectedLlmModelId = MutableStateFlow("gemma-4-e2b")
    private val _selectedEmbeddingBackend = MutableStateFlow(EmbeddingBackendId.EMBEDDING_GEMMA_2)
    private val _enableMtp = MutableStateFlow(true)
    private val _thinkingBudget = MutableStateFlow(0)
    private val _isRunning = MutableStateFlow(false)
    private val _stageText = MutableStateFlow("")
    private val _latestReport = MutableStateFlow<AiBenchmarkReport?>(null)
    private val _savedReports = MutableStateFlow<List<SavedBenchmarkFile>>(emptyList())

    private var activeBenchmarkJob: Job? = null

    private val managerGroupFlow = combine(
        modelRegistry.models,
        deviceTierManager.snapshot,
        downloadManager.downloads,
        _hasHfToken,
        _verifyingIds,
        _isImporting,
        _isTestingLoad,
        _notice
    ) { vals ->
        @Suppress("UNCHECKED_CAST")
        ManagerGroup(
            models = vals[0] as List<LocalModelStatus>,
            residency = vals[1] as RuntimeResidencySnapshot,
            downloads = vals[2] as Map<String, ModelDownloadProgress>,
            hasHfToken = vals[3] as Boolean,
            verifyingIds = vals[4] as Set<String>,
            isImporting = vals[5] as Boolean,
            isTestingLoad = vals[6] as Boolean,
            notice = vals[7] as String?
        )
    }

    private val benchConfigFlow = combine(
        _testAudioFiles,
        _selectedAudioPath,
        _selectedAsrBackend,
        _selectedLlmModelId,
        _selectedEmbeddingBackend,
        _enableMtp,
        _thinkingBudget
    ) { vals ->
        @Suppress("UNCHECKED_CAST")
        BenchConfigGroup(
            audioFiles = vals[0] as List<File>,
            selectedAudioPath = vals[1] as String?,
            asrBackend = vals[2] as AsrBackendId,
            llmModelId = vals[3] as String,
            embeddingBackend = vals[4] as EmbeddingBackendId,
            enableMtp = vals[5] as Boolean,
            thinkingBudget = vals[6] as Int
        )
    }

    private val sharedLoadStateFlow = combine(
        deviceTierManager.loadingModelIds,
        deviceTierManager.loadingStatusText,
        deviceTierManager.isLoadingAllModels
    ) { ids, text, loadingAll -> Triple(ids, text, loadingAll) }

    private val savedAndRuntimeFlow = combine(
        _savedReports,
        aiRuntimeManager.state,
        sharedLoadStateFlow
    ) { saved, runtimeState, loadState -> Triple(saved, runtimeState, loadState) }

    val uiState: StateFlow<AiBenchmarkUiState> = combine(
        managerGroupFlow,
        benchConfigFlow,
        _isRunning,
        _stageText,
        _latestReport,
        savedAndRuntimeFlow
    ) { vals ->
        val mgr = vals[0] as ManagerGroup
        val cfg = vals[1] as BenchConfigGroup
        val running = vals[2] as Boolean
        val stage = vals[3] as String
        val report = vals[4] as AiBenchmarkReport?
        @Suppress("UNCHECKED_CAST")
        val triple = vals[5] as Triple<List<SavedBenchmarkFile>, AiRuntimeInstallState, Triple<Set<String>, String?, Boolean>>
        val loadState = triple.third
        AiBenchmarkUiState(
            models = mgr.models,
            residency = mgr.residency,
            sideloadDirectoryHint = modelRegistry.sideloadDirectoryHint(),
            downloads = mgr.downloads,
            hasHfToken = mgr.hasHfToken,
            verifyingModelIds = mgr.verifyingIds,
            isImportingFile = mgr.isImporting,
            isTestingModelLoad = mgr.isTestingLoad || loadState.third || loadState.first.isNotEmpty(),
            loadingModelIds = loadState.first,
            loadingStatusText = loadState.second,
            notice = mgr.notice,
            testAudioFiles = cfg.audioFiles,
            selectedAudioPath = cfg.selectedAudioPath,
            selectedAsrBackend = cfg.asrBackend,
            selectedLlmModelId = cfg.llmModelId,
            selectedEmbeddingBackend = cfg.embeddingBackend,
            enableMtp = cfg.enableMtp,
            thinkingBudget = cfg.thinkingBudget,
            isRunningBenchmark = running,
            benchmarkStageText = stage,
            latestReport = report,
            savedReports = triple.first,
            aiRuntimeState = triple.second
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), AiBenchmarkUiState())

    init {
        refreshAll()
        viewModelScope.launch(Dispatchers.IO) {
            val s = settingsRepo.getSettings()
            _selectedAsrBackend.value = s.asrBackendId
            _selectedEmbeddingBackend.value = s.embeddingBackendId
            _enableMtp.value = s.enableMtp
            if (s.preferredLlmModelId != "auto") {
                _selectedLlmModelId.value = s.preferredLlmModelId
            } else if (deviceTierManager.snapshot.value.activeProfile.isLowRamCompact) {
                _selectedLlmModelId.value = "qwen3-0.6b-int4"
            }
        }
        viewModelScope.launch {
            var previousStates: Map<String, ModelDownloadState> = emptyMap()
            downloadManager.downloads.collect { current ->
                for ((modelId, progress) in current) {
                    val prev = previousStates[modelId]
                    if (prev == progress.state) continue
                    val displayName = modelRegistry.getStatus(modelId)?.spec?.displayName ?: modelId
                    if (prev != null && prev.isActive && progress.state == ModelDownloadState.COMPLETED) {
                        val sizeBytes = progress.totalBytes.takeIf { it > 0L } ?: progress.bytesDownloaded
                        val sizeLabel = if (sizeBytes >= 1024L * 1024L * 1024L) {
                            "%.2f GB".format(sizeBytes / (1024.0 * 1024.0 * 1024.0))
                        } else {
                            "${(sizeBytes / (1024L * 1024L)).coerceAtLeast(1L)} MB"
                        }
                        _notice.value = "Downloaded $displayName ($sizeLabel) — tap Load to use."
                    } else if (progress.state == ModelDownloadState.FAILED) {
                        _notice.value = "Download failed ($displayName): ${progress.errorMessage ?: "check network or HF token"}"
                    }
                }
                previousStates = current.mapValues { it.value.state }
            }
        }
    }

    fun refreshAll(showNotice: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            kioskModeManager.refresh()
            modelRegistry.refresh()
            deviceTierManager.refreshTelemetry()
            val audioFiles = modelRegistry.listTestAudioFiles()
            _testAudioFiles.value = audioFiles
            if (_selectedAudioPath.value == null && audioFiles.isNotEmpty()) {
                _selectedAudioPath.value = audioFiles.first().absolutePath
            }
            refreshSavedReports()
            if (showNotice) {
                val installedCount = modelRegistry.models.value.count { it.isPresent && !it.spec.isVirtualSharedLlm }
                _notice.value = "Refreshed $installedCount installed model(s) and kiosk policy."
            }
        }
    }

    fun postNotice(message: String) {
        _notice.value = message
    }

    private fun refreshSavedReports() {
        modelRegistry.ensureDirectories()
        val files = modelRegistry.benchmarksDir.listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?.map {
                SavedBenchmarkFile(
                    file = it,
                    name = it.name,
                    sizeBytes = it.length(),
                    modifiedAtMs = it.lastModified()
                )
            }.orEmpty()
        _savedReports.value = files
    }

    fun clearNotice() { _notice.value = null }
    fun selectAudioFile(path: String?) { _selectedAudioPath.value = path }
    fun selectAsrBackend(backend: AsrBackendId) { _selectedAsrBackend.value = backend }
    fun selectLlmModel(modelId: String) { _selectedLlmModelId.value = modelId }
    fun selectEmbeddingBackend(backend: EmbeddingBackendId) { _selectedEmbeddingBackend.value = backend }
    fun setEnableMtp(enabled: Boolean) { _enableMtp.value = enabled }
    fun setThinkingBudget(budget: Int) { _thinkingBudget.value = budget }

    fun verifySha256(modelId: String, expectedHex: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            _verifyingIds.value = _verifyingIds.value + modelId
            modelRegistry.computeAndStoreSha256(modelId, expectedHex)
                .onSuccess { hash ->
                    _notice.value = "SHA-256 [$modelId]: ${hash.take(16)}..."
                }
                .onFailure { err ->
                    _notice.value = "SHA-256 failed [$modelId]: ${err.message}"
                }
            _verifyingIds.value = _verifyingIds.value - modelId
        }
    }

    fun importModelFile(slot: ModelSlotSpec, uri: Uri) {
        kioskModeManager.refresh()
        if (!kioskModeManager.canLaunchExternalIntent()) {
            _notice.value = "Local file import blocked by Kiosk Mode. Enable Allow External Intents in Kiosk Admin Maintenance."
            return
        }
        if (_isImporting.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isImporting.value = true
            _notice.value = "Importing ${slot.displayName}..."
            modelRegistry.importModelFileFromUri(slot, uri)
                .onSuccess { dest ->
                    deviceTierManager.refreshTelemetry()
                    _notice.value = "Imported ${dest.name} (${dest.length() / (1024 * 1024)} MB)"
                }
                .onFailure { err ->
                    _notice.value = "Import failed: ${err.message}"
                }
            _isImporting.value = false
        }
    }

    fun importTestAudio(uri: Uri) {
        if (_isImporting.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isImporting.value = true
            modelRegistry.importTestAudioFromUri(uri)
                .onSuccess { dest ->
                    _testAudioFiles.value = modelRegistry.listTestAudioFiles()
                    _selectedAudioPath.value = dest.absolutePath
                    _notice.value = "Imported test audio: ${dest.name}"
                }
                .onFailure { err ->
                    _notice.value = "Audio import failed: ${err.message}"
                }
            _isImporting.value = false
        }
    }

    fun testLoadModel(status: LocalModelStatus) {
        if (_isTestingLoad.value) return
        if (status.resolvedFile == null) {
            _notice.value = "Model ${status.spec.displayName} is not installed yet."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _isTestingLoad.value = true
            try {
                if (status.spec.category == ModelCategory.SPEAKER &&
                    status.spec.id != SpeakerEmbeddingService.EMBEDDING_MODEL_ID
                ) {
                    _notice.value = "${status.spec.displayName} is ready for on-demand meeting diarization."
                } else {
                    deviceTierManager.loadSpecificModelSafely(
                        status = status,
                        enableMtpOverride = _enableMtp.value
                    ).onSuccess { ms ->
                        _notice.value = "Loaded ${status.spec.displayName} in ${ms}ms"
                    }.onFailure { err ->
                        _notice.value = "Cannot load ${status.spec.displayName}: ${err.message}"
                    }
                }
            } finally {
                _isTestingLoad.value = false
            }
        }
    }

    fun unloadTransientModels() {
        viewModelScope.launch(Dispatchers.IO) {
            deviceTierManager.releaseTransientModelsImmediately("Manual unload in Model Manager")
            _notice.value = "Unloaded transient LLM & embedding models."
        }
    }

    fun unloadSpecificModel(status: LocalModelStatus) {
        if (_isTestingLoad.value || status.spec.id in deviceTierManager.loadingModelIds.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isTestingLoad.value = true
            try {
                deviceTierManager.unloadSpecificModelSafely(status)
                    .onSuccess {
                        val autoHint = if (settingsRepo.getSettings().autoLoadAllModels) {
                            " Auto-Load may reload it."
                        } else ""
                        _notice.value = "Unloaded ${status.spec.displayName} from RAM.$autoHint"
                    }
                    .onFailure { err ->
                        _notice.value = "Failed unloading ${status.spec.displayName}: ${err.message}"
                    }
            } finally {
                _isTestingLoad.value = false
            }
        }
    }

    fun deleteModel(status: LocalModelStatus) {
        kioskModeManager.refresh()
        if (!kioskModeManager.canPerformDestructiveAction()) {
            _notice.value = "Delete blocked by Kiosk Mode. Open Kiosk Admin (7-tap version in Settings) → enable Allow Destructive Actions."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            when (status.spec.category) {
                ModelCategory.LLM -> if (llmEngine.activeModelId().equals(status.spec.id, ignoreCase = true)) llmEngine.unload()
                ModelCategory.ASR -> if (asrEngine.activeBackendId()?.wireId == status.spec.id) asrEngine.unloadStandbyBackends(except = null)
                ModelCategory.EMBEDDINGS -> if (embeddingEngine.activeBackendId.wireId == status.spec.id) embeddingEngine.unload()
                ModelCategory.SPEAKER -> speakerEmbeddingService.unload()
            }
            modelRegistry.deleteModel(status.spec.id)
                .onSuccess {
                    deviceTierManager.refreshTelemetry()
                    val mb = status.sizeBytes / (1024L * 1024L)
                    _notice.value = if (mb > 0L) {
                        "Deleted ${status.spec.displayName} (~${mb} MB freed)."
                    } else {
                        "Deleted ${status.spec.displayName} from storage."
                    }
                }
                .onFailure { err ->
                    _notice.value = "Delete failed: ${err.message}"
                }
        }
    }

    fun installAiRuntime() = aiRuntimeManager.installOnDemand()

    fun cancelAiRuntimeInstall() = aiRuntimeManager.cancelDownload()

    fun launchAiRuntimeConfirmation(
        activity: android.app.Activity?,
        launcher: androidx.activity.result.ActivityResultLauncher<androidx.activity.result.IntentSenderRequest>
    ) = aiRuntimeManager.launchConfirmation(activity, launcher)

    fun downloadModel(modelId: String, customUrl: String? = null, forceRedownload: Boolean = false) {
        kioskModeManager.refresh()
        if (!kioskModeManager.canDownloadModels()) {
            _notice.value = "Download blocked by Kiosk Mode. Open Kiosk Admin (7-tap version in Settings) → enable Maintenance & Allow Model Downloads."
            return
        }
        aiRuntimeManager.installOnDemand()
        downloadManager.enqueueDownload(modelId, customUrlOverride = customUrl, forceRedownload = forceRedownload)
            .onSuccess { msg -> _notice.value = msg }
            .onFailure { err -> _notice.value = "Download error: ${err.message}" }
    }

    fun downloadRecommendedPack() {
        kioskModeManager.refresh()
        if (!kioskModeManager.canDownloadModels()) {
            _notice.value = "Starter Pack download blocked by Kiosk Mode. Enable Allow Model Downloads in Kiosk Admin Maintenance."
            return
        }
        aiRuntimeManager.installOnDemand()
        val snap = deviceTierManager.snapshot.value
        val count = downloadManager.enqueueRecommendedPack(
            isTier2 = snap.activeProfile.isModeA,
            detectedRamGb = snap.detectedRamGb
        )
        _notice.value = if (count > 0) {
            "Queued $count recommended model(s) for one-time HTTPS download."
        } else {
            "Recommended pack models are already installed or downloading."
        }
    }

    fun downloadAllMissing() {
        kioskModeManager.refresh()
        if (!kioskModeManager.canDownloadModels()) {
            _notice.value = "Downloads blocked by Kiosk Mode. Enable Allow Model Downloads in Kiosk Admin Maintenance."
            return
        }
        aiRuntimeManager.installOnDemand()
        val count = downloadManager.enqueueDownloadAllMissing(includeGated = credentialsStore.hasHuggingFaceToken())
        _notice.value = if (count > 0) {
            "Queued $count missing model(s) for one-time HTTPS download."
        } else {
            "All unlocked models are already installed or queued."
        }
    }

    fun cancelDownload(modelId: String) {
        downloadManager.cancelDownload(modelId)
        val displayName = modelRegistry.getStatus(modelId)?.spec?.displayName ?: modelId
        _notice.value = "Cancelled download: $displayName."
    }

    fun cancelAllDownloads() {
        val active = downloadManager.downloads.value.values.count { it.state.isActive }
        downloadManager.cancelAllDownloads()
        if (active > 0) {
            _notice.value = "Cancelled $active active download(s)."
        }
    }

    fun saveHuggingFaceToken(rawToken: String) {
        val clean = rawToken.trim().takeIf { it.isNotEmpty() }
        credentialsStore.setHuggingFaceToken(clean)
        _hasHfToken.value = credentialsStore.hasHuggingFaceToken()
        _notice.value = if (clean != null) "Saved Hugging Face token (encrypted)." else "Cleared Hugging Face token."
    }

    fun runBenchmark() {
        if (_isRunning.value) return
        val path = _selectedAudioPath.value
        val displayName = path?.let { File(it).name } ?: "Synthetic 4s Fallback (No .wav selected)"
        val cfg = BenchmarkRunConfig(
            audioFilePath = path,
            audioDisplayName = displayName,
            asrBackendId = _selectedAsrBackend.value.wireId,
            llmModelId = _selectedLlmModelId.value,
            embeddingBackendId = _selectedEmbeddingBackend.value.wireId,
            enableMtp = _enableMtp.value,
            thinkingTokenBudget = _thinkingBudget.value
        )
        activeBenchmarkJob = viewModelScope.launch(Dispatchers.IO) {
            _isRunning.value = true
            _stageText.value = "Starting benchmark matrix..."
            benchmarkRunner.runBenchmark(cfg) { stage ->
                _stageText.value = stage
            }.onSuccess { report ->
                _latestReport.value = report
                _stageText.value = "Saved JSON & CSV reports (Peak PSS: ${report.system.peakTotalPssMb} MB)"
                refreshSavedReports()
            }.onFailure { err ->
                _stageText.value = "Benchmark failed: ${err.message}"
                _notice.value = "Benchmark failed: ${err.message}"
            }
            _isRunning.value = false
        }
    }

    fun stopBenchmark() {
        activeBenchmarkJob?.cancel()
        llmEngine.cancelActiveGeneration()
        _isRunning.value = false
        _stageText.value = "Cancelled benchmark run."
    }

    fun deleteReport(file: File) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { file.delete() }
            refreshSavedReports()
        }
    }

    fun buildAdbPushCommandBlock(): String {
        val base = modelRegistry.sideloadDirectoryHint()
        return buildString {
            appendLine("adb shell mkdir -p $base/llm $base/asr $base/embeddings $base/test_audio")
            appendLine("# Primary 12GB LLM + E4B Night Brief:")
            appendLine("adb push gemma-4-E2B-it.litertlm $base/llm/gemma-4-E2B-it.litertlm")
            appendLine("adb push gemma-4-E4B-it.litertlm $base/llm/gemma-4-E4B-it.litertlm")
            appendLine("# Whisper / Maya / IndicConformer ASR + Embeddings:")
            appendLine("adb push whisper-large-v3-turbo-q4_k_m.bin $base/asr/whisper-large-v3-turbo.bin")
            appendLine("adb push embeddinggemma-2-740m.litertlm $base/embeddings/embeddinggemma-2-740m.litertlm")
        }.trim()
    }

    private data class ManagerGroup(
        val models: List<LocalModelStatus>,
        val residency: RuntimeResidencySnapshot,
        val downloads: Map<String, ModelDownloadProgress>,
        val hasHfToken: Boolean,
        val verifyingIds: Set<String>,
        val isImporting: Boolean,
        val isTestingLoad: Boolean,
        val notice: String?
    )

    private data class BenchConfigGroup(
        val audioFiles: List<File>,
        val selectedAudioPath: String?,
        val asrBackend: AsrBackendId,
        val llmModelId: String,
        val embeddingBackend: EmbeddingBackendId,
        val enableMtp: Boolean,
        val thinkingBudget: Int
    )
}
