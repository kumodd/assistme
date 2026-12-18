package com.personalai.primary.ai.runtime

import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.memory.LocalSemanticEmbedder
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DynamicEmbeddingEngine @Inject constructor(
    private val bridge: DynamicAiRuntimeBridge
) : EmbeddingEngine {

    private fun delegateOrNull(): EmbeddingEngine? = bridge.getProviderOrNull()?.embeddingEngine

    override val activeBackendId: EmbeddingBackendId
        get() = delegateOrNull()?.activeBackendId ?: EmbeddingBackendId.LOCAL_HASH_FALLBACK

    override val activeModelId: String
        get() = delegateOrNull()?.activeModelId ?: EmbeddingBackendId.LOCAL_HASH_FALLBACK.wireId

    override val dimensions: Int
        get() = delegateOrNull()?.dimensions ?: LocalSemanticEmbedder.DIMENSIONS

    override fun isLoaded(): Boolean = delegateOrNull()?.isLoaded() ?: true

    override suspend fun load(backendId: EmbeddingBackendId, modelPath: File?): Result<Long> {
        val delegate = delegateOrNull()
        if (delegate != null) return delegate.load(backendId, modelPath)
        return if (backendId == EmbeddingBackendId.LOCAL_HASH_FALLBACK) {
            Result.success(0L)
        } else {
            Result.failure(bridge.requireInstallError(backendId.displayName))
        }
    }

    override suspend fun unload() {
        delegateOrNull()?.unload()
    }

    override suspend fun embedDocument(text: String): Result<FloatArray> {
        val delegate = delegateOrNull()
        return delegate?.embedDocument(text) ?: Result.success(LocalSemanticEmbedder.embed(text))
    }

    override suspend fun embedQuery(text: String): Result<FloatArray> {
        val delegate = delegateOrNull()
        return delegate?.embedQuery(text) ?: Result.success(LocalSemanticEmbedder.embed(text))
    }

    override suspend fun embedBatch(texts: List<String>, isQuery: Boolean): Result<List<FloatArray>> {
        val delegate = delegateOrNull()
        return delegate?.embedBatch(texts, isQuery)
            ?: Result.success(texts.map { LocalSemanticEmbedder.embed(it) })
    }
}
