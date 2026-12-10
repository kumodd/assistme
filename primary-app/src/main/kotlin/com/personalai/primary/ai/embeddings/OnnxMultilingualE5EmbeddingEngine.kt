package com.personalai.primary.ai.embeddings

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.LongBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * Benchmark alternative embedding backend: `multilingual-e5-small` (INT8/FP32 ONNX) via
 * `onnxruntime-android` pinned to 4 CPU threads, applying `"passage: "` / `"query: "` prefixes,
 * masked mean pooling, and L2 normalization (384-dim).
 */
@Singleton
class OnnxMultilingualE5EmbeddingEngine @Inject constructor() {

    private val mutex = Mutex()
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private var session: OrtSession? = null
    private var tokenizer: HuggingFaceTokenizer? = null
    private var loadedDirPath: String? = null

    @Volatile
    var dimensions: Int = 384
        private set

    fun isLoaded(): Boolean = session != null && tokenizer != null

    suspend fun load(modelDirOrFile: File): Result<Long> = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = if (modelDirOrFile.isDirectory) modelDirOrFile else modelDirOrFile.parentFile!!
                require(dir.exists() && dir.isDirectory) {
                    "multilingual-e5-small directory not found: ${dir.absolutePath}"
                }
                if (isLoaded() && loadedDirPath == dir.absolutePath) {
                    return@runCatching 0L
                }
                closeLocked()

                val t0 = SystemClock.elapsedRealtime()
                val files = dir.walkTopDown().filter { it.isFile }.toList()
                val onnxFile = files.firstOrNull { it.name.contains("int8", ignoreCase = true) && it.extension == "onnx" }
                    ?: files.firstOrNull { it.extension == "onnx" }
                    ?: throw IllegalStateException("Missing model*.onnx in ${dir.name}/")
                val tokFile = files.firstOrNull { it.name == "tokenizer.json" }
                    ?: throw IllegalStateException("Missing tokenizer.json in ${dir.name}/")

                val loadedTok = HuggingFaceTokenizer.fromTokenizerJson(tokFile)
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(4)
                    setInterOpNumThreads(1)
                }
                val loadedSession = env.createSession(onnxFile.absolutePath, opts)
                tokenizer = loadedTok
                session = loadedSession
                loadedDirPath = dir.absolutePath
                val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                Log.i(TAG, "Loaded multilingual-e5-small (${onnxFile.name}) in ${elapsed}ms")
                elapsed
            }.onFailure {
                closeLocked()
            }
        }
    }

    suspend fun unload() = mutex.withLock {
        withContext(Dispatchers.IO) { closeLocked() }
    }

    suspend fun embed(text: String, isQuery: Boolean): Result<FloatArray> = mutex.withLock {
        withContext(Dispatchers.Default) {
            runCatching {
                val ses = session ?: throw IllegalStateException("multilingual-e5-small ONNX is not loaded.")
                val tok = tokenizer ?: throw IllegalStateException("multilingual-e5-small tokenizer is not loaded.")
                val prefix = if (isQuery) "query: " else "passage: "
                val enc = tok.encode(prefix + text.trim(), maxLength = 512)
                val shape = longArrayOf(1L, enc.inputIds.size.toLong())

                val inputIdsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(enc.inputIds), shape)
                val maskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(enc.attentionMask), shape)
                val typeTensor = if ("token_type_ids" in ses.inputNames) {
                    OnnxTensor.createTensor(env, LongBuffer.wrap(enc.tokenTypeIds), shape)
                } else null

                try {
                    val inputs = buildMap {
                        put("input_ids", inputIdsTensor)
                        put("attention_mask", maskTensor)
                        if (typeTensor != null) put("token_type_ids", typeTensor)
                    }
                    ses.run(inputs).use { results ->
                        val raw = results[0].value
                        val pooled = extractMeanPooledAndNormalize(raw, enc.attentionMask)
                        if (pooled.isNotEmpty()) dimensions = pooled.size
                        pooled
                    }
                } finally {
                    inputIdsTensor.close()
                    maskTensor.close()
                    typeTensor?.close()
                }
            }
        }
    }

    private fun extractMeanPooledAndNormalize(rawOutput: Any?, attentionMask: LongArray): FloatArray {
        @Suppress("UNCHECKED_CAST")
        val seqEmbeddings: Array<FloatArray> = when (rawOutput) {
            is Array<*> -> {
                val first = rawOutput.firstOrNull()
                if (first is Array<*>) {
                    // Shape [1, seqLen, hiddenSize]
                    first as Array<FloatArray>
                } else if (first is FloatArray) {
                    // Shape [1, hiddenSize] already pooled
                    return l2Normalize(first.copyOf())
                } else {
                    error("Unexpected ONNX embedding output shape")
                }
            }
            else -> error("Unexpected ONNX embedding output type")
        }

        val hiddenSize = seqEmbeddings.firstOrNull()?.size ?: return FloatArray(0)
        val pooled = FloatArray(hiddenSize)
        var maskSum = 0f
        for (i in seqEmbeddings.indices) {
            val w = if (i < attentionMask.size) attentionMask[i].toFloat() else 0f
            if (w <= 0f) continue
            maskSum += w
            val row = seqEmbeddings[i]
            for (j in 0 until hiddenSize) {
                pooled[j] += row[j] * w
            }
        }
        if (maskSum > 0f) {
            for (j in 0 until hiddenSize) pooled[j] /= maskSum
        }
        return l2Normalize(pooled)
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var sumSq = 0f
        for (v in vec) sumSq += v * v
        if (sumSq <= 1e-9f) return vec
        val inv = 1f / sqrt(sumSq)
        for (i in vec.indices) vec[i] *= inv
        return vec
    }

    private fun closeLocked() {
        runCatching { session?.close() }
        session = null
        tokenizer = null
        loadedDirPath = null
    }

    companion object {
        private const val TAG = "OnnxE5EmbedEngine"
    }
}
