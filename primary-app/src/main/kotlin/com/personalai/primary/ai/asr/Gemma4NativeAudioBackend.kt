package com.personalai.primary.ai.asr

import android.os.SystemClock
import com.personalai.primary.ai.contracts.AsrAccelerator
import com.personalai.primary.ai.contracts.AsrBackend
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngineRequest
import com.personalai.primary.ai.contracts.AsrEngineResult
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.contracts.TimedTranscriptSegment
import com.personalai.primary.asr.LanguageDetector
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Zero-extra-RAM ASR experiment routing audio chunks directly to the already-loaded
 * Gemma 4 E2B / E4B LiteRT-LM audio encoder.
 */
@Singleton
class Gemma4NativeAudioBackend @Inject constructor(
    private val llmEngine: LlmEngine
) : AsrBackend {

    override val id: AsrBackendId = AsrBackendId.GEMMA4_NATIVE_AUDIO
    override val displayName: String = "Gemma 4 Native Audio"

    override fun isLoaded(): Boolean {
        val active = llmEngine.activeModelId()?.lowercase().orEmpty()
        return llmEngine.isLoaded() && active.contains("gemma-4")
    }

    override fun loadedModelId(): String? = llmEngine.activeModelId()

    override suspend fun load(
        modelDirOrFile: File,
        threads: Int,
        accelerator: AsrAccelerator
    ): Result<Long> {
        if (isLoaded()) return Result.success(0L)
        val modelId = if (modelDirOrFile.name.contains("E4B", ignoreCase = true)) "gemma-4-e4b" else "gemma-4-e2b"
        return llmEngine.loadModel(
            modelId = modelId,
            modelFile = modelDirOrFile,
            preferGpu = true,
            enableMtp = true,
            maxTokens = 4_096,
            enableAudioEncoder = true
        )
    }

    override suspend fun unload() {
        // Shared with LlmEngine; do not close the primary LLM here unless DeviceTierManager explicitly unloads LLM.
    }

    override suspend fun transcribe(
        request: AsrEngineRequest,
        onPartial: ((String) -> Unit)?
    ): Result<AsrEngineResult> {
        val pcm = WavAudioUtils.decodeWavToMono16k(request.wavBytes, request.sampleRateHz)
        val t0 = SystemClock.elapsedRealtime()
        return llmEngine.transcribeAudio(
            wavBytes = request.wavBytes,
            languageMode = request.languageMode,
            scriptMode = request.scriptMode
        ).map { rawText ->
            val inferenceMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
            val clean = rawText.trim()
            onPartial?.invoke(clean)
            val lang = LanguageDetector.normalizeAndRefine(request.languageMode.isoHint, clean)
            val activeModel = llmEngine.activeModelId() ?: "gemma-4"
            AsrEngineResult(
                text = clean,
                segments = if (clean.isNotEmpty()) listOf(TimedTranscriptSegment(0L, pcm.durationMs, clean)) else emptyList(),
                detectedLanguage = lang,
                scriptMetadata = WavAudioUtils.classifyScript(clean),
                confidence = if (clean.isNotEmpty()) 0.91f else 0.0f,
                backendId = id,
                modelId = activeModel,
                providerLabel = "Gemma 4 Audio • $activeModel",
                inferenceMs = inferenceMs,
                audioDurationMs = pcm.durationMs,
                rtf = inferenceMs.toFloat() / pcm.durationMs.coerceAtLeast(1L).toFloat()
            )
        }
    }
}
