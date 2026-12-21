package com.personalai.primary.sovereign.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothServerSocket
import android.util.Log
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.security.PrimaryEncryptedAudioStorage
import com.personalai.primary.sovereign.SovereignVaultSyncExporter
import com.personalai.primary.sovereign.UnifiedAudioIngestionCoordinator
import com.personalai.protocol.CaptureModePolicy
import com.personalai.protocol.SovereignL2capFraming
import com.personalai.protocol.SovereignSyncTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.FileOutputStream
import java.security.GeneralSecurityException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Serves GZIP-compressed, AES-256-GCM encrypted Sovereign Vault delta sync bundles and
 * bidirectional AES-256-GCM WAV audio streams (pull playback + iPhone->Android push ingestion)
 * over BLE L2CAP CoC (with GATT chunk fallback).
 */
@Singleton
class SovereignL2capServer @Inject constructor(
    private val syncExporter: SovereignVaultSyncExporter,
    private val syncedContentDao: SyncedContentDao,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val ingestionCoordinator: UnifiedAudioIngestionCoordinator,
    private val audioStorage: PrimaryEncryptedAudioStorage
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    private data class CompanionChannelSlot(
        val companionKey: String,
        val encryptionKey: ByteArray,
        val hmacKey: ByteArray?,
        val sessionContext: ByteArray,
        val requireAuth: Boolean,
        val serverSocket: BluetoothServerSocket,
        var acceptJob: Job? = null
    )

    private val companionChannels = LinkedHashMap<String, CompanionChannelSlot>()

    private val fallbackCache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean = size > 8
    }

    private fun storeCachedPayload(key: String, bytes: ByteArray) {
        fallbackCache[key] = bytes
    }

    private fun getCachedPayload(key: String): ByteArray? = fallbackCache[key]

    /**
     * Opens (or reuses) a persistent session L2CAP CoC server socket so concurrent delta sync,
     * audio clip playback, and iPhone->Android Journal upload requests never clobber one another.
     */
    @SuppressLint("MissingPermission")
    fun openChannelForSession(
        adapter: BluetoothAdapter,
        sessionEncryptionKey: ByteArray,
        sessionHmacKey: ByteArray? = null,
        sessionContext: ByteArray = ByteArray(0),
        requireAuth: Boolean = sessionHmacKey != null,
        precomputedDeltaKey: String? = null,
        precomputedDeltaGzip: ByteArray? = null,
        companionKey: String = "default"
    ): Int? {
        val encKeyCopy = sessionEncryptionKey.copyOf()
        val hmacKeyCopy = sessionHmacKey?.copyOf()
        val ctxCopy = sessionContext.copyOf()
        var staleSlotToClose: CompanionChannelSlot? = null

        synchronized(lock) {
            if (precomputedDeltaKey != null && precomputedDeltaGzip != null) {
                storeCachedPayload(precomputedDeltaKey, precomputedDeltaGzip)
            }
            val existing = companionChannels[companionKey]
            if (existing != null) {
                val keysChanged = !existing.encryptionKey.contentEquals(encKeyCopy) ||
                    !(existing.hmacKey ?: ByteArray(0)).contentEquals(hmacKeyCopy ?: ByteArray(0)) ||
                    !existing.sessionContext.contentEquals(ctxCopy) ||
                    existing.requireAuth != requireAuth
                if (!keysChanged && existing.acceptJob?.isActive == true) {
                    return existing.serverSocket.psm
                }
                companionChannels.remove(companionKey)
                staleSlotToClose = existing
            }
        }

        staleSlotToClose?.let { stale ->
            stale.acceptJob?.cancel()
            runCatching { stale.serverSocket.close() }
        }

        val socket = runCatching { adapter.listenUsingInsecureL2capChannel() }
            .onFailure { Log.w(TAG, "listenUsingInsecureL2capChannel failed: ${it.message}") }
            .getOrNull() ?: return null
        val psm = socket.psm
        val slot = CompanionChannelSlot(
            companionKey = companionKey,
            encryptionKey = encKeyCopy,
            hmacKey = hmacKeyCopy,
            sessionContext = ctxCopy,
            requireAuth = requireAuth,
            serverSocket = socket
        )
        Log.d(TAG, "Opened Sovereign L2CAP CoC server on PSM=$psm for companion=$companionKey (requireAuth=$requireAuth)")

        synchronized(lock) {
            companionChannels[companionKey]?.let { raced ->
                raced.acceptJob?.cancel()
                runCatching { raced.serverSocket.close() }
            }
            companionChannels[companionKey] = slot
        }

        val job = scope.launch {
            try {
                while (isActive) {
                    val clientSocket = try {
                        socket.accept(60_000)
                    } catch (e: Throwable) {
                        if (!isActive || synchronized(lock) { companionChannels[companionKey] !== slot }) break
                        val msg = e.message.orEmpty()
                        // BluetoothServerSocket.accept(timeout) throws IOException on idle accept timeout; keep listening while socket stays open.
                        if (msg.contains("timeout", ignoreCase = true) || msg.contains("Try again", ignoreCase = true)) {
                            continue
                        }
                        Log.w(TAG, "Sovereign L2CAP accept loop stopped for $companionKey: $msg")
                        break
                    }
                    scope.launch {
                        serveClientSocket(clientSocket, slot)
                    }
                }
            } finally {
                synchronized(lock) {
                    if (companionChannels[companionKey] === slot) {
                        companionChannels.remove(companionKey)
                    }
                }
                runCatching { socket.close() }
            }
        }
        slot.acceptJob = job
        return psm
    }

    private suspend fun serveClientSocket(
        clientSocket: android.bluetooth.BluetoothSocket,
        slot: CompanionChannelSlot
    ) {
        val sessionEncryptionKey = slot.encryptionKey
        val sessionHmacKey = slot.hmacKey
        val sessionContext = slot.sessionContext
        val requireAuth = slot.requireAuth

        try {
            clientSocket.use { sock ->
                val input = sock.inputStream
                val output = sock.outputStream
                while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                    val req = try {
                        SovereignL2capFraming.readRequest(
                            input = input,
                            sessionHmacKey = sessionHmacKey,
                            sessionContext = sessionContext,
                            requireAuth = requireAuth
                        )
                    } catch (sec: GeneralSecurityException) {
                        Log.w(TAG, "Rejected unauthorized L2CAP request: ${sec.message}")
                        runCatching {
                            SovereignL2capFraming.writeErrorStatus(
                                output,
                                SovereignL2capFraming.STATUS_UNAUTHORIZED
                            )
                        }
                        break
                    } catch (_: Throwable) {
                        break
                    } ?: break

                    when (req) {
                        is SovereignL2capFraming.Request.VaultDelta -> {
                            val gzipRes = runCatching {
                                loadOrBuildDeltaGzip(req.sinceRevision, req.sinceTimestampMs)
                            }
                            if (gzipRes.isFailure) {
                                SovereignL2capFraming.writeErrorStatus(output, SovereignL2capFraming.STATUS_ERROR)
                                continue
                            }
                            SovereignL2capFraming.streamEncryptedPayload(
                                out = output,
                                aadContext = "sv_delta|${req.sinceRevision}",
                                payloadBytes = gzipRes.getOrThrow(),
                                resumeOffsetBytes = req.resumeOffsetBytes,
                                sessionEncryptionKey = sessionEncryptionKey
                            )
                        }
                        is SovereignL2capFraming.Request.AudioClip -> {
                            val wavRes = loadAudioClipWav(req.segmentId)
                            if (wavRes.isFailure) {
                                val status = if (wavRes.exceptionOrNull() is NoSuchElementException) {
                                    SovereignL2capFraming.STATUS_NOT_FOUND
                                } else {
                                    SovereignL2capFraming.STATUS_ERROR
                                }
                                SovereignL2capFraming.writeErrorStatus(output, status)
                                continue
                            }
                            SovereignL2capFraming.streamEncryptedPayload(
                                out = output,
                                aadContext = "sv_audio|${req.segmentId}",
                                payloadBytes = wavRes.getOrThrow(),
                                resumeOffsetBytes = req.resumeOffsetBytes,
                                sessionEncryptionKey = sessionEncryptionKey
                            )
                        }
                        is SovereignL2capFraming.Request.PushAudioSegment -> {
                            handleInboundPushAudioSegment(
                                req = req,
                                input = input,
                                output = output,
                                sessionEncryptionKey = sessionEncryptionKey
                            )
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Sovereign L2CAP client stream closed: ${t.message}")
        }
    }

    fun cachePayloadForGattFallback(key: String, bytes: ByteArray) = synchronized(lock) {
        storeCachedPayload(key, bytes)
    }

    suspend fun readChunkForGattFallback(
        key: String,
        byteOffset: Long,
        maxBytes: Int
    ): Result<Triple<ByteArray, Long, Boolean>> {
        val bytes = synchronized(lock) {
            getCachedPayload(key)
        } ?: if (key.startsWith("audio:")) {
            val segId = key.removePrefix("audio:")
            val res = loadAudioClipWav(segId)
            if (res.isFailure) return Result.failure(res.exceptionOrNull()!!)
            res.getOrThrow().also { cachePayloadForGattFallback(key, it) }
        } else {
            return Result.failure(NoSuchElementException("Fallback payload not found for $key"))
        }

        val total = bytes.size.toLong()
        val start = byteOffset.toInt().coerceIn(0, bytes.size)
        val end = minOf(bytes.size, start + maxBytes.coerceIn(256, 4_096))
        val slice = bytes.copyOfRange(start, end)
        val eof = end >= bytes.size
        return Result.success(Triple(slice, total, eof))
    }

    suspend fun loadAudioClipWav(segmentId: String): Result<ByteArray> = runCatching {
        val key = "audio:$segmentId"
        synchronized(lock) {
            getCachedPayload(key)?.let { return@runCatching it }
        }
        val segment = syncedContentDao.getSegment(segmentId)
            ?: throw NoSuchElementException("Segment not found on Sovereign Vault")
        if (segment.audioDeleted || segment.localEncryptedAudioPath.isBlank()) {
            throw NoSuchElementException("Audio clip was cleaned up by retention policy")
        }
        val wav = audioStorage.decryptWavBytes(
            relativePath = segment.localEncryptedAudioPath,
            sessionId = segment.sessionId,
            segmentId = segment.segmentId
        )
        synchronized(lock) {
            storeCachedPayload(key, wav)
        }
        wav
    }

    private suspend fun handleInboundPushAudioSegment(
        req: SovereignL2capFraming.Request.PushAudioSegment,
        input: java.io.InputStream,
        output: java.io.OutputStream,
        sessionEncryptionKey: ByteArray
    ) {
        val meta = ingestionCoordinator.getPendingSegmentMeta(req.segmentId)
        val conv = executiveDao.getConversationSession(req.sessionId)
        val resolvedModeName = meta?.captureModeName ?: conv?.captureMode?.name
        val resolvedCaptureDevice = meta?.captureDeviceName ?: conv?.captureDevice
        val resolvedSourceDevice = meta?.sourceDeviceId ?: conv?.sourceDeviceId
        if (resolvedModeName != null && !CaptureModePolicy.canCompanionPushAudio(resolvedModeName, resolvedCaptureDevice, resolvedSourceDevice)) {
            Log.w(TAG, "Rejected L2CAP push for disallowed mode=$resolvedModeName device=$resolvedCaptureDevice session=${req.sessionId}")
            SovereignL2capFraming.writeStatusLong(output, SovereignL2capFraming.STATUS_UNAUTHORIZED, 0L)
            return
        }
        if (ingestionCoordinator.isSegmentAlreadyCommitted(req.segmentId, req.sha256Hex)) {
            SovereignL2capFraming.writeStatusLong(output, SovereignL2capFraming.STATUS_ALREADY_COMMITTED, req.totalBytes)
            return
        }

        val serverResumeOffset = ingestionCoordinator.getResumeOffsetForPush(
            sessionId = req.sessionId,
            segmentId = req.segmentId,
            expectedTotalBytes = req.totalBytes,
            expectedShaHex = req.sha256Hex
        )
        val effectiveOffset = minOf(serverResumeOffset, req.resumeOffsetBytes.coerceAtLeast(0L))
        val partFile = audioStorage.getPartFile(req.segmentId)
        partFile.parentFile?.mkdirs()
        if (effectiveOffset == 0L && partFile.exists()) {
            audioStorage.deletePartFile(req.segmentId)
        } else if (effectiveOffset > 0L && partFile.exists() && partFile.length() != effectiveOffset) {
            runCatching { java.io.RandomAccessFile(partFile, "rw").use { it.setLength(effectiveOffset) } }
                .onFailure {
                    audioStorage.deletePartFile(req.segmentId)
                }
        }

        SovereignL2capFraming.writeStatusLong(output, SovereignL2capFraming.STATUS_OK, effectiveOffset)

        val receiveRes = runCatching {
            FileOutputStream(partFile, effectiveOffset > 0L).use { fos ->
                SovereignL2capFraming.receiveEncryptedPayload(
                    input = input,
                    aadContext = "sv_push|${req.sessionId}|${req.segmentId}",
                    resumeOffsetBytes = effectiveOffset,
                    sessionEncryptionKey = sessionEncryptionKey,
                    onChunk = { chunk ->
                        fos.write(chunk)
                    }
                )
                fos.flush()
            }
        }
        if (receiveRes.isFailure) {
            val err = receiveRes.exceptionOrNull()
            Log.w(TAG, "L2CAP push stream failed for ${req.segmentId}: ${err?.javaClass?.simpleName}: ${err?.message}")
            runCatching {
                SovereignL2capFraming.writeStatusLong(output, SovereignL2capFraming.STATUS_ERROR, if (partFile.exists()) partFile.length() else 0L)
            }
            return
        }

        val commitRes = ingestionCoordinator.commitStagedPartFile(
            sessionId = req.sessionId,
            segmentId = req.segmentId,
            expectedSha256Hex = req.sha256Hex
        )
        commitRes.fold(
            onSuccess = { resp ->
                if (resp.verified) {
                    SovereignL2capFraming.writeStatusLong(output, SovereignL2capFraming.STATUS_OK, req.totalBytes)
                } else {
                    SovereignL2capFraming.writeStatusLong(output, SovereignL2capFraming.STATUS_ERROR, 0L)
                }
            },
            onFailure = { err ->
                Log.w(TAG, "L2CAP push verification failed for ${req.segmentId}: ${err.message}")
                audioStorage.deletePartFile(req.segmentId)
                SovereignL2capFraming.writeStatusLong(output, SovereignL2capFraming.STATUS_CHECKSUM_MISMATCH, 0L)
            }
        )
    }

    private suspend fun loadOrBuildDeltaGzip(
        sinceRevision: Long,
        sinceTimestampMs: Long,
        syncTier: SovereignSyncTier = SovereignSyncTier.FULL,
        targetSessionId: String? = null
    ): ByteArray {
        val exactKey = "delta:$sinceRevision:${syncTier.name}:${targetSessionId.orEmpty()}"
        synchronized(lock) {
            getCachedPayload(exactKey)?.let { return it }
            // If SovereignBleHostManager.handleSyncDelta just precomputed this revision with a specific tier, serve it cleanly.
            if (syncTier == SovereignSyncTier.FULL && targetSessionId == null) {
                val prefix = "delta:$sinceRevision:"
                fallbackCache.entries.firstOrNull { it.key.startsWith(prefix) }?.value?.let { return it }
            }
        }
        val bundle = syncExporter.exportDelta(sinceRevision, sinceTimestampMs, syncTier, targetSessionId)
        val plainBytes = json.encodeToString(bundle).toByteArray(Charsets.UTF_8)
        val gzipBytes = SovereignL2capFraming.gzipCompress(plainBytes)
        synchronized(lock) {
            storeCachedPayload(exactKey, gzipBytes)
        }
        return gzipBytes
    }

    fun clearPayloadCache() = synchronized(lock) {
        fallbackCache.clear()
    }

    fun closeChannel(companionKey: String? = null) {
        val toClose: List<CompanionChannelSlot> = synchronized(lock) {
            if (companionKey != null) {
                listOfNotNull(companionChannels.remove(companionKey))
            } else {
                val all = companionChannels.values.toList()
                companionChannels.clear()
                all
            }
        }
        for (slot in toClose) {
            slot.acceptJob?.cancel()
            runCatching { slot.serverSocket.close() }
        }
    }

    companion object {
        private const val TAG = "SovereignL2capServer"
    }
}
