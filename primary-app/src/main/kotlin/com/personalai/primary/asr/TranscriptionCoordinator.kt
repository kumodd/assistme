package com.personalai.primary.asr

import android.util.Log
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.AsrEngineRequest
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.ai.runtime.DeviceTierManager
import com.personalai.primary.audio.AudioRetentionManager
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.data.prefs.AppDeviceRole
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.memory.MemoryCoordinator
import com.personalai.primary.memory.TranscriptChunkAggregator
import com.personalai.primary.security.PrimaryEncryptedAudioStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class AsrProgressSnapshot(
    val isTranscribing: Boolean = false,
    val activeSegmentSequence: Long? = null,
    val lastProviderUsed: String? = null,
    val lastError: String? = null
)

@Singleton
class TranscriptionCoordinator @Inject constructor(
    private val syncedContentDao: SyncedContentDao,
    private val transcriptDao: TranscriptDao,
    private val audioStorage: PrimaryEncryptedAudioStorage,
    private val settingsRepo: PrimarySettingsRepository,
    private val asrEngine: AsrEngine,
    private val deviceTierManager: DeviceTierManager,
    private val chunkAggregator: TranscriptChunkAggregator,
    private val memoryCoordinator: MemoryCoordinator,
    private val audioRetentionManager: AudioRetentionManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val processingMutex = Mutex()

    private val _progress = MutableStateFlow(AsrProgressSnapshot())
    val progress: StateFlow<AsrProgressSnapshot> = _progress.asStateFlow()

    init {
        scope.launch {
            syncedContentDao.resetInterruptedProcessingToPending()
            if (settingsRepo.getDeviceRole() == AppDeviceRole.PRIMARY &&
                settingsRepo.getSettings().autoTranscribeSynced
            ) {
                processPendingQueue()
            }
        }
    }

    fun enqueuePendingProcessing() {
        scope.launch {
            processPendingQueue()
        }
    }

    fun retrySegment(segmentId: String) {
        scope.launch {
            syncedContentDao.updateAsrStatus(segmentId, AsrProcessingStatus.PENDING, null)
            processPendingQueue()
        }
    }

    fun retryAllFailed() {
        scope.launch {
            syncedContentDao.resetFailedAsrToPending()
            processPendingQueue()
        }
    }

    suspend fun processPendingQueue() = processingMutex.withLock {
        val pending = syncedContentDao.getPendingAsrSegments()
        if (pending.isEmpty()) return@withLock

        val settings = settingsRepo.getSettings()
        for (segment in pending) {
            transcribeSingleSegment(
                segment = segment,
                backendId = settings.asrBackendId,
                languageMode = settings.asrLanguageMode,
                scriptMode = settings.asrScriptMode
            )
        }
        _progress.value = _progress.value.copy(
            isTranscribing = false,
            activeSegmentSequence = null
        )
        runCatching { audioRetentionManager.enforceRetentionPolicy() }
    }

    private suspend fun transcribeSingleSegment(
        segment: SyncedSegmentEntity,
        backendId: AsrBackendId,
        languageMode: AsrLanguageMode,
        scriptMode: AsrScriptMode
    ) {
        _progress.value = _progress.value.copy(
            isTranscribing = true,
            activeSegmentSequence = segment.sequenceNumber,
            lastError = null
        )
        syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.PROCESSING, null)

        if (segment.audioDeleted) {
            val msg = "Audio chunk was already pruned to save space (transcript preserved)."
            _progress.value = _progress.value.copy(isTranscribing = false, activeSegmentSequence = null, lastError = msg)
            return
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
            _progress.value = _progress.value.copy(lastError = msg)
            return
        }

        val request = AsrEngineRequest(
            segmentId = segment.segmentId,
            wavBytes = wavBytes,
            languageMode = languageMode,
            scriptMode = scriptMode,
            backendOverride = backendId
        )

        var result = asrEngine.transcribe(request)
        if (result.isFailure && result.exceptionOrNull() is AndroidOnDeviceAsrProvider.TransientAsrException) {
            Log.w(TAG, "Transient ASR error on seg #${segment.sequenceNumber}; retrying once")
            delay(1_500L)
            result = asrEngine.transcribe(request)
        }

        result.onSuccess { asr ->
            val cleanedText = asr.text.trim()
            val hasSpeechText = cleanedText.isNotEmpty()
            val finalText = if (hasSpeechText) cleanedText else NO_SPEECH_PLACEHOLDER
            val now = System.currentTimeMillis()

            val existing = transcriptDao.getBySegmentId(segment.segmentId)
            val savedEntity = if (existing != null) {
                transcriptDao.updateInPlace(
                    transcriptId = existing.transcriptId,
                    text = finalText,
                    language = asr.detectedLanguage,
                    confidence = asr.confidence,
                    asrProvider = asr.providerLabel,
                    createdAtMs = now
                )
                existing.copy(
                    text = finalText,
                    language = asr.detectedLanguage,
                    confidence = asr.confidence,
                    asrProvider = asr.providerLabel,
                    createdAtMs = now
                )
            } else {
                TranscriptEntity(
                    transcriptId = UUID.randomUUID().toString(),
                    segmentId = segment.segmentId,
                    sessionId = segment.sessionId,
                    text = finalText,
                    language = asr.detectedLanguage,
                    startTimeMs = segment.startTimestampMs,
                    endTimeMs = segment.endTimestampMs,
                    confidence = asr.confidence,
                    speakerLabel = null,
                    asrProvider = asr.providerLabel,
                    createdAtMs = now
                ).also { transcriptDao.upsert(it) }
            }

            if (hasSpeechText) {
                runCatching { chunkAggregator.ingestTranscript(savedEntity) }
            }

            syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.COMPLETED, null)
            _progress.value = _progress.value.copy(
                lastProviderUsed = asr.providerLabel,
                lastError = null
            )

            if (hasSpeechText) {
                runCatching { audioRetentionManager.onTranscriptionConfirmed(segment.segmentId) }
            }
            if (hasSpeechText && settingsRepo.getSettings().autoExtractMemory) {
                val tier = deviceTierManager.refreshTelemetry().activeProfile
                if (tier.isModeA || tier.keepLlmResident) {
                    memoryCoordinator.enqueuePendingExtraction()
                }
            }
        }.onFailure { err ->
            val msg = err.message ?: "Transcription failed"
            syncedContentDao.updateAsrStatus(segment.segmentId, AsrProcessingStatus.FAILED, msg)
            _progress.value = _progress.value.copy(lastError = msg)
        }
    }

    companion object {
        private const val TAG = "TranscriptionCoord"
        const val NO_SPEECH_PLACEHOLDER = "[Inaudible / No Speech Text]"
    }
}
