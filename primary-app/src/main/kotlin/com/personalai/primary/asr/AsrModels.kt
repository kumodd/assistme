package com.personalai.primary.asr

import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrScriptMode

enum class AsrLanguageMode(val displayName: String, val isoHint: String?) {
    AUTO("Auto Detect", null),
    HINGLISH("Hinglish (EN + HI)", "en,hi"),
    ENGLISH("English", "en"),
    HINDI("Hindi", "hi")
}

data class AsrRequest(
    val segmentId: String,
    val wavBytes: ByteArray,
    val languageMode: AsrLanguageMode,
    val backendId: AsrBackendId = AsrBackendId.MAYA_TRANSCRIBE,
    val scriptMode: AsrScriptMode = AsrScriptMode.CANONICAL,
    val modelOverride: String? = null
)

data class AsrResult(
    val text: String,
    val detectedLanguage: String,
    val confidence: Float,
    val providerName: String,
    val speakerLabel: String? = null
)

interface AsrProvider {
    suspend fun transcribe(request: AsrRequest): Result<AsrResult>
}
