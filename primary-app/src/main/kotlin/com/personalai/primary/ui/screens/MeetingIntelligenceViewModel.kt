package com.personalai.primary.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.ai.models.LocalModelStatus
import com.personalai.primary.ai.models.ModelCategory
import com.personalai.primary.ai.models.ModelDownloadManager
import com.personalai.primary.ai.models.ModelDownloadProgress
import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.FinancialRecordEntity
import com.personalai.primary.data.db.MeetingParticipantEntity
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.OpenQuestionEntity
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.SegmentWithTranscript
import com.personalai.primary.data.db.SpeakerCorrectionAuditEntity
import com.personalai.primary.data.db.SpeakerMeetingDao
import com.personalai.primary.data.db.SpeakerTurnEntity
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.data.db.VoiceProfileEntity
import com.personalai.primary.data.prefs.PrimaryAppSettings
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.memory.MemoryCoordinator
import com.personalai.primary.speaker.EnrollmentRecordingState
import com.personalai.primary.speaker.MeetingIntelligenceCoordinator
import com.personalai.primary.speaker.SpeakerDiarizationEngine
import com.personalai.primary.speaker.SpeakerEmbeddingService
import com.personalai.primary.speaker.VoiceEnrollmentRecorder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MeetingDetailUiState(
    val session: ConversationSessionEntity? = null,
    val participants: List<MeetingParticipantEntity> = emptyList(),
    val turns: List<SpeakerTurnEntity> = emptyList(),
    val transcripts: List<TranscriptEntity> = emptyList(),
    val corrections: List<SpeakerCorrectionAuditEntity> = emptyList(),
    val summary: SummaryEntity? = null,
    val decisions: List<DecisionEntity> = emptyList(),
    val commitments: List<CommitmentEntity> = emptyList(),
    val opportunities: List<OpportunityEntity> = emptyList(),
    val risks: List<RiskEntity> = emptyList(),
    val financials: List<FinancialRecordEntity> = emptyList(),
    val questions: List<OpenQuestionEntity> = emptyList(),
    val voiceProfiles: List<VoiceProfileEntity> = emptyList(),
    val speakerModels: List<LocalModelStatus> = emptyList(),
    val speakerDownloads: Map<String, ModelDownloadProgress> = emptyMap(),
    val areSpeakerModelsInstalled: Boolean = false,
    val isDiarizing: Boolean = false,
    val isGeneratingSummary: Boolean = false,
    val notice: String? = null
)

