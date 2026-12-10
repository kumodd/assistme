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
    EMBEDDINGS("embeddings", "Embeddings")
}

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
    val expectedSha256: String? = null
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
            description = "Primary 12GB RAM model (~2.6 GB, 2K–4K ctx, multimodal audio capable)",
            relativePath = "gemma-4-E2B-it.litertlm",
            alternateFileNames = listOf("gemma-4-e2b-it.litertlm", "gemma4-e2b-it.litertlm"),
            recommendedTier = "Tier 1 (12GB)",
            defaultContextTokens = 4_096,
            supportsAudioEncoder = true
        ),
        ModelSlotSpec(
            id = "gemma-4-e4b",
            category = ModelCategory.LLM,
            displayName = "Gemma 4 E4B-IT",
            description = "Primary 16GB/24GB & 12GB Night Deep Brief (~3.65 GB, 4K–8K ctx)",
            relativePath = "gemma-4-E4B-it.litertlm",
            alternateFileNames = listOf("gemma-4-e4b-it.litertlm", "gemma4-e4b-it.litertlm"),
            recommendedTier = "Tier 2 (16–24GB) & 12GB Night",
            defaultContextTokens = 8_192,
            supportsAudioEncoder = true
        ),
        ModelSlotSpec(
            id = "qwen3-1.7b",
            category = ModelCategory.LLM,
            displayName = "Qwen3 1.7B",
            description = "Benchmark alternative for JSON extraction & Hinglish synthesis",
            relativePath = "Qwen3-1.7B.litertlm",
            alternateFileNames = listOf("qwen3-1.7b.litertlm"),
            recommendedTier = "Benchmark",
            defaultContextTokens = 4_096
        ),
        ModelSlotSpec(
            id = "lfm3-1.7b",
            category = ModelCategory.LLM,
            displayName = "LFM3 1.7B LiteRT",
            description = "Benchmark alternative for fast prefill/decode efficiency",
            relativePath = "LFM3-1.7B-LiteRT.litertlm",
            alternateFileNames = listOf("LFM3-1.7B.litertlm", "lfm3-1.7b-litert.litertlm"),
            recommendedTier = "Benchmark",
            defaultContextTokens = 4_096
        ),
        ModelSlotSpec(
            id = "functiongemma-270m",
            category = ModelCategory.LLM,
            displayName = "FunctionGemma 270M Mobile Actions",
            description = "Ultra-lightweight action-item & tool-calling test model",
            relativePath = "functiongemma-270m-ft-mobile-actions.litertlm",
            alternateFileNames = listOf("functiongemma-270m.litertlm"),
            recommendedTier = "Tool Calling Test",
            defaultContextTokens = 2_048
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
            recommendedTier = "Primary Hinglish"
        ),
        ModelSlotSpec(
            id = "whisper_turbo",
            category = ModelCategory.ASR,
            displayName = "Whisper Large v3 Turbo",
            description = "Turnkey fallback (Q4_K_M/Q5_K_M/Q8_0 .bin or sherpa-onnx)",
            relativePath = "whisper-large-v3-turbo",
            alternateFileNames = listOf("whisper-v3-turbo", "ggml-large-v3-turbo-q4_k_m.bin", "ggml-large-v3-turbo-q8_0.bin"),
            isDirectorySlot = true,
            recommendedTier = "Fallback"
        ),
        ModelSlotSpec(
            id = "indic_conformer",
            category = ModelCategory.ASR,
            displayName = "IndicConformer (AI4Bharat)",
            description = "Ultra-low battery Hindi 120M / Multilingual 600M via sherpa-onnx",
            relativePath = "indic-conformer",
            alternateFileNames = listOf("indicconformer-hi-120m", "indicconformer-ml-600m"),
            isDirectorySlot = true,
            recommendedTier = "Ultra-Low Battery"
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
            recommendedTier = "Primary RAG"
        ),
        ModelSlotSpec(
            id = "multilingual-e5-small",
            category = ModelCategory.EMBEDDINGS,
            displayName = "Multilingual-E5-Small (ONNX)",
            description = "Lightweight INT8 ONNX benchmark embedder (384-dim)",
            relativePath = "multilingual-e5-small",
            alternateFileNames = listOf("e5-small"),
            isDirectorySlot = true,
            recommendedTier = "Benchmark RAG"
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
                        val files = target.walkTopDown().filter { it.isFile && it.length() > 0 }.toList()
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
            listOf("gemma-4-e4b", "gemma-4-e2b", "qwen3-1.7b", "lfm3-1.7b", "functiongemma-270m")
        } else {
            listOf("gemma-4-e2b", "gemma-4-e4b", "qwen3-1.7b", "lfm3-1.7b", "functiongemma-270m")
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
}
