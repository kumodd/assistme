package com.personalai.primary.remote

import android.util.Base64
import android.util.Log
import com.personalai.primary.ble.BleClientController
import com.personalai.primary.data.db.CertaintyLevel
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.PairedRecorderDao
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.memory.AskAiAnswer
import com.personalai.primary.memory.GroundedSourceSnippet
import com.personalai.protocol.BleConnectionState
import com.personalai.protocol.CommandType
import com.personalai.protocol.FetchSegmentChunkRequestPayload
import com.personalai.protocol.FetchSegmentChunkResponsePayload
import com.personalai.protocol.PeerRoleType
import com.personalai.protocol.SovereignAskCancelPayload
import com.personalai.protocol.SovereignAskRequestPayload
import com.personalai.protocol.SovereignAskStreamEventPayload
import com.personalai.protocol.SovereignCaptureAction
import com.personalai.protocol.SovereignCaptureControlPayload
import com.personalai.protocol.SovereignConfigUpdatePayload
import com.personalai.protocol.SovereignFetchAudioRequestPayload
import com.personalai.protocol.SovereignFetchAudioResponsePayload
import com.personalai.protocol.SovereignL2capFraming
import com.personalai.protocol.SovereignMutationType
import com.personalai.protocol.SovereignPipelineAction
import com.personalai.protocol.SovereignPipelineTriggerPayload
import com.personalai.protocol.SovereignReportRequestPayload
import com.personalai.protocol.SovereignReportResponsePayload
import com.personalai.protocol.SovereignReportType
import com.personalai.protocol.SovereignSyncDeltaBundle
import com.personalai.protocol.SovereignSyncDeltaRequestPayload
import com.personalai.protocol.SovereignSyncDeltaResponsePayload
import com.personalai.protocol.SovereignVaultMutationPayload
import com.personalai.protocol.SyncTransportMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class RemoteSyncStatus(
    val isSyncing: Boolean = false,
    val lastSyncedRevision: Long = 0L,
    val lastSyncedAtMs: Long? = null,
    val lastTransportLabel: String? = null,
    val lastSyncError: String? = null
)

/**
 * Primary-phone orchestrator when paired with a **Sovereign Vault** host device over Bluetooth.
 *
 * - Keeps Primary's [SovereignMirrorDatabase] continuously converged via encrypted GZIP deltas
 *   (inline GATT for tiny updates, L2CAP CoC for snapshots, GATT chunked fallback).
 * - Streams Priority-1 Ask Sunbo responses live from the Sovereign Vault's Gemma 4 LLM.
 * - Executes Live mic/pipeline/settings controls and authoritative 2nd Mind mutations with an
 *   offline outbox queue that replays idempotently on reconnect.
 * - Fetches individual audio clips on demand over L2CAP CoC for local playback preview.
 */
