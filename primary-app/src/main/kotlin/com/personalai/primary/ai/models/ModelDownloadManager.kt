package com.personalai.primary.ai.models

import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.kiosk.KioskModeManager
import com.personalai.primary.security.PrimaryCredentialsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

enum class ModelDownloadState {
    IDLE,
    QUEUED,
    DOWNLOADING,
    EXTRACTING,
    COMPLETED,
    CANCELLED,
    FAILED;

    val isActive: Boolean
        get() = this == QUEUED || this == DOWNLOADING || this == EXTRACTING
}

data class ModelDownloadProgress(
    val modelId: String,
    val state: ModelDownloadState = ModelDownloadState.IDLE,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val currentFileName: String = "",
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Pure JVM HTTPS/archive helpers for [ModelDownloadManager] and unit tests.
 */
object ModelDownloadUtils {

    private val blockedHosts = setOf("127.0.0.1", "localhost", "::1", "[::1]", "0.0.0.0")
    private val allowedHostSuffixes = listOf(
        "huggingface.co",
        "hf.co",
        "github.com",
        "githubusercontent.com",
        "cloudfront.net",
        "xethub.hf.co"
    )

    fun isTrustedDownloadHost(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h.isBlank() || h in blockedHosts) return false
        return allowedHostSuffixes.any { suffix -> h == suffix || h.endsWith(".$suffix") }
    }

    fun validateHttpsUrl(rawUrl: String): Result<URL> = runCatching {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "URL cannot be empty." }
        val parsed = URL(trimmed)
        require(parsed.protocol.equals("https", ignoreCase = true)) {
            "Only HTTPS model download URLs are permitted (got '${parsed.protocol}')."
        }
        val host = parsed.host.lowercase()
        require(host.isNotBlank() && host !in blockedHosts) {
            "Loopback/local host URLs are forbidden for model downloads ($host)."
        }
        require(isTrustedDownloadHost(host)) {
            "Untrusted model download host '$host'. Only approved HTTPS model hosts are permitted."
        }
        parsed
    }

    /**
     * Attach Hugging Face Bearer token strictly to huggingface.co hosts, never to CDN redirect targets
     * (CloudFront / XetHub / CAS) which reject or strip foreign Authorization headers.
     */
    fun shouldAttachHfAuth(host: String?): Boolean {
        val h = host?.trim()?.lowercase().orEmpty()
        return h == "huggingface.co" || h.endsWith(".huggingface.co")
    }

    /**
     * Extracts a `.tar.bz2` archive safely into [destDir] with canonical-path Zip-Slip protection
     * and automatic stripping of a single common top-level archive folder if present.
     */
    fun extractTarBz2Safely(
        archiveFile: File,
        destDir: File,
        onEntryExtracted: ((Int) -> Unit)? = null
    ) {
        require(archiveFile.exists() && archiveFile.isFile) {
            "Archive does not exist: ${archiveFile.absolutePath}"
        }
        if (!destDir.exists()) destDir.mkdirs()

        val stagingDir = File(destDir.parentFile ?: destDir, ".extract_${System.nanoTime()}")
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        stagingDir.mkdirs()

        try {
            val stagingCanonical = stagingDir.canonicalPath + File.separator
            var entryCount = 0
            BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { bzIn ->
                TarArchiveInputStream(bzIn).use { tarIn ->
                    while (true) {
                        val entry: TarArchiveEntry = tarIn.nextEntry ?: break
                        val cleanName = entry.name.trimStart('/', '.')
                        if (cleanName.isEmpty() || cleanName.contains("..")) continue
                        val outFile = File(stagingDir, cleanName)
                        val outCanonical = outFile.canonicalPath
                        if (!outCanonical.startsWith(stagingCanonical) && outCanonical != stagingDir.canonicalPath) {
                            throw SecurityException("Blocked path-traversal tar entry: ${entry.name}")
                        }
                        if (entry.isSymbolicLink || entry.isLink) continue
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val read = tarIn.read(buf)
                                    if (read <= 0) break
                                    fos.write(buf, 0, read)
                                }
                            }
                            entryCount++
                            onEntryExtracted?.invoke(entryCount)
                        }
                    }
                }
            }

            // If everything unpacked into a single top-level directory, unwrap it directly into destDir.
            val topChildren = stagingDir.listFiles().orEmpty()
            val sourceRoot = if (topChildren.size == 1 && topChildren[0].isDirectory) {
                topChildren[0]
            } else {
                stagingDir
            }

            val destCanonical = destDir.canonicalPath + File.separator
            sourceRoot.walkTopDown().forEach { src ->
                if (src == sourceRoot) return@forEach
                val rel = src.relativeTo(sourceRoot).path
                val dst = File(destDir, rel)
                if (!dst.canonicalPath.startsWith(destCanonical)) {
                    throw SecurityException("Blocked target path traversal: $rel")
                }
                if (src.isDirectory) {
                    dst.mkdirs()
                } else {
                    dst.parentFile?.mkdirs()
                    if (dst.exists()) dst.delete()
                    if (!src.renameTo(dst)) {
                        src.copyTo(dst, overwrite = true)
                    }
                }
            }
        } finally {
            stagingDir.deleteRecursively()
        }
    }
}

