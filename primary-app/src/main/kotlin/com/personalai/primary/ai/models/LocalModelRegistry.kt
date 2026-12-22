package com.personalai.primary.ai.models

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

enum class ModelCategory(val folderName: String, val displayName: String) {
    ASR("asr", "ASR"),
    LLM("llm", "LLM"),
    EMBEDDINGS("embeddings", "Embeddings"),
    SPEAKER("speaker", "Speaker")
}

data class ModelDownloadFile(
    val url: String,
    val targetFileName: String,
    val isTarBz2Archive: Boolean = false
)

data class ModelSlotSpec(
    val id: String,
    val category: ModelCategory,
    val displayName: String,
    val description: String,
    val relativePath: String,
    val alternateFileNames: List<String> = emptyList(),
    val isDirectorySlot: Boolean = false,
    val isVirtualSharedLlm: Boolean = false,
    val recommendedTier: String,
    val defaultContextTokens: Int = 4_096,
    val supportsAudioEncoder: Boolean = false,
    val supportsThinking: Boolean = false,
    val expectedSha256: String? = null,
    val downloadFiles: List<ModelDownloadFile> = emptyList(),
    val approxDownloadSizeMb: Int = 0,
    val requiresHfToken: Boolean = false
)

data class LocalModelStatus(
    val spec: ModelSlotSpec,
    val isPresent: Boolean,
    val resolvedFile: File?,
    val sizeBytes: Long,
    val computedSha256: String? = null,
    val sha256Verified: Boolean? = null,
    val storageRootLabel: String = "Not installed",
    val detailNote: String = ""
)

data class RecommendedPackItem(
    val category: ModelCategory,
    val modelId: String,
    val reason: String
)

data class RecommendedPackPlan(
    val tierTitle: String,
    val capabilitySummary: String,
    val items: List<RecommendedPackItem>
)

/**
 * Picks 1 optimal LLM + 1 ASR + 1 Embedding model based on detected device RAM / flagship mode.
 */
object RecommendedPackResolver {

    fun resolve(isModeA: Boolean, detectedRamGb: Float): RecommendedPackPlan {
        val ramDisplay = "%.1f".format(if (detectedRamGb > 0f) detectedRamGb else 12f)
        return when {
            isModeA -> RecommendedPackPlan(
                tierTitle = "Flagship Starter Pack",
                capabilitySummary = "$ramDisplay GB RAM · Flagship Mode — simultaneous LLM, ASR & RAG",
                items = listOf(
                    RecommendedPackItem(
                        category = ModelCategory.LLM,
                        modelId = "gemma-4-e4b",
                        reason = "Highest accuracy & 8K context; stays resident on GPU"
                    ),
                    RecommendedPackItem(
                        category = ModelCategory.ASR,
                        modelId = "maya_transcribe",
                        reason = "Best English, Hindi & Hinglish accuracy pinned to CPU"
                    ),
                    RecommendedPackItem(
                        category = ModelCategory.EMBEDDINGS,
                        modelId = "embeddinggemma-2-740m",
                        reason = "768-dim multilingual embeddings for full-day RAG"
                    )
                )
            )
            detectedRamGb in 0.1f..5.99f -> RecommendedPackPlan(
                tierTitle = "Ultra-Compact 4GB Pack",
                capabilitySummary = "$ramDisplay GB RAM · Compact CPU-only picks loaded one at a time",
                items = listOf(
                    RecommendedPackItem(
                        category = ModelCategory.LLM,
                        modelId = "qwen3-0.6b-int4",
                        reason = "Ultra-compact ~328 MB INT4 multilingual LLM tailored for 4 GB phones"
                    ),
                    RecommendedPackItem(
                        category = ModelCategory.ASR,
                        modelId = "whisper_base",
                        reason = "Lightweight ~57 MB multilingual Whisper for low-RAM CPU decode"
                    ),
                    RecommendedPackItem(
                        category = ModelCategory.EMBEDDINGS,
                        modelId = "multilingual-e5-small",
                        reason = "Ultra-lightweight ONNX embeddings for local search"
                    )
                )
            )
            detectedRamGb in 6.0f..9.99f -> RecommendedPackPlan(
                tierTitle = "Compact Starter Pack",
                capabilitySummary = "$ramDisplay GB RAM · Lightweight picks sized to stay smooth on ≤8 GB devices",
                items = listOf(
                    RecommendedPackItem(
                        category = ModelCategory.LLM,
                        modelId = "qwen3-1.7b",
                        reason = "Fast, low-RAM JSON & Hinglish LLM tailored for 8 GB phones"
                    ),
                    RecommendedPackItem(
                        category = ModelCategory.ASR,
                        modelId = "whisper_small",
                        reason = "Fast ~181 MB multilingual Whisper — low RAM & quick CPU decode on 8 GB phones"
                    ),
                    RecommendedPackItem(
                        category = ModelCategory.EMBEDDINGS,
                        modelId = "multilingual-e5-small",
                        reason = "Ultra-lightweight ONNX embeddings for local search"
                    )
                )
            )
            else -> RecommendedPackPlan(
                tierTitle = "Balanced Starter Pack",
                capabilitySummary = "$ramDisplay GB RAM · 12 GB Mode — keeps active usage under 3.8 GB RAM",
                items = listOf(
                    RecommendedPackItem(
                        category = ModelCategory.LLM,
                        modelId = "gemma-4-e2b",
                        reason = "Balanced 2K–4K context LLM loaded on-demand within 12 GB RAM"
                    ),
                    RecommendedPackItem(
                        category = ModelCategory.ASR,
                        modelId = "maya_transcribe",
                        reason = "Always-on Hinglish speech recognition pinned to CPU"
                    ),
                    RecommendedPackItem(
                        category = ModelCategory.EMBEDDINGS,
                        modelId = "embeddinggemma-2-740m",
                        reason = "768-dim multilingual RAG loaded on-demand"
                    )
                )
            )
        }
    }
}

