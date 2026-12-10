package com.personalai.primary.speaker

import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.personalai.primary.ai.models.LocalModelRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpeakerDiarizationEngine @Inject constructor(
    private val modelRegistry: LocalModelRegistry
) {
    private val mutex = Mutex()

    fun areModelsInstalled(): Boolean = missingModelIds().isEmpty()

    fun missingModelIds(): List<String> {
        val missing = mutableListOf<String>()
        if (resolveSegmentationOnnxFile() == null) missing.add(SEGMENTATION_MODEL_ID)
        if (modelRegistry.resolveModelFile(SpeakerEmbeddingService.EMBEDDING_MODEL_ID)?.isFile != true) {
            missing.add(SpeakerEmbeddingService.EMBEDDING_MODEL_ID)
        }
        return missing
    }

    fun resolveSegmentationOnnxFile(): File? {
        val root = modelRegistry.resolveModelFile(SEGMENTATION_MODEL_ID) ?: return null
        if (root.isFile && root.name.endsWith(".onnx", ignoreCase = true)) return root
        if (!root.isDirectory) return null
        val candidates = root.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".onnx", ignoreCase = true) }
            .sortedBy { file ->
                when {
                    file.name.contains("int8", ignoreCase = true) -> 0
                    file.name.equals("model.onnx", ignoreCase = true) -> 1
                    else -> 2
                }
            }
            .toList()
        return candidates.firstOrNull()
    }

    suspend fun diarize(
        mono16kSamples: FloatArray,
        expectedSpeakerCount: Int = -1,
        clusterThreshold: Float = 0.50f
    ): Result<List<DiarizedSegment>> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                require(mono16kSamples.size >= MIN_DIARIZE_SAMPLES_16K) {
                    "Need at least 1.0s of audio for speaker diarization."
                }
                val segFile = resolveSegmentationOnnxFile()
                    ?: throw IllegalStateException("Pyannote segmentation model ($SEGMENTATION_MODEL_ID) not installed.")
                val embFile = modelRegistry.resolveModelFile(SpeakerEmbeddingService.EMBEDDING_MODEL_ID)
                    ?.takeIf { it.isFile }
                    ?: throw IllegalStateException("Speaker embedding model (${SpeakerEmbeddingService.EMBEDDING_MODEL_ID}) not installed.")

                val config = OfflineSpeakerDiarizationConfig(
                    segmentation = OfflineSpeakerSegmentationModelConfig(
                        pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model = segFile.absolutePath),
                        numThreads = 2,
                        debug = false,
                        provider = "cpu"
                    ),
                    embedding = SpeakerEmbeddingExtractorConfig(
                        model = embFile.absolutePath,
                        numThreads = 2,
                        debug = false,
                        provider = "cpu"
                    ),
                    clustering = FastClusteringConfig(
                        numClusters = if (expectedSpeakerCount > 0) expectedSpeakerCount else -1,
                        threshold = clusterThreshold.coerceIn(0.25f, 0.85f)
                    ),
                    minDurationOn = 0.35f,
                    minDurationOff = 0.50f
                )

                val diarizer = OfflineSpeakerDiarization(assetManager = null, config = config)
                try {
                    val raw = diarizer.process(mono16kSamples)
                    val segments = raw.map { seg ->
                        DiarizedSegment(
                            startSec = seg.start,
                            endSec = maxOf(seg.end, seg.start + 0.1f),
                            speakerIndex = seg.speaker
                        )
                    }
                    SpeakerTurnAligner.detectOverlaps(segments)
                } finally {
                    runCatching { diarizer.release() }
                }
            }
        }
    }

    companion object {
        const val SEGMENTATION_MODEL_ID = "pyannote-segmentation-3-0"
        private const val MIN_DIARIZE_SAMPLES_16K = 16_000 // 1.0s at 16 kHz
    }
}
