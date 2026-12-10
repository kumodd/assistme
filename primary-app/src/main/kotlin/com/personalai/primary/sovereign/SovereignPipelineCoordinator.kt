package com.personalai.primary.sovereign

import android.content.Context
import android.util.Log
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.asr.AsrRequest
import com.personalai.primary.asr.LanguageDetector
import com.personalai.primary.asr.TranscriptionCoordinator
import com.personalai.primary.asr.UoaiAsrProvider
import com.personalai.primary.asr.UoaiAsrScript
import com.personalai.primary.audio.AudioRetentionManager
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.SyncedSessionEntity
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.memory.AskAiAnswer
import com.personalai.primary.memory.MemoryCoordinator
import com.personalai.primary.memory.uoai.UoaiAudioStreamEvent
import com.personalai.primary.memory.uoai.UoaiClient
import com.personalai.primary.memory.uoai.UoaiConnectionState
import com.personalai.primary.memory.uoai.UoaiException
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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Priority-aware UOAI inference arbiter ensuring single-device simultaneous capture + UOAI
 * processing never collides with `409 asr_busy` / `429 queue_full` on on-device LiteRT-LM:
 *   Priority 1: Interactive Ask Sunbo Q&A (preempts background waits)
 *   Priority 2: Live UOAI Speech-to-Text (SSE streaming or raw WAV fast path)
 *   Priority 3: Background Gemma 4 Memory & Task Extraction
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

    suspend fun <T> withAsrPriority(block: suspend () -> T): T {
        // Yield politely if user just submitted an interactive Ask Sunbo question.
        while (highPriorityWaiters.get() > 0) {
            delay(50L)
        }
        return mutex.withLock { block() }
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
 * Coordinates the simultaneous listen → AES-256-GCM encrypt → live UOAI ASR → memory extraction
 * pipeline exclusively for Sovereign Vault mode, sharing `PrimaryDatabase` cleanly without modifying
 * existing Primary or Secondary pipelines.
 */
@Singleton
class SovereignPipelineCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val syncedContentDao: SyncedContentDao,
    private val transcriptDao: TranscriptDao,
    private val audioStorage: PrimaryEncryptedAudioStorage,
    private val primarySettingsRepo: PrimarySettingsRepository,
    private val sovereignSettingsRepo: SovereignSettingsRepository,
    private val uoaiClient: UoaiClient,
    private val uoaiAsrProvider: UoaiAsrProvider,
    private val memoryCoordinator: MemoryCoordinator,
    private val audioRetentionManager: AudioRetentionManager,
    private val syncExporter: SovereignVaultSyncExporter
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val drainMutex = Mutex()
    private val arbiter = SovereignInferenceArbiter()

    private val _pipelineSnapshot = MutableStateFlow(SovereignPipelineSnapshot())
    val pipelineSnapshot: StateFlow<SovereignPipelineSnapshot> = _pipelineSnapshot.asStateFlow()

    private var activeDrainJob: Job? = null
    private var activeStreamJob: Job? = null

    /**
     * Encrypts and persists a newly sealed local speech segment into `PrimaryDatabase`, then
     * immediately wakes the asynchronous UOAI processing loop so recording continues unblocked.
     */
    suspend fun ingestCapturedSegment(
        segment: CompletedSpeechSegment,
        sampleRateHz: Int,
        channels: Int
    ): SyncedSegmentEntity {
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
            deviceId = SOVEREIGN_DEVICE_ID,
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
            asrError = null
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
        activeStreamJob?.cancel()
        activeStreamJob = null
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
        priorTurns: List<com.personalai.primary.memory.AskConversationTurn> = emptyList(),
        onPartial: (String) -> Unit
    ): AskAiAnswer {
        return arbiter.withInteractivePriority {
            val answer = memoryCoordinator.askQuestion(
                question = question,
                priorTurns = priorTurns,
                onStreamToken = onPartial
            )
            syncExporter.notifyVaultMutated("ask_completed")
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

        // Verify UOAI Provider readiness before popping segments so we keep clips cleanly PENDING if stopped.
        val conn = uoaiClient.checkConnection()
        if (conn !is UoaiConnectionState.Connected) {
            val pending = syncedContentDao.getPendingAsrSegments()
            if (pending.isNotEmpty()) {
                val hint = when (conn) {
                    UoaiConnectionState.ProviderNotInstalled ->
                        "Install Universal Offline AI Provider (com.uoai.provider) to process ${pending.size} queued clip(s)."
                    is UoaiConnectionState.NeedsRegistration ->
                        "Approve UOAI access to transcribe ${pending.size} queued clip(s)."
                    is UoaiConnectionState.ProviderNotRunning ->
                        "UOAI Provider stopped — ${pending.size} clip(s) safely encrypted & queued."
                    is UoaiConnectionState.ModelNotReady ->
                        "UOAI model loading (${conn.modelState}) — ${pending.size} clip(s) safely queued."
                    is UoaiConnectionState.Error ->
                        "UOAI unavailable (${conn.message}) — ${pending.size} clip(s) safely queued."
                    is UoaiConnectionState.Connected -> null
                }
                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                    queuedCount = pending.size,
                    backoffMessage = hint,
                    isTranscribing = false
                )
            }
            return@withLock
        }

        val backoffStepsMs = listOf(5_000L, 15_000L, 45_000L)
        var consecutiveBackoffs = 0

        while (true) {
            val pending = syncedContentDao.getPendingAsrSegments()
            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(queuedCount = pending.size)
            if (pending.isEmpty()) break

            val segment = pending.first()
            val curPrimary = primarySettingsRepo.getSettings()
            val curSovereign = sovereignSettingsRepo.getSettings()

            val outcome = processSingleSegmentViaUoai(
                segment = segment,
                languageMode = curPrimary.asrLanguageMode,
                uoaiProviderId = curPrimary.uoaiAsrProviderId,
                uoaiModel = curPrimary.uoaiAsrModel,
                uoaiScript = curPrimary.uoaiAsrScript,
                preferStreaming = curSovereign.useStreamingAsr,
                autoExtract = curPrimary.autoExtractMemory
            )

            when (outcome) {
                SegmentProcessOutcome.SUCCESS -> {
                    consecutiveBackoffs = 0
                    _pipelineSnapshot.value = _pipelineSnapshot.value.copy(backoffMessage = null)
                }
                is SegmentProcessOutcome.TRANSIENT_BACKOFF -> {
                    // Keep segment PENDING and wait patiently while recording continues unblocked.
                    syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.PENDING, null)
                    val waitMs = backoffStepsMs[consecutiveBackoffs.coerceAtMost(backoffStepsMs.lastIndex)]
                    consecutiveBackoffs++
                    _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                        isTranscribing = false,
                        activeSegmentSequence = null,
                        streamingTranscriptText = "",
                        backoffMessage = "${outcome.reason} — retrying in ${waitMs / 1000}s (${pending.size} queued)"
                    )
                    delay(waitMs)
                    // Break after 3 consecutive backoffs so we don't spin forever while provider is down;
                    // next speech clip or ON_RESUME will wake the drain automatically.
                    if (consecutiveBackoffs >= backoffStepsMs.size) break
                }
                is SegmentProcessOutcome.FAILED -> {
                    consecutiveBackoffs = 0
                }
            }
        }

        _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
            isTranscribing = false,
            activeSegmentSequence = null,
            streamingTranscriptText = "",
            queuedCount = syncedContentDao.getPendingAsrSegments().size
        )
        runCatching { audioRetentionManager.enforceRetentionPolicy() }
    }

    private sealed interface SegmentProcessOutcome {
        data object SUCCESS : SegmentProcessOutcome
        data class TRANSIENT_BACKOFF(val reason: String) : SegmentProcessOutcome
        data class FAILED(val message: String) : SegmentProcessOutcome
    }

    private suspend fun processSingleSegmentViaUoai(
        segment: SyncedSegmentEntity,
        languageMode: AsrLanguageMode,
        uoaiProviderId: String,
        uoaiModel: String,
        uoaiScript: UoaiAsrScript,
        preferStreaming: Boolean,
        autoExtract: Boolean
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

        val request = AsrRequest(
            segmentId = segment.segmentId,
            wavBytes = wavBytes,
            languageMode = languageMode,
            localBaseUrl = "",
            uoaiProviderId = uoaiProviderId,
            uoaiModel = uoaiModel,
            uoaiScript = uoaiScript
        )

        val asrResult: Result<SovereignAsrOutput> = try {
            arbiter.withAsrPriority {
                transcribeViaUoaiPreferringStream(request, preferStreaming)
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

                val existing = transcriptDao.getBySegmentId(segment.segmentId)
                if (existing != null) {
                    transcriptDao.updateInPlace(
                        transcriptId = existing.transcriptId,
                        text = finalText,
                        language = output.detectedLanguage,
                        confidence = output.confidence,
                        asrProvider = output.providerLabel,
                        createdAtMs = now
                    )
                } else {
                    transcriptDao.upsert(
                        TranscriptEntity(
                            transcriptId = UUID.randomUUID().toString(),
                            segmentId = segment.segmentId,
                            sessionId = segment.sessionId,
                            text = finalText,
                            language = output.detectedLanguage,
                            startTimeMs = segment.startTimestampMs,
                            endTimeMs = segment.endTimestampMs,
                            confidence = output.confidence,
                            speakerLabel = null,
                            asrProvider = output.providerLabel,
                            createdAtMs = now
                        )
                    )
                }

                syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.COMPLETED, null)
                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                    isTranscribing = false,
                    activeSegmentSequence = null,
                    streamingTranscriptText = "",
                    lastProviderUsed = output.providerLabel,
                    lastError = null
                )

                if (hasSpeechText) {
                    runCatching { audioRetentionManager.onTranscriptionConfirmed(segment.segmentId) }
                }

                // Trigger background Gemma 4 memory & task extraction through arbiter so it never clashes with ASR/Ask.
                if (hasSpeechText && autoExtract) {
                    scope.launch {
                        arbiter.withBackgroundExtractionPriority {
                            _pipelineSnapshot.value = _pipelineSnapshot.value.copy(isExtracting = true)
                            try {
                                memoryCoordinator.extractPendingTranscripts()
                            } finally {
                                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(isExtracting = false)
                                syncExporter.notifyVaultMutated("memory_extracted")
                            }
                        }
                    }
                }
                syncExporter.notifyVaultMutated("asr_completed")

                SegmentProcessOutcome.SUCCESS
            },
            onFailure = { err ->
                if (err is UoaiAsrProvider.TransientUoaiAsrException || err is UoaiException.TransientBusy) {
                    SegmentProcessOutcome.TRANSIENT_BACKOFF(err.message ?: "UOAI busy or cooling down")
                } else {
                    val msg = err.message ?: "UOAI transcription failed"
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

    private data class SovereignAsrOutput(
        val text: String,
        val detectedLanguage: String,
        val confidence: Float,
        val providerLabel: String
    )

    /**
     * Attempts live SSE streaming (`/v1/audio/stream`) when enabled for progressive UI text,
     * falling back seamlessly to raw-WAV `UoaiAsrProvider.transcribe()` when streaming permission
     * is absent or unsupported by the selected provider.
     */
    private suspend fun transcribeViaUoaiPreferringStream(
        request: AsrRequest,
        preferStreaming: Boolean
    ): Result<SovereignAsrOutput> {
        if (preferStreaming) {
            val params = UoaiAsrProvider.buildParams(request)
            val streamOutcome = runCatching {
                val segmentTexts = StringBuilder()
                var completedText: String? = null
                var detectedLang: String? = null
                var resolvedModel = params.model.orEmpty()
                var resolvedProvider = params.provider

                uoaiClient.transcribeAudioStream(
                    wavBytes = request.wavBytes,
                    fileName = "${request.segmentId}.wav",
                    params = params
                ).collect { event ->
                    when (event) {
                        is UoaiAudioStreamEvent.Started -> {
                            if (event.model.isNotBlank()) resolvedModel = event.model
                            if (!event.provider.isNullOrBlank()) resolvedProvider = event.provider
                            if (!event.language.isNullOrBlank()) detectedLang = event.language
                        }
                        is UoaiAudioStreamEvent.Segment -> {
                            val chunk = event.text.trim()
                            if (chunk.isNotEmpty()) {
                                if (segmentTexts.isNotEmpty()) segmentTexts.append(' ')
                                segmentTexts.append(chunk)
                                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                                    streamingTranscriptText = segmentTexts.toString()
                                )
                            }
                            if (!event.language.isNullOrBlank()) detectedLang = event.language
                        }
                        is UoaiAudioStreamEvent.Completed -> {
                            completedText = event.text.trim()
                            if (event.model.isNotBlank()) resolvedModel = event.model
                            if (!event.provider.isNullOrBlank()) resolvedProvider = event.provider
                            if (!event.language.isNullOrBlank()) detectedLang = event.language
                            if (!completedText.isNullOrBlank()) {
                                _pipelineSnapshot.value = _pipelineSnapshot.value.copy(
                                    streamingTranscriptText = completedText!!
                                )
                            }
                        }
                        is UoaiAudioStreamEvent.StreamError -> {
                            throw IllegalStateException("SSE stream error (${event.code ?: "unknown"}): ${event.message}")
                        }
                        UoaiAudioStreamEvent.Cancelled -> {
                            throw CancellationException("UOAI audio stream cancelled")
                        }
                        UoaiAudioStreamEvent.Done, UoaiAudioStreamEvent.Ignore -> Unit
                    }
                }

                val finalText = completedText?.takeIf { it.isNotBlank() } ?: segmentTexts.toString().trim()
                val lang = LanguageDetector.normalizeAndRefine(detectedLang, finalText)
                val label = if (resolvedModel.isNotBlank()) {
                    "UOAI ${resolvedProvider.replaceFirstChar { it.uppercase() }} • $resolvedModel"
                } else {
                    "UOAI ${resolvedProvider.replaceFirstChar { it.uppercase() }}"
                }
                SovereignAsrOutput(
                    text = finalText,
                    detectedLanguage = lang,
                    confidence = 0.90f,
                    providerLabel = label
                )
            }

            if (streamOutcome.isSuccess) {
                return streamOutcome
            }
            val err = streamOutcome.exceptionOrNull()
            if (err is CancellationException) throw err
            if (err is UoaiException.TransientBusy) return Result.failure(err)
            Log.w(TAG, "SSE /v1/audio/stream unavailable (${err?.message}); falling back to /v1/audio/transcriptions")
        }

        // Standard raw audio/wav fast-path fallback (always works with speech_to_text permission alone)
        return uoaiAsrProvider.transcribe(request).map { asr ->
            SovereignAsrOutput(
                text = asr.text,
                detectedLanguage = asr.detectedLanguage,
                confidence = asr.confidence,
                providerLabel = asr.providerName
            )
        }
    }

    companion object {
        private const val TAG = "SovereignPipeline"
        const val SOVEREIGN_DEVICE_ID = "sovereign_local"
    }
}
