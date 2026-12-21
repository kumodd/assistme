package com.personalai.primary.sovereign

import android.util.Log
import com.personalai.primary.audio.AudioRetentionManager
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DiarizationStatus
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.SyncedSessionEntity
import com.personalai.primary.security.PrimaryEncryptedAudioStorage
import com.personalai.primary.speaker.MeetingIntelligenceCoordinator
import com.personalai.protocol.CaptureDeviceType
import com.personalai.protocol.CaptureModePolicy
import com.personalai.protocol.CommitIphoneSegmentResponsePayload
import com.personalai.protocol.PushAudioChunkGattRequestPayload
import com.personalai.protocol.PushAudioChunkGattResponsePayload
import com.personalai.protocol.RegisterIphoneAudioSessionRequestPayload
import com.personalai.protocol.RegisterIphoneAudioSessionResponsePayload
import com.personalai.protocol.SpeechAudioCodec
import com.personalai.protocol.SyncTransportMode
import com.personalai.protocol.UnifiedRecordingMode
import com.personalai.recorder.audio.CompletedSpeechSegment
import com.personalai.recorder.security.WavHeaderWriter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class IphonePendingSegmentMeta(
    val sessionId: String,
    val segmentId: String,
    val startTimestampMs: Long,
    val endTimestampMs: Long,
    val durationMs: Long,
    val wavSizeBytes: Long,
    val sha256Checksum: String,
    val captureModeName: String,
    val sourceDeviceId: String,
    val userContext: String,
    val title: String,
    val audioStreamRole: String? = null,
    val captureDeviceName: String = CaptureDeviceType.IPHONE.name
)

/**
 * Single unified Android ingestion entry point for BOTH capture origins:
 *  - Android microphone segments (`AMBIENT`, `MEETING`)
 *  - Encrypted Bluetooth-transferred iPhone segments (`VOICE_JOURNAL`, `QUICK_CAPTURE`)
 *
 * Enforces [CaptureModePolicy] device-to-mode boundaries, performs SHA-256 verification and
 * idempotent duplicate prevention, encrypts resting audio under Android Keystore AES-256-GCM,
 * and feeds the existing shared ASR -> Executive Extraction -> Embeddings -> RAG pipeline.
 */