@Singleton
class RemoteSovereignController @Inject constructor(
    private val bleClient: BleClientController,
    private val pairedDao: PairedRecorderDao,
    private val mirrorDao: SovereignMirrorDao,
    private val remoteAudioPlayer: RemoteSovereignAudioPlayer
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val outboxMutex = Mutex()
    private val timeFormat = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())

    private val _syncStatus = MutableStateFlow(RemoteSyncStatus())
    val syncStatus: StateFlow<RemoteSyncStatus> = _syncStatus.asStateFlow()

    private val _streamingAskText = MutableStateFlow("")
    val streamingAskText: StateFlow<String> = _streamingAskText.asStateFlow()

    private val _isAskingRemote = MutableStateFlow(false)
    val isAskingRemote: StateFlow<Boolean> = _isAskingRemote.asStateFlow()

    private val _latestAskAnswer = MutableStateFlow<AskAiAnswer?>(null)
    val latestAskAnswer: StateFlow<AskAiAnswer?> = _latestAskAnswer.asStateFlow()

    private val _askSessionTurns = MutableStateFlow<List<AskAiAnswer>>(emptyList())
    val askSessionTurns: StateFlow<List<AskAiAnswer>> = _askSessionTurns.asStateFlow()

    private val _aiBrief = MutableStateFlow<String?>(null)
    val aiBrief: StateFlow<String?> = _aiBrief.asStateFlow()

    private val _isGeneratingReport = MutableStateFlow(false)
    val isGeneratingReport: StateFlow<Boolean> = _isGeneratingReport.asStateFlow()

    private val _fetchingAudioSegmentId = MutableStateFlow<String?>(null)
    val fetchingAudioSegmentId: StateFlow<String?> = _fetchingAudioSegmentId.asStateFlow()

    private val _fetchingAudioProgress = MutableStateFlow(0f)
    val fetchingAudioProgress: StateFlow<Float> = _fetchingAudioProgress.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private var activeAskQueryId: String? = null
    private var activeAskQuestion: String = ""
    private var askTimeoutJob: Job? = null
    private var syncJob: Job? = null

    init {
        observeBleLifecycle()
        observeVaultRevisionPushes()
        observeAskStreamEvents()
    }

    fun clearNotice() {
        _notice.value = null
    }

    private fun observeBleLifecycle() {
        scope.launch {
            bleClient.bleState.collect { state ->
                    val paired = pairedDao.getPairedDevice()
                    if (paired?.peerRole != PeerRoleType.SOVEREIGN_VAULT) return@collect

                    if (state == BleConnectionState.READY) {
                        // On connect/reconnect: flush offline outbox first, then pull latest delta!
                        scope.launch {
                            flushOutboxQueue()
                            syncDeltaNow(forceFull = paired.lastVaultRevision <= 0L)
                            bleClient.requestSovereignLiveStatus()
                        }
                    } else if (state == BleConnectionState.DISCONNECTED) {
                        // If an Ask was mid-stream when BLE dropped, don't lose it — Sovereign
                        // Vault persists the completed answer and delta sync will pull it on reconnect!
                        if (_isAskingRemote.value) {
                            _isAskingRemote.value = false
                            _notice.value = "Bluetooth dropped mid-answer — Sovereign Vault will deliver it on reconnect."
                        }
                    }
                }
        }
    }

    private fun observeVaultRevisionPushes() {
        scope.launch {
            bleClient.sovereignVaultRevisionEvents.collect { push ->
                val paired = pairedDao.getPairedDevice() ?: return@collect
                if (paired.peerRole != PeerRoleType.SOVEREIGN_VAULT) return@collect
                if (push.latestRevision > paired.lastVaultRevision) {
                    syncDeltaNow(forceFull = false)
                }
            }
        }
    }

    private fun observeAskStreamEvents() {
        scope.launch {
            bleClient.sovereignAskEvents.collect { ev ->
                handleIncomingAskEvent(ev)
            }
        }
    }

    private fun handleIncomingAskEvent(ev: SovereignAskStreamEventPayload) {
        if (activeAskQueryId != null && ev.queryId != activeAskQueryId) return

        if (!ev.isFinal) {
            if (ev.deltaText.isNotEmpty()) {
                _streamingAskText.value += ev.deltaText
            }
            return
        }

        askTimeoutJob?.cancel()
        askTimeoutJob = null
        _isAskingRemote.value = false
        scope.launch { bleClient.setConnectionPriorityHigh(false) }

        if (!ev.errorMessage.isNullOrBlank()) {
            _streamingAskText.value = ""
            _notice.value = ev.errorMessage
            activeAskQueryId = null
            return
        }

        val finalAnswerText = ev.fullAnswer?.takeIf { it.isNotBlank() } ?: _streamingAskText.value.trim()
        val sources = ev.citedSources.map { dto ->
            val tag = if (dto.title.matches(Regex("(?i)^S\\d+$"))) dto.title.uppercase() else "S${dto.sourceIndex}"
            GroundedSourceSnippet(
                citationTag = tag,
                transcriptId = dto.transcriptId,
                memoryId = dto.memoryId,
                timestampMs = dto.timestampMs,
                formattedTime = timeFormat.format(Date(dto.timestampMs)),
                category = runCatching { MemoryCategory.valueOf(dto.ownerType) }.getOrNull(),
                certaintyLevel = runCatching { CertaintyLevel.valueOf(dto.certainty) }.getOrDefault(CertaintyLevel.EXPLICIT),
                text = dto.snippet
            )
        }
            val completedAns = AskAiAnswer(
                queryId = ev.queryId,
                question = activeAskQuestion,
                answer = finalAnswerText,
                citedSources = sources,
                providerUsed = ev.providerUsed ?: "Sovereign Vault • Gemma 4",
                grounded = ev.grounded,
                followUpSuggestions = ev.followUpSuggestions,
                detectedIntentLabel = ev.detectedIntentLabel,
                retrievalChannelsUsed = ev.retrievalChannelsUsed
            )
        _latestAskAnswer.value = completedAns
        _askSessionTurns.value = (_askSessionTurns.value + completedAns).takeLast(6)
        _streamingAskText.value = ""
        activeAskQueryId = null

        // Pull updated Ask history into Mirror DB cleanly
        if (ev.vaultRevision > 0L) {
            syncDeltaNow(forceFull = false)
        }
    }

    fun syncDeltaNow(forceFull: Boolean = false) {
        if (syncJob?.isActive == true && !forceFull) return
        syncJob = scope.launch {
            syncDeltaInternal(forceFull)
        }
    }

    private suspend fun syncDeltaInternal(forceFull: Boolean) = syncMutex.withLock {
        val paired = pairedDao.getPairedDevice() ?: return@withLock
        if (paired.peerRole != PeerRoleType.SOVEREIGN_VAULT) return@withLock
        if (bleClient.bleState.value != BleConnectionState.READY) return@withLock

        _syncStatus.value = _syncStatus.value.copy(isSyncing = true, lastSyncError = null)
        bleClient.setConnectionPriorityHigh(true)
        try {
            val sinceRev = if (forceFull) 0L else paired.lastVaultRevision
            val sinceTs = if (forceFull) 0L else (paired.lastSyncTimestampMs ?: 0L)
            val req = SovereignSyncDeltaRequestPayload(
                sinceRevision = sinceRev,
                sinceTimestampMs = sinceTs,
                preferL2cap = true
            )
            val ack = bleClient.sendSovereignCommand(
                type = CommandType.SV_SYNC_DELTA,
                payloadJson = json.encodeToString(req),
                timeoutMs = 15_000L
            )
            if (ack == null || !ack.success || ack.dataJson.isNullOrBlank()) {
                _syncStatus.value = _syncStatus.value.copy(
                    isSyncing = false,
                    lastSyncError = ack?.message ?: "Delta sync timed out"
                )
                return@withLock
            }
            val resp = json.decodeFromString<SovereignSyncDeltaResponsePayload>(ack.dataJson!!)
            val gzipBytes: ByteArray
            val transportLabel: String

            if (!resp.inlineGzipBase64.isNullOrBlank()) {
                gzipBytes = Base64.decode(resp.inlineGzipBase64, Base64.NO_WRAP)
                transportLabel = "BLE Inline"
            } else if (resp.transportMode == SyncTransportMode.L2CAP_COC && resp.l2capPsm != null) {
                val encKey = bleClient.getSessionEncryptionKey()
                val hmacKey = bleClient.getSessionHmacKey()
                val sessCtx = bleClient.getSessionContext()
                val l2capResult = if (encKey != null && hmacKey != null) {
                    runCatching {
                        val sock = bleClient.openL2capSocket(resp.l2capPsm!!).getOrThrow()
                        sock.use { s ->
                            SovereignL2capFraming.writeAuthenticatedVaultDeltaRequest(
                                out = s.outputStream,
                                sinceRevision = sinceRev,
                                sinceTimestampMs = sinceTs,
                                resumeOffsetBytes = 0L,
                                sessionHmacKey = hmacKey,
                                sessionContext = sessCtx
                            )
                            val received = SovereignL2capFraming.receiveEncryptedPayload(
                                input = s.inputStream,
                                aadContext = "sv_delta|$sinceRev",
                                sessionEncryptionKey = encKey
                            )
                            runCatching { SovereignL2capFraming.writeEndOfSession(s.outputStream) }
                            received
                        }
                    }
                } else {
                    Result.failure(IllegalStateException("Missing session encryption/HMAC keys"))
                }

                if (l2capResult.isSuccess) {
                    gzipBytes = l2capResult.getOrThrow()
                    transportLabel = "L2CAP CoC"
                } else {
                    Log.w(TAG, "L2CAP delta sync fell back to GATT: ${l2capResult.exceptionOrNull()?.message}")
                    gzipBytes = fetchPayloadOverGattFallback("delta:$sinceRev")
                    transportLabel = "GATT Fallback"
                }
            } else {
                gzipBytes = fetchPayloadOverGattFallback("delta:$sinceRev")
                transportLabel = "GATT Chunked"
            }

            val jsonBytes = SovereignL2capFraming.gzipDecompress(gzipBytes)
            resp.payloadSha256?.takeIf { it.isNotBlank() }?.let { expectedSha ->
                if (!SovereignL2capFraming.verifyDeltaBundleSha256(jsonBytes, expectedSha)) {
                    throw SecurityException("Delta bundle SHA-256 integrity verification failed")
                }
            }
            val bundle = json.decodeFromString<SovereignSyncDeltaBundle>(jsonBytes.toString(Charsets.UTF_8))
            mirrorDao.applyDeltaBundle(bundle)
            bleClient.updatePairedVaultRevision(bundle.latestRevision)

            _syncStatus.value = RemoteSyncStatus(
                isSyncing = false,
                lastSyncedRevision = bundle.latestRevision,
                lastSyncedAtMs = System.currentTimeMillis(),
                lastTransportLabel = transportLabel,
                lastSyncError = null
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Vault delta sync failed: ${t.message}")
            _syncStatus.value = _syncStatus.value.copy(
                isSyncing = false,
                lastSyncError = t.message ?: "Sync error"
            )
        } finally {
            if (!_isAskingRemote.value) {
                bleClient.setConnectionPriorityHigh(false)
            }
        }
    }

    private suspend fun fetchPayloadOverGattFallback(
        cacheKey: String,
        onProgress: ((Float) -> Unit)? = null
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        var offset = 0L
        while (true) {
            val req = FetchSegmentChunkRequestPayload(segmentId = cacheKey, byteOffset = offset, maxBytes = 2_048)
            val ack = bleClient.sendSovereignCommand(
                type = CommandType.FETCH_SEGMENT_CHUNK,
                payloadJson = json.encodeToString(req),
                timeoutMs = 10_000L
            ) ?: error("GATT fallback chunk timed out")
            if (!ack.success || ack.dataJson.isNullOrBlank()) {
                error(ack.message.ifBlank { "GATT chunk failed" })
            }
            val chunk = json.decodeFromString<FetchSegmentChunkResponsePayload>(ack.dataJson!!)
            val bytes = Base64.decode(chunk.dataBase64, Base64.NO_WRAP)
            baos.write(bytes)
            offset += bytes.size
            if (chunk.totalBytes > 0L) {
                onProgress?.invoke((offset.toFloat() / chunk.totalBytes.toFloat()).coerceIn(0f, 1f))
            }
            if (chunk.eof || bytes.isEmpty()) break
        }
        return baos.toByteArray()
    }

    // --- Remote Live Capture Controls ---
    fun controlCapture(action: SovereignCaptureAction) {
        scope.launch {
            val ack = bleClient.sendSovereignCommand(
                type = CommandType.SV_CONTROL_CAPTURE,
                payloadJson = json.encodeToString(SovereignCaptureControlPayload(action)),
                timeoutMs = 10_000L
            )
            if (ack == null) {
                _notice.value = "Sovereign Vault did not respond. Check Bluetooth link."
            } else {
                _notice.value = ack.message.ifBlank { if (ack.success) "Done" else ack.errorCode.name }
                bleClient.requestSovereignLiveStatus()
            }
        }
    }

    fun updateRemoteConfig(update: SovereignConfigUpdatePayload) {
        scope.launch {
            val ack = bleClient.sendSovereignCommand(
                type = CommandType.SV_UPDATE_CONFIG,
                payloadJson = json.encodeToString(update),
                timeoutMs = 10_000L
            )
            if (ack == null || !ack.success) {
                _notice.value = ack?.message ?: "Unable to update Sovereign Vault setting."
            } else {
                bleClient.requestSovereignLiveStatus()
            }
        }
    }

    fun triggerRemotePipeline(action: SovereignPipelineAction, segmentId: String? = null) {
        scope.launch {
            val ack = bleClient.sendSovereignCommand(
                type = CommandType.SV_TRIGGER_PIPELINE,
                payloadJson = json.encodeToString(SovereignPipelineTriggerPayload(action, segmentId)),
                timeoutMs = 15_000L
            )
            if (ack == null) {
                _notice.value = "Sovereign Vault did not respond."
            } else {
                _notice.value = ack.message.ifBlank { if (ack.success) "Triggered on Sovereign Vault" else ack.errorCode.name }
                bleClient.requestSovereignLiveStatus()
                if (action == SovereignPipelineAction.DELETE_SEGMENT_AUDIO || action == SovereignPipelineAction.PURGE_EXPIRED_AUDIO) {
                    syncDeltaNow(forceFull = false)
                }
            }
        }
    }

    // --- Priority-1 Remote Ask Sunbo (Live Streaming Over BLE) ---
    fun askRemote(question: String) {
        val clean = question.trim()
        if (clean.isEmpty()) return
        if (bleClient.bleState.value != BleConnectionState.READY) {
            _notice.value = "Waiting for Sovereign Vault Bluetooth connection to run Ask Sunbo."
            return
        }

        val queryId = UUID.randomUUID().toString()
        activeAskQueryId = queryId
        activeAskQuestion = clean
        _streamingAskText.value = ""
        _isAskingRemote.value = true

        askTimeoutJob?.cancel()
        askTimeoutJob = scope.launch {
            delay(180_000L)
            if (activeAskQueryId == queryId && _isAskingRemote.value) {
                _isAskingRemote.value = false
                activeAskQueryId = null
                _notice.value = "Remote Ask timed out — check Sovereign Vault Local AI runtime."
                bleClient.setConnectionPriorityHigh(false)
            }
        }

        val priorDtos = _askSessionTurns.value.takeLast(5).map { turn ->
            com.personalai.protocol.AskPriorTurnDto(
                question = turn.question,
                answer = turn.answer,
                citedTranscriptIds = turn.citedSources.map { it.transcriptId }.distinct(),
                citedSessionIds = turn.citedSources.mapNotNull { it.sessionId }.distinct()
            )
        }
        scope.launch {
            bleClient.setConnectionPriorityHigh(true)
            val ack = bleClient.sendSovereignCommand(
                type = CommandType.SV_ASK_QUESTION,
                payloadJson = json.encodeToString(SovereignAskRequestPayload(queryId, clean, priorDtos)),
                timeoutMs = 12_000L
            )
            if (ack == null || !ack.success) {
                askTimeoutJob?.cancel()
                _isAskingRemote.value = false
                activeAskQueryId = null
                bleClient.setConnectionPriorityHigh(false)
                _notice.value = ack?.message ?: "Could not send Ask Sunbo to Sovereign Vault."
            }
        }
    }

    fun startNewAskSession() {
        stopRemoteAsk()
        _latestAskAnswer.value = null
        _askSessionTurns.value = emptyList()
    }

    fun stopRemoteAsk() {
        val qid = activeAskQueryId ?: return
        askTimeoutJob?.cancel()
        askTimeoutJob = null
        activeAskQueryId = null
        _isAskingRemote.value = false
        val partial = _streamingAskText.value
        _streamingAskText.value = ""
        if (partial.isNotBlank()) _notice.value = "Generation stopped."
        scope.launch {
            bleClient.sendSovereignCommand(
                type = CommandType.SV_ASK_CANCEL,
                payloadJson = json.encodeToString(SovereignAskCancelPayload(qid)),
                timeoutMs = 5_000L,
                retries = 1
            )
            bleClient.setConnectionPriorityHigh(false)
        }
    }

    // --- Authoritative 2nd Mind Mutations + Offline Outbox Queue ---
    fun submitVaultMutation(payload: SovereignVaultMutationPayload) {
        scope.launch {
            applyOptimisticMirrorUpdate(payload)
            if (bleClient.bleState.value == BleConnectionState.READY) {
                val sent = sendMutationNow(payload)
                if (sent) {
                    syncDeltaNow(forceFull = false)
                    return@launch
                }
            }
            // Offline or transient send miss: queue in persistent outbox for guaranteed idempotent replay!
            mirrorDao.enqueueMutation(
                PendingRemoteMutationEntity(
                    mutationId = payload.mutationId,
                    payloadJson = json.encodeToString(payload),
                    createdAtMs = System.currentTimeMillis()
                )
            )
            _notice.value = "Saved offline — queued to sync with Sovereign Vault on reconnect."
        }
    }

    private suspend fun applyOptimisticMirrorUpdate(payload: SovereignVaultMutationPayload) {
        val now = System.currentTimeMillis()
        when (payload.type) {
            SovereignMutationType.TOGGLE_PIN_MEMORY -> {
                val id = payload.memoryId ?: return
                val pinned = payload.pinned ?: !(mirrorDao.getMemoryById(id)?.isPinned ?: false)
                mirrorDao.setMemoryPinnedLocal(id, pinned, now)
            }
            SovereignMutationType.ARCHIVE_MEMORY -> payload.memoryId?.let { mirrorDao.setMemoryArchivedLocal(it, true, now) }
            SovereignMutationType.RESTORE_MEMORY -> payload.memoryId?.let { mirrorDao.setMemoryArchivedLocal(it, false, now) }
            SovereignMutationType.EDIT_MEMORY -> {
                val id = payload.memoryId ?: return
                val cat = payload.categoryName?.let { runCatching { MemoryCategory.valueOf(it) }.getOrNull() } ?: MemoryCategory.FACT
                mirrorDao.updateMemoryLocal(id, payload.title.orEmpty(), payload.content.orEmpty(), cat, now)
            }
            SovereignMutationType.DELETE_MEMORY_PERMANENTLY -> payload.memoryId?.let { mirrorDao.deleteMemoryById(it) }
            SovereignMutationType.UPDATE_TASK_STATUS -> {
                val id = payload.taskId ?: return
                val status = payload.taskStatusName?.let { runCatching { TaskReminderStatus.valueOf(it) }.getOrNull() } ?: TaskReminderStatus.DONE
                mirrorDao.updateTaskStatusLocal(id, status)
            }
            SovereignMutationType.UPDATE_TASK_PRIORITY -> {
                val id = payload.taskId ?: return
                mirrorDao.updateTaskPriorityLocal(id, (payload.priority ?: 1).coerceIn(0, 2))
            }
            SovereignMutationType.DELETE_SUMMARY -> payload.summaryId?.let { mirrorDao.deleteSummaryById(it) }
            SovereignMutationType.DELETE_ASK_HISTORY_ITEM -> payload.queryId?.let { mirrorDao.deleteAskHistoryById(it) }
            SovereignMutationType.CLEAR_ASK_HISTORY -> mirrorDao.deleteAllAskHistory()
            else -> Unit // Captures/creates appear immediately upon ACK + delta sync (or outbox flush)
        }
    }

    private suspend fun sendMutationNow(payload: SovereignVaultMutationPayload): Boolean {
        val ack = bleClient.sendSovereignCommand(
            type = CommandType.SV_MUTATE_VAULT,
            payloadJson = json.encodeToString(payload),
            timeoutMs = 12_000L
        ) ?: return false
        if (ack.success) {
            if (payload.type == SovereignMutationType.CAPTURE_MANUAL_MEMORY || payload.type == SovereignMutationType.PROMOTE_MEMORY_TO_TASK) {
                _notice.value = ack.message.ifBlank { "Synced to Sovereign Vault" }
            }
            return true
        }
        return false
    }

    suspend fun flushOutboxQueue() = outboxMutex.withLock {
        if (bleClient.bleState.value != BleConnectionState.READY) return@withLock
        val items = mirrorDao.getPendingMutations()
        if (items.isEmpty()) return@withLock
        var flushed = 0
        for (item in items) {
            if (bleClient.bleState.value != BleConnectionState.READY) break
            val payload = runCatching { json.decodeFromString<SovereignVaultMutationPayload>(item.payloadJson) }.getOrNull()
            if (payload == null) {
                mirrorDao.deleteMutation(item.mutationId)
                continue
            }
            val ok = sendMutationNow(payload)
            if (ok) {
                mirrorDao.deleteMutation(item.mutationId)
                flushed++
            } else {
                mirrorDao.recordMutationError(item.mutationId, "Deferred until next sync")
                break
            }
        }
        if (flushed > 0) {
            _notice.value = "Synced $flushed offline edit(s) to Sovereign Vault."
        }
    }

    // --- Remote Gemma 4 Digests & Productivity Brief ---
    fun generateRemoteDigest(type: SummaryType) {
        if (_isGeneratingReport.value) return
        if (bleClient.bleState.value != BleConnectionState.READY) {
            _notice.value = "Connect to Sovereign Vault over Bluetooth to generate AI digests."
            return
        }
        val reportType = when (type) {
            SummaryType.WEEKLY -> SovereignReportType.WEEKLY_DIGEST
            SummaryType.CONVERSATION -> SovereignReportType.CONVERSATION_DIGEST
            SummaryType.MEETING -> SovereignReportType.MEETING_DIGEST
            SummaryType.DAILY -> SovereignReportType.DAILY_DIGEST
        }
        scope.launch {
            _isGeneratingReport.value = true
            bleClient.setConnectionPriorityHigh(true)
            try {
                val ack = bleClient.sendSovereignCommand(
                    type = CommandType.SV_GENERATE_AI_REPORT,
                    payloadJson = json.encodeToString(SovereignReportRequestPayload(reportType)),
                    timeoutMs = 120_000L,
                    retries = 1
                )
                if (ack != null && ack.success) {
                    _notice.value = "Generated ${type.name.lowercase().replaceFirstChar { it.uppercase() }} digest on Sovereign Vault."
                    syncDeltaNow(forceFull = false)
                } else {
                    _notice.value = ack?.message ?: "Digest generation failed on Sovereign Vault."
                }
            } finally {
                _isGeneratingReport.value = false
                bleClient.setConnectionPriorityHigh(false)
            }
        }
    }

    fun generateRemoteProductivityBrief() {
        if (_isGeneratingReport.value) return
        if (bleClient.bleState.value != BleConnectionState.READY) {
            _notice.value = "Connect to Sovereign Vault over Bluetooth to generate an AI Brief."
            return
        }
        scope.launch {
            _isGeneratingReport.value = true
            bleClient.setConnectionPriorityHigh(true)
            try {
                val ack = bleClient.sendSovereignCommand(
                    type = CommandType.SV_GENERATE_AI_REPORT,
                    payloadJson = json.encodeToString(SovereignReportRequestPayload(SovereignReportType.PRODUCTIVITY_BRIEF)),
                    timeoutMs = 120_000L,
                    retries = 1
                )
                if (ack != null && ack.success && !ack.dataJson.isNullOrBlank()) {
                    val resp = runCatching { json.decodeFromString<SovereignReportResponsePayload>(ack.dataJson!!) }.getOrNull()
                    if (!resp?.briefText.isNullOrBlank()) {
                        _aiBrief.value = resp!!.briefText
                    }
                } else {
                    _notice.value = ack?.message ?: "AI Brief generation failed on Sovereign Vault."
                }
            } finally {
                _isGeneratingReport.value = false
                bleClient.setConnectionPriorityHigh(false)
            }
        }
    }

    // --- On-Demand Single-Clip Audio Playback Over Encrypted L2CAP ---
    fun toggleRemoteAudioPlayback(segment: SyncedSegmentEntity) {
        if (remoteAudioPlayer.playingSegmentId.value == segment.segmentId) {
            remoteAudioPlayer.stop()
            return
        }
        val cached = remoteAudioPlayer.getCachedWav(segment.segmentId)
        if (cached != null) {
            remoteAudioPlayer.playWavFile(segment.segmentId, cached)
            return
        }
        if (segment.audioDeleted) {
            _notice.value = "Raw audio for clip #${segment.sequenceNumber} was pruned on Sovereign Vault."
            return
        }
        if (bleClient.bleState.value != BleConnectionState.READY) {
            _notice.value = "Connect to Sovereign Vault over Bluetooth to stream clip #${segment.sequenceNumber}."
            return
        }
        if (_fetchingAudioSegmentId.value != null) return

        scope.launch {
            _fetchingAudioSegmentId.value = segment.segmentId
            _fetchingAudioProgress.value = 0f
            bleClient.setConnectionPriorityHigh(true)
            try {
                val ack = bleClient.sendSovereignCommand(
                    type = CommandType.SV_FETCH_AUDIO_CLIP,
                    payloadJson = json.encodeToString(SovereignFetchAudioRequestPayload(segment.segmentId, preferL2cap = true)),
                    timeoutMs = 15_000L
                )
                if (ack == null || !ack.success || ack.dataJson.isNullOrBlank()) {
                    _notice.value = ack?.message ?: "Could not fetch audio clip from Sovereign Vault."
                    return@launch
                }
                val resp = json.decodeFromString<SovereignFetchAudioResponsePayload>(ack.dataJson!!)
                val wavBytes = if (resp.transportMode == SyncTransportMode.L2CAP_COC && resp.l2capPsm != null) {
                    val encKey = bleClient.getSessionEncryptionKey()
                    val hmacKey = bleClient.getSessionHmacKey()
                    val sessCtx = bleClient.getSessionContext()
                    val l2capRes = if (encKey != null && hmacKey != null) {
                        runCatching {
                            val sock = bleClient.openL2capSocket(resp.l2capPsm!!).getOrThrow()
                            sock.use { s ->
                                SovereignL2capFraming.writeAuthenticatedAudioClipRequest(
                                    out = s.outputStream,
                                    segmentId = segment.segmentId,
                                    resumeOffsetBytes = 0L,
                                    sessionHmacKey = hmacKey,
                                    sessionContext = sessCtx
                                )
                                val data = SovereignL2capFraming.receiveEncryptedPayload(
                                    input = s.inputStream,
                                    aadContext = "sv_audio|${segment.segmentId}",
                                    sessionEncryptionKey = encKey
                                ) { got, total ->
                                    if (total > 0L) _fetchingAudioProgress.value = (got.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                }
                                runCatching { SovereignL2capFraming.writeEndOfSession(s.outputStream) }
                                data
                            }
                        }
                    } else {
                        Result.failure(IllegalStateException("Missing session key"))
                    }
                    if (l2capRes.isSuccess) {
                        l2capRes.getOrThrow()
                    } else {
                        fetchPayloadOverGattFallback("audio:${segment.segmentId}") { p -> _fetchingAudioProgress.value = p }
                    }
                } else {
                    fetchPayloadOverGattFallback("audio:${segment.segmentId}") { p -> _fetchingAudioProgress.value = p }
                }

                val cachedFile = remoteAudioPlayer.putCachedWav(segment.segmentId, wavBytes)
                remoteAudioPlayer.playWavFile(segment.segmentId, cachedFile)
            } catch (t: Throwable) {
                _notice.value = "Audio fetch failed: ${t.message}"
            } finally {
                _fetchingAudioSegmentId.value = null
                _fetchingAudioProgress.value = 0f
                if (!_isAskingRemote.value) {
                    bleClient.setConnectionPriorityHigh(false)
                }
            }
        }
    }

    fun stopAudioPlayback() = remoteAudioPlayer.stop()

    fun unpairSovereignVault() {
        scope.launch {
            stopRemoteAsk()
            remoteAudioPlayer.clearCache()
            mirrorDao.wipeAllMirrorData()
            _latestAskAnswer.value = null
            _askSessionTurns.value = emptyList()
            _aiBrief.value = null
            _syncStatus.value = RemoteSyncStatus()
            bleClient.unpair()
        }
    }

    fun prepareForRoleSwitch() {
        stopRemoteAsk()
        remoteAudioPlayer.stop()
    }

    companion object {
        private const val TAG = "RemoteSovereignCtrl"
    }
}
