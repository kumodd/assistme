package com.personalai.primary.sovereign

import android.content.Context
import android.util.Log
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.AsrEngineRequest
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.ai.runtime.DeviceTierManager
import com.personalai.primary.asr.AndroidOnDeviceAsrProvider
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.asr.TranscriptionCoordinator
import com.personalai.primary.audio.AudioRetentionManager
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.SyncedSessionEntity
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.speaker.MeetingIntelligenceCoordinator
import com.personalai.protocol.RemotePipelineQueueItemDto
import com.personalai.primary.memory.AskAiAnswer
import com.personalai.primary.memory.AskConversationTurn
import com.personalai.primary.memory.MemoryCoordinator
import com.personalai.primary.memory.TranscriptChunkAggregator
import com.personalai.primary.security.PrimaryEncryptedAudioStorage
import com.personalai.recorder.audio.CompletedSpeechSegment
import com.personalai.recorder.security.WavHeaderWriter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Priority-aware on-device inference arbiter:
 *   Priority 1: Interactive Ask Sunbo Q&A (preempts background waits)
 *   Priority 2: Live in-app ASR (runs CPU/QNN in parallel in Mode A, or serialized in Mode B / Gemma 4 Audio)
 *   Priority 3: Background Memory & Task Extraction
 */
class SovereignInferenceArbiter {
    private val mutex = Mutex()
    private val highPriorityWaiters = AtomicInteger(0)

    suspend fun <T> withInteractivePriority(block: suspend () -> T): T {
        highPriorityWaiters.incrementAndGet()
        return try {
            mutex.withLock { block() }
        } finally {
            highPriorityWaiters.decrementAndGet()
        }
    }

    suspend fun <T> withAsrPriority(
        allowConcurrentWithLlm: Boolean = false,
        block: suspend () -> T
    ): T {
        while (highPriorityWaiters.get() > 0) {
            delay(50L)
        }
        return if (allowConcurrentWithLlm) {
            block()
        } else {
            mutex.withLock { block() }
        }
    }

    suspend fun <T> withBackgroundExtractionPriority(block: suspend () -> T): T {
        while (highPriorityWaiters.get() > 0) {
            delay(100L)
        }
        return mutex.withLock { block() }
    }

    fun hasHighPriorityWaiter(): Boolean = highPriorityWaiters.get() > 0
}

/**
 * Coordinates the simultaneous listen -> AES-256-GCM encrypt -> in-app ASR -> chunked RAG & memory
 * extraction pipeline exclusively for Sovereign Vault mode, zero external providers or loopback HTTP.
 */
