package com.personalai.primary.speaker

import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.ai.runtime.DynamicAiRuntimeBridge
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Base-module facade for 3D-Speaker Cam++ voiceprint extraction.
 * Delegates native sherpa-onnx execution to `:ai_runtime` when installed.
 */
@Singleton
class SpeakerEmbeddingService @Inject constructor(
    private val modelRegistry: LocalModelRegistry,
    private val bridge: DynamicAiRuntimeBridge
) {
    fun isModelInstalled(): Boolean =
        modelRegistry.resolveModelFile(EMBEDDING_MODEL_ID)?.isFile == true

    fun isLoaded(): Boolean =
        bridge.getProviderOrNull()?.speakerEmbeddingBackend?.isLoaded() == true

    suspend fun preload(): Result<Long> {
        val backend = bridge.getProviderOrNull()?.speakerEmbeddingBackend
            ?: return Result.failure(bridge.requireInstallError("speaker voiceprint extraction"))
        return backend.preload()
    }

    suspend fun extractEmbedding(mono16kSamples: FloatArray): Result<FloatArray> {
        val backend = bridge.getProviderOrNull()?.speakerEmbeddingBackend
            ?: return Result.failure(bridge.requireInstallError("speaker voiceprint extraction"))
        return backend.extractEmbedding(mono16kSamples)
    }

    suspend fun unload() {
        bridge.getProviderOrNull()?.speakerEmbeddingBackend?.unload()
    }

    companion object {
        const val EMBEDDING_MODEL_ID = "speaker-embed-campplus-en"
        const val SAMPLE_RATE_HZ = 16_000
    }
}
