package com.personalai.primary.ai.embeddings

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine as SdkEmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Primary embedding runtime powered by `embeddinggemma-2-740m-litert-lm` via LiteRT-LM `EmbeddingEngine`.
 * Uses a single-thread executor and safe `AutoCloseable` guards matching LiteRT-LM lifecycle rules.
 */
@Singleton
class LiteRtEmbeddingEngine @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sunbo-litert-embed").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val cacheDir: File = File(context.cacheDir, "litert_embed_cache").apply { mkdirs() }

    private var sdkEngine: SdkEmbeddingEngine? = null
    private var initialized = false
    private val closed = AtomicBoolean(true)
    @Volatile
    private var loadedPath: String? = null
    @Volatile
    var dimensions: Int = 768
        private set

    fun isLoaded(): Boolean = initialized && !closed.get() && sdkEngine?.isInitialized() == true

    suspend fun load(modelFile: File): Result<Long> = withContext(dispatcher) {
        runCatching {
            require(modelFile.exists() && modelFile.isFile && modelFile.length() > 0L) {
                "EmbeddingGemma 2 file missing: ${modelFile.absolutePath}"
            }
            if (isLoaded() && loadedPath == modelFile.absolutePath) {
                return@runCatching 0L
            }
            closeInternal()
            val t0 = SystemClock.elapsedRealtime()
            val cfg = EmbeddingEngineConfig(
                modelPath = modelFile.absolutePath,
                backend = Backend.CPU(threadCount = 4),
                cacheDir = cacheDir.absolutePath
            )
            val candidate = SdkEmbeddingEngine(cfg)
            try {
                candidate.initialize()
            } catch (t: Throwable) {
                if (candidate.isInitialized()) runCatching { candidate.close() }
                throw t
            }
            sdkEngine = candidate
            initialized = true
            closed.set(false)
            loadedPath = modelFile.absolutePath
            val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
            Log.i(TAG, "Loaded EmbeddingGemma 2 in ${elapsed}ms")
            elapsed
        }
    }

    suspend fun unload() = withContext(dispatcher) {
        closeInternal()
    }

    suspend fun embed(text: String, isQuery: Boolean): Result<FloatArray> = withContext(dispatcher) {
        runCatching {
            val eng = sdkEngine
            check(isLoaded() && eng != null) { "EmbeddingGemma 2 is not loaded." }
            val prefix = if (isQuery) "task: search query | text: " else "task: search result | text: "
            val resp = eng.computeEmbedding(
                listOf(InputData.Text(prefix + text.trim())),
                EmbeddingOptions(normalize = true)
            )
            val vec = resp.embedding
            if (vec.isNotEmpty()) dimensions = vec.size
            vec
        }
    }

    suspend fun embedBatch(texts: List<String>, isQuery: Boolean): Result<List<FloatArray>> = withContext(dispatcher) {
        runCatching {
            val eng = sdkEngine
            check(isLoaded() && eng != null) { "EmbeddingGemma 2 is not loaded." }
            val prefix = if (isQuery) "task: search query | text: " else "task: search result | text: "
            val inputs = texts.map { listOf(InputData.Text(prefix + it.trim())) }
            val responses = eng.computeEmbeddingBatch(inputs, EmbeddingOptions(normalize = true))
            val vectors = responses.map { it.embedding }
            vectors.firstOrNull()?.takeIf { it.isNotEmpty() }?.let { dimensions = it.size }
            vectors
        }
    }

    private fun closeInternal() {
        val eng = sdkEngine
        if (eng != null && initialized && closed.compareAndSet(false, true)) {
            runCatching { eng.close() }
                .onFailure { Log.w(TAG, "Ignoring EmbeddingEngine.close error: ${it.message}") }
        }
        sdkEngine = null
        initialized = false
        loadedPath = null
    }

    companion object {
        private const val TAG = "LiteRtEmbedEngine"
    }
}