@Singleton
class SovereignPipelineCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val syncedContentDao: SyncedContentDao,
    private val transcriptDao: TranscriptDao,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val audioStorage: PrimaryEncryptedAudioStorage,
    private val primarySettingsRepo: PrimarySettingsRepository,
    private val sovereignSettingsRepo: SovereignSettingsRepository,
    private val asrEngine: AsrEngine,
    private val deviceTierManager: DeviceTierManager,
    private val chunkAggregator: TranscriptChunkAggregator,
    private val memoryCoordinator: MemoryCoordinator,
    private val audioRetentionManager: AudioRetentionManager,
    private val syncExporter: SovereignVaultSyncExporter,
    private val meetingIntelligence: dagger.Lazy<MeetingIntelligenceCoordinator>
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val drainMutex = Mutex()
    private val arbiter = SovereignInferenceArbiter()

    private val _pipelineSnapshot = MutableStateFlow(SovereignPipelineSnapshot())
    val pipelineSnapshot: StateFlow<SovereignPipelineSnapshot> = _pipelineSnapshot.asStateFlow()

    private var activeDrainJob: Job? = null

    suspend fun ingestCapturedSegment(
        segment: CompletedSpeechSegment,
        sampleRateHz: Int,
        channels: Int,
        captureMode: CaptureMode = CaptureMode.AMBIENT,
        sourceDeviceId: String = SOVEREIGN_DEVICE_ID,
        transferState: String = "LOCAL"
    ): SyncedSegmentEntity {
        syncedContentDao.getSegment(segment.segmentId)?.let { existing ->
            return existing
        }
        val wavBytes = WavHeaderWriter.pcm16ShortsToWavBytes(
            samples = segment.samples,
            sampleRateHz = sampleRateHz,
            channels = channels
        )
        val checksum = WavHeaderWriter.sha256Hex(wavBytes)
        val sequenceNumber = sovereignSettingsRepo.nextSequenceNumber()
        val now = System.currentTimeMillis()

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

        val existingSession = syncedContentDao.getSession(segment.sessionId)
        val updatedSession = SyncedSessionEntity(
            sessionId = segment.sessionId,
            deviceId = sourceDeviceId,
            firstSegmentAtMs = existingSession?.firstSegmentAtMs ?: segment.startTimestampMs,
            lastSegmentAtMs = maxOf(existingSession?.lastSegmentAtMs ?: 0L, segment.endTimestampMs),
            segmentCount = (existingSession?.segmentCount ?: 0) + 1
        )
        syncedContentDao.upsertSession(updatedSession)

        val entity = SyncedSegmentEntity(
            segmentId = segment.segmentId,
            sessionId = segment.sessionId,
            sequenceNumber = sequenceNumber,
            startTimestampMs = segment.startTimestampMs,
            endTimestampMs = segment.endTimestampMs,
            durationMs = segment.durationMs,
            localEncryptedAudioPath = relativePath,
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
        Log.d(TAG, "Ingested Sovereign segment #$sequenceNumber (${segment.durationMs}ms, ${wavSizeBytes}B)")
        audioRetentionManager.schedule60sShredForSegment(entity.segmentId)
        syncExporter.notifyVaultMutated("segment_ingested")

        triggerDrainAsync()
        return entity
    }

    fun triggerDrainAsync() {
        if (activeDrainJob?.isActive == true) return
        activeDrainJob = scope.launch {
            drainPendingQueue()
        }
    }

    fun retrySegment(segmentId: String) {
        scope.launch {
            syncedContentDao.updateAsrStatus(segmentId, AsrProcessingStatus.PENDING, null)
            drainPendingQueue()
        }
    }

    fun retryAllFailed() {
        scope.launch {
            syncedContentDao.resetFailedAsrToPending()
            drainPendingQueue()
        }
    }

    fun recoverInterruptedAndDrain() {
        scope.launch {
            syncedContentDao.resetInterruptedProcessingToPending()
            drainPendingQueue()
        }
    }

    fun cancelActiveProcessing() {
        activeDrainJob?.cancel()
        activeDrainJob = null
        _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
            isTranscribing = false,
            isExtracting = false,
            activeSegmentSequence = null,
            streamingTranscriptText = "",
            backoffMessage = null
        )
    }

    suspend fun runInteractiveAsk(
        question: String,
        priorTurns: List<AskConversationTurn> = emptyList(),
        sessionId: String? = null,
        customSystemPrompt: String? = null,
        toolPolicyMode: String? = null,
        thinkingBudget: Int? = null,
        preferredModelId: String? = null,
        generalChatMode: Boolean = false,
        attachedDocumentsContext: String? = null,
        onStageChanged: ((String) -> Unit)? = null,
        onActivityEvent: ((com.personalai.primary.memory.AskActivityEvent) -> Unit)? = null,
        onPartial: (String) -> Unit
    ): AskAiAnswer {
        return arbiter.withInteractivePriority {
            val answer = memoryCoordinator.askQuestion(
                question = question,
                priorTurns = priorTurns,
                sessionId = sessionId,
                customInstructions = customSystemPrompt,
                toolPolicyMode = toolPolicyMode,
                thinkingBudget = thinkingBudget,
                preferredModelId = preferredModelId,
                generalChatMode = generalChatMode,
                attachedDocumentsContext = attachedDocumentsContext,
                onStageChanged = onStageChanged,
                onActivityEvent = onActivityEvent,
                onStreamToken = onPartial
            )
            if (!generalChatMode) {
                syncExporter.notifyVaultMutated("ask_completed")
            }
            answer
        }
    }

    suspend fun runManualExtraction() {
        arbiter.withBackgroundExtractionPriority {
            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(isExtracting = true)
            try {
                memoryCoordinator.extractPendingTranscripts()
                syncExporter.notifyVaultMutated("memory_extracted")
            } finally {
                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(isExtracting = false)
            }
        }
    }

    suspend fun <T> runPriorityReport(block: suspend () -> T): T {
        return arbiter.withAsrPriority {
            val res = block()
            syncExporter.notifyVaultMutated("report_generated")
            res
        }
    }

    suspend fun drainPendingQueue() = drainMutex.withLock {
        val primarySettings = primarySettingsRepo.getSettings()
        if (!primarySettings.autoTranscribeSynced) {
            val pendingCount = syncedContentDao.getPendingAsrSegments().size
            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(queuedCount = pendingCount)
            return@withLock
        }

        val ensureRes = deviceTierManager.ensureAsrResident()
        if (ensureRes.isFailure) {
            val pending = syncedContentDao.getPendingAsrSegments()
            if (pending.isNotEmpty()) {
                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                    queuedCount = pending.size,
                    backoffMessage = ensureRes.exceptionOrNull()?.message
                        ?: "Local ASR model not ready — ${pending.size} clip(s) safely encrypted & queued.",
                    isTranscribing = false
                )
            }
            return@withLock
        }

        var pipelineAbortedThermal = false
        while (true) {
            val pending = syncedContentDao.getPendingAsrSegments()
            val thermalStatus = deviceTierManager.readThermalStatus()
            val queueBySession = pending.groupBy { it.sessionId }.entries.mapIndexed { idx, (sid, segs) ->
                val conv = runCatching { executiveDao.getConversationSession(sid) }.getOrNull()
                val title = conv?.title?.takeIf { it.isNotBlank() } ?: "Session ${sid.take(8)}"
                val estSec = segs.sumOf { (it.durationMs / 1000.0 * 0.45 + 3.0).toInt() }.coerceAtLeast(5)
                RemotePipelineQueueItemDto(
                    sessionId = sid,
                    sessionTitle = title,
                    stageName = if (idx == 0 && _pipelineSnapshot.value.isTranscribing) "TRANSCRIBING" else "CAPTURED",
                    queuePosition = idx + 1,
                    estimatedSecondsRemaining = estSec,
                    progressFraction = if (idx == 0) 0.35f else 0.05f
                )
            }
            val totalEstSec = queueBySession.sumOf { it.estimatedSecondsRemaining }
            if (pending.isEmpty()) {
                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                    queuedCount = 0,
                    estimatedSecondsRemaining = 0,
                    thermalPaused = false,
                    queueItems = emptyList()
                )
                break
            }
            if (thermalStatus >= android.os.PowerManager.THERMAL_STATUS_SEVERE) {
                pipelineAbortedThermal = true
                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                    isTranscribing = false,
                    queuedCount = pending.size,
                    currentStageName = "THERMAL_PAUSED",
                    estimatedSecondsRemaining = totalEstSec,
                    thermalPaused = true,
                    queueItems = queueBySession,
                    backoffMessage = "Thermal cooldown active — ${pending.size} audio clip(s) safely encrypted and queued."
                )
                syncExporter.notifyVaultMutated("thermal_paused")
                delay(15_000L)
                break
            }
            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                queuedCount = pending.size,
                currentStageName = "TRANSCRIBING",
                estimatedSecondsRemaining = totalEstSec,
                thermalPaused = false,
                queueItems = queueBySession
            )

            val segment = pending.first()
            val curPrimary = primarySettingsRepo.getSettings()
            val tierSnap = deviceTierManager.refreshTelemetry()
            val allowConcurrent = tierSnap.activeProfile.allowsTrueSimultaneousGpuLlmAndCpuAsr &&
                curPrimary.asrBackendId != AsrBackendId.GEMMA4_NATIVE_AUDIO

            val outcome = processSingleSegmentLocally(
                segment = segment,
                backendId = curPrimary.asrBackendId,
                languageMode = curPrimary.asrLanguageMode,
                scriptMode = curPrimary.asrScriptMode,
                autoExtract = curPrimary.autoExtractMemory,
                allowConcurrentWithLlm = allowConcurrent,
                keepLlmWarm = tierSnap.activeProfile.keepLlmResident
            )

            if (outcome is SegmentProcessOutcome.TRANSIENT_BACKOFF) {
                syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.PENDING, null)
                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                    isTranscribing = false,
                    activeSegmentSequence = null,
                    streamingTranscriptText = "",
                    backoffMessage = outcome.reason
                )
                delay(2_000L)
                break
            } else {
                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(backoffMessage = null)
            }
        }

        if (!pipelineAbortedThermal) {
            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                isTranscribing = false,
                activeSegmentSequence = null,
                streamingTranscriptText = "",
                queuedCount = syncedContentDao.getPendingAsrSegments().size,
                estimatedSecondsRemaining = 0,
                thermalPaused = false,
                queueItems = emptyList()
            )
            val cleanupReport = runCatching { audioRetentionManager.enforceRetentionPolicy() }.getOrNull()
            val finalStage = if ((cleanupReport?.deletedChunks ?: 0) > 0) "AUDIO_SHREDDED" else "SYNCED"
            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(currentStageName = finalStage)
        }
    }

    private sealed interface SegmentProcessOutcome {
        data object SUCCESS : SegmentProcessOutcome
        data class TRANSIENT_BACKOFF(val reason: String) : SegmentProcessOutcome
        data class FAILED(val message: String) : SegmentProcessOutcome
    }

    private suspend fun processSingleSegmentLocally(
        segment: SyncedSegmentEntity,
        backendId: AsrBackendId,
        languageMode: AsrLanguageMode,
        scriptMode: AsrScriptMode,
        autoExtract: Boolean,
        allowConcurrentWithLlm: Boolean,
        keepLlmWarm: Boolean
    ): SegmentProcessOutcome {
        if (segment.audioDeleted) {
            syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.FAILED, "Audio chunk was already pruned.")
            return SegmentProcessOutcome.FAILED("Audio pruned")
        }

        val wavBytes = runCatching {
            audioStorage.decryptWavBytes(
                relativePath = segment.localEncryptedAudioPath,
                sessionId = segment.sessionId,
                segmentId = segment.segmentId
            )
        }.getOrElse { err ->
            val msg = "Audio decrypt error: ${err.message}"
            syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.FAILED, msg)
            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(lastError = msg)
            return SegmentProcessOutcome.FAILED(msg)
        }

        syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.PROCESSING, null)
        _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
            isTranscribing = true,
            activeSegmentSequence = segment.sequenceNumber,
            streamingTranscriptText = "",
            lastError = null,
            backoffMessage = null
        )

        val request = AsrEngineRequest(
            segmentId = segment.segmentId,
            wavBytes = wavBytes,
            languageMode = languageMode,
            scriptMode = scriptMode,
            backendOverride = backendId
        )

        val asrResult = try {
            arbiter.withAsrPriority(allowConcurrentWithLlm = allowConcurrentWithLlm) {
                asrEngine.transcribe(request) { partial ->
                    _pipelineSnapshot.value = _pipelineSnapshot.value.copy(streamingTranscriptText = partial)
                }
            }
        } catch (ce: CancellationException) {
            syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.PENDING, null)
            throw ce
        }

        return asrResult.fold(
            onSuccess = { output ->
                val cleanedText = output.text.trim()
                val hasSpeechText = cleanedText.isNotEmpty()
                val finalText = if (hasSpeechText) cleanedText else TranscriptionCoordinator.NO_SPEECH_PLACEHOLDER
                val now = System.currentTimeMillis()

                val convForSeg = runCatching { executiveDao.getConversationSession(segment.sessionId) }.getOrNull()
                val existing = transcriptDao.getBySegmentId(segment.segmentId)
                val resolvedSpeakerLabel = existing?.speakerLabel ?: runCatching {
                    when {
                        convForSeg?.captureMode == CaptureMode.MEETING && segment.sourceDeviceId.endsWith(":MIC") -> "You (Mic)"
                        convForSeg?.captureMode == CaptureMode.MEETING && segment.sourceDeviceId.endsWith(":SYSTEM") -> "System Audio"
                        convForSeg?.captureMode == CaptureMode.VOICE_JOURNAL || convForSeg?.captureMode == CaptureMode.QUICK_CAPTURE -> "Principal"
                        else -> null
                    }
                }.getOrNull()
                val saved = if (existing != null) {
                    transcriptDao.updateInPlace(
                        transcriptId = existing.transcriptId,
                        text = finalText,
                        language = output.detectedLanguage,
                        confidence = output.confidence,
                        asrProvider = output.providerLabel,
                        createdAtMs = now
                    )
                    if (existing.speakerLabel == null && resolvedSpeakerLabel != null) {
                        transcriptDao.updateSpeakerLabel(existing.transcriptId, resolvedSpeakerLabel)
                    }
                    existing.copy(
                        text = finalText,
                        language = output.detectedLanguage,
                        confidence = output.confidence,
                        speakerLabel = existing.speakerLabel ?: resolvedSpeakerLabel,
                        asrProvider = output.providerLabel,
                        createdAtMs = now
                    )
                } else {
                    TranscriptEntity(
                        transcriptId = UUID.randomUUID().toString(),
                        segmentId = segment.segmentId,
                        sessionId = segment.sessionId,
                        text = finalText,
                        language = output.detectedLanguage,
                        startTimeMs = segment.startTimestampMs,
                        endTimeMs = segment.endTimestampMs,
                        confidence = output.confidence,
                        speakerLabel = resolvedSpeakerLabel,
                        asrProvider = output.providerLabel,
                        createdAtMs = now
                    ).also { transcriptDao.upsert(it) }
                }

                if (hasSpeechText) {
                    runCatching { chunkAggregator.ingestTranscript(saved) }
                }

                syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.COMPLETED, null)
                val remainingForSession = syncedContentDao.getIncompleteAsrCountForSession(segment.sessionId)
                if (remainingForSession == 0 && hasSpeechText) {
                    when (convForSeg?.captureMode) {
                        CaptureMode.MEETING -> {
                            if (convForSeg.recordingState != "RECORDING") {
                                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(currentStageName = "DIARIZING")
                                runCatching { meetingIntelligence.get().runSessionDiarization(segment.sessionId) }
                                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(currentStageName = "SUMMARIZING")
                                runCatching { meetingIntelligence.get().generateMeetingSummary(segment.sessionId) }
                            }
                        }
                        CaptureMode.VOICE_JOURNAL, CaptureMode.QUICK_CAPTURE -> {
                            val trs = runCatching { transcriptDao.getBySession(segment.sessionId) }.getOrDefault(emptyList())
                            val totalChars = trs.sumOf { it.text.length }
                            if (trs.size >= 2 || totalChars >= 160) {
                                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(currentStageName = "SUMMARIZING")
                                runCatching {
                                    memoryCoordinator.generateSummary(
                                        summaryType = SummaryType.CONVERSATION,
                                        sessionId = segment.sessionId
                                    )
                                }
                            }
                        }
                        else -> Unit
                    }
                }
                if (remainingForSession == 0) {
                    runCatching {
                        executiveDao.updateConversationSessionProcessingState(
                            sessionId = segment.sessionId,
                            processingState = "COMPLETED",
                            updatedAtMs = now
                        )
                    }
                }
                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                    isTranscribing = false,
                    activeSegmentSequence = null,
                    streamingTranscriptText = "",
                    lastProviderUsed = output.providerLabel,
                    lastError = null
                )

                val shreddedNow = if (hasSpeechText) {
                    runCatching { audioRetentionManager.onTranscriptionConfirmed(segment.segmentId) }.getOrDefault(false)
                } else false

                // In Mode A (16/24GB), extract memories immediately; in Mode B (12GB), RollingBatchExtractionWorker
                // batches extraction every 15–30 min so < 3.8 GB PSS is maintained while recording.
                if (hasSpeechText && autoExtract && keepLlmWarm) {
                    scope.launch {
                        arbiter.withBackgroundExtractionPriority {
                            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                                isExtracting = true,
                                currentStageName = "SUMMARIZING"
                            )
                            try {
                                memoryCoordinator.extractPendingTranscripts()
                            } finally {
                                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                                    isExtracting = false,
                                    currentStageName = if (shreddedNow) "AUDIO_SHREDDED" else "SYNCED"
                                )
                                syncExporter.notifyVaultMutated("memory_extracted")
                            }
                        }
                    }
                }
                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                    currentStageName = if (shreddedNow) "AUDIO_SHREDDED" else "SYNCED"
                )
                syncExporter.notifyVaultMutated(if (remainingForSession == 0) "session_pipeline_completed" else "asr_completed")
                SegmentProcessOutcome.SUCCESS
            },
            onFailure = { err ->
                if (err is AndroidOnDeviceAsrProvider.TransientAsrException) {
                    SegmentProcessOutcome.TRANSIENT_BACKOFF(err.message ?: "ASR busy")
                } else {
                    val msg = err.message ?: "Local ASR transcription failed"
                    syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.FAILED, msg)
                    syncExporter.notifyVaultMutated("asr_failed")
                    _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                        isTranscribing = false,
                        activeSegmentSequence = null,
                        streamingTranscriptText = "",
                        lastError = msg
                    )
                    SegmentProcessOutcome.FAILED(msg)
                }
            }
        )
    }

    fun finalizeMeetingSessionIfReady(sessionId: String) {
        scope.launch {
            val conv = runCatching { executiveDao.getConversationSession(sessionId) }.getOrNull() ?: return@launch
            if (conv.captureMode != CaptureMode.MEETING) return@launch
            val incomplete = runCatching { syncedContentDao.getIncompleteAsrCountForSession(sessionId) }.getOrDefault(1)
            val total = runCatching { syncedContentDao.getSegmentsCountForSession(sessionId) }.getOrDefault(0)
            if (incomplete > 0 || total == 0) return@launch
            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(currentStageName = "DIARIZING")
            runCatching { meetingIntelligence.get().runSessionDiarization(sessionId) }
            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(currentStageName = "SUMMARIZING")
            runCatching { meetingIntelligence.get().generateMeetingSummary(sessionId) }
            runCatching {
                executiveDao.updateConversationSessionProcessingState(
                    sessionId = sessionId,
                    processingState = "COMPLETED",
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(currentStageName = "SYNCED")
            syncExporter.notifyVaultMutated("meeting_finalized")
        }
    }

    companion object {
        private const val TAG = "SovereignPipeline"
        const val SOVEREIGN_DEVICE_ID = "sovereign_local"
    }
}
