package com.personalai.primary.speaker

import android.os.SystemClock
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.personalai.primary.ai.models.LocalModelRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpeakerEmbeddingService @Inject constructor(
    private val modelRegistry: LocalModelRegistry
) {
    private val mutex = Mutex()
    private var extractor: SpeakerEmbeddingExtractor? = null
    private var loadedModelPath: String? = null

    fun isModelInstalled(): Boolean =
        modelRegistry.resolveModelFile(EMBEDDING_MODEL_ID)?.isFile == true

    fun isLoaded(): Boolean = extractor != null

    suspend fun preload(): Result<Long> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                ensureExtractorLocked()
            }
        }
    }

    suspend fun extractEmbedding(mono16kSamples: FloatArray): Result<FloatArray> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                require(mono16kSamples.size >= MIN_SAMPLES_16K) {
                    "Need at least 0.8s of speech to extract a speaker voiceprint."
                }
                ensureExtractorLocked()
                val ext = extractor ?: error("Speaker embedding extractor not initialized.")

                val vectors = mutableListOf<FloatArray>()
                if (mono16kSamples.size <= MAX_WINDOW_SAMPLES_16K) {
                    vectors.add(computeSingleWindow(ext, mono16kSamples))
                } else {
                    var offset = 0
                    while (offset + MIN_SAMPLES_16K <= mono16kSamples.size && vectors.size < MAX_CHUNKS) {
                        val end = minOf(mono16kSamples.size, offset + WINDOW_CHUNK_SAMPLES_16K)
                        vectors.add(computeSingleWindow(ext, mono16kSamples.copyOfRange(offset, end)))
                        offset = end
                    }
                }
                VoiceprintCodec.averageAndNormalize(vectors)
            }
        }
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { extractor?.release() }
            extractor = null
            loadedModelPath = null
        }
    }

    private fun ensureExtractorLocked(): Long {
        val modelFile = modelRegistry.resolveModelFile(EMBEDDING_MODEL_ID)
            ?: throw IllegalStateException(
                "Speaker embedding model ($EMBEDDING_MODEL_ID) is not installed. Download it from Models → Speaker."
            )
        if (extractor != null && loadedModelPath == modelFile.absolutePath) {
            return 0L
        }
        runCatching { extractor?.release() }
        val start = SystemClock.elapsedRealtime()
        val config = SpeakerEmbeddingExtractorConfig(
            model = modelFile.absolutePath,
            numThreads = 2,
            debug = false,
            provider = "cpu"
        )
        extractor = SpeakerEmbeddingExtractor(assetManager = null, config = config)
        loadedModelPath = modelFile.absolutePath
        return SystemClock.elapsedRealtime() - start
    }

    private fun computeSingleWindow(ext: SpeakerEmbeddingExtractor, samples: FloatArray): FloatArray {
        val stream = ext.createStream()
        return try {
            stream.acceptWaveform(samples = samples, sampleRate = SAMPLE_RATE_HZ)
            stream.inputFinished()
            if (!ext.isReady(stream)) {
                throw IllegalStateException("Speaker audio clip too short for voiceprint computation.")
            }
            VoiceprintCodec.l2Normalize(ext.compute(stream))
        } finally {
            runCatching { stream.release() }
        }
    }

    companion object {
        const val EMBEDDING_MODEL_ID = "speaker-embed-campplus-en"
        const val SAMPLE_RATE_HZ = 16_000
        private const val MIN_SAMPLES_16K = 12_800 // 0.8s
        private const val WINDOW_CHUNK_SAMPLES_16K = 480_000 // 30s
        private const val MAX_WINDOW_SAMPLES_16K = 960_000 // 60s
        private const val MAX_CHUNKS = 3
    }
}
