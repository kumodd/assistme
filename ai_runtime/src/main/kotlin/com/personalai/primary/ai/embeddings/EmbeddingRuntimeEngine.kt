package com.personalai.primary.ai.embeddings

import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.memory.LocalSemanticEmbedder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Unified local embedding engine coordinating:
 * 1. `EmbeddingGemma 2 (740M)` via LiteRT-LM (primary)
 * 2. `Multilingual-E5-Small` via ONNX Runtime (benchmark alternative)
 * 3. `LocalSemanticEmbedder` 256-dim hash encoder (zero-download deterministic fallback)
 */
class EmbeddingRuntimeEngine(
    private val modelRegistry: LocalModelRegistry,
    private val settingsRepo: PrimarySettingsRepository,
    private val liteRtEmbedder: LiteRtEmbeddingEngine,
    private val onnxE5Embedder: OnnxMultilingualE5EmbeddingEngine,
    private val allowImplicitAutoLoad: () -> Boolean = { true }
) : EmbeddingEngine {

    private val mutex = Mutex()

    @Volatile
    private var currentBackend: EmbeddingBackendId = EmbeddingBackendId.LOCAL_HASH_FALLBACK

    override val activeBackendId: EmbeddingBackendId
        get() = when {
            liteRtEmbedder.isLoaded() -> EmbeddingBackendId.EMBEDDING_GEMMA_2
            onnxE5Embedder.isLoaded() -> EmbeddingBackendId.MULTILINGUAL_E5_SMALL
            else -> currentBackend
        }

    override val activeModelId: String
        get() = activeBackendId.wireId

    override val dimensions: Int
        get() = when (activeBackendId) {
            EmbeddingBackendId.EMBEDDING_GEMMA_2 -> liteRtEmbedder.dimensions
            EmbeddingBackendId.MULTILINGUAL_E5_SMALL -> onnxE5Embedder.dimensions
            EmbeddingBackendId.LOCAL_HASH_FALLBACK -> LocalSemanticEmbedder.DIMENSIONS
        }

    override fun isLoaded(): Boolean = when (activeBackendId) {
        EmbeddingBackendId.EMBEDDING_GEMMA_2 -> liteRtEmbedder.isLoaded()
        EmbeddingBackendId.MULTILINGUAL_E5_SMALL -> onnxE5Embedder.isLoaded()
        EmbeddingBackendId.LOCAL_HASH_FALLBACK -> true
    }

    override suspend fun load(
        backendId: EmbeddingBackendId,
        modelPath: File?
    ): Result<Long> = mutex.withLock {
        when (backendId) {
            EmbeddingBackendId.LOCAL_HASH_FALLBACK -> {
                liteRtEmbedder.unload()
                onnxE5Embedder.unload()
                currentBackend = EmbeddingBackendId.LOCAL_HASH_FALLBACK
                Result.success(0L)
            }
            EmbeddingBackendId.EMBEDDING_GEMMA_2 -> {
                onnxE5Embedder.unload()
                val file = modelPath ?: modelRegistry.resolveModelFile(EmbeddingBackendId.EMBEDDING_GEMMA_2.wireId)
                    ?: return@withLock Result.failure(
                        IllegalStateException("EmbeddingGemma 2 missing in models/embeddings/embeddinggemma-2-740m-litert-lm.litertlm")
                    )
                liteRtEmbedder.load(file).onSuccess {
                    currentBackend = EmbeddingBackendId.EMBEDDING_GEMMA_2
                }
            }
            EmbeddingBackendId.MULTILINGUAL_E5_SMALL -> {
                liteRtEmbedder.unload()
                val dir = modelPath ?: modelRegistry.resolveModelFile(EmbeddingBackendId.MULTILINGUAL_E5_SMALL.wireId)
                    ?: return@withLock Result.failure(
                        IllegalStateException("multilingual-e5-small missing in models/embeddings/multilingual-e5-small/")
                    )
                onnxE5Embedder.load(dir).onSuccess {
                    currentBackend = EmbeddingBackendId.MULTILINGUAL_E5_SMALL
                }
            }
        }
    }

    override suspend fun unload() = mutex.withLock {
        liteRtEmbedder.unload()
        onnxE5Embedder.unload()
        currentBackend = EmbeddingBackendId.LOCAL_HASH_FALLBACK
    }

    override suspend fun embedDocument(text: String): Result<FloatArray> {
        return embedSingle(text, isQuery = false)
    }

    override suspend fun embedQuery(text: String): Result<FloatArray> {
        return embedSingle(text, isQuery = true)
    }

    override suspend fun embedBatch(texts: List<String>, isQuery: Boolean): Result<List<FloatArray>> {
        if (texts.isEmpty()) return Result.success(emptyList())
        ensureConfiguredBackendReadyIfAvailable()
        return when (activeBackendId) {
            EmbeddingBackendId.EMBEDDING_GEMMA_2 -> liteRtEmbedder.embedBatch(texts, isQuery)
            EmbeddingBackendId.MULTILINGUAL_E5_SMALL -> runCatching {
                texts.map { onnxE5Embedder.embed(it, isQuery).getOrThrow() }
            }
            EmbeddingBackendId.LOCAL_HASH_FALLBACK -> Result.success(texts.map { LocalSemanticEmbedder.embed(it) })
        }.recoverCatching {
            texts.map { LocalSemanticEmbedder.embed(it) }
        }
    }

    private suspend fun embedSingle(text: String, isQuery: Boolean): Result<FloatArray> {
        ensureConfiguredBackendReadyIfAvailable()
        return when (activeBackendId) {
            EmbeddingBackendId.EMBEDDING_GEMMA_2 -> liteRtEmbedder.embed(text, isQuery)
            EmbeddingBackendId.MULTILINGUAL_E5_SMALL -> onnxE5Embedder.embed(text, isQuery)
            EmbeddingBackendId.LOCAL_HASH_FALLBACK -> Result.success(LocalSemanticEmbedder.embed(text))
        }.recoverCatching {
            LocalSemanticEmbedder.embed(text)
        }
    }

    private suspend fun ensureConfiguredBackendReadyIfAvailable() {
        if (!allowImplicitAutoLoad()) return
        val preferred = settingsRepo.getSettings().embeddingBackendId
        if (preferred == EmbeddingBackendId.LOCAL_HASH_FALLBACK) return

        val targetBackend = if (modelRegistry.resolveModelFile(preferred.wireId) != null) {
            preferred
        } else {
            val fallback = listOf(
                EmbeddingBackendId.EMBEDDING_GEMMA_2,
                EmbeddingBackendId.MULTILINGUAL_E5_SMALL
            ).firstOrNull { modelRegistry.resolveModelFile(it.wireId) != null } ?: return
            settingsRepo.setEmbeddingBackendId(fallback)
            fallback
        }

        val alreadyLoaded = when (targetBackend) {
            EmbeddingBackendId.EMBEDDING_GEMMA_2 -> liteRtEmbedder.isLoaded()
            EmbeddingBackendId.MULTILINGUAL_E5_SMALL -> onnxE5Embedder.isLoaded()
            EmbeddingBackendId.LOCAL_HASH_FALLBACK -> true
        }
        if (!alreadyLoaded) {
            load(targetBackend)
        }
    }
}