private data class QueuedModelDownload(
    val modelId: String,
    val customUrlOverride: String? = null,
    val forceRedownload: Boolean = false
)

@Singleton
class ModelDownloadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val localModelRegistry: LocalModelRegistry,
    private val credentialsStore: PrimaryCredentialsStore,
    private val settingsRepo: PrimarySettingsRepository,
    private val kioskModeManager: KioskModeManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueChannel = Channel<QueuedModelDownload>(Channel.UNLIMITED)
    private val cancelledIds = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    @Volatile
    private var activeModelId: String? = null
    @Volatile
    private var activeJob: Job? = null

    private val _downloads = MutableStateFlow<Map<String, ModelDownloadProgress>>(emptyMap())
    val downloads: StateFlow<Map<String, ModelDownloadProgress>> = _downloads.asStateFlow()

    val activeDownloadCount: StateFlow<Int> = _downloads
        .map { map -> map.values.count { it.state.isActive } }
        .stateIn(scope, SharingStarted.Eagerly, 0)

    init {
        scope.launch {
            for (task in queueChannel) {
                if (cancelledIds.remove(task.modelId)) {
                    updateProgress(task.modelId) { it.copy(state = ModelDownloadState.CANCELLED, speedBytesPerSec = 0L) }
                    continue
                }
                val job = launch {
                    runSingleDownload(task)
                }
                activeModelId = task.modelId
                activeJob = job
                job.join()
                activeModelId = null
                activeJob = null
                if (_downloads.value.values.none { it.state.isActive }) {
                    ModelDownloadService.stopIfIdle(context)
                }
            }
        }
    }

    fun enqueueDownload(
        modelId: String,
        customUrlOverride: String? = null,
        forceRedownload: Boolean = false
    ): Result<String> = runCatching {
        if (!kioskModeManager.canDownloadModels()) {
            throw SecurityException("Model downloads are disabled outside administrator maintenance mode.")
        }
        val spec = LocalModelScanner.CATALOG.firstOrNull { it.id.equals(modelId, ignoreCase = true) }
            ?: throw IllegalArgumentException("Unknown model '$modelId'")
        require(!spec.isVirtualSharedLlm) { "Gemma 4 Native Audio shares Gemma 4 LLM weights; download Gemma 4 E2B or E4B instead." }

        val existingStatus = localModelRegistry.getStatus(spec.id)
        if (!forceRedownload && existingStatus?.isPresent == true) {
            updateProgress(spec.id) {
                ModelDownloadProgress(
                    modelId = spec.id,
                    state = ModelDownloadState.COMPLETED,
                    bytesDownloaded = existingStatus.sizeBytes,
                    totalBytes = existingStatus.sizeBytes,
                    currentFileName = existingStatus.spec.relativePath
                )
            }
            return@runCatching "${spec.displayName} is already installed locally."
        }

        val currentState = _downloads.value[spec.id]?.state
        if (currentState?.isActive == true) {
            return@runCatching "${spec.displayName} download already in progress."
        }

        if (customUrlOverride != null) {
            ModelDownloadUtils.validateHttpsUrl(customUrlOverride).getOrThrow()
        } else {
            require(spec.downloadFiles.isNotEmpty()) { "No verified download URL configured for ${spec.displayName}." }
            spec.downloadFiles.forEach { ModelDownloadUtils.validateHttpsUrl(it.url).getOrThrow() }
        }

        cancelledIds.remove(spec.id)
        updateProgress(spec.id) {
            ModelDownloadProgress(
                modelId = spec.id,
                state = ModelDownloadState.QUEUED,
                bytesDownloaded = 0L,
                totalBytes = spec.approxDownloadSizeMb * 1024L * 1024L,
                currentFileName = spec.relativePath
            )
        }
        ModelDownloadService.start(context)
        queueChannel.trySend(QueuedModelDownload(spec.id, customUrlOverride, forceRedownload))
        "Queued one-time download: ${spec.displayName}"
    }

    fun enqueueRecommendedPack(isTier2: Boolean, detectedRamGb: Float = 12f): Int {
        val targets = RecommendedPackResolver
            .resolve(isModeA = isTier2, detectedRamGb = detectedRamGb)
            .items
            .map { it.modelId }
        var queued = 0
        for (id in targets) {
            val status = localModelRegistry.getStatus(id)
            if (status?.isPresent != true) {
                if (enqueueDownload(id).isSuccess) queued++
            }
        }
        return queued
    }

    fun enqueueDownloadAllMissing(includeGated: Boolean = credentialsStore.hasHuggingFaceToken()): Int {
        val statuses = localModelRegistry.refreshSync()
        var queued = 0
        for (st in statuses) {
            val spec = st.spec
            if (spec.isVirtualSharedLlm || st.isPresent || spec.downloadFiles.isEmpty()) continue
            if (spec.requiresHfToken && !includeGated) continue
            if (enqueueDownload(spec.id).isSuccess) queued++
        }
        return queued
    }

    fun cancelDownload(modelId: String) {
        cancelledIds.add(modelId)
        if (activeModelId == modelId) {
            activeJob?.cancel(CancellationException("Cancelled by user"))
        }
        updateProgress(modelId) {
            it.copy(
                state = ModelDownloadState.CANCELLED,
                speedBytesPerSec = 0L,
                errorMessage = "Download cancelled"
            )
        }
    }

    fun cancelAllDownloads() {
        _downloads.value.keys.forEach { id ->
            if (_downloads.value[id]?.state?.isActive == true) {
                cancelDownload(id)
            }
        }
    }

    private suspend fun runSingleDownload(task: QueuedModelDownload) {
        val spec = LocalModelScanner.CATALOG.firstOrNull { it.id == task.modelId } ?: return
        val filesToFetch = if (!task.customUrlOverride.isNullOrBlank()) {
            listOf(ModelDownloadFile(task.customUrlOverride.trim(), File(spec.relativePath).name))
        } else {
            spec.downloadFiles
        }

        localModelRegistry.ensureDirectories()
        val rootCatDir = File(localModelRegistry.primaryModelsRoot, spec.category.folderName).apply { mkdirs() }
        val destinationDir = if (spec.isDirectorySlot) {
            File(rootCatDir, spec.relativePath).apply { mkdirs() }
        } else {
            rootCatDir
        }

        // Check free disk space with 128 MB buffer
        val stat = runCatching { StatFs(rootCatDir.absolutePath) }.getOrNull()
        val availBytes = stat?.availableBytes ?: Long.MAX_VALUE
        val estimatedBytes = spec.approxDownloadSizeMb * 1024L * 1024L
        if (availBytes < estimatedBytes + 128L * 1024L * 1024L) {
            updateProgress(spec.id) {
                it.copy(
                    state = ModelDownloadState.FAILED,
                    speedBytesPerSec = 0L,
                    errorMessage = "Insufficient free space (~${spec.approxDownloadSizeMb} MB needed, ${availBytes / (1024L * 1024L)} MB free)"
                )
            }
            return
        }

        val hfToken = credentialsStore.getHuggingFaceToken()
        var aggregateDownloadedOffset = 0L

        try {
            for (fileSpec in filesToFetch) {
                coroutineContext.ensureActive()
                if (cancelledIds.contains(spec.id)) throw CancellationException("Cancelled")

                val finalTarget = if (fileSpec.isTarBz2Archive) {
                    File(destinationDir, fileSpec.targetFileName)
                } else if (spec.isDirectorySlot) {
                    File(destinationDir, fileSpec.targetFileName)
                } else {
                    File(rootCatDir, spec.relativePath)
                }
                val partFile = File(finalTarget.parentFile ?: destinationDir, "${finalTarget.name}.part")

                if (task.forceRedownload) {
                    if (finalTarget.exists()) finalTarget.delete()
                    if (partFile.exists()) partFile.delete()
                }

                streamHttpsFileWithResume(
                    modelId = spec.id,
                    displayFileName = fileSpec.targetFileName,
                    urlString = fileSpec.url,
                    hfToken = hfToken,
                    partFile = partFile,
                    finalTarget = finalTarget,
                    baseBytesOffset = aggregateDownloadedOffset,
                    approxTotalBytes = (spec.approxDownloadSizeMb * 1024L * 1024L).coerceAtLeast(1L)
                )

                aggregateDownloadedOffset += finalTarget.length()

                if (fileSpec.isTarBz2Archive) {
                    updateProgress(spec.id) {
                        it.copy(
                            state = ModelDownloadState.EXTRACTING,
                            speedBytesPerSec = 0L,
                            currentFileName = "Extracting ${fileSpec.targetFileName}..."
                        )
                    }
                    ModelDownloadUtils.extractTarBz2Safely(finalTarget, destinationDir)
                    finalTarget.delete()
                }
            }

            val refreshed = localModelRegistry.refresh()
            val finalStatus = refreshed.firstOrNull { it.spec.id == spec.id }
            if (finalStatus?.isPresent == true) {
                activateDownloadedModelIfDefaultMissing(spec)
            }
            val installedBytes = finalStatus?.sizeBytes ?: aggregateDownloadedOffset
            updateProgress(spec.id) {
                ModelDownloadProgress(
                    modelId = spec.id,
                    state = ModelDownloadState.COMPLETED,
                    bytesDownloaded = installedBytes,
                    totalBytes = installedBytes,
                    speedBytesPerSec = 0L,
                    currentFileName = spec.relativePath,
                    errorMessage = null
                )
            }
        } catch (_: CancellationException) {
            cancelledIds.remove(spec.id)
            updateProgress(spec.id) {
                it.copy(state = ModelDownloadState.CANCELLED, speedBytesPerSec = 0L, errorMessage = "Cancelled")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed downloading model '${spec.id}': ${t.message}", t)
            updateProgress(spec.id) {
                it.copy(
                    state = ModelDownloadState.FAILED,
                    speedBytesPerSec = 0L,
                    errorMessage = t.message ?: "Download failed"
                )
            }
        }
    }

    private suspend fun activateDownloadedModelIfDefaultMissing(spec: ModelSlotSpec) {
        val cur = settingsRepo.getSettings()
        when (spec.category) {
            ModelCategory.ASR -> {
                if (cur.asrBackendId != AsrBackendId.ANDROID_ON_DEVICE_FALLBACK &&
                    localModelRegistry.resolveModelFile(cur.asrBackendId.wireId) == null
                ) {
                    settingsRepo.setAsrBackendId(AsrBackendId.fromWireId(spec.id))
                }
            }
            ModelCategory.EMBEDDINGS -> {
                if (cur.embeddingBackendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK &&
                    localModelRegistry.resolveModelFile(cur.embeddingBackendId.wireId) == null
                ) {
                    settingsRepo.setEmbeddingBackendId(EmbeddingBackendId.fromWireId(spec.id))
                }
            }
            ModelCategory.LLM -> {
                if (cur.preferredLlmModelId != "auto" &&
                    localModelRegistry.resolveModelFile(cur.preferredLlmModelId) == null
                ) {
                    settingsRepo.setPreferredLlmModelId(spec.id)
                }
            }
            ModelCategory.SPEAKER -> Unit
        }
    }

    private suspend fun streamHttpsFileWithResume(
        modelId: String,
        displayFileName: String,
        urlString: String,
        hfToken: String?,
        partFile: File,
        finalTarget: File,
        baseBytesOffset: Long,
        approxTotalBytes: Long
    ) {
        val existingPartLen = if (partFile.exists()) partFile.length() else 0L
        val connection = openFollowingRedirects(urlString, hfToken, resumeFromByte = existingPartLen)
        try {
            val code = connection.responseCode
            val resumeAccepted = code == HttpURLConnection.HTTP_PARTIAL && existingPartLen > 0L
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED || code == HttpURLConnection.HTTP_FORBIDDEN) {
                throw IOException("HTTP $code — requires Hugging Face token / license acceptance in HF repo.")
            }
            if (code == 416) {
                // Local .part exceeds remote size; restart cleanly
                partFile.delete()
                connection.disconnect()
                return streamHttpsFileWithResume(
                    modelId, displayFileName, urlString, hfToken, partFile, finalTarget, baseBytesOffset, approxTotalBytes
                )
            }
            if (code !in 200..299) {
                throw IOException("HTTP $code downloading $displayFileName")
            }

            val contentLenHeader = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
            val currentFileBytes = if (resumeAccepted) existingPartLen else 0L
            val fileTotalBytes = when {
                resumeAccepted && contentLenHeader > 0L -> existingPartLen + contentLenHeader
                contentLenHeader > 0L -> contentLenHeader
                else -> approxTotalBytes
            }

            if (!resumeAccepted && partFile.exists()) {
                partFile.delete()
            }

            var writtenThisFile = currentFileBytes
            var lastReportMs = SystemClock.elapsedRealtime()
            var bytesSinceLastReport = 0L

            BufferedInputStream(connection.inputStream, 64 * 1024).use { input ->
                FileOutputStream(partFile, resumeAccepted).use { output ->
                    val buf = ByteArray(128 * 1024)
                    while (coroutineContext.isActive && !cancelledIds.contains(modelId)) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        writtenThisFile += read
                        bytesSinceLastReport += read

                        val nowMs = SystemClock.elapsedRealtime()
                        val elapsedMs = nowMs - lastReportMs
                        if (elapsedMs >= 350L) {
                            val speedBps = (bytesSinceLastReport * 1000L) / elapsedMs.coerceAtLeast(1L)
                            updateProgress(modelId) {
                                ModelDownloadProgress(
                                    modelId = modelId,
                                    state = ModelDownloadState.DOWNLOADING,
                                    bytesDownloaded = baseBytesOffset + writtenThisFile,
                                    totalBytes = maxOf(baseBytesOffset + fileTotalBytes, approxTotalBytes),
                                    speedBytesPerSec = speedBps,
                                    currentFileName = displayFileName
                                )
                            }
                            lastReportMs = nowMs
                            bytesSinceLastReport = 0L
                        }
                    }
                    output.fd.sync()
                }
            }

            if (cancelledIds.contains(modelId)) {
                throw CancellationException("Download cancelled")
            }
            if (finalTarget.exists()) finalTarget.delete()
            if (!partFile.renameTo(finalTarget)) {
                partFile.copyTo(finalTarget, overwrite = true)
                partFile.delete()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun openFollowingRedirects(
        startUrl: String,
        hfToken: String?,
        resumeFromByte: Long
    ): HttpURLConnection {
        var currentUrl = ModelDownloadUtils.validateHttpsUrl(startUrl).getOrThrow()
        for (hop in 0..8) {
            val conn = (currentUrl.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Sunbo-Android/1.1")
                if (resumeFromByte > 0L) {
                    setRequestProperty("Range", "bytes=$resumeFromByte-")
                }
                if (!hfToken.isNullOrBlank() && ModelDownloadUtils.shouldAttachHfAuth(currentUrl.host)) {
                    setRequestProperty("Authorization", "Bearer $hfToken")
                }
            }
            val code = conn.responseCode
            if (code in listOf(
                    HttpURLConnection.HTTP_MOVED_PERM,
                    HttpURLConnection.HTTP_MOVED_TEMP,
                    HttpURLConnection.HTTP_SEE_OTHER,
                    307,
                    308
                )
            ) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IOException("Redirect ($code) missing Location header")
                val resolved = URL(currentUrl, loc)
                currentUrl = ModelDownloadUtils.validateHttpsUrl(resolved.toString()).getOrThrow()
                continue
            }
            return conn
        }
        throw IOException("Too many HTTP redirects downloading model.")
    }

    private fun updateProgress(
        modelId: String,
        transform: (ModelDownloadProgress) -> ModelDownloadProgress
    ) {
        val prev = _downloads.value[modelId] ?: ModelDownloadProgress(modelId = modelId)
        val next = transform(prev)
        _downloads.value = _downloads.value + (modelId to next)
    }

    companion object {
        private const val TAG = "ModelDownloadManager"
    }
}
