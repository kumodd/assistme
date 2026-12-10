package com.personalai.primary.ai.contracts

import com.personalai.primary.asr.AsrLanguageMode
import java.io.File

enum class AsrBackendId(
    val wireId: String,
    val displayName: String,
    val subtitle: String
) {
    MAYA_TRANSCRIBE(
        wireId = "maya_transcribe",
        displayName = "Maya Transcribe (Qwen3-ASR 0.6B)",
        subtitle = "Primary Hinglish mixed-script Devanagari + Latin via ONNX/sherpa-onnx"
    ),
    WHISPER_TURBO(
        wireId = "whisper_turbo",
        displayName = "Whisper Large v3 Turbo",
        subtitle = "High-accuracy multilingual fallback (Q5_0 / Q4_K_M / Q8_0 GGUF or ONNX)"
    ),
    WHISPER_SMALL(
        wireId = "whisper_small",
        displayName = "Whisper Small (Q5_1)",
        subtitle = "Compact ~181 MB multilingual Whisper — fast English/Hindi/Hinglish on CPU"
    ),
    WHISPER_BASE(
        wireId = "whisper_base",
        displayName = "Whisper Base (Q5_1)",
        subtitle = "Lightweight ~57 MB multilingual Whisper balancing speed & battery"
    ),
    WHISPER_TINY(
        wireId = "whisper_tiny",
        displayName = "Whisper Tiny (Q5_1)",
        subtitle = "Ultra-fast ~31 MB multilingual Whisper for instant low-RAM transcription"
    ),
    INDIC_CONFORMER(
        wireId = "indic_conformer",
        displayName = "IndicConformer (AI4Bharat)",
        subtitle = "Ultra-low battery Hindi 120M / Multilingual 600M via sherpa-onnx"
    ),
    GEMMA4_NATIVE_AUDIO(
        wireId = "gemma4_native_audio",
        displayName = "Gemma 4 Native Audio",
        subtitle = "Zero-extra-RAM multimodal audio path via resident LiteRT-LM"
    ),
    ANDROID_ON_DEVICE_FALLBACK(
        wireId = "android_soda",
        displayName = "Android On-Device Speech (Fallback)",
        subtitle = "System offline SpeechRecognizer when local weights aren't pushed"
    );

    companion object {
        val LOCAL_PRIORITY_ORDER: List<AsrBackendId> by lazy {
            listOf(
                MAYA_TRANSCRIBE,
                WHISPER_TURBO,
                WHISPER_SMALL,
                WHISPER_BASE,
                WHISPER_TINY,
                INDIC_CONFORMER,
                GEMMA4_NATIVE_AUDIO
            )
        }

        fun fromWireId(raw: String?): AsrBackendId {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull {
                it.wireId.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
            } ?: MAYA_TRANSCRIBE
        }
    }
}

enum class AsrScriptMode(val displayName: String, val wireValue: String) {
    CANONICAL("Canonical", "CANONICAL"),
    ROMAN("Roman Hinglish", "ROMAN"),
    DEVANAGARI("Devanagari", "DEVANAGARI"),
    BOTH("Mixed (Devanagari + Latin)", "BOTH");

    companion object {
        fun fromWire(raw: String?): AsrScriptMode {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.wireValue.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
            } ?: CANONICAL
        }
    }
}

enum class AsrAccelerator {
    CPU_4_THREADS,
    QNN_NPU,
    SHARED_LLM_ENGINE
}

enum class TranscriptScriptMetadata {
    LATIN,
    DEVANAGARI,
    MIXED_HINGLISH,
    UNKNOWN
}

data class TimedTranscriptSegment(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

data class AsrEngineRequest(
    val segmentId: String,
    val wavBytes: ByteArray,
    val sampleRateHz: Int = 16_000,
    val languageMode: AsrLanguageMode = AsrLanguageMode.HINGLISH,
    val scriptMode: AsrScriptMode = AsrScriptMode.CANONICAL,
    val backendOverride: AsrBackendId? = null,
    val modelOverride: String? = null
)

data class AsrEngineResult(
    val text: String,
    val segments: List<TimedTranscriptSegment>,
    val detectedLanguage: String,
    val scriptMetadata: TranscriptScriptMetadata,
    val confidence: Float,
    val backendId: AsrBackendId,
    val modelId: String,
    val providerLabel: String,
    val inferenceMs: Long,
    val audioDurationMs: Long,
    val rtf: Float
)

interface AsrBackend {
    val id: AsrBackendId
    val displayName: String

    fun isLoaded(): Boolean
    fun loadedModelId(): String?

    suspend fun load(
        modelDirOrFile: File,
        threads: Int = 4,
        accelerator: AsrAccelerator = AsrAccelerator.CPU_4_THREADS
    ): Result<Long>

    suspend fun unload()

    suspend fun transcribe(
        request: AsrEngineRequest,
        onPartial: ((String) -> Unit)? = null
    ): Result<AsrEngineResult>
}

interface AsrEngine {
    suspend fun transcribe(
        request: AsrEngineRequest,
        onPartial: ((String) -> Unit)? = null
    ): Result<AsrEngineResult>

    suspend fun preloadBackend(backendId: AsrBackendId): Result<Long>
    suspend fun unloadStandbyBackends(except: AsrBackendId? = null)
    fun activeBackendId(): AsrBackendId?
    fun activeBackendLoaded(): Boolean
}
