package com.personalai.primary.ai.asr

import android.os.SystemClock
import com.personalai.primary.ai.contracts.AsrAccelerator
import com.personalai.primary.ai.contracts.AsrBackend
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.AsrEngineRequest
import com.personalai.primary.ai.contracts.AsrEngineResult
import com.personalai.primary.ai.contracts.TimedTranscriptSegment
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.asr.AndroidOnDeviceAsrProvider
import com.personalai.primary.asr.AsrRequest
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pluggable in-app ASR orchestrator routing audio chunks across:
 * 1. Maya Transcribe (Qwen3-ASR-0.6B via sherpa-onnx, CPU 4T / QNN)
 * 2. Whisper Large v3 Turbo (whisper.cpp GGUF/bin or sherpa-onnx, CPU 4T)
 * 3. IndicConformer (AI4Bharat 120M/600M via sherpa-onnx, CPU 4T / QNN)
 * 4. Gemma 4 Native Audio (Zero-Extra-RAM shared LiteRT-LM encoder)
 * 5. Android On-Device Speech (optional system fallback when weights aren't sideloaded)
 */
@Singleton
class AsrRuntimeEngine @Inject constructor(
    private val modelRegistry: LocalModelRegistry,
    private val settingsRepo: PrimarySettingsRepository,
    private val mayaBackend: MayaTranscribeBackend,
    private val whisperBackend: WhisperTurboBackend,
    private val indicConformerBackend: IndicConformerBackend,
    private val gemma4NativeAudioBackend: Gemma4NativeAudioBackend,
    private val androidFallbackProvider: AndroidOnDeviceAsrProvider
) : AsrEngine {

    private val switchMutex = Mutex()

    @Volatile
    private var currentBackendId: AsrBackendId? = null

    private fun backendFor(id: AsrBackendId): AsrBackend? = when (id) {
        AsrBackendId.MAYA_TRANSCRIBE -> mayaBackend
        AsrBackendId.WHISPER_TURBO,
        AsrBackendId.WHISPER_SMALL,
        AsrBackendId.WHISPER_BASE,
        AsrBackendId.WHISPER_TINY -> whisperBackend
        AsrBackendId.INDIC_CONFORMER -> indicConformerBackend
        AsrBackendId.GEMMA4_NATIVE_AUDIO -> gemma4NativeAudioBackend
        AsrBackendId.ANDROID_ON_DEVICE_FALLBACK -> null
    }

    override fun activeBackendId(): AsrBackendId? = currentBackendId

    override fun activeBackendLoaded(): Boolean {
        val id = currentBackendId ?: return false
        return when (id) {
            AsrBackendId.ANDROID_ON_DEVICE_FALLBACK -> true
            else -> backendFor(id)?.isLoaded() == true
        }
    }

    override suspend fun preloadBackend(backendId: AsrBackendId): Result<Long> = switchMutex.withLock {
        if (backendId == AsrBackendId.ANDROID_ON_DEVICE_FALLBACK) {
            currentBackendId = backendId
            return@withLock Result.success(0L)
        }
        val backend = backendFor(backendId)
            ?: return@withLock Result.failure(IllegalArgumentException("Unsupported ASR backend: $backendId"))
        val modelTarget = modelRegistry.resolveModelFile(backendId.wireId)
            ?: return@withLock Result.failure(
                IllegalStateException(
                    "Model missing for ${backendId.displayName}. Push weights to models/asr/${backendId.wireId}/ or select Android On-Device fallback."
                )
            )

        // Evict other standalone ASR backends so RAM stays tightly bounded (Mode B < 3.8GB PSS).
        unloadStandbyLocked(except = backendId)

        val accelerator = if (WavAudioUtils.resolveQnnBackendLibIfAvailable() != null &&
            (backendId == AsrBackendId.MAYA_TRANSCRIBE || backendId == AsrBackendId.INDIC_CONFORMER)
        ) {
            AsrAccelerator.QNN_NPU
        } else {
            AsrAccelerator.CPU_4_THREADS
        }

        if (backend === whisperBackend) {
            whisperBackend.setActiveVariant(backendId)
        }

        val res = backend.load(modelTarget, threads = 4, accelerator = accelerator)
        if (res.isSuccess) {
            currentBackendId = backendId
        }
        res
    }

    override suspend fun unloadStandbyBackends(except: AsrBackendId?) = switchMutex.withLock {
        unloadStandbyLocked(except)
    }

    private suspend fun unloadStandbyLocked(except: AsrBackendId?) {
        val exceptBackend = except?.let { backendFor(it) }
        val standbys = listOf(mayaBackend, whisperBackend, indicConformerBackend)
        for (b in standbys) {
            if (b !== exceptBackend && b.isLoaded()) {
                b.unload()
            }
        }
        if (except == null) {
            currentBackendId = null
        }
    }

    suspend fun resolveAvailableBackend(preferred: AsrBackendId): AsrBackendId? {
        if (preferred == AsrBackendId.ANDROID_ON_DEVICE_FALLBACK) return preferred
        if (modelRegistry.resolveModelFile(preferred.wireId) != null) return preferred
        val resolved = AsrBackendId.LOCAL_PRIORITY_ORDER.firstOrNull {
            modelRegistry.resolveModelFile(it.wireId) != null
        }
        if (resolved != null && resolved != preferred) {
            settingsRepo.setAsrBackendId(resolved)
        }
        return resolved
    }

    override suspend fun transcribe(
        request: AsrEngineRequest,
        onPartial: ((String) -> Unit)?
    ): Result<AsrEngineResult> {
        val settings = settingsRepo.getSettings()
        val chosenId = request.backendOverride
            ?: resolveAvailableBackend(settings.asrBackendId)
            ?: return Result.failure(
                IllegalStateException(
                    "No local ASR model installed. Open Models → ASR to download Whisper Small/Base/Tiny, or select Android On-Device fallback."
                )
            )

        if (chosenId == AsrBackendId.ANDROID_ON_DEVICE_FALLBACK) {
            return transcribeViaAndroidFallback(request, onPartial)
        }

        val backend = backendFor(chosenId)
            ?: return transcribeViaAndroidFallback(request, onPartial)

        if (!backend.isLoaded() || currentBackendId != chosenId) {
            val loadRes = preloadBackend(chosenId)
            if (loadRes.isFailure) {
                return Result.failure(loadRes.exceptionOrNull()!!)
            }
        }
        currentBackendId = chosenId
        return backend.transcribe(request, onPartial)
    }

    private suspend fun transcribeViaAndroidFallback(
        request: AsrEngineRequest,
        onPartial: ((String) -> Unit)?
    ): Result<AsrEngineResult> {
        val pcm = WavAudioUtils.decodeWavToMono16k(request.wavBytes, request.sampleRateHz)
        val t0 = SystemClock.elapsedRealtime()
        return androidFallbackProvider.transcribe(
            AsrRequest(
                segmentId = request.segmentId,
                wavBytes = request.wavBytes,
                languageMode = request.languageMode
            )
        ).map { legacy ->
            val inferenceMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
            val clean = legacy.text.trim()
            onPartial?.invoke(clean)
            AsrEngineResult(
                text = clean,
                segments = if (clean.isNotEmpty()) listOf(TimedTranscriptSegment(0L, pcm.durationMs, clean)) else emptyList(),
                detectedLanguage = legacy.detectedLanguage,
                scriptMetadata = WavAudioUtils.classifyScript(clean),
                confidence = legacy.confidence,
                backendId = AsrBackendId.ANDROID_ON_DEVICE_FALLBACK,
                modelId = "android-soda",
                providerLabel = legacy.providerName,
                inferenceMs = inferenceMs,
                audioDurationMs = pcm.durationMs,
                rtf = inferenceMs.toFloat() / pcm.durationMs.coerceAtLeast(1L).toFloat()
            )
        }
    }
}
