package com.personalai.primary.ai.contracts

import java.io.File

enum class EmbeddingBackendId(
    val wireId: String,
    val displayName: String,
    val defaultDimensions: Int
) {
    EMBEDDING_GEMMA_2(
        wireId = "embeddinggemma-2-740m",
        displayName = "EmbeddingGemma 2 (740M LiteRT-LM)",
        defaultDimensions = 768
    ),
    MULTILINGUAL_E5_SMALL(
        wireId = "multilingual-e5-small",
        displayName = "Multilingual-E5-Small (ONNX)",
        defaultDimensions = 384
    ),
    LOCAL_HASH_FALLBACK(
        wireId = "local-hash-256",
        displayName = "Local Multilingual Hash (Fallback)",
        defaultDimensions = 256
    );

    companion object {
        fun fromWireId(raw: String?): EmbeddingBackendId {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.wireId.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
            } ?: EMBEDDING_GEMMA_2
        }
    }
}

interface EmbeddingEngine {
    val activeBackendId: EmbeddingBackendId
    val activeModelId: String
    val dimensions: Int

    fun isLoaded(): Boolean

    suspend fun load(
        backendId: EmbeddingBackendId,
        modelPath: File? = null
    ): Result<Long>

    suspend fun unload()

    suspend fun embedDocument(text: String): Result<FloatArray>
    suspend fun embedQuery(text: String): Result<FloatArray>
    suspend fun embedBatch(texts: List<String>, isQuery: Boolean): Result<List<FloatArray>>
}
