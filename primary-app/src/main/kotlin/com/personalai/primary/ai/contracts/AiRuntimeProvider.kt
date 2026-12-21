package com.personalai.primary.ai.contracts

import android.content.Context
import androidx.annotation.Keep
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.asr.AndroidOnDeviceAsrProvider
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.speaker.DiarizedSegment

@Keep
data class AiRuntimeDependencies(
    val applicationContext: Context,
    val modelRegistry: LocalModelRegistry,
    val settingsRepository: PrimarySettingsRepository,
    val androidFallbackAsrProvider: AndroidOnDeviceAsrProvider
)

@Keep
interface AiRuntimeSpeakerDiarizationBackend {
    suspend fun diarize(
        mono16kSamples: FloatArray,
        expectedSpeakerCount: Int = -1,
        clusterThreshold: Float = 0.50f
    ): Result<List<DiarizedSegment>>
}

@Keep
interface AiRuntimeSpeakerEmbeddingBackend {
    fun isLoaded(): Boolean
    suspend fun preload(): Result<Long>
    suspend fun extractEmbedding(mono16kSamples: FloatArray): Result<FloatArray>
    suspend fun unload()
}

@Keep
interface DynamicAiRuntimeProvider {
    val llmEngine: LlmEngine
    val asrEngine: AsrEngine
    val embeddingEngine: EmbeddingEngine
    val speakerDiarizationBackend: AiRuntimeSpeakerDiarizationBackend
    val speakerEmbeddingBackend: AiRuntimeSpeakerEmbeddingBackend
}

@Keep
interface DynamicAiRuntimeFactory {
    fun create(deps: AiRuntimeDependencies): DynamicAiRuntimeProvider
}
