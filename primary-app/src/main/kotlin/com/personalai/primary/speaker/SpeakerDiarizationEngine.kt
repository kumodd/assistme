package com.personalai.primary.speaker

import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.ai.runtime.DynamicAiRuntimeBridge
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Base-module facade for on-device pyannote + speaker clustering diarization.
 * Delegates native sherpa-onnx execution to `:ai_runtime` when installed.
 */
@Singleton
class SpeakerDiarizationEngine @Inject constructor(
    private val modelRegistry: LocalModelRegistry,
    private val bridge: DynamicAiRuntimeBridge
) {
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
    ): Result<List<DiarizedSegment>> {
        val backend = bridge.getProviderOrNull()?.speakerDiarizationBackend
            ?: return Result.failure(bridge.requireInstallError("speaker diarization"))
        return backend.diarize(mono16kSamples, expectedSpeakerCount, clusterThreshold)
    }

    companion object {
        const val SEGMENTATION_MODEL_ID = "pyannote-segmentation-3-0"
    }
}