/**
 * Pure JVM scanner & SHA-256 helper for Sunbo's local model directories.
 * Supports both app-private `files/models/...` and external sideload `Android/data/.../files/models/...`.
 */
object LocalModelScanner {

    val CATALOG: List<ModelSlotSpec> = listOf(
        // --- LLM (.litertlm) ---
        ModelSlotSpec(
            id = "gemma-4-e2b",
            category = ModelCategory.LLM,
            displayName = "Gemma 4 E2B-IT",
            description = "Primary 12GB RAM model (~2.47 GB, 2K–4K ctx, multimodal audio capable)",
            relativePath = "gemma-4-E2B-it.litertlm",
            alternateFileNames = listOf("gemma-4-e2b-it.litertlm", "gemma4-e2b-it.litertlm"),
            recommendedTier = "Tier 1 (12GB)",
            defaultContextTokens = 4_096,
            supportsAudioEncoder = true,
            supportsThinking = true,
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
                    targetFileName = "gemma-4-E2B-it.litertlm"
                )
            ),
            approxDownloadSizeMb = 2_468
        ),
        ModelSlotSpec(
            id = "gemma-4-e4b",
            category = ModelCategory.LLM,
            displayName = "Gemma 4 E4B-IT",
            description = "Primary 16GB/24GB & 12GB Night Deep Brief (~3.49 GB, 4K–8K ctx)",
            relativePath = "gemma-4-E4B-it.litertlm",
            alternateFileNames = listOf("gemma-4-e4b-it.litertlm", "gemma4-e4b-it.litertlm"),
            recommendedTier = "Tier 2 (16–24GB) & 12GB Night",
            defaultContextTokens = 8_192,
            supportsAudioEncoder = true,
            supportsThinking = true,
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
                    targetFileName = "gemma-4-E4B-it.litertlm"
                )
            ),
            approxDownloadSizeMb = 3_490
        ),
        ModelSlotSpec(
            id = "qwen3-1.7b",
            category = ModelCategory.LLM,
            displayName = "Qwen3 1.7B",
            description = "Benchmark alternative for JSON extraction & Hinglish synthesis",
            relativePath = "Qwen3-1.7B.litertlm",
            alternateFileNames = listOf("qwen3-1.7b.litertlm"),
            recommendedTier = "Benchmark",
            defaultContextTokens = 4_096,
            supportsThinking = true,
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
                    targetFileName = "Qwen3-1.7B.litertlm"
                )
            ),
            approxDownloadSizeMb = 932
        ),
        ModelSlotSpec(
            id = "lfm3-1.7b",
            category = ModelCategory.LLM,
            displayName = "LFM3 1.7B LiteRT",
            description = "Benchmark alternative for fast prefill/decode efficiency",
            relativePath = "LFM3-1.7B-LiteRT.litertlm",
            alternateFileNames = listOf("LFM3-1.7B.litertlm", "lfm3-1.7b-litert.litertlm"),
            recommendedTier = "Benchmark",
            defaultContextTokens = 4_096,
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/litert-community/LFM3-1.7B-LiteRT/resolve/main/LFM3-1.7B_mixed_int4_ekv4096.litertlm",
                    targetFileName = "LFM3-1.7B-LiteRT.litertlm"
                )
            ),
            approxDownloadSizeMb = 1_375
        ),
        ModelSlotSpec(
            id = "functiongemma-270m",
            category = ModelCategory.LLM,
            displayName = "FunctionGemma 270M Mobile Actions",
            description = "Ultra-lightweight action-item & tool-calling test model (gated HF repo)",
            relativePath = "functiongemma-270m-ft-mobile-actions.litertlm",
            alternateFileNames = listOf("functiongemma-270m.litertlm"),
            recommendedTier = "Tool Calling Test",
            defaultContextTokens = 2_048,
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/litert-community/functiongemma-270m-ft-mobile-actions/resolve/main/mobile_actions_q8_ekv1024.litertlm",
                    targetFileName = "functiongemma-270m-ft-mobile-actions.litertlm"
                )
            ),
            approxDownloadSizeMb = 300,
            requiresHfToken = true
        ),
        ModelSlotSpec(
            id = "qwen3-0.6b-int4",
            category = ModelCategory.LLM,
            displayName = "Qwen3 0.6B (INT4 · 4GB RAM)",
            description = "Ultra-compact ~328 MB INT4 multilingual LLM built for 4 GB RAM phones (CPU, 2K ctx)",
            relativePath = "Qwen3-0.6B-int4.litertlm",
            alternateFileNames = listOf("Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm", "qwen3-0.6b-int4.litertlm"),
            recommendedTier = "Low RAM (4GB)",
            defaultContextTokens = 2_048,
            supportsThinking = true,
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
                    targetFileName = "Qwen3-0.6B-int4.litertlm"
                )
            ),
            approxDownloadSizeMb = 328,
            requiresHfToken = false
        ),
        ModelSlotSpec(
            id = "qwen3-0.6b-q8",
            category = ModelCategory.LLM,
            displayName = "Qwen3 0.6B (INT8 · 4–6GB RAM)",
            description = "Compact ~585 MB INT8 multilingual LLM for 4–6 GB phones with higher accuracy",
            relativePath = "Qwen3-0.6B.litertlm",
            alternateFileNames = listOf("qwen3-0.6b-q8.litertlm", "qwen3-0.6b-int8.litertlm", "qwen3-0.6b.litertlm"),
            recommendedTier = "Low RAM (4–6GB)",
            defaultContextTokens = 2_048,
            supportsThinking = true,
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
                    targetFileName = "Qwen3-0.6B.litertlm"
                )
            ),
            approxDownloadSizeMb = 585,
            requiresHfToken = false
        ),
        ModelSlotSpec(
            id = "gemma-3-270m",
            category = ModelCategory.LLM,
            displayName = "Gemma 3 270M-IT (INT8)",
            description = "Ultra-tiny ~290 MB instruction LLM for 4 GB RAM phones (gated HF repo)",
            relativePath = "gemma3-270m-it-q8.litertlm",
            alternateFileNames = listOf("gemma-3-270m-it.litertlm", "gemma3-270m.litertlm"),
            recommendedTier = "Ultra-Light (4GB)",
            defaultContextTokens = 2_048,
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/litert-community/gemma-3-270m-it/resolve/main/gemma3-270m-it-q8.litertlm",
                    targetFileName = "gemma3-270m-it-q8.litertlm"
                )
            ),
            approxDownloadSizeMb = 290,
            requiresHfToken = true
        ),
        ModelSlotSpec(
            id = "gemma-3-1b",
            category = ModelCategory.LLM,
            displayName = "Gemma 3 1B-IT (INT4)",
            description = "Compact ~557 MB INT4 instruction LLM for 4–8 GB RAM phones (gated HF repo)",
            relativePath = "gemma3-1b-it-int4.litertlm",
            alternateFileNames = listOf("Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.litertlm", "gemma-3-1b-it.litertlm"),
            recommendedTier = "Compact (4–8GB)",
            defaultContextTokens = 2_048,
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.litertlm",
                    targetFileName = "gemma3-1b-it-int4.litertlm"
                )
            ),
            approxDownloadSizeMb = 557,
            requiresHfToken = true
        ),

        // --- ASR (CPU 4-thread / QNN, outside GPU LLM contention) ---
        ModelSlotSpec(
            id = "maya_transcribe",
            category = ModelCategory.ASR,
            displayName = "Maya Transcribe (Qwen3-ASR 0.6B)",
            description = "Primary Hinglish mixed Devanagari + Latin via sherpa-onnx",
            relativePath = "maya-transcribe-qwen3-asr-0.6b",
            alternateFileNames = listOf("qwen3-asr-0.6b", "maya-transcribe"),
            isDirectorySlot = true,
            recommendedTier = "Primary Hinglish",
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2",
                    targetFileName = "archive.tar.bz2",
                    isTarBz2Archive = true
                )
            ),
            approxDownloadSizeMb = 838
        ),
        ModelSlotSpec(
            id = "whisper_turbo",
            category = ModelCategory.ASR,
            displayName = "Whisper Large v3 Turbo",
            description = "Turnkey fallback (Q5_0/Q4_K_M/Q8_0 .bin or sherpa-onnx)",
            relativePath = "whisper-large-v3-turbo",
            alternateFileNames = listOf(
                "whisper-v3-turbo",
                "ggml-large-v3-turbo-q5_0.bin",
                "ggml-large-v3-turbo-q4_k_m.bin",
                "ggml-large-v3-turbo-q8_0.bin"
            ),
            isDirectorySlot = true,
            recommendedTier = "Fallback",
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin",
                    targetFileName = "ggml-large-v3-turbo-q5_0.bin"
                )
            ),
            approxDownloadSizeMb = 547
        ),
        ModelSlotSpec(
            id = "whisper_small",
            category = ModelCategory.ASR,
            displayName = "Whisper Small (Q5_1)",
            description = "Compact ~181 MB multilingual Whisper — ~3x faster than Turbo on mobile CPU",
            relativePath = "whisper-small",
            alternateFileNames = listOf("ggml-small-q5_1.bin", "ggml-small.bin", "ggml-small-q8_0.bin"),
            isDirectorySlot = true,
            recommendedTier = "Compact (8GB)",
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin",
                    targetFileName = "ggml-small-q5_1.bin"
                )
            ),
            approxDownloadSizeMb = 181
        ),
        ModelSlotSpec(
            id = "whisper_base",
            category = ModelCategory.ASR,
            displayName = "Whisper Base (Q5_1)",
            description = "Lightweight ~57 MB multilingual Whisper balancing speed & accuracy",
            relativePath = "whisper-base",
            alternateFileNames = listOf("ggml-base-q5_1.bin", "ggml-base.bin", "ggml-base-q8_0.bin"),
            isDirectorySlot = true,
            recommendedTier = "Lightweight",
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q5_1.bin",
                    targetFileName = "ggml-base-q5_1.bin"
                )
            ),
            approxDownloadSizeMb = 57
        ),
        ModelSlotSpec(
            id = "whisper_tiny",
            category = ModelCategory.ASR,
            displayName = "Whisper Tiny (Q5_1)",
            description = "Ultra-fast ~31 MB multilingual Whisper for instant low-RAM transcription",
            relativePath = "whisper-tiny",
            alternateFileNames = listOf("ggml-tiny-q5_1.bin", "ggml-tiny.bin", "ggml-tiny-q8_0.bin"),
            isDirectorySlot = true,
            recommendedTier = "Ultra-Light",
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny-q5_1.bin",
                    targetFileName = "ggml-tiny-q5_1.bin"
                )
            ),
            approxDownloadSizeMb = 31
        ),
        ModelSlotSpec(
            id = "indic_conformer",
            category = ModelCategory.ASR,
            displayName = "IndicConformer (AI4Bharat)",
            description = "Ultra-low battery Hindi/Multilingual ONNX via sherpa-onnx",
            relativePath = "indic-conformer",
            alternateFileNames = listOf("indicconformer-hi-120m", "indicconformer-ml-600m"),
            isDirectorySlot = true,
            recommendedTier = "Ultra-Low Battery",
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/meetsync/indic-conformer-onnx-sherpa/resolve/main/model.int8.onnx",
                    targetFileName = "model.int8.onnx"
                ),
                ModelDownloadFile(
                    url = "https://huggingface.co/meetsync/indic-conformer-onnx-sherpa/resolve/main/tokens.txt",
                    targetFileName = "tokens.txt"
                )
            ),
            approxDownloadSizeMb = 188
        ),
        ModelSlotSpec(
            id = "gemma4_native_audio",
            category = ModelCategory.ASR,
            displayName = "Gemma 4 Native Audio",
            description = "Zero-extra-RAM experiment using resident Gemma 4 E2B/E4B encoder",
            relativePath = "gemma-4-E2B-it.litertlm",
            isDirectorySlot = false,
            isVirtualSharedLlm = true,
            recommendedTier = "Zero-Extra-RAM"
        ),

        // --- Embeddings ---
        ModelSlotSpec(
            id = "embeddinggemma-2-740m",
            category = ModelCategory.EMBEDDINGS,
            displayName = "EmbeddingGemma 2 (740M)",
            description = "Primary LiteRT-LM multimodal/multilingual embedder (768-dim)",
            relativePath = "embeddinggemma-2-740m-litert-lm.litertlm",
            alternateFileNames = listOf("embeddinggemma-2-740m.litertlm", "embeddinggemma-2.litertlm"),
            recommendedTier = "Primary RAG",
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/litert-community/embeddinggemma-2-740m-litert-lm/resolve/main/embeddinggemma-2-740m.litertlm",
                    targetFileName = "embeddinggemma-2-740m-litert-lm.litertlm"
                )
            ),
            approxDownloadSizeMb = 462
        ),
        ModelSlotSpec(
            id = "multilingual-e5-small",
            category = ModelCategory.EMBEDDINGS,
            displayName = "Multilingual-E5-Small (ONNX)",
            description = "Lightweight INT8 ONNX benchmark embedder (384-dim)",
            relativePath = "multilingual-e5-small",
            alternateFileNames = listOf("e5-small"),
            isDirectorySlot = true,
            recommendedTier = "Benchmark RAG",
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://huggingface.co/Xenova/multilingual-e5-small/resolve/main/onnx/model_int8.onnx",
                    targetFileName = "model_int8.onnx"
                ),
                ModelDownloadFile(
                    url = "https://huggingface.co/Xenova/multilingual-e5-small/resolve/main/tokenizer.json",
                    targetFileName = "tokenizer.json"
                )
            ),
            approxDownloadSizeMb = 129
        ),

        // --- Speaker Diarization & Voiceprint Embeddings (sherpa-onnx CPU) ---
        ModelSlotSpec(
            id = "pyannote-segmentation-3-0",
            category = ModelCategory.SPEAKER,
            displayName = "Pyannote Segmentation 3.0",
            description = "Offline multi-speaker turn & overlap detector via sherpa-onnx (~7 MB)",
            relativePath = "pyannote-segmentation-3-0",
            alternateFileNames = listOf("sherpa-onnx-pyannote-segmentation-3-0"),
            isDirectorySlot = true,
            recommendedTier = "Speaker Diarization",
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2",
                    targetFileName = "archive.tar.bz2",
                    isTarBz2Archive = true
                )
            ),
            approxDownloadSizeMb = 7
        ),
        ModelSlotSpec(
            id = "speaker-embed-campplus-en",
            category = ModelCategory.SPEAKER,
            displayName = "3D-Speaker CAM++ Voiceprint",
            description = "Offline speaker embedding extractor for diarization & voice ID (~28 MB)",
            relativePath = "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx",
            alternateFileNames = listOf(
                "speaker-embedding.onnx",
                "wespeaker_en_voxceleb_resnet34_LM.onnx",
                "nemo_en_titanet_small.onnx"
            ),
            isDirectorySlot = false,
            recommendedTier = "Speaker Identity",
            downloadFiles = listOf(
                ModelDownloadFile(
                    url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx",
                    targetFileName = "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
                )
            ),
            approxDownloadSizeMb = 28
        )
    )

    fun scan(
        primaryModelsRoot: File,
        sideloadModelsRoot: File?,
        cachedSha256ById: Map<String, String> = emptyMap(),
        expectedSha256ById: Map<String, String> = emptyMap()
    ): List<LocalModelStatus> {
        val roots = listOfNotNull(
            "Internal (files/models)" to primaryModelsRoot,
            sideloadModelsRoot?.let { "Sideload (Android/data)" to it }
        )

        val resolvedStatuses = mutableListOf<LocalModelStatus>()
        for (spec in CATALOG) {
            if (spec.isVirtualSharedLlm) continue
            val status = resolveSlot(
                spec = spec,
                roots = roots,
                cachedSha = cachedSha256ById[spec.id],
                expectedSha = expectedSha256ById[spec.id] ?: spec.expectedSha256
            )
            resolvedStatuses.add(status)
        }

        // Virtual Gemma 4 native audio slot mirrors whichever Gemma 4 LLM bundle is installed.
        val virtualSpec = CATALOG.first { it.isVirtualSharedLlm }
        val gemma4Candidate = resolvedStatuses.firstOrNull {
            (it.spec.id == "gemma-4-e2b" || it.spec.id == "gemma-4-e4b") && it.isPresent
        }
        resolvedStatuses.add(
            LocalModelStatus(
                spec = virtualSpec,
                isPresent = gemma4Candidate != null,
                resolvedFile = gemma4Candidate?.resolvedFile,
                sizeBytes = 0L,
                storageRootLabel = if (gemma4Candidate != null) "Shared (${gemma4Candidate.spec.displayName})" else "Requires Gemma 4 E2B/E4B",
                detailNote = if (gemma4Candidate != null) "Zero extra RAM — uses resident Gemma 4 audio encoder" else "Sideload gemma-4-E2B-it.litertlm or gemma-4-E4B-it.litertlm"
            )
        )
        return resolvedStatuses
    }

    private fun resolveSlot(
        spec: ModelSlotSpec,
        roots: List<Pair<String, File>>,
        cachedSha: String?,
        expectedSha: String?
    ): LocalModelStatus {
        val candidateNames = listOf(spec.relativePath) + spec.alternateFileNames
        for ((rootLabel, rootDir) in roots) {
            val catDir = File(rootDir, spec.category.folderName)
            for (name in candidateNames) {
                val target = File(catDir, name)
                if (!target.exists()) continue
                if (spec.isDirectorySlot) {
                    if (target.isDirectory) {
                        val files = target.walkTopDown()
                            .filter { it.isFile && it.length() > 0 && !it.name.endsWith(".part", ignoreCase = true) }
                            .toList()
                        if (files.isNotEmpty()) {
                            val totalBytes = files.sumOf { it.length() }
                            return LocalModelStatus(
                                spec = spec,
                                isPresent = true,
                                resolvedFile = target,
                                sizeBytes = totalBytes,
                                computedSha256 = cachedSha,
                                sha256Verified = if (cachedSha != null && expectedSha != null) cachedSha.equals(expectedSha, ignoreCase = true) else null,
                                storageRootLabel = rootLabel,
                                detailNote = "${files.size} file(s) in ${target.name}/"
                            )
                        }
                    } else if (target.isFile && target.length() > 0) {
                        return LocalModelStatus(
                            spec = spec,
                            isPresent = true,
                            resolvedFile = target,
                            sizeBytes = target.length(),
                            computedSha256 = cachedSha,
                            sha256Verified = if (cachedSha != null && expectedSha != null) cachedSha.equals(expectedSha, ignoreCase = true) else null,
                            storageRootLabel = rootLabel,
                            detailNote = target.name
                        )
                    }
                } else if (target.isFile && target.length() > 0) {
                    return LocalModelStatus(
                        spec = spec,
                        isPresent = true,
                        resolvedFile = target,
                        sizeBytes = target.length(),
                        computedSha256 = cachedSha,
                        sha256Verified = if (cachedSha != null && expectedSha != null) cachedSha.equals(expectedSha, ignoreCase = true) else null,
                        storageRootLabel = rootLabel,
                        detailNote = target.name
                    )
                }
            }
        }
        return LocalModelStatus(
            spec = spec,
            isPresent = false,
            resolvedFile = null,
            sizeBytes = 0L,
            storageRootLabel = "Missing",
            detailNote = "Expected in models/${spec.category.folderName}/${spec.relativePath}"
        )
    }

    fun computeSha256(target: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1024 * 1024)
        val files = if (target.isDirectory) {
            target.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(target).path }.toList()
        } else {
            listOf(target)
        }
        for (file in files) {
            if (target.isDirectory) {
                digest.update(file.relativeTo(target).path.toByteArray(Charsets.UTF_8))
            }
            FileInputStream(file).use { fis ->
                while (true) {
                    val read = fis.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

@Singleton
class LocalModelRegistry @Inject constructor(
    @ApplicationContext private val context: Context
) {
    val primaryModelsRoot: File = File(context.filesDir, "models")
    val sideloadModelsRoot: File? = context.getExternalFilesDir("models")
    val testAudioDir: File = File(primaryModelsRoot, "test_audio")
    val sideloadTestAudioDir: File? = context.getExternalFilesDir("models/test_audio")
    val benchmarksDir: File = File(context.filesDir, "benchmarks")

    private val cachedSha256 = mutableMapOf<String, String>()
    private val customExpectedSha256 = mutableMapOf<String, String>()

    private val _models = MutableStateFlow<List<LocalModelStatus>>(emptyList())
    val models: StateFlow<List<LocalModelStatus>> = _models.asStateFlow()

    init {
        ensureDirectories()
        refreshSync()
    }

    fun ensureDirectories() {
        ModelCategory.entries.forEach { cat ->
            File(primaryModelsRoot, cat.folderName).mkdirs()
            sideloadModelsRoot?.let { File(it, cat.folderName).mkdirs() }
        }
        testAudioDir.mkdirs()
        sideloadTestAudioDir?.mkdirs()
        benchmarksDir.mkdirs()
    }

    fun refreshSync(): List<LocalModelStatus> {
        ensureDirectories()
        val scanned = LocalModelScanner.scan(
            primaryModelsRoot = primaryModelsRoot,
            sideloadModelsRoot = sideloadModelsRoot,
            cachedSha256ById = cachedSha256.toMap(),
            expectedSha256ById = customExpectedSha256.toMap()
        )
        _models.value = scanned
        return scanned
    }

    suspend fun refresh(): List<LocalModelStatus> = withContext(Dispatchers.IO) {
        refreshSync()
    }

    fun getStatus(modelId: String): LocalModelStatus? {
        return _models.value.firstOrNull { it.spec.id.equals(modelId, ignoreCase = true) }
    }

    fun resolveModelFile(modelId: String): File? {
        val current = getStatus(modelId)?.resolvedFile
        if (current != null && current.exists()) return current
        return refreshSync().firstOrNull { it.spec.id.equals(modelId, ignoreCase = true) }?.resolvedFile
    }

    fun resolvePreferredLlmForTier(isTier2OrNight: Boolean): LocalModelStatus? {
        val list = _models.value.ifEmpty { refreshSync() }
        val preferredOrder = if (isTier2OrNight) {
            listOf(
                "gemma-4-e4b",
                "gemma-4-e2b",
                "qwen3-1.7b",
                "lfm3-1.7b",
                "functiongemma-270m",
                "qwen3-0.6b-q8",
                "qwen3-0.6b-int4",
                "gemma-3-1b",
                "gemma-3-270m"
            )
        } else {
            listOf(
                "gemma-4-e2b",
                "gemma-4-e4b",
                "qwen3-1.7b",
                "lfm3-1.7b",
                "functiongemma-270m",
                "qwen3-0.6b-q8",
                "qwen3-0.6b-int4",
                "gemma-3-1b",
                "gemma-3-270m"
            )
        }
        for (id in preferredOrder) {
            val found = list.firstOrNull { it.spec.id == id && it.isPresent }
            if (found != null) return found
        }
        return null
    }

    fun listTestAudioFiles(): List<File> {
        val dirs = listOfNotNull(testAudioDir, sideloadTestAudioDir)
        return dirs.flatMap { dir ->
            dir.listFiles()?.filter { it.isFile && it.length() > 44 } ?: emptyList()
        }.sortedByDescending { it.lastModified() }
    }

    suspend fun computeAndStoreSha256(modelId: String, expectedHex: String? = null): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val target = resolveModelFile(modelId)
                ?: throw IllegalStateException("Model '$modelId' is not present in models/ directory.")
            val hash = LocalModelScanner.computeSha256(target)
            cachedSha256[modelId] = hash
            if (!expectedHex.isNullOrBlank()) {
                customExpectedSha256[modelId] = expectedHex.trim().lowercase()
            }
            refreshSync()
            hash
        }
    }

    suspend fun importModelFileFromUri(slot: ModelSlotSpec, uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            ensureDirectories()
            val resolver = context.contentResolver
            val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            val destFile = if (slot.isDirectorySlot) {
                val targetDir = File(File(primaryModelsRoot, slot.category.folderName), slot.relativePath).apply { mkdirs() }
                File(targetDir, displayName ?: "model_file.bin")
            } else {
                File(File(primaryModelsRoot, slot.category.folderName), slot.relativePath)
            }
            val tmpFile = File(destFile.parentFile, "${destFile.name}.part")
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buf = ByteArray(1024 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                    }
                    output.fd.sync()
                }
            } ?: throw IllegalStateException("Unable to open selected file URI.")
            if (destFile.exists()) destFile.delete()
            if (!tmpFile.renameTo(destFile)) {
                throw IllegalStateException("Failed moving imported model into ${destFile.absolutePath}")
            }
            cachedSha256.remove(slot.id)
            refreshSync()
            destFile
        }
    }

    suspend fun importTestAudioFromUri(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            ensureDirectories()
            val resolver = context.contentResolver
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: "bench_${System.currentTimeMillis()}.wav"
            val dest = File(testAudioDir, name)
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("Unable to read selected audio URI.")
            dest
        }
    }

    fun sideloadDirectoryHint(): String {
        val base = sideloadModelsRoot?.absolutePath ?: "/sdcard/Android/data/${context.packageName}/files/models"
        return base
    }

    suspend fun deleteModel(modelId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val spec = LocalModelScanner.CATALOG.firstOrNull { it.id.equals(modelId, ignoreCase = true) }
                ?: throw IllegalArgumentException("Unknown model '$modelId'")
            require(!spec.isVirtualSharedLlm) { "Cannot delete virtual shared slot '$modelId'" }
            val names = listOf(spec.relativePath) + spec.alternateFileNames
            val roots = listOfNotNull(primaryModelsRoot, sideloadModelsRoot)
            var deletedAny = false
            val failedPaths = mutableListOf<String>()
            for (root in roots) {
                val catDir = File(root, spec.category.folderName)
                for (name in names) {
                    val target = File(catDir, name)
                    if (target.exists()) {
                        val deleted = target.deleteRecursively() && !target.exists()
                        if (deleted) {
                            deletedAny = true
                        } else {
                            failedPaths += target.name
                        }
                    }
                    val partTarget = File(catDir, "$name.part")
                    if (partTarget.exists()) {
                        val deleted = partTarget.delete() && !partTarget.exists()
                        if (deleted) {
                            deletedAny = true
                        } else {
                            failedPaths += partTarget.name
                        }
                    }
                }
            }
            if (failedPaths.isNotEmpty()) {
                throw IllegalStateException(
                    "Could not delete ${failedPaths.joinToString(", ")} (file in use or permission denied)."
                )
            }
            if (!deletedAny) {
                throw IllegalStateException("No installed files found on disk for ${spec.displayName}.")
            }
            cachedSha256.remove(spec.id)
            refreshSync()
            Unit
        }
    }
}