@Singleton
class UnifiedAudioIngestionCoordinator @Inject constructor(
    private val syncedContentDao: SyncedContentDao,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val meetingCoordinator: MeetingIntelligenceCoordinator,
    private val sovereignSettingsRepo: SovereignSettingsRepository,
    private val audioStorage: PrimaryEncryptedAudioStorage,
    private val audioRetentionManager: AudioRetentionManager,
    private val pipelineCoordinator: SovereignPipelineCoordinator,
    private val syncExporter: SovereignVaultSyncExporter
) {
    private val ingestMutex = Mutex()
    private val pendingSegmentMetadata = ConcurrentHashMap<String, IphonePendingSegmentMeta>()

    suspend fun createOrUpdateAndroidSession(
        sessionId: String,
        captureMode: CaptureMode,
        title: String,
        category: String,
        participantsCsv: String,
        consentConfirmed: Boolean,
        recordingState: String = "RECORDING",
        startedAtMs: Long = System.currentTimeMillis()
    ): Result<ConversationSessionEntity> {
        if (!CaptureModePolicy.canAndroidCapture(captureMode.name)) {
            return Result.failure(
                IllegalArgumentException("${captureMode.displayName} captures exclusively on iPhone and cannot be started on Android.")
            )
        }
        val now = System.currentTimeMillis()
        if (captureMode == CaptureMode.MEETING) {
            meetingCoordinator.ensureSessionCreatedForMeeting(
                sessionId = sessionId,
                title = title.ifBlank { "Meeting" },
                category = category,
                participantsCsv = participantsCsv,
                consentConfirmed = consentConfirmed
            )
        }
        val existing = executiveDao.getConversationSession(sessionId)
        val entity = ConversationSessionEntity(
            sessionId = sessionId,
            captureMode = captureMode,
            title = title.trim().ifBlank { existing?.title.orEmpty() },
            category = category.trim().ifBlank { existing?.category.orEmpty() },
            participantsCsv = participantsCsv.trim().ifBlank { existing?.participantsCsv.orEmpty() },
            consentConfirmed = consentConfirmed,
            preserveAudio = captureMode == CaptureMode.MEETING || existing?.preserveAudio == true,
            summaryId = existing?.summaryId,
            diarizationStatus = existing?.diarizationStatus ?: DiarizationStatus.PENDING,
            diarizationNote = existing?.diarizationNote.orEmpty(),
            createdAtMs = existing?.createdAtMs ?: startedAtMs,
            updatedAtMs = now,
            captureDevice = CaptureDeviceType.ANDROID.name,
            sourceDeviceId = SovereignPipelineCoordinator.SOVEREIGN_DEVICE_ID,
            recordingState = recordingState,
            transferState = "NOT_APPLICABLE",
            processingState = "PENDING",
            startTimestampMs = existing?.startTimestampMs?.takeIf { it > 0L } ?: startedAtMs,
            endTimestampMs = existing?.endTimestampMs,
            userContext = existing?.userContext.orEmpty(),
            lastSyncedAtMs = existing?.lastSyncedAtMs ?: 0L
        )
        executiveDao.upsertConversationSession(entity)
        syncExporter.notifyVaultMutated("android_session_updated")
        return Result.success(entity)
    }

    suspend fun updateAndroidSessionRecordingState(
        sessionId: String,
        recordingState: String,
        endTimestampMs: Long? = null
    ) {
        val existing = executiveDao.getConversationSession(sessionId) ?: return
        val processing = if (recordingState == "COMPLETED") {
            val incomplete = syncedContentDao.getIncompleteAsrCountForSession(sessionId)
            if (incomplete == 0 && syncedContentDao.getSegmentsCountForSession(sessionId) > 0) "COMPLETED" else "PROCESSING"
        } else {
            existing.processingState
        }
        executiveDao.updateConversationSessionStates(
            sessionId = sessionId,
            recordingState = recordingState,
            transferState = existing.transferState,
            processingState = processing,
            endTimestampMs = endTimestampMs,
            updatedAtMs = System.currentTimeMillis()
        )
        syncExporter.notifyVaultMutated("android_session_state")
    }

    suspend fun registerIphoneSession(
        request: RegisterIphoneAudioSessionRequestPayload,
        sourceDeviceId: String,
        transportMode: SyncTransportMode = SyncTransportMode.L2CAP_COC,
        l2capPsm: Int? = null
    ): Result<RegisterIphoneAudioSessionResponsePayload> = ingestMutex.withLock {
        val normalizedMode = UnifiedRecordingMode.fromWire(request.captureModeName)
            ?: return@withLock Result.failure(IllegalArgumentException("Unknown capture mode: ${request.captureModeName}"))

        val resolvedSourceDevice = request.sourceDeviceId.ifBlank { sourceDeviceId }.ifBlank { "iphone_companion" }
        val isMacOrigin = request.captureDeviceName.equals(CaptureDeviceType.MACOS.name, ignoreCase = true) ||
            request.sessionId.startsWith("mac_", ignoreCase = true) ||
            resolvedSourceDevice.startsWith("mac_", ignoreCase = true)
        val resolvedCaptureDevice = if (isMacOrigin) CaptureDeviceType.MACOS.name else CaptureDeviceType.IPHONE.name
        if (!CaptureModePolicy.canCompanionPushAudio(normalizedMode.name, resolvedCaptureDevice, resolvedSourceDevice)) {
            return@withLock Result.failure(
                IllegalArgumentException("${normalizedMode.displayName} cannot originate from $resolvedCaptureDevice companion.")
            )
        }
        val dbMode = CaptureMode.valueOf(normalizedMode.name)
        val now = System.currentTimeMillis()
        if (dbMode == CaptureMode.MEETING) {
            meetingCoordinator.ensureSessionCreatedForMeeting(
                sessionId = request.sessionId,
                title = request.title.trim().ifBlank { "Meeting" },
                category = "",
                participantsCsv = "",
                consentConfirmed = true
            )
        }
        val existing = executiveDao.getConversationSession(request.sessionId)
        val derivedRecState = if (request.endTimestampMs != null) "SAVED_LOCALLY" else "RECORDING"
        val sessionEntity = ConversationSessionEntity(
            sessionId = request.sessionId,
            captureMode = dbMode,
            title = request.title.trim().ifBlank { existing?.title.orEmpty() },
            category = existing?.category.orEmpty(),
            participantsCsv = existing?.participantsCsv.orEmpty(),
            consentConfirmed = true,
            preserveAudio = dbMode == CaptureMode.MEETING || existing?.preserveAudio == true,
            summaryId = existing?.summaryId,
            diarizationStatus = existing?.diarizationStatus ?: DiarizationStatus.PENDING,
            diarizationNote = existing?.diarizationNote.orEmpty(),
            createdAtMs = existing?.createdAtMs ?: request.startTimestampMs.takeIf { it > 0L } ?: now,
            updatedAtMs = now,
            captureDevice = resolvedCaptureDevice,
            sourceDeviceId = resolvedSourceDevice,
            recordingState = derivedRecState,
            transferState = existing?.transferState?.takeIf { it != "NOT_APPLICABLE" } ?: "TRANSFERRING",
            processingState = existing?.processingState ?: "PENDING",
            startTimestampMs = request.startTimestampMs.takeIf { it > 0L } ?: now,
            endTimestampMs = request.endTimestampMs ?: existing?.endTimestampMs,
            userContext = request.userContext.trim().ifBlank { existing?.userContext.orEmpty() },
            lastSyncedAtMs = now
        )
        executiveDao.upsertConversationSession(sessionEntity)

        val existingSyncSess = syncedContentDao.getSession(request.sessionId)
        syncedContentDao.upsertSession(
            SyncedSessionEntity(
                sessionId = request.sessionId,
                deviceId = resolvedSourceDevice,
                firstSegmentAtMs = existingSyncSess?.firstSegmentAtMs ?: request.startTimestampMs.takeIf { it > 0L } ?: now,
                lastSegmentAtMs = maxOf(existingSyncSess?.lastSegmentAtMs ?: 0L, request.endTimestampMs ?: request.startTimestampMs),
                segmentCount = existingSyncSess?.segmentCount ?: 0
            )
        )

        val resumeOffsets = linkedMapOf<String, Long>()
        val alreadyCommitted = mutableListOf<String>()
        for (seg in request.segments) {
            pendingSegmentMetadata[seg.segmentId] = IphonePendingSegmentMeta(
                sessionId = request.sessionId,
                segmentId = seg.segmentId,
                startTimestampMs = seg.startTimestampMs,
                endTimestampMs = seg.endTimestampMs,
                durationMs = seg.durationMs,
                wavSizeBytes = seg.wavSizeBytes,
                sha256Checksum = seg.sha256Checksum.trim().lowercase(),
                captureModeName = normalizedMode.name,
                sourceDeviceId = resolvedSourceDevice,
                userContext = request.userContext.trim(),
                title = request.title.trim(),
                audioStreamRole = seg.audioStreamRole?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
                captureDeviceName = resolvedCaptureDevice
            )
            val committed = syncedContentDao.getSegment(seg.segmentId)
            if (committed != null && (seg.sha256Checksum.isBlank() || committed.checksum.equals(seg.sha256Checksum, ignoreCase = true))) {
                alreadyCommitted.add(seg.segmentId)
                audioStorage.deletePartFile(seg.segmentId)
            } else {
                val partFile = audioStorage.getPartFile(seg.segmentId)
                val existingLen = if (partFile.exists()) partFile.length() else 0L
                val safeOffset = if (seg.wavSizeBytes > 0L && existingLen <= seg.wavSizeBytes) existingLen else {
                    audioStorage.deletePartFile(seg.segmentId)
                    0L
                }
                resumeOffsets[seg.segmentId] = safeOffset
            }
        }

        if (dbMode == CaptureMode.MEETING && request.endTimestampMs != null && resumeOffsets.isEmpty()) {
            val incomplete = syncedContentDao.getIncompleteAsrCountForSession(request.sessionId)
            val total = syncedContentDao.getSegmentsCountForSession(request.sessionId)
            if (incomplete == 0 && total > 0) {
                pipelineCoordinator.finalizeMeetingSessionIfReady(request.sessionId)
            }
        }

        syncExporter.notifyVaultMutated("iphone_session_registered")
        Result.success(
            RegisterIphoneAudioSessionResponsePayload(
                sessionId = request.sessionId,
                accepted = true,
                transportMode = transportMode,
                l2capPsm = l2capPsm,
                resumeOffsets = resumeOffsets,
                alreadyCommittedSegmentIds = alreadyCommitted,
                message = "Registered $resolvedCaptureDevice ${dbMode.displayName} session (${alreadyCommitted.size} committed, ${resumeOffsets.size} pending)"
            )
        )
    }

    suspend fun getResumeOffsetForPush(sessionId: String, segmentId: String, expectedTotalBytes: Long, expectedShaHex: String): Long {
        val committed = syncedContentDao.getSegment(segmentId)
        if (committed != null && (expectedShaHex.isBlank() || committed.checksum.equals(expectedShaHex, ignoreCase = true))) {
            return expectedTotalBytes
        }
        val partFile = audioStorage.getPartFile(segmentId)
        if (!partFile.exists()) return 0L
        val len = partFile.length()
        return if (len in 0L..expectedTotalBytes) len else {
            audioStorage.deletePartFile(segmentId)
            0L
        }
    }

    suspend fun isSegmentAlreadyCommitted(segmentId: String, expectedShaHex: String): Boolean {
        val committed = syncedContentDao.getSegment(segmentId) ?: return false
        return expectedShaHex.isBlank() || committed.checksum.equals(expectedShaHex, ignoreCase = true)
    }

    fun getPendingSegmentMeta(segmentId: String): IphonePendingSegmentMeta? = pendingSegmentMetadata[segmentId]

    suspend fun handleGattPushChunk(
        req: PushAudioChunkGattRequestPayload,
        rawChunkBytes: ByteArray
    ): Result<PushAudioChunkGattResponsePayload> {
        val existing = syncedContentDao.getSegment(req.segmentId)
        if (existing != null && (req.sha256Checksum.isBlank() || existing.checksum.equals(req.sha256Checksum, ignoreCase = true))) {
            audioStorage.deletePartFile(req.segmentId)
            return Result.success(
                PushAudioChunkGattResponsePayload(
                    sessionId = req.sessionId,
                    segmentId = req.segmentId,
                    acceptedBytes = existing.wavSizeBytes,
                    committed = true,
                    message = "Already committed (idempotent)"
                )
            )
        }
        val partFile = audioStorage.getPartFile(req.segmentId)
        partFile.parentFile?.mkdirs()
        if (req.byteOffset == 0L && partFile.exists()) {
            audioStorage.deletePartFile(req.segmentId)
        }
        val currentSize = if (partFile.exists()) partFile.length() else 0L
        if (req.byteOffset > currentSize) {
            return Result.failure(IllegalStateException("Non-contiguous GATT offset ${req.byteOffset} > $currentSize"))
        }
        if (req.byteOffset < currentSize) {
            // Re-transmitted overlapping offset: accept idempotently if <= currentSize
            val alreadyCoveredEnd = req.byteOffset + rawChunkBytes.size
            if (alreadyCoveredEnd <= currentSize) {
                return Result.success(
                    PushAudioChunkGattResponsePayload(
                        sessionId = req.sessionId,
                        segmentId = req.segmentId,
                        acceptedBytes = currentSize,
                        committed = false,
                        message = "Duplicate chunk offset ignored"
                    )
                )
            }
            val skip = (currentSize - req.byteOffset).toInt()
            FileOutputStream(partFile, true).use { fos ->
                fos.write(rawChunkBytes, skip, rawChunkBytes.size - skip)
            }
        } else {
            FileOutputStream(partFile, true).use { fos ->
                fos.write(rawChunkBytes)
            }
        }

        val updatedLen = partFile.length()
        if (req.isLastChunk || updatedLen >= req.totalBytes) {
            val commitRes = commitStagedPartFile(
                sessionId = req.sessionId,
                segmentId = req.segmentId,
                expectedSha256Hex = req.sha256Checksum
            )
            return commitRes.map { committedResp ->
                PushAudioChunkGattResponsePayload(
                    sessionId = req.sessionId,
                    segmentId = req.segmentId,
                    acceptedBytes = updatedLen,
                    committed = committedResp.verified,
                    message = committedResp.message
                )
            }
        }

        return Result.success(
            PushAudioChunkGattResponsePayload(
                sessionId = req.sessionId,
                segmentId = req.segmentId,
                acceptedBytes = updatedLen,
                committed = false,
                message = "Chunk accepted ($updatedLen/${req.totalBytes})"
            )
        )
    }

    suspend fun commitStagedPartFile(
        sessionId: String,
        segmentId: String,
        expectedSha256Hex: String
    ): Result<CommitIphoneSegmentResponsePayload> {
        val existing = syncedContentDao.getSegment(segmentId)
        if (existing != null && (expectedSha256Hex.isBlank() || existing.checksum.equals(expectedSha256Hex, ignoreCase = true))) {
            audioStorage.deletePartFile(segmentId)
            return Result.success(
                CommitIphoneSegmentResponsePayload(
                    sessionId = sessionId,
                    segmentId = segmentId,
                    verified = true,
                    alreadyCommitted = true,
                    message = "Already verified and committed"
                )
            )
        }
        val partFile = audioStorage.getPartFile(segmentId)
        if (!partFile.exists()) {
            return Result.success(
                CommitIphoneSegmentResponsePayload(
                    sessionId = sessionId,
                    segmentId = segmentId,
                    verified = false,
                    alreadyCommitted = false,
                    message = "Staged audio not found on Android"
                )
            )
        }
        val meta = pendingSegmentMetadata[segmentId]
        val conv = executiveDao.getConversationSession(sessionId)
        val modeName = meta?.captureModeName ?: conv?.captureMode?.name ?: CaptureMode.QUICK_CAPTURE.name
        val srcDev = meta?.sourceDeviceId ?: conv?.sourceDeviceId ?: "iphone_companion"
        val userCtx = meta?.userContext ?: conv?.userContext.orEmpty()
        val title = meta?.title ?: conv?.title.orEmpty()
        val startMs = meta?.startTimestampMs ?: conv?.startTimestampMs ?: System.currentTimeMillis()
        val endMs = meta?.endTimestampMs ?: startMs

        val ingestRes = ingestVerifiedIphoneWavSegment(
            sessionId = sessionId,
            segmentId = segmentId,
            startTimestampMs = startMs,
            endTimestampMs = endMs,
            captureModeName = modeName,
            sourceDeviceId = srcDev,
            userContext = userCtx,
            title = title,
            expectedSha256Hex = expectedSha256Hex.ifBlank { meta?.sha256Checksum.orEmpty() },
            plainWavFile = partFile,
            audioStreamRole = meta?.audioStreamRole,
            captureDeviceName = meta?.captureDeviceName ?: conv?.captureDevice ?: CaptureDeviceType.IPHONE.name
        )
        return ingestRes.fold(
            onSuccess = {
                audioStorage.deletePartFile(segmentId)
                pendingSegmentMetadata.remove(segmentId)
                Result.success(
                    CommitIphoneSegmentResponsePayload(
                        sessionId = sessionId,
                        segmentId = segmentId,
                        verified = true,
                        alreadyCommitted = false,
                        message = "Verified SHA-256 and queued for offline AI"
                    )
                )
            },
            onFailure = { err ->
                Result.failure(err)
            }
        )
    }

    suspend fun ingestAndroidMicSegment(
        segment: CompletedSpeechSegment,
        captureMode: CaptureMode,
        sampleRateHz: Int,
        channels: Int
    ): SyncedSegmentEntity {
        require(CaptureModePolicy.canAndroidCapture(captureMode.name)) {
            "${captureMode.displayName} is restricted to iPhone capture."
        }
        return ingestMutex.withLock {
            syncedContentDao.getSegment(segment.segmentId)?.let { existing ->
                return@withLock existing
            }
            val wavBytes = WavHeaderWriter.pcm16ShortsToWavBytes(
                samples = segment.samples,
                sampleRateHz = sampleRateHz,
                channels = channels
            )
            val checksum = WavHeaderWriter.sha256Hex(wavBytes)
            val wavSizeBytes = wavBytes.size.toLong()
            val relativePath = try {
                audioStorage.encryptWavBytes(
                    sessionId = segment.sessionId,
                    segmentId = segment.segmentId,
                    wavBytes = wavBytes
                )
            } finally {
                wavBytes.fill(0)
            }
            commitSegmentLocked(
                sessionId = segment.sessionId,
                segmentId = segment.segmentId,
                startTimestampMs = segment.startTimestampMs,
                endTimestampMs = segment.endTimestampMs,
                durationMs = segment.durationMs,
                relativeEncryptedPath = relativePath,
                wavSizeBytes = wavSizeBytes,
                checksum = checksum,
                captureMode = captureMode,
                sourceDeviceId = SovereignPipelineCoordinator.SOVEREIGN_DEVICE_ID,
                transferState = "LOCAL"
            )
        }
    }

    suspend fun ingestVerifiedIphoneWavSegment(
        sessionId: String,
        segmentId: String,
        startTimestampMs: Long,
        endTimestampMs: Long,
        captureModeName: String,
        sourceDeviceId: String,
        userContext: String,
        title: String,
        expectedSha256Hex: String,
        plainWavFile: File,
        audioStreamRole: String? = null,
        captureDeviceName: String = CaptureDeviceType.IPHONE.name
    ): Result<SyncedSegmentEntity> = ingestMutex.withLock {
        val normalizedMode = UnifiedRecordingMode.fromWire(captureModeName)
            ?: return@withLock Result.failure(IllegalArgumentException("Unsupported capture mode: $captureModeName"))
        val resolvedCaptureDevice = if (
            captureDeviceName.equals(CaptureDeviceType.MACOS.name, ignoreCase = true) ||
            sessionId.startsWith("mac_", ignoreCase = true) ||
            sourceDeviceId.startsWith("mac_", ignoreCase = true)
        ) CaptureDeviceType.MACOS.name else CaptureDeviceType.IPHONE.name
        if (!CaptureModePolicy.canCompanionPushAudio(normalizedMode.name, resolvedCaptureDevice, sourceDeviceId)) {
            return@withLock Result.failure(
                IllegalArgumentException("Security policy violation: mode ${normalizedMode.name} rejected from $resolvedCaptureDevice upload.")
            )
        }

        syncedContentDao.getSegment(segmentId)?.let { existing ->
            if (expectedSha256Hex.isBlank() || existing.checksum.equals(expectedSha256Hex, ignoreCase = true)) {
                Log.d(TAG, "Idempotent dedupe: segment $segmentId already ingested")
                return@withLock Result.success(existing)
            }
        }

        if (!plainWavFile.exists() || plainWavFile.length() < 44L) {
            return@withLock Result.failure(IllegalArgumentException("Uploaded WAV file missing or truncated (< 44 bytes)."))
        }

        val actualSha = audioStorage.sha256FileHex(plainWavFile)
        if (expectedSha256Hex.isNotBlank() && !actualSha.equals(expectedSha256Hex, ignoreCase = true)) {
            return@withLock Result.failure(
                IllegalStateException("SHA-256 mismatch for iPhone segment $segmentId: expected $expectedSha256Hex got $actualSha")
            )
        }

        val dbMode = CaptureMode.valueOf(normalizedMode.name)
        val now = System.currentTimeMillis()
        val isImaCompressed = runCatching {
            val header = ByteArray(minOf(plainWavFile.length(), 128L).toInt())
            plainWavFile.inputStream().use { it.read(header) }
            SpeechAudioCodec.isImaAdpcmWav(header)
        }.getOrDefault(false)
        val decodedPcmWavBytes: ByteArray? = if (isImaCompressed) {
            runCatching { SpeechAudioCodec.decodeImaAdpcmWavToPcm16Wav(plainWavFile.readBytes()) }
                .onFailure { Log.w(TAG, "IMA-ADPCM decode failed for $segmentId: ${it.message}") }
                .getOrNull()
        } else {
            null
        }
        val wavSizeBytes = plainWavFile.length()
        val durationMs = if (decodedPcmWavBytes != null) {
            val pcmBytes = (decodedPcmWavBytes.size - 44L).coerceAtLeast(0L)
            ((pcmBytes * 1000L) / 32_000L).coerceAtLeast(500L)
        } else {
            computeWavDurationMs(plainWavFile, startTimestampMs, endTimestampMs)
        }
        val resolvedStartMs = startTimestampMs.takeIf { it > 0L } ?: (now - durationMs).coerceAtLeast(1L)
        val resolvedEndMs = endTimestampMs.takeIf { it > resolvedStartMs } ?: (resolvedStartMs + durationMs)

        val resolvedSourceDevice = sourceDeviceId.ifBlank { "iphone_companion" }
        val normalizedRole = audioStreamRole?.trim()?.uppercase()?.takeIf { it == "MIC" || it == "SYSTEM" }
        val segmentSourceDeviceId = if (normalizedRole != null) {
            "$resolvedSourceDevice:$normalizedRole"
        } else {
            resolvedSourceDevice
        }
        val existingConv = executiveDao.getConversationSession(sessionId)
        executiveDao.upsertConversationSession(
            ConversationSessionEntity(
                sessionId = sessionId,
                captureMode = dbMode,
                title = title.trim().ifBlank { existingConv?.title.orEmpty() },
                category = existingConv?.category.orEmpty(),
                participantsCsv = existingConv?.participantsCsv.orEmpty(),
                consentConfirmed = true,
                preserveAudio = dbMode == CaptureMode.MEETING || existingConv?.preserveAudio == true,
                summaryId = existingConv?.summaryId,
                diarizationStatus = existingConv?.diarizationStatus ?: DiarizationStatus.PENDING,
                diarizationNote = existingConv?.diarizationNote.orEmpty(),
                createdAtMs = existingConv?.createdAtMs ?: resolvedStartMs,
                updatedAtMs = now,
                captureDevice = resolvedCaptureDevice,
                sourceDeviceId = resolvedSourceDevice,
                recordingState = existingConv?.recordingState ?: "SAVED_LOCALLY",
                transferState = "TRANSFERRED",
                processingState = "PROCESSING",
                startTimestampMs = existingConv?.startTimestampMs?.takeIf { it > 0L } ?: resolvedStartMs,
                endTimestampMs = resolvedEndMs,
                userContext = userContext.trim().ifBlank { existingConv?.userContext.orEmpty() },
                lastSyncedAtMs = now
            )
        )

        val relativeEncryptedPath = if (decodedPcmWavBytes != null) {
            try {
                audioStorage.encryptWavBytes(
                    sessionId = sessionId,
                    segmentId = segmentId,
                    wavBytes = decodedPcmWavBytes
                )
            } finally {
                decodedPcmWavBytes.fill(0)
            }
        } else {
            audioStorage.encryptFromWavFile(
                sessionId = sessionId,
                segmentId = segmentId,
                wavFile = plainWavFile
            )
        }

        val committed = commitSegmentLocked(
            sessionId = sessionId,
            segmentId = segmentId,
            startTimestampMs = resolvedStartMs,
            endTimestampMs = resolvedEndMs,
            durationMs = durationMs,
            relativeEncryptedPath = relativeEncryptedPath,
            wavSizeBytes = wavSizeBytes,
            checksum = actualSha,
            captureMode = dbMode,
            sourceDeviceId = segmentSourceDeviceId,
            transferState = "TRANSFERRED"
        )
        Result.success(committed)
    }

    private suspend fun commitSegmentLocked(
        sessionId: String,
        segmentId: String,
        startTimestampMs: Long,
        endTimestampMs: Long,
        durationMs: Long,
        relativeEncryptedPath: String,
        wavSizeBytes: Long,
        checksum: String,
        captureMode: CaptureMode,
        sourceDeviceId: String,
        transferState: String
    ): SyncedSegmentEntity {
        val sequenceNumber = sovereignSettingsRepo.nextSequenceNumber()
        val now = System.currentTimeMillis()
        val existingSession = syncedContentDao.getSession(sessionId)
        val updatedSession = SyncedSessionEntity(
            sessionId = sessionId,
            deviceId = sourceDeviceId,
            firstSegmentAtMs = existingSession?.firstSegmentAtMs ?: startTimestampMs,
            lastSegmentAtMs = maxOf(existingSession?.lastSegmentAtMs ?: 0L, endTimestampMs),
            segmentCount = (existingSession?.segmentCount ?: 0) + 1
        )
        syncedContentDao.upsertSession(updatedSession)

        val entity = SyncedSegmentEntity(
            segmentId = segmentId,
            sessionId = segmentIdSessionFallback(sessionId),
            sequenceNumber = sequenceNumber,
            startTimestampMs = startTimestampMs,
            endTimestampMs = endTimestampMs,
            durationMs = durationMs,
            localEncryptedAudioPath = relativeEncryptedPath,
            wavSizeBytes = wavSizeBytes,
            checksum = checksum,
            syncedAtMs = now,
            asrStatus = AsrProcessingStatus.PENDING,
            asrError = null,
            captureMode = captureMode,
            sourceDeviceId = sourceDeviceId,
            transferState = transferState
        )
        syncedContentDao.insertSegment(entity)
        Log.d(TAG, "Committed unified segment #$sequenceNumber ($segmentId, mode=${captureMode.name}, src=$sourceDeviceId)")
        audioRetentionManager.schedule60sShredForSegment(entity.segmentId)
        syncExporter.notifyVaultMutated("segment_ingested")
        pipelineCoordinator.triggerDrainAsync()
        return entity
    }

    private fun segmentIdSessionFallback(sessionId: String): String = sessionId

    private fun computeWavDurationMs(wavFile: File, startMs: Long, endMs: Long): Long {
        if (endMs > startMs) return endMs - startMs
        val byteRate = runCatching {
            RandomAccessFile(wavFile, "r").use { raf ->
                if (raf.length() < 44) return@use 32_000L
                val header = ByteArray(44)
                raf.readFully(header)
                val b0 = header[28].toInt() and 0xFF
                val b1 = header[29].toInt() and 0xFF
                val b2 = header[30].toInt() and 0xFF
                val b3 = header[31].toInt() and 0xFF
                val parsed = (b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)).toLong()
                if (parsed in 8_000L..384_000L) parsed else 32_000L
            }
        }.getOrDefault(32_000L)
        val pcmBytes = (wavFile.length() - 44L).coerceAtLeast(0L)
        return ((pcmBytes * 1000L) / byteRate).coerceAtLeast(500L)
    }

    companion object {
        private const val TAG = "UnifiedAudioIngestion"
    }
}