data class VoiceProfilesUiState(
    val profiles: List<VoiceProfileEntity> = emptyList(),
    val speakerModels: List<LocalModelStatus> = emptyList(),
    val speakerDownloads: Map<String, ModelDownloadProgress> = emptyMap(),
    val areSpeakerModelsInstalled: Boolean = false,
    val canEmbedVoices: Boolean = false,
    val availableAudioClips: List<SegmentWithTranscript> = emptyList(),
    val settings: PrimaryAppSettings = PrimaryAppSettings(),
    val isRecordingSample: Boolean = false,
    val recordingState: EnrollmentRecordingState = EnrollmentRecordingState(0L, VoiceEnrollmentRecorder.DEFAULT_SAMPLE_DURATION_MS, 0f),
    val recordedSampleCount: Int = 0,
    val isEnrolling: Boolean = false,
    val notice: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MeetingIntelligenceViewModel @Inject constructor(
    private val executiveDao: ExecutiveIntelligenceDao,
    private val speakerMeetingDao: SpeakerMeetingDao,
    private val transcriptDao: TranscriptDao,
    private val memoryDao: MemoryDao,
    private val syncedContentDao: SyncedContentDao,
    private val localModelRegistry: LocalModelRegistry,
    private val modelDownloadManager: ModelDownloadManager,
    private val settingsRepo: PrimarySettingsRepository,
    private val diarizationEngine: SpeakerDiarizationEngine,
    private val speakerEmbeddingService: SpeakerEmbeddingService,
    private val enrollmentRecorder: VoiceEnrollmentRecorder,
    private val meetingCoordinator: MeetingIntelligenceCoordinator,
    private val memoryCoordinator: MemoryCoordinator
) : ViewModel() {

    private val _selectedSessionId = MutableStateFlow<String?>(null)
    private val _isDiarizing = MutableStateFlow(false)
    private val _isGeneratingSummary = MutableStateFlow(false)
    private val _notice = MutableStateFlow<String?>(null)

    private val _isRecordingSample = MutableStateFlow(false)
    private val _recordingState = MutableStateFlow(
        EnrollmentRecordingState(0L, VoiceEnrollmentRecorder.DEFAULT_SAMPLE_DURATION_MS, 0f)
    )
    private val _recordedSamples = MutableStateFlow<List<FloatArray>>(emptyList())
    private val _isEnrolling = MutableStateFlow(false)

    private val sessionCoreFlow = _selectedSessionId.flatMapLatest { sid ->
        if (sid.isNullOrBlank()) {
            flowOf(CoreSessionBundle())
        } else {
            combine(
                executiveDao.observeConversationSession(sid),
                speakerMeetingDao.observeParticipantsForSession(sid),
                speakerMeetingDao.observeTurnsForSession(sid),
                transcriptDao.observeBySession(sid),
                speakerMeetingDao.observeCorrectionsForSession(sid),
                memoryDao.observeSummaryBySession(sid)
            ) { vals ->
                @Suppress("UNCHECKED_CAST")
                CoreSessionBundle(
                    session = vals[0] as ConversationSessionEntity?,
                    participants = vals[1] as List<MeetingParticipantEntity>,
                    turns = vals[2] as List<SpeakerTurnEntity>,
                    transcripts = vals[3] as List<TranscriptEntity>,
                    corrections = vals[4] as List<SpeakerCorrectionAuditEntity>,
                    summary = vals[5] as SummaryEntity?
                )
            }
        }
    }

    private val sessionIntelFlow = _selectedSessionId.flatMapLatest { sid ->
        if (sid.isNullOrBlank()) {
            flowOf(IntelSessionBundle())
        } else {
            combine(
                executiveDao.observeDecisionsBySession(sid),
                executiveDao.observeCommitmentsBySession(sid),
                executiveDao.observeOpportunitiesBySession(sid),
                executiveDao.observeRisksBySession(sid),
                executiveDao.observeFinancialRecordsBySession(sid),
                executiveDao.observeQuestionsBySession(sid)
            ) { vals ->
                @Suppress("UNCHECKED_CAST")
                IntelSessionBundle(
                    decisions = vals[0] as List<DecisionEntity>,
                    commitments = vals[1] as List<CommitmentEntity>,
                    opportunities = vals[2] as List<OpportunityEntity>,
                    risks = vals[3] as List<RiskEntity>,
                    financials = vals[4] as List<FinancialRecordEntity>,
                    questions = vals[5] as List<OpenQuestionEntity>
                )
            }
        }
    }

    private val speakerRuntimeFlow = combine(
        speakerMeetingDao.observeVoiceProfiles(),
        localModelRegistry.models,
        modelDownloadManager.downloads,
        _isDiarizing,
        _isGeneratingSummary,
        _notice
    ) { vals ->
        @Suppress("UNCHECKED_CAST")
        val profiles = vals[0] as List<VoiceProfileEntity>
        @Suppress("UNCHECKED_CAST")
        val models = (vals[1] as List<LocalModelStatus>).filter { it.spec.category == ModelCategory.SPEAKER }
        @Suppress("UNCHECKED_CAST")
        val downloads = vals[2] as Map<String, ModelDownloadProgress>
        SpeakerRuntimeBundle(
            profiles = profiles,
            models = models,
            downloads = downloads,
            isDiarizing = vals[3] as Boolean,
            isGeneratingSummary = vals[4] as Boolean,
            notice = vals[5] as String?
        )
    }

    val meetingUiState: StateFlow<MeetingDetailUiState> = combine(
        sessionCoreFlow,
        sessionIntelFlow,
        speakerRuntimeFlow
    ) { core, intel, rt ->
        MeetingDetailUiState(
            session = core.session,
            participants = core.participants,
            turns = core.turns,
            transcripts = core.transcripts,
            corrections = core.corrections,
            summary = core.summary,
            decisions = intel.decisions,
            commitments = intel.commitments,
            opportunities = intel.opportunities,
            risks = intel.risks,
            financials = intel.financials,
            questions = intel.questions,
            voiceProfiles = rt.profiles,
            speakerModels = rt.models,
            speakerDownloads = rt.downloads,
            areSpeakerModelsInstalled = diarizationEngine.areModelsInstalled(),
            isDiarizing = rt.isDiarizing,
            isGeneratingSummary = rt.isGeneratingSummary,
            notice = rt.notice
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), MeetingDetailUiState())

    val voiceProfilesUiState: StateFlow<VoiceProfilesUiState> = combine(
        speakerRuntimeFlow,
        syncedContentDao.observeSegmentsWithTranscripts(40),
        settingsRepo.settingsFlow,
        _isRecordingSample,
        _recordingState,
        _recordedSamples,
        _isEnrolling
    ) { vals ->
        val rt = vals[0] as SpeakerRuntimeBundle
        @Suppress("UNCHECKED_CAST")
        val segs = (vals[1] as List<SegmentWithTranscript>).filter { !it.segment.audioDeleted && it.segment.durationMs >= 1_500L }
        val settings = vals[2] as PrimaryAppSettings
        val recActive = vals[3] as Boolean
        val recState = vals[4] as EnrollmentRecordingState
        @Suppress("UNCHECKED_CAST")
        val samples = vals[5] as List<FloatArray>
        val enrolling = vals[6] as Boolean

        VoiceProfilesUiState(
            profiles = rt.profiles,
            speakerModels = rt.models,
            speakerDownloads = rt.downloads,
            areSpeakerModelsInstalled = diarizationEngine.areModelsInstalled(),
            canEmbedVoices = speakerEmbeddingService.isModelInstalled(),
            availableAudioClips = segs,
            settings = settings,
            isRecordingSample = recActive,
            recordingState = recState,
            recordedSampleCount = samples.size,
            isEnrolling = enrolling,
            notice = rt.notice
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), VoiceProfilesUiState())

    fun selectSession(sessionId: String) {
        if (_selectedSessionId.value != sessionId) {
            _selectedSessionId.value = sessionId
        }
    }

    fun clearNotice() {
        _notice.value = null
    }

    fun downloadSpeakerModels() {
        val ids = listOf(
            SpeakerDiarizationEngine.SEGMENTATION_MODEL_ID,
            SpeakerEmbeddingService.EMBEDDING_MODEL_ID
        )
        var queued = 0
        for (id in ids) {
            if (localModelRegistry.getStatus(id)?.isPresent != true) {
                if (modelDownloadManager.enqueueDownload(id).isSuccess) queued++
            }
        }
        _notice.value = if (queued > 0) {
            "Queued $queued speaker intelligence model(s) (~35 MB total)."
        } else {
            "Speaker intelligence models are already installed."
        }
    }

    fun runDiarization(sessionId: String) {
        if (_isDiarizing.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isDiarizing.value = true
            val res = meetingCoordinator.runSessionDiarization(sessionId)
            _notice.value = res.note
            _isDiarizing.value = false
        }
    }

    fun generateMeetingSummary(sessionId: String) {
        if (_isGeneratingSummary.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isGeneratingSummary.value = true
            meetingCoordinator.generateMeetingSummary(sessionId)
                .onSuccess { _notice.value = "Generated meeting summary from transcript & speaker turns." }
                .onFailure { _notice.value = "Summary failed: ${it.message}" }
            _isGeneratingSummary.value = false
        }
    }

    fun updateMeetingMetadata(sessionId: String, title: String, category: String) {
        viewModelScope.launch(Dispatchers.IO) {
            meetingCoordinator.updateMeetingMetadata(sessionId, title, category)
            _notice.value = "Updated meeting details."
        }
    }

    fun addParticipant(
        sessionId: String,
        displayName: String,
        organization: String = "",
        designation: String = "",
        voiceProfileId: String? = null,
        isPrincipal: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            meetingCoordinator.addParticipantToMeeting(
                sessionId = sessionId,
                displayName = displayName,
                organization = organization,
                designation = designation,
                voiceProfileId = voiceProfileId,
                isPrincipal = isPrincipal
            )
            _notice.value = "Added participant $displayName."
        }
    }

    fun removeParticipant(sessionId: String, participantId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            meetingCoordinator.removeParticipantFromMeeting(sessionId, participantId)
        }
    }

    fun correctSpeakerAttribution(
        turnId: String,
        newDisplayName: String,
        newProfileId: String?,
        applyToWholeCluster: Boolean,
        note: String = ""
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            meetingCoordinator.correctSpeakerAttribution(
                turnId = turnId,
                newDisplayName = newDisplayName,
                newProfileId = newProfileId,
                applyToWholeCluster = applyToWholeCluster,
                note = note
            ).onSuccess {
                _notice.value = if (applyToWholeCluster) {
                    "Updated speaker cluster, summary, and action owners to $newDisplayName."
                } else {
                    "Updated speaker turn to $newDisplayName."
                }
            }.onFailure {
                _notice.value = "Speaker correction failed: ${it.message}"
            }
        }
    }

    fun editTranscriptText(transcriptId: String, newText: String) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.editTranscriptText(transcriptId, newText)
                .onSuccess { _notice.value = "Updated transcript text and re-indexed search." }
                .onFailure { _notice.value = "Transcript edit failed: ${it.message}" }
        }
    }

    fun recordEnrollmentSample() {
        if (_isRecordingSample.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isRecordingSample.value = true
            _recordingState.value = EnrollmentRecordingState(0L, VoiceEnrollmentRecorder.DEFAULT_SAMPLE_DURATION_MS, 0f)
            enrollmentRecorder.recordSample { progress ->
                _recordingState.value = progress
            }.onSuccess { samples ->
                _recordedSamples.value = _recordedSamples.value + samples
                _notice.value = "Captured 5s voice sample #${_recordedSamples.value.size}."
            }.onFailure { err ->
                _notice.value = err.message ?: "Unable to capture voice sample."
            }
            _isRecordingSample.value = false
        }
    }

    fun clearRecordedEnrollmentSamples() {
        _recordedSamples.value = emptyList()
    }

    fun enrollProfileFromRecordedSamples(
        displayName: String,
        organization: String,
        designation: String,
        isPrincipal: Boolean,
        consentConfirmed: Boolean,
        onComplete: () -> Unit = {}
    ) {
        if (_isEnrolling.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isEnrolling.value = true
            val samples = _recordedSamples.value
            meetingCoordinator.enrollVoiceProfile(
                displayName = displayName,
                organization = organization,
                designation = designation,
                isPrincipal = isPrincipal,
                consentConfirmed = consentConfirmed,
                samples16k = samples
            ).onSuccess { profile ->
                _recordedSamples.value = emptyList()
                _notice.value = "Enrolled encrypted voiceprint for ${profile.displayName}."
                launch(Dispatchers.Main) { onComplete() }
            }.onFailure { err ->
                _notice.value = "Enrollment failed: ${err.message}"
            }
            _isEnrolling.value = false
        }
    }

    fun enrollProfileFromExistingClip(
        displayName: String,
        organization: String,
        designation: String,
        isPrincipal: Boolean,
        consentConfirmed: Boolean,
        segmentId: String,
        onComplete: () -> Unit = {}
    ) {
        if (_isEnrolling.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isEnrolling.value = true
            meetingCoordinator.enrollVoiceProfileFromSegment(
                displayName = displayName,
                organization = organization,
                designation = designation,
                isPrincipal = isPrincipal,
                consentConfirmed = consentConfirmed,
                segmentId = segmentId
            ).onSuccess { profile ->
                _notice.value = "Enrolled encrypted voiceprint for ${profile.displayName} from clip."
                launch(Dispatchers.Main) { onComplete() }
            }.onFailure { err ->
                _notice.value = "Enrollment failed: ${err.message}"
            }
            _isEnrolling.value = false
        }
    }

    fun revokeAndDeleteVoiceProfile(profileId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            meetingCoordinator.revokeAndDeleteVoiceProfile(profileId)
            _notice.value = "Revoked & deleted biometric voice profile."
        }
    }

    fun setSpeakerThresholds(identified: Float, suggested: Float) {
        viewModelScope.launch(Dispatchers.IO) {
            settingsRepo.setSpeakerMatchThresholds(identified, suggested)
        }
    }

    private data class CoreSessionBundle(
        val session: ConversationSessionEntity? = null,
        val participants: List<MeetingParticipantEntity> = emptyList(),
        val turns: List<SpeakerTurnEntity> = emptyList(),
        val transcripts: List<TranscriptEntity> = emptyList(),
        val corrections: List<SpeakerCorrectionAuditEntity> = emptyList(),
        val summary: SummaryEntity? = null
    )

    private data class IntelSessionBundle(
        val decisions: List<DecisionEntity> = emptyList(),
        val commitments: List<CommitmentEntity> = emptyList(),
        val opportunities: List<OpportunityEntity> = emptyList(),
        val risks: List<RiskEntity> = emptyList(),
        val financials: List<FinancialRecordEntity> = emptyList(),
        val questions: List<OpenQuestionEntity> = emptyList()
    )

    private data class SpeakerRuntimeBundle(
        val profiles: List<VoiceProfileEntity>,
        val models: List<LocalModelStatus>,
        val downloads: Map<String, ModelDownloadProgress>,
        val isDiarizing: Boolean,
        val isGeneratingSummary: Boolean,
        val notice: String?
    )
}
