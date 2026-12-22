package com.personalai.primary.sovereign

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.ai.models.LocalModelStatus
import com.personalai.primary.ai.models.ModelCategory
import com.personalai.primary.speaker.SpeakerEmbeddingService
import com.personalai.primary.ai.runtime.AiRuntimeInstallState
import com.personalai.primary.ai.runtime.DeviceTierManager
import com.personalai.primary.ai.runtime.DynamicAiRuntimeManager
import com.personalai.primary.ai.runtime.RuntimeResidencySnapshot
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.data.prefs.DeviceTierOverride
import com.personalai.primary.audio.AudioExportManager
import com.personalai.primary.audio.AudioPlaybackHelper
import com.personalai.primary.audio.AudioRetentionManager
import com.personalai.primary.audio.AudioRetentionPolicy
import com.personalai.primary.audio.ExportedAudioResult
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.AskAiAuditEntity
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.EntityNodeEntity
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.SegmentWithTranscript
import com.personalai.primary.data.db.SessionBookmarkDao
import com.personalai.primary.data.db.SessionBookmarkEntity
import com.personalai.primary.data.db.SpeakerMeetingDao
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.db.VoiceProfileEntity
import com.personalai.primary.data.prefs.PrimaryAppSettings
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.kiosk.KioskModeManager
import com.personalai.primary.kiosk.KioskRestrictions
import com.personalai.primary.memory.AskAiAnswer
import com.personalai.primary.memory.LlmProviderType
import com.personalai.primary.memory.MemoryCoordinator
import com.personalai.primary.memory.MemoryEngineStatusSnapshot
import com.personalai.primary.memory.SearchFilter
import com.personalai.primary.memory.SecondMindInsightsEngine
import com.personalai.primary.memory.SecondMindInsightsSnapshot
import com.personalai.primary.permissions.PrimaryPermissionsSnapshot
import com.personalai.primary.security.PrimaryEncryptedAudioStorage
import com.personalai.primary.sovereign.ble.SovereignBleHostManager
import com.personalai.primary.sovereign.ble.SovereignBleHostRuntimeState
import com.personalai.primary.sovereign.ble.SovereignBleHostService
import com.personalai.primary.sovereign.ble.SovereignBlePairingUiState
import com.personalai.primary.speaker.MeetingIntelligenceCoordinator
import com.personalai.primary.ui.MemoryVaultFilter
import com.personalai.primary.ui.PrimaryUiState
import com.personalai.protocol.AudioSourcePreset
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SovereignPermissionsState(
    val hasMicPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val isBatteryOptimizationIgnored: Boolean = false,
    val hasBleHostPermissions: Boolean = false
)

data class SovereignVaultUiState(
    val permissions: SovereignPermissionsState = SovereignPermissionsState(),
    val capture: SovereignCaptureSnapshot = SovereignCaptureSnapshot(),
    val pipeline: SovereignPipelineSnapshot = SovereignPipelineSnapshot(),
    val sovereignSettings: SovereignVaultSettings = SovereignVaultSettings(),
    val primarySettings: PrimaryAppSettings = PrimaryAppSettings(),
    val bleHostState: SovereignBleHostRuntimeState = SovereignBleHostRuntimeState(),
    val blePairingState: SovereignBlePairingUiState = SovereignBlePairingUiState(),
    val segmentsWithTranscripts: List<SegmentWithTranscript> = emptyList(),
    val spokenTranscriptIds: Set<String> = emptySet(),
    val totalSyncedCount: Int = 0,
    val pendingAsrCount: Int = 0,
    val failedAsrCount: Int = 0,
    val activeAudioChunkCount: Int = 0,
    val activeAudioBytes: Long = 0L,
    val searchQuery: String = "",
    val languageFilter: String = "ALL",
    val modeFilter: String = "ALL",
    val sessionMetadataById: Map<String, ConversationSessionEntity> = emptyMap(),
    val playingSegmentId: String? = null,
    val exportingSegmentId: String? = null,
    val lastExportedAudio: ExportedAudioResult? = null,
    val storageNotice: String? = null,
    val highlightedTranscriptId: String? = null,
    val residencySnapshot: RuntimeResidencySnapshot = RuntimeResidencySnapshot(),
    val aiRuntimeState: AiRuntimeInstallState = AiRuntimeInstallState.Checking,
    val localModels: List<LocalModelStatus> = emptyList(),
    val busyModelIds: Set<String> = emptySet(),
    val isLoadingAllModels: Boolean = false,
    val loadingStatusText: String? = null,
    val localAiNotice: String? = null,
    val insights: SecondMindInsightsSnapshot = SecondMindInsightsSnapshot(),
    val tasks: List<TaskReminderEntity> = emptyList(),
    val memories: List<MemoryItemEntity> = emptyList(),
    val selectedCaptureMode: CaptureMode = CaptureMode.AMBIENT,
    val completedMeetingSessionId: String? = null,
    val recentMeetings: List<ConversationSessionEntity> = emptyList(),
    val recentJournalAndQuickSessions: List<ConversationSessionEntity> = emptyList(),
    val allSessions: List<ConversationSessionEntity> = emptyList(),
    val voiceProfiles: List<VoiceProfileEntity> = emptyList(),
    val peopleCount: Int = 0,
    val companiesCount: Int = 0,
    val openCommitmentsCount: Int = 0,
    val overdueCommitmentsCount: Int = 0,
    val decisionsCount: Int = 0,
    val opportunitiesCount: Int = 0,
    val activeRisksCount: Int = 0,
    val batteryPct: Int = -1,
    val isBatteryCharging: Boolean = false,
    val freeStorageBytes: Long = 0L,
    val totalStorageBytes: Long = 0L,
    val thermalStatus: Int = 0,
    val askStageLabel: String? = null,
    val askStartedAtMs: Long? = null,
    val askError: String? = null,
    // Clean read-only adapter so Sovereign Vault reuses AskAiTab & MemoryHubTab with zero duplicated UI!
    val sharedMemoryUiState: PrimaryUiState = PrimaryUiState(
        permissions = PrimaryPermissionsSnapshot(canUseBle = true, items = emptyList())
    )
)

@OptIn(FlowPreview::class)
@HiltViewModel
class SovereignVaultViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val stateMachine: SovereignStateMachine,
    private val pipelineCoordinator: SovereignPipelineCoordinator,
    private val sovereignSettingsRepo: SovereignSettingsRepository,
    private val primarySettingsRepo: PrimarySettingsRepository,
    private val syncedContentDao: SyncedContentDao,
    private val transcriptDao: TranscriptDao,
    private val memoryDao: MemoryDao,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val speakerMeetingDao: SpeakerMeetingDao,
    private val executiveGraphDao: ExecutiveGraphDao,
    private val meetingCoordinator: MeetingIntelligenceCoordinator,
    private val audioStorage: PrimaryEncryptedAudioStorage,
    private val audioPlaybackHelper: AudioPlaybackHelper,
    private val audioRetentionManager: AudioRetentionManager,
    private val audioExportManager: AudioExportManager,
    private val memoryCoordinator: MemoryCoordinator,
    private val deviceTierManager: DeviceTierManager,
    private val aiRuntimeManager: DynamicAiRuntimeManager,
    private val localModelRegistry: LocalModelRegistry,
    private val llmEngine: LlmEngine,
    private val asrEngine: AsrEngine,
    private val embeddingEngine: EmbeddingEngine,
    private val speakerEmbeddingService: SpeakerEmbeddingService,
    private val bleHostManager: SovereignBleHostManager,
    private val syncExporter: SovereignVaultSyncExporter,
    private val sessionManager: AndroidRecordingSessionManager,
    private val sessionBookmarkDao: SessionBookmarkDao,
    private val kioskModeManager: KioskModeManager
) : ViewModel() {

    val kioskRestrictions: StateFlow<KioskRestrictions> = kioskModeManager.restrictions

    val liveMeterFlow: StateFlow<SovereignLiveMeter> = stateMachine.liveMeter
    val playbackProgressFlow: StateFlow<Float> = audioPlaybackHelper.playbackProgress

    private val _permissions = MutableStateFlow(readPermissions())
    private val _searchQuery = MutableStateFlow("")
    private val _languageFilter = MutableStateFlow("ALL")
    private val _modeFilter = MutableStateFlow("ALL")
    private val _memoryVaultFilter = MutableStateFlow(MemoryVaultFilter.ACTIVE)
    private val _memorySearchQuery = MutableStateFlow("")
    private val _selectedMemoryCategory = MutableStateFlow<MemoryCategory?>(null)
    private val _selectedEntityFilter = MutableStateFlow<String?>(null)
    private val _searchResultOverride = MutableStateFlow<List<MemoryItemEntity>?>(null)
    private val _latestAskAnswer = MutableStateFlow<AskAiAnswer?>(null)
    private val _askSessionTurns = MutableStateFlow<List<AskAiAnswer>>(emptyList())
    private val _streamingAskText = MutableStateFlow("")
    private val _askStageLabel = MutableStateFlow<String?>(null)
    private val _askStartedAtMs = MutableStateFlow<Long?>(null)
    private val _askError = MutableStateFlow<String?>(null)
    private val askTelemetryFlow = combine(_askStageLabel, _askStartedAtMs, _askError) { stage, started, err ->
        Triple(stage, started, err)
    }
    private val _highlightedTranscriptId = MutableStateFlow<String?>(null)
    private val _localAiNotice = MutableStateFlow<String?>(null)
    private val _aiBrief = MutableStateFlow<String?>(null)
    private val _isGeneratingBrief = MutableStateFlow<Boolean>(false)
    private val _exportingSegmentId = MutableStateFlow<String?>(null)
    private val _lastExportedAudio = MutableStateFlow<ExportedAudioResult?>(null)
    private val _storageNotice = MutableStateFlow<String?>(null)
    private val _selectedCaptureMode = MutableStateFlow(CaptureMode.AMBIENT)

    private var memorySearchJob: Job? = null
    private var activeAskJob: Job? = null

    private val insightsFlow: StateFlow<SecondMindInsightsSnapshot> = combine(
        syncedContentDao.observeSegmentsWithTranscripts(300),
        memoryDao.observeActiveMemories(300),
        memoryDao.observeTasks(),
        memoryDao.observeTopEntities(50)
    ) { segs, mems, tasks, ents ->
        SecondMindInsightsEngine.compute(segs, mems, tasks, ents)
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), SecondMindInsightsSnapshot())

    private val sessionsMapFlow: StateFlow<Map<String, ConversationSessionEntity>> =
        executiveDao.observeRecentConversations(250)
            .combine(_selectedCaptureMode) { sessions, _ -> sessions.associateBy { it.sessionId } }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyMap())

    private val filteredSegmentsFlow = combine(
        syncedContentDao.observeSegmentsWithTranscripts(300),
        _searchQuery.debounce(110L),
        _languageFilter,
        _modeFilter,
        sessionsMapFlow
    ) { list, q, lang, modeFilter, sessionMap ->
        val query = q.trim()
        list.filter { item ->
            val seg = item.segment
            val tr = item.transcript
            val conv = sessionMap[seg.sessionId]
            val segMode = conv?.captureMode ?: seg.captureMode
            val segDev = conv?.captureDevice ?: if (seg.sourceDeviceId.startsWith("iphone", ignoreCase = true) || seg.sessionId.startsWith("ip_")) "IPHONE" else "ANDROID"
            val langOk = when (lang) {
                "EN" -> tr?.language?.startsWith("en", ignoreCase = true) == true
                "HI" -> tr?.language?.startsWith("hi", ignoreCase = true) == true
                "AUDIO_ONLY" -> !seg.audioDeleted
                "FAILED" -> seg.asrStatus == AsrProcessingStatus.FAILED
                "PENDING" -> seg.asrStatus == AsrProcessingStatus.PENDING || seg.asrStatus == AsrProcessingStatus.PROCESSING
                else -> true
            }
            val modeOk = when (modeFilter) {
                "AMBIENT" -> segMode == CaptureMode.AMBIENT
                "MEETING" -> segMode == CaptureMode.MEETING
                "VOICE_JOURNAL" -> segMode == CaptureMode.VOICE_JOURNAL
                "QUICK_CAPTURE" -> segMode == CaptureMode.QUICK_CAPTURE
                "IPHONE" -> segDev.equals("IPHONE", ignoreCase = true)
                else -> true
            }
            val queryOk = query.isEmpty() ||
                tr?.text?.contains(query, ignoreCase = true) == true ||
                conv?.title?.contains(query, ignoreCase = true) == true ||
                "#${seg.sequenceNumber}".contains(query, ignoreCase = true)
            langOk && modeOk && queryOk
        }
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    private val rawSegmentsMetaFlow = syncedContentDao.observeSegmentsWithTranscripts(300)
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    private val filteredMemoriesFlow = combine(
        memoryDao.observeActiveMemories(300),
        memoryDao.observeArchivedMemories(200),
        _memoryVaultFilter,
        _selectedMemoryCategory,
        _selectedEntityFilter,
        _searchResultOverride
    ) { vals ->
        @Suppress("UNCHECKED_CAST")
        val active = vals[0] as List<MemoryItemEntity>
        @Suppress("UNCHECKED_CAST")
        val archived = vals[1] as List<MemoryItemEntity>
        val vaultFilter = vals[2] as MemoryVaultFilter
        val cat = vals[3] as MemoryCategory?
        val entity = vals[4] as String?
        @Suppress("UNCHECKED_CAST")
        val override = vals[5] as List<MemoryItemEntity>?

        val base = when {
            override != null -> override
            vaultFilter == MemoryVaultFilter.ARCHIVED -> archived
            vaultFilter == MemoryVaultFilter.PINNED -> active.filter { it.isPinned }
            else -> active
        }
        base.filter { mem ->
            val catOk = cat == null || mem.category == cat
            val entOk = entity.isNullOrBlank() ||
                mem.entitiesCsv.contains(entity, ignoreCase = true) ||
                mem.content.contains(entity, ignoreCase = true) ||
                mem.title.contains(entity, ignoreCase = true)
            catOk && entOk
        }
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    private val captureBundleFlow = combine(
        _permissions,
        stateMachine.captureSnapshot,
        pipelineCoordinator.pipelineSnapshot,
        sovereignSettingsRepo.settingsFlow,
        primarySettingsRepo.settingsFlow,
        bleHostManager.hostState,
        bleHostManager.pairingState
    ) { v ->
        CaptureBundle(
            permissions = v[0] as SovereignPermissionsState,
            capture = v[1] as SovereignCaptureSnapshot,
            pipeline = v[2] as SovereignPipelineSnapshot,
            sovereignSettings = v[3] as SovereignVaultSettings,
            primarySettings = v[4] as PrimaryAppSettings,
            bleHostState = v[5] as SovereignBleHostRuntimeState,
            blePairingState = v[6] as SovereignBlePairingUiState
        )
    }

    private val audioBundleFlow = combine(
        filteredSegmentsFlow,
        rawSegmentsMetaFlow,
        syncedContentDao.observeTotalSyncedCount(),
        syncedContentDao.observePendingAsrCount(),
        syncedContentDao.observeActiveAudioChunkCount(),
        syncedContentDao.observeActiveAudioBytes(),
        _searchQuery,
        _languageFilter,
        _modeFilter,
        sessionsMapFlow,
        audioPlaybackHelper.playingSegmentId,
        _exportingSegmentId,
        _lastExportedAudio,
        _storageNotice,
        _highlightedTranscriptId
    ) { v ->
        @Suppress("UNCHECKED_CAST")
        val filtered = v[0] as List<SegmentWithTranscript>
        @Suppress("UNCHECKED_CAST")
        val rawAll = v[1] as List<SegmentWithTranscript>
        @Suppress("UNCHECKED_CAST")
        val sessionMap = v[9] as Map<String, ConversationSessionEntity>
        AudioBundle(
            filtered = filtered,
            spokenIds = rawAll.mapNotNull { it.transcript?.transcriptId }.toSet(),
            failedCount = rawAll.count { it.segment.asrStatus == AsrProcessingStatus.FAILED },
            totalSynced = v[2] as Int,
            pendingAsr = v[3] as Int,
            activeAudioCount = v[4] as Int,
            activeAudioBytes = v[5] as Long,
            searchQuery = v[6] as String,
            languageFilter = v[7] as String,
            modeFilter = v[8] as String,
            sessionMetadataById = sessionMap,
            playingSegId = v[10] as String?,
            exportingSegId = v[11] as String?,
            lastExported = v[12] as ExportedAudioResult?,
            storageNotice = v[13] as String?,
            highlightedTrId = v[14] as String?
        )
    }

    private val memoryBundleFlow = combine(
        memoryCoordinator.status,
        memoryDao.observeActiveMemories(300),
        memoryDao.observeArchivedMemories(200),
        filteredMemoriesFlow,
        _memoryVaultFilter,
        _memorySearchQuery,
        _selectedMemoryCategory,
        _selectedEntityFilter,
        memoryDao.observeTopEntities(50),
        memoryDao.observeTasks(),
        memoryDao.observeSummaries(60),
        insightsFlow,
        _aiBrief,
        _isGeneratingBrief,
        _latestAskAnswer,
        _askSessionTurns,
        memoryDao.observeAskAiHistory(40),
        _streamingAskText,
        askTelemetryFlow
    ) { v ->
        @Suppress("UNCHECKED_CAST")
        val askMeta = v[18] as Triple<String?, Long?, String?>
        MemoryBundle(
            status = v[0] as MemoryEngineStatusSnapshot,
            memories = v[1] as List<MemoryItemEntity>,
            archived = v[2] as List<MemoryItemEntity>,
            filtered = v[3] as List<MemoryItemEntity>,
            vaultFilter = v[4] as MemoryVaultFilter,
            searchQuery = v[5] as String,
            selectedCategory = v[6] as MemoryCategory?,
            selectedEntity = v[7] as String?,
            topEntities = v[8] as List<EntityNodeEntity>,
            tasks = v[9] as List<TaskReminderEntity>,
            summaries = v[10] as List<SummaryEntity>,
            insights = v[11] as SecondMindInsightsSnapshot,
            aiBrief = v[12] as String?,
            isGeneratingBrief = v[13] as Boolean,
            latestAsk = v[14] as AskAiAnswer?,
            sessionTurns = v[15] as List<AskAiAnswer>,
            askHistory = v[16] as List<AskAiAuditEntity>,
            streamingAsk = v[17] as String,
            askStageLabel = askMeta.first,
            askStartedAtMs = askMeta.second,
            askError = askMeta.third
        )
    }

    private val runtimeBundleFlow = combine(
        combine(
            deviceTierManager.snapshot,
            deviceTierManager.isLoadingAllModels,
            deviceTierManager.loadingStatusText
        ) { s, loadingAll, loadingText -> Triple(s, loadingAll, loadingText) },
        aiRuntimeManager.state,
        localModelRegistry.models,
        _localAiNotice,
        deviceTierManager.loadingModelIds
    ) { (snap, loadingAll, loadingText), runtimeState, models, notice, busyIds ->
        RuntimeBundle(snap, runtimeState, models, notice, busyIds, loadingAll, loadingText)
    }

    private val executiveSummaryCountsFlow = combine(
        executiveDao.observeCommitments(300),
        executiveDao.observeDecisions(300),
        executiveDao.observeOpportunities(300),
        executiveDao.observeRisks(300)
    ) { commitments, decisions, opps, risks ->
        val now = System.currentTimeMillis()
        val overdue = commitments.count { c ->
            c.status == com.personalai.primary.data.db.CommitmentStatus.OVERDUE ||
                (c.status == com.personalai.primary.data.db.CommitmentStatus.PENDING && c.dueAtMs != null && c.dueAtMs < now)
        }
        val openC = commitments.count {
            it.status == com.personalai.primary.data.db.CommitmentStatus.PENDING ||
                it.status == com.personalai.primary.data.db.CommitmentStatus.OVERDUE
        }
        val activeOpp = opps.count {
            it.stage != com.personalai.primary.data.db.OpportunityStage.PASSED
        }
        ExecutiveCountsSnapshot(
            openCommitments = openC,
            overdueCommitments = overdue,
            decisions = decisions.size,
            opportunities = activeOpp,
            risks = risks.size
        )
    }

    private val graphCountsFlow = combine(
        executiveGraphDao.observeAllPeople(),
        executiveGraphDao.observeAllCompanies(),
        executiveSummaryCountsFlow
    ) { p, c, execCounts ->
        Triple(p.size, c.size, execCounts)
    }

    private val journalAndQuickSessionsFlow: StateFlow<List<ConversationSessionEntity>> = combine(
        executiveDao.observeSessionsByMode(CaptureMode.VOICE_JOURNAL, 30),
        executiveDao.observeSessionsByMode(CaptureMode.QUICK_CAPTURE, 30)
    ) { vj, qc ->
        (vj + qc).distinctBy { it.sessionId }.sortedByDescending { it.updatedAtMs }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    private val captureModeBundleFlow = combine(
        _selectedCaptureMode,
        sessionManager.completedMeetingSessionId,
        executiveDao.observeSessionsByMode(CaptureMode.MEETING, 25),
        journalAndQuickSessionsFlow,
        speakerMeetingDao.observeVoiceProfiles(),
        graphCountsFlow
    ) { vals ->
        val mode = vals[0] as CaptureMode
        val completedMeetingId = vals[1] as String?
        @Suppress("UNCHECKED_CAST")
        val meetings = vals[2] as List<ConversationSessionEntity>
        @Suppress("UNCHECKED_CAST")
        val journals = vals[3] as List<ConversationSessionEntity>
        @Suppress("UNCHECKED_CAST")
        val profiles = vals[4] as List<VoiceProfileEntity>
        @Suppress("UNCHECKED_CAST")
        val triple = vals[5] as Triple<Int, Int, ExecutiveCountsSnapshot>
        MeetingAndModeBundle(
            selectedMode = mode,
            completedMeetingSessionId = completedMeetingId,
            meetings = meetings,
            journals = journals,
            profiles = profiles,
            peopleCount = triple.first,
            companiesCount = triple.second,
            execCounts = triple.third
        )
    }

    val uiState: StateFlow<SovereignVaultUiState> = combine(
        captureBundleFlow,
        audioBundleFlow,
        memoryBundleFlow,
        runtimeBundleFlow,
        captureModeBundleFlow
    ) { capB, audB, memB, rtB, modeBundle ->
        val sharedPrimaryAdapter = PrimaryUiState(
            permissions = PrimaryPermissionsSnapshot(canUseBle = true, items = emptyList()),
            appSettings = capB.primarySettings,
            segmentsWithTranscripts = audB.filtered,
            spokenTranscriptIds = audB.spokenIds,
            totalSyncedCount = audB.totalSynced,
            pendingAsrCount = audB.pendingAsr,
            failedAsrCount = audB.failedCount,
            activeAudioChunkCount = audB.activeAudioCount,
            activeAudioBytes = audB.activeAudioBytes,
            memoryStatus = memB.status,
            memories = memB.memories,
            archivedMemories = memB.archived,
            filteredMemories = memB.filtered,
            memoryVaultFilter = memB.vaultFilter,
            memorySearchQuery = memB.searchQuery,
            selectedMemoryCategory = memB.selectedCategory,
            selectedEntityFilter = memB.selectedEntity,
            topEntities = memB.topEntities,
            tasks = memB.tasks,
            summaries = memB.summaries,
            insights = memB.insights,
            aiProductivityBrief = memB.aiBrief ?: capB.primarySettings.cachedProductivityBrief,
            isGeneratingBrief = memB.isGeneratingBrief,
            latestAskAiAnswer = memB.latestAsk,
            askSessionTurns = memB.sessionTurns,
            askAiHistory = memB.askHistory,
            highlightedTranscriptId = audB.highlightedTrId,
            residencySnapshot = rtB.snapshot,
            localModels = rtB.models,
            localAiNotice = rtB.notice,
            streamingAskText = memB.streamingAsk
        )

        val hw = readHardwareTelemetry()

        SovereignVaultUiState(
            permissions = capB.permissions,
            capture = capB.capture,
            pipeline = capB.pipeline,
            sovereignSettings = capB.sovereignSettings,
            primarySettings = capB.primarySettings,
            bleHostState = capB.bleHostState,
            blePairingState = capB.blePairingState,
            segmentsWithTranscripts = audB.filtered,
            spokenTranscriptIds = audB.spokenIds,
            totalSyncedCount = audB.totalSynced,
            pendingAsrCount = audB.pendingAsr,
            failedAsrCount = audB.failedCount,
            activeAudioChunkCount = audB.activeAudioCount,
            activeAudioBytes = audB.activeAudioBytes,
            searchQuery = audB.searchQuery,
            languageFilter = audB.languageFilter,
            modeFilter = audB.modeFilter,
            sessionMetadataById = audB.sessionMetadataById,
            playingSegmentId = audB.playingSegId,
            exportingSegmentId = audB.exportingSegId,
            lastExportedAudio = audB.lastExported,
            storageNotice = audB.storageNotice,
            highlightedTranscriptId = audB.highlightedTrId,
            residencySnapshot = rtB.snapshot,
            aiRuntimeState = rtB.aiRuntimeState,
            localModels = rtB.models,
            busyModelIds = rtB.busyModelIds,
            isLoadingAllModels = rtB.isLoadingAllModels,
            loadingStatusText = rtB.loadingStatusText,
            localAiNotice = rtB.notice,
            insights = memB.insights,
            tasks = memB.tasks,
            memories = memB.memories,
            selectedCaptureMode = modeBundle.selectedMode,
            completedMeetingSessionId = modeBundle.completedMeetingSessionId,
            recentMeetings = modeBundle.meetings,
            recentJournalAndQuickSessions = modeBundle.journals,
            allSessions = audB.sessionMetadataById.values.sortedByDescending { maxOf(it.updatedAtMs, it.startTimestampMs) },
            voiceProfiles = modeBundle.profiles,
            peopleCount = modeBundle.peopleCount,
            companiesCount = modeBundle.companiesCount,
            openCommitmentsCount = modeBundle.execCounts.openCommitments,
            overdueCommitmentsCount = modeBundle.execCounts.overdueCommitments,
            decisionsCount = modeBundle.execCounts.decisions,
            opportunitiesCount = modeBundle.execCounts.opportunities,
            activeRisksCount = modeBundle.execCounts.risks,
            batteryPct = hw.batteryPct,
            isBatteryCharging = hw.isCharging,
            freeStorageBytes = hw.freeBytes,
            totalStorageBytes = hw.totalBytes,
            thermalStatus = hw.thermalStatus,
            askStageLabel = memB.askStageLabel,
            askStartedAtMs = memB.askStartedAtMs,
            askError = memB.askError,
            sharedMemoryUiState = sharedPrimaryAdapter
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SovereignVaultUiState(permissions = readPermissions())
    )

    init {
        refreshPermissions()
        refreshLocalAiAndResumeQueue()
        viewModelScope.launch {
            val sv = sovereignSettingsRepo.getSettings()
            if (sv.privacyKillSwitch) {
                stateMachine.dispatch(SovereignCaptureEvent.PrivacyDisabledChanged(true))
            }
            if ((sv.remoteBleHostEnabled || bleHostManager.pairingState.value.isPaired) &&
                bleHostManager.hasBleHostPermissions() &&
                !SovereignBleHostService.isHostRunning
            ) {
                SovereignBleHostService.start(context)
            }
        }
        viewModelScope.launch {
            bleHostManager.hostState
                .map { it.lastHostError }
                .distinctUntilChanged()
                .collect { err ->
                    if (!err.isNullOrBlank()) {
                        _storageNotice.value = "BLE Server: $err"
                    }
                }
        }
    }

    fun isBluetoothEnabled(): Boolean = bleHostManager.isBluetoothEnabled()

    fun canPromptBluetoothEnable(): Boolean =
        !kioskModeManager.isKioskMode() || kioskModeManager.canLaunchExternalIntent()

    fun onBlePermissionsResult() {
        refreshPermissions()
        _storageNotice.value = if (bleHostManager.hasBleHostPermissions()) {
            "Bluetooth permissions granted — you can now enable BLE Server."
        } else {
            "Bluetooth permissions denied. Grant Nearby Devices permission in Settings or Kiosk Admin."
        }
    }

    fun requiredPermissions(): Array<String> {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return perms.toTypedArray()
    }

    fun requiredBleHostPermissions(): Array<String> {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            perms.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return perms.toTypedArray()
    }

    fun startRemoteBleHost() {
        refreshPermissions()
        if (!bleHostManager.hasBleHostPermissions()) {
            _storageNotice.value = "Grant Bluetooth Connect & Advertise permissions first."
            return
        }
        if (!bleHostManager.isBluetoothAvailable()) {
            bleHostManager.reportHostError("Bluetooth hardware unavailable on this device.")
            return
        }
        if (!bleHostManager.isBluetoothEnabled()) {
            bleHostManager.reportHostError("Bluetooth is turned off. Turn on Bluetooth, then enable BLE Server.")
            _storageNotice.value = "Bluetooth is turned off. Turn on Bluetooth in Quick Settings or Maintenance, then retry."
            return
        }
        SovereignBleHostService.start(context)
            .onSuccess {
                _storageNotice.value = "Starting Encrypted BLE Server…"
            }
            .onFailure { err ->
                val msg = err.message ?: "Unable to start BLE foreground service."
                bleHostManager.reportHostError(msg)
                _storageNotice.value = "Cannot start BLE Server: $msg"
            }
    }

    fun stopRemoteBleHost() {
        SovereignBleHostService.stop(context)
        _storageNotice.value = "Stopped Encrypted BLE Server."
    }

    fun setBlePairingWindowOpen(open: Boolean) {
        if (open && !kioskModeManager.canOpenPairingWindow()) {
            _storageNotice.value = "BLE pairing requires administrator maintenance mode."
            return
        }
        if (open && !SovereignBleHostService.isHostRunning && bleHostManager.hasBleHostPermissions()) {
            SovereignBleHostService.start(context)
        }
        bleHostManager.setPairingWindowOpen(open)
    }

    fun approvePendingBlePairing() {
        if (!kioskModeManager.canOpenPairingWindow()) {
            _storageNotice.value = "Approving pairing requires administrator maintenance mode."
            return
        }
        bleHostManager.approvePendingPairing()
        _storageNotice.value = "Paired Primary phone for encrypted Sovereign Vault remote control."
    }

    fun rejectPendingBlePairing() {
        bleHostManager.rejectPendingPairing()
    }

    fun unpairRemotePrimary() {
        if (!kioskModeManager.canPerformDestructiveAction()) {
            _storageNotice.value = "Unpairing is disabled in kiosk mode."
            return
        }
        bleHostManager.unpairClient()
        _storageNotice.value = "Unpaired Primary phone."
    }

    fun refreshPermissions() {
        _permissions.value = readPermissions()
    }

    private fun readPermissions(): SovereignPermissionsState {
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryIgnored = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        return SovereignPermissionsState(
            hasMicPermission = hasMic,
            hasNotificationPermission = hasNotif,
            isBatteryOptimizationIgnored = batteryIgnored,
            hasBleHostPermissions = bleHostManager.hasBleHostPermissions()
        )
    }

    fun createBatteryOptimizationIntent(): Intent = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${context.packageName}")
    )

    fun createAppDetailsIntent(): Intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}")
    )

    // --- Sovereign Live Capture Controls (Ambient & Meeting ONLY on Android) ---
    fun setSelectedCaptureMode(mode: CaptureMode) {
        if (!sessionManager.isModeAllowedOnAndroid(mode)) {
            _storageNotice.value = "${mode.displayName} captures on iPhone only."
            return
        }
        _selectedCaptureMode.value = mode
    }

    fun startListening(
        captureMode: CaptureMode = _selectedCaptureMode.value,
        title: String = "",
        meetingCategory: String = "",
        participantsCsv: String = "",
        consentConfirmed: Boolean = true
    ) {
        refreshPermissions()
        if (!sessionManager.isModeAllowedOnAndroid(captureMode)) {
            _storageNotice.value = "${captureMode.displayName} records on iPhone mic only."
            return
        }
        if (!_permissions.value.hasMicPermission) {
            stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred("Grant Microphone permission first."))
            return
        }
        _selectedCaptureMode.value = captureMode
        sessionManager.startOrRequestSession(
            captureMode = captureMode,
            title = title,
            category = meetingCategory,
            participantsCsv = participantsCsv,
            consentConfirmed = consentConfirmed
        ).onFailure { err ->
            _storageNotice.value = err.message ?: "Unable to start recording."
        }
    }

    fun switchMode(
        targetMode: CaptureMode,
        title: String = "",
        meetingCategory: String = "",
        participantsCsv: String = "",
        consentConfirmed: Boolean = true
    ) {
        refreshPermissions()
        if (!sessionManager.isModeAllowedOnAndroid(targetMode)) {
            _storageNotice.value = "${targetMode.displayName} records on iPhone mic only."
            return
        }
        _selectedCaptureMode.value = targetMode
        sessionManager.switchMode(
            targetMode = targetMode,
            title = title,
            category = meetingCategory,
            participantsCsv = participantsCsv,
            consentConfirmed = consentConfirmed
        ).onFailure { err ->
            _storageNotice.value = err.message ?: "Unable to switch mode."
        }
    }

    fun armPendingOrStart() {
        refreshPermissions()
        if (!_permissions.value.hasMicPermission) {
            stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred("Grant Microphone permission first."))
            return
        }
        sessionManager.armPendingSessionFromForeground()
            .onFailure { err -> _storageNotice.value = err.message }
    }

    fun pauseStandby() {
        sessionManager.pauseSession()
    }

    fun resumeStandby() {
        sessionManager.resumeSession()
    }

    fun stopListening() {
        sessionManager.stopSession()
    }

    fun dismissCompletedMeetingBanner() {
        sessionManager.dismissCompletedMeetingBanner()
    }

    fun clearCaptureError() = stateMachine.clearError()

    // --- In-Process Local AI Runtime & Simultaneous Processing Controls ---
    fun refreshLocalAiAndResumeQueue() {
        viewModelScope.launch(Dispatchers.IO) {
            localModelRegistry.refresh()
            deviceTierManager.refreshTelemetry()
            pipelineCoordinator.recoverInterruptedAndDrain()
        }
    }

    fun releaseTransientAiModels() {
        viewModelScope.launch(Dispatchers.IO) {
            deviceTierManager.releaseTransientModelsImmediately("Manual RAM release on Vault")
            _localAiNotice.value = "Released LLM & embedding RAM while keeping Silero VAD + ASR active."
        }
    }

    fun renameSession(sessionId: String, newTitle: String) {
        val clean = newTitle.trim().take(120)
        if (sessionId.isBlank() || clean.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val existing = executiveDao.getConversationSession(sessionId) ?: run {
                _storageNotice.value = "Session not found."
                return@launch
            }
            executiveDao.upsertConversationSession(
                existing.copy(
                    title = clean,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            syncExporter.notifyVaultMutated("session_renamed")
            _storageNotice.value = "Renamed session to \"$clean\"."
        }
    }

    fun setVaultTabEnabledLocallyIfUnpaired(enabled: Boolean) {
        if (bleHostManager.pairingState.value.isPaired && enabled) {
            _storageNotice.value = "Re-enable Android Vault Tab Access from your paired iPhone or Mac."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            sovereignSettingsRepo.setVaultTabEnabled(enabled)
        }
    }

    fun loadAllModelsFromHome() {
        if (deviceTierManager.isLoadingAllModels.value) return
        viewModelScope.launch(Dispatchers.IO) {
            val isCompact4Gb = deviceTierManager.snapshot.value.activeProfile.isLowRamCompact
            val res = deviceTierManager.ensureAllInstalledModelsLoaded(
                reason = "Vault Home Load All",
                isAutomatic = false
            )
            _storageNotice.value = when {
                res.loadedCount > 0 && res.failedMessages.isNotEmpty() ->
                    "Loaded ${res.loadedCount} model(s). Failed: ${res.failedMessages.first()}"
                res.loadedCount > 0 && isCompact4Gb ->
                    "Loaded ${res.loadedCount} compact model(s) (1 per type: LLM, ASR, Emb, Speaker)."
                res.loadedCount > 0 ->
                    "Loaded ${res.loadedCount} installed model(s) into Vault RAM."
                res.failedMessages.isNotEmpty() ->
                    "Load failed: ${res.failedMessages.first()}"
                res.alreadyLoadedCount > 0 && isCompact4Gb ->
                    "All eligible compact models are already loaded (1 per type)."
                res.alreadyLoadedCount > 0 ->
                    "All installed models are already loaded."
                else ->
                    "No local models downloaded yet."
            }
        }
    }

    fun setAutoLoadAllModels(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            primarySettingsRepo.setAutoLoadAllModels(enabled)
            val isCompact4Gb = deviceTierManager.snapshot.value.activeProfile.isLowRamCompact
            _storageNotice.value = if (enabled) {
                if (isCompact4Gb) {
                    "Auto-Load enabled (4GB compact: keeps 1 model per type ready)."
                } else {
                    "Auto-Load All Models enabled — unloaded models will reload automatically."
                }
            } else {
                "Auto-Load All Models disabled."
            }
        }
    }

    fun loadModelFromHome(status: LocalModelStatus) {
        val modelId = status.spec.id
        if (modelId in deviceTierManager.loadingModelIds.value) return
        if (status.resolvedFile == null) {
            _storageNotice.value = "${status.spec.displayName} is not downloaded yet."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (status.spec.category == ModelCategory.SPEAKER &&
                modelId != SpeakerEmbeddingService.EMBEDDING_MODEL_ID
            ) {
                _storageNotice.value = "${status.spec.displayName} is ready for on-demand diarization."
            } else {
                deviceTierManager.loadSpecificModelSafely(status)
                    .onSuccess { ms ->
                        _storageNotice.value = "Loaded ${status.spec.displayName} in ${ms}ms."
                    }
                    .onFailure { err ->
                        _storageNotice.value = "Cannot load ${status.spec.displayName}: ${err.message}"
                    }
            }
        }
    }

    fun unloadModelFromHome(status: LocalModelStatus) {
        val modelId = status.spec.id
        if (modelId in deviceTierManager.loadingModelIds.value) return
        viewModelScope.launch(Dispatchers.IO) {
            deviceTierManager.unloadSpecificModelSafely(status)
                .onSuccess {
                    val autoHint = if (primarySettingsRepo.getSettings().autoLoadAllModels) {
                        " Auto-Load may reload it."
                    } else ""
                    _storageNotice.value = "Unloaded ${status.spec.displayName} from Vault RAM.$autoHint"
                }
                .onFailure { err ->
                    _storageNotice.value = "Failed unloading ${status.spec.displayName}: ${err.message}"
                }
        }
    }

    fun runNightDeepBriefNow() {
        if (_isGeneratingBrief.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isGeneratingBrief.value = true
            deviceTierManager.runNightDeepBriefMode {
                memoryCoordinator.generateEndOfDayDeepBrief()
            }
                .onSuccess { summary ->
                    _aiBrief.value = summary.markdownBody
                    val msg = "End-of-Day Deep Brief generated."
                    _localAiNotice.value = msg
                    _storageNotice.value = msg
                }
                .onFailure { err ->
                    val msg = "EOD Deep Brief failed: ${err.message}"
                    _localAiNotice.value = msg
                    _storageNotice.value = msg
                }
            _isGeneratingBrief.value = false
        }
    }

    fun installAiRuntime() = aiRuntimeManager.installOnDemand()
    fun cancelAiRuntimeInstall() = aiRuntimeManager.cancelDownload()
    fun launchAiRuntimeConfirmation(
        activity: android.app.Activity?,
        launcher: androidx.activity.result.ActivityResultLauncher<androidx.activity.result.IntentSenderRequest>
    ) = aiRuntimeManager.launchConfirmation(activity, launcher)

    fun runPendingAsrNow() = pipelineCoordinator.triggerDrainAsync()
    fun retrySegmentAsr(segmentId: String) = pipelineCoordinator.retrySegment(segmentId)
    fun retryAllFailedAsr() = pipelineCoordinator.retryAllFailed()

    // --- Sovereign Settings ---
    fun setVadThreshold(value: Float) { viewModelScope.launch { sovereignSettingsRepo.setVadThreshold(value) } }
    fun setSilenceTimeoutMs(ms: Int) { viewModelScope.launch { sovereignSettingsRepo.setSilenceTimeoutMs(ms) } }
    fun setMaxSegmentDurationMs(ms: Int) { viewModelScope.launch { sovereignSettingsRepo.setMaxSegmentDurationMs(ms) } }
    fun setAudioSource(preset: AudioSourcePreset) { viewModelScope.launch { sovereignSettingsRepo.setAudioSource(preset) } }
    fun setUseStreamingAsr(enabled: Boolean) { viewModelScope.launch { sovereignSettingsRepo.setUseStreamingAsr(enabled) } }
    fun setPrivacyKillSwitch(enabled: Boolean) {
        viewModelScope.launch {
            sovereignSettingsRepo.setPrivacyKillSwitch(enabled)
            stateMachine.dispatch(SovereignCaptureEvent.PrivacyDisabledChanged(enabled))
            if (enabled) SovereignVaultService.stop(context)
        }
    }

    // --- Shared AI & Retention Settings ---
    fun setAsrBackendId(backendId: AsrBackendId) {
        viewModelScope.launch(Dispatchers.IO) {
            primarySettingsRepo.setAsrBackendId(backendId)
            val snap = deviceTierManager.refreshTelemetry()
            val installed = localModelRegistry.getStatus(backendId.wireId)?.takeIf { it.isPresent && it.resolvedFile != null }
            if (backendId != AsrBackendId.ANDROID_ON_DEVICE_FALLBACK &&
                snap.asrResident &&
                snap.activeAsrBackend != backendId &&
                installed != null
            ) {
                deviceTierManager.loadSpecificModelSafely(installed)
                    .onSuccess { ms -> _storageNotice.value = "Switched ASR to ${backendId.displayName} (${ms}ms)." }
                    .onFailure { err -> _storageNotice.value = "Saved ASR preference; switch failed: ${err.message}" }
            } else {
                _storageNotice.value = "Default ASR set to ${backendId.displayName}."
            }
        }
    }
    fun setAsrLanguage(mode: AsrLanguageMode) { viewModelScope.launch { primarySettingsRepo.setAsrLanguage(mode) } }
    fun setAsrScriptMode(mode: AsrScriptMode) { viewModelScope.launch { primarySettingsRepo.setAsrScriptMode(mode) } }
    fun setPreferredLlmModelId(modelId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            primarySettingsRepo.setPreferredLlmModelId(modelId)
            val snap = deviceTierManager.refreshTelemetry()
            val installed = if (modelId != "auto") {
                localModelRegistry.getStatus(modelId)?.takeIf { it.isPresent && it.resolvedFile != null }
            } else null
            if (snap.llmResident && installed != null && !snap.activeLlmModelId.equals(modelId, ignoreCase = true)) {
                deviceTierManager.loadSpecificModelSafely(installed)
                    .onSuccess { ms -> _storageNotice.value = "Switched LLM to ${installed.spec.displayName} (${ms}ms)." }
                    .onFailure { err -> _storageNotice.value = "Saved LLM preference; switch failed: ${err.message}" }
            } else {
                val label = installed?.spec?.displayName ?: if (modelId == "auto") "Auto" else modelId
                _storageNotice.value = "Default LLM set to $label."
            }
        }
    }
    fun setEmbeddingBackendId(backendId: EmbeddingBackendId) {
        viewModelScope.launch(Dispatchers.IO) {
            primarySettingsRepo.setEmbeddingBackendId(backendId)
            val snap = deviceTierManager.refreshTelemetry()
            val installed = localModelRegistry.getStatus(backendId.wireId)?.takeIf { it.isPresent && it.resolvedFile != null }
            if (backendId != EmbeddingBackendId.LOCAL_HASH_FALLBACK &&
                snap.embeddingResident &&
                !snap.activeEmbeddingModelId.equals(backendId.wireId, ignoreCase = true) &&
                installed != null
            ) {
                deviceTierManager.loadSpecificModelSafely(installed)
                    .onSuccess { ms -> _storageNotice.value = "Switched embeddings to ${backendId.displayName} (${ms}ms)." }
                    .onFailure { err -> _storageNotice.value = "Saved embedding preference; switch failed: ${err.message}" }
            } else {
                _storageNotice.value = "Default embeddings set to ${backendId.displayName}."
            }
        }
    }
    fun setDeviceTierOverride(override: DeviceTierOverride) {
        viewModelScope.launch(Dispatchers.IO) {
            primarySettingsRepo.setDeviceTierOverride(override)
            deviceTierManager.refreshTelemetry()
        }
    }
    fun setEnableMtp(enabled: Boolean) { viewModelScope.launch { primarySettingsRepo.setEnableMtp(enabled) } }
    fun setEodThinkingBudget(budget: Int) { viewModelScope.launch { primarySettingsRepo.setEodThinkingBudget(budget) } }
    fun setLlmProvider(type: LlmProviderType) { viewModelScope.launch { primarySettingsRepo.setLlmProvider(type) } }
    fun setAutoTranscribe(enabled: Boolean) { viewModelScope.launch { primarySettingsRepo.setAutoTranscribeSynced(enabled) } }
    fun setAutoExtractMemory(enabled: Boolean) { viewModelScope.launch { primarySettingsRepo.setAutoExtractMemory(enabled) } }

    // --- Audio Playback, Export, Retention & Filters ---
    fun setSearchQuery(q: String) { _searchQuery.value = q }
    fun setLanguageFilter(f: String) { _languageFilter.value = f }
    fun setModeFilter(f: String) { _modeFilter.value = f }
    fun highlightTranscript(id: String?) { _highlightedTranscriptId.value = id }
    fun toggleAudioPlayback(segment: SyncedSegmentEntity) = audioPlaybackHelper.togglePlayback(segment)

    fun downloadSpecificChunk(segment: SyncedSegmentEntity) {
        if (_exportingSegmentId.value != null) return
        viewModelScope.launch(Dispatchers.IO) {
            _exportingSegmentId.value = segment.segmentId
            audioExportManager.downloadChunkToDevice(segment)
                .onSuccess { exported ->
                    _lastExportedAudio.value = exported
                    _storageNotice.value = "Saved ${exported.fileName} to ${exported.relativeFolder}/"
                }
                .onFailure { err ->
                    _storageNotice.value = "Export failed: ${err.message}"
                }
            _exportingSegmentId.value = null
        }
    }

    fun buildShareExportedIntent(exported: ExportedAudioResult): Intent =
        audioExportManager.buildShareAudioIntent(exported)

    fun deleteSpecificChunkAudio(segment: SyncedSegmentEntity) {
        if (!kioskModeManager.canPerformDestructiveAction()) {
            _storageNotice.value = "Deleting audio is disabled in kiosk mode."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (audioPlaybackHelper.playingSegmentId.value == segment.segmentId) {
                audioPlaybackHelper.stop()
            }
            audioRetentionManager.deleteSpecificChunkAudio(segment.segmentId)
                .onSuccess { freed ->
                    val kb = (freed / 1024L).coerceAtLeast(1L)
                    _storageNotice.value = "Deleted clip #${segment.sequenceNumber} audio (${kb} KB freed). Transcript kept."
                }
                .onFailure { err ->
                    _storageNotice.value = err.message ?: "Failed deleting audio chunk."
                }
        }
    }

    fun setAudioRetentionPolicy(policy: AudioRetentionPolicy) {
        viewModelScope.launch(Dispatchers.IO) {
            primarySettingsRepo.setAudioRetentionPolicy(policy)
            val report = audioRetentionManager.enforceRetentionPolicy()
            _storageNotice.value = if (report.deletedChunks > 0) {
                "Policy: ${policy.shortLabel} • Cleaned ${report.deletedChunks} verified clip(s)."
            } else {
                "Audio retention set to ${policy.shortLabel}."
            }
        }
    }

    fun purgeExpiredAudioNow() {
        viewModelScope.launch(Dispatchers.IO) {
            val report = audioRetentionManager.enforceRetentionPolicy()
            _storageNotice.value = if (report.deletedChunks > 0) {
                "Cleaned ${report.deletedChunks} verified audio clip(s) (${(report.freedBytes / 1024L).coerceAtLeast(1L)} KB freed)."
            } else {
                "No expired verified audio chunks to clean."
            }
        }
    }

    fun clearStorageNotice() { _storageNotice.value = null }
    fun clearExportFeedback() { _lastExportedAudio.value = null }

    // --- Memory Hub, Tasks & Priority-1 Ask Sunbo ---
    fun extractPendingMemories() {
        viewModelScope.launch(Dispatchers.IO) { pipelineCoordinator.runManualExtraction() }
    }

    fun retryFailedMemoryExtraction() = memoryCoordinator.retryFailedExtractions()
    fun setMemoryVaultFilter(filter: MemoryVaultFilter) { _memoryVaultFilter.value = filter }
    fun setEntityFilter(entityName: String?) {
        _selectedEntityFilter.value = if (_selectedEntityFilter.value == entityName) null else entityName
    }

    fun setMemorySearchQuery(query: String) {
        _memorySearchQuery.value = query
        runHybridMemorySearch(query, _selectedMemoryCategory.value)
    }

    fun setMemoryCategoryFilter(category: MemoryCategory?) {
        _selectedMemoryCategory.value = category
        runHybridMemorySearch(_memorySearchQuery.value, category)
    }

    private fun runHybridMemorySearch(query: String, category: MemoryCategory?) {
        memorySearchJob?.cancel()
        if (query.isBlank()) {
            _searchResultOverride.value = null
            return
        }
        memorySearchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(140L)
            val hits = memoryCoordinator.searchMemories(query, SearchFilter(category = category))
            _searchResultOverride.value = hits.map { it.memory }
        }
    }

    fun togglePinMemory(memoryId: String, currentlyPinned: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.togglePinMemory(memoryId, !currentlyPinned)
            syncExporter.notifyVaultMutated("local_pin")
        }
    }

    fun editMemory(memoryId: String, title: String, content: String, category: MemoryCategory) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.editMemory(memoryId, title, content, category)
            syncExporter.notifyVaultMutated("local_edit")
        }
    }

    fun archiveMemory(memoryId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.archiveMemory(memoryId)
            syncExporter.notifyVaultMutated("local_archive")
        }
    }

    fun restoreArchivedMemory(memoryId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.restoreArchivedMemory(memoryId)
            syncExporter.notifyVaultMutated("local_restore")
        }
    }

    fun deleteMemoryPermanently(memoryId: String) {
        if (!kioskModeManager.canPerformDestructiveAction()) {
            _storageNotice.value = "Deleting memories is disabled in kiosk mode."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.deleteMemoryPermanently(memoryId)
            syncExporter.recordDeletionTombstone("MEMORY", memoryId)
        }
    }

    fun promoteMemoryToTask(memory: MemoryItemEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.promoteMemoryToTask(memory)
            syncExporter.notifyVaultMutated("local_promote_task")
            _storageNotice.value = "Added \"${memory.title.take(36)}\" to Open Tasks."
        }
    }

    fun captureManualMemory(
        title: String,
        content: String,
        category: MemoryCategory,
        pin: Boolean,
        createTask: Boolean
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.captureManualMemory(title, content, category, pin, createTask)
                .onSuccess {
                    syncExporter.notifyVaultMutated("local_capture")
                    _storageNotice.value = "Saved thought to your Sunbo 2nd Mind Vault."
                }
                .onFailure { err -> _storageNotice.value = "Could not save note: ${err.message}" }
        }
    }

    fun generateSummary(type: SummaryType) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.generateSummary(type)
            syncExporter.notifyVaultMutated("local_summary")
        }
    }

    fun generateProductivityBrief() {
        if (_isGeneratingBrief.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isGeneratingBrief.value = true
            memoryCoordinator.generateProductivityBrief(insightsFlow.value)
                .onSuccess { _aiBrief.value = it }
                .onFailure { _aiBrief.value = "Unable to build brief: ${it.message}" }
            _isGeneratingBrief.value = false
        }
    }

    fun askAi(question: String, sessionId: String? = null) {
        if (question.isBlank()) return
        activeAskJob?.cancel()
        memoryCoordinator.cancelActiveGeneration()
        _streamingAskText.value = ""
        _askError.value = null
        _askStageLabel.value = "Searching Vault…"
        _askStartedAtMs.value = System.currentTimeMillis()
        val prior = _askSessionTurns.value.takeLast(2).map {
            com.personalai.primary.memory.AskConversationTurn(it.question, it.answer)
        }
        activeAskJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val ans = pipelineCoordinator.runInteractiveAsk(
                    question = question,
                    priorTurns = prior,
                    sessionId = sessionId,
                    onActivityEvent = { ev ->
                        _askStageLabel.value = if (ev.stageCode == "THINKING" && ev.thinkingTokens > 0) {
                            "${ev.label} (${ev.thinkingTokens} tok)"
                        } else {
                            ev.label
                        }
                    }
                ) { partial ->
                    _streamingAskText.value = partial
                }
                _latestAskAnswer.value = ans
                _askSessionTurns.value = (_askSessionTurns.value + ans).takeLast(6)
                _streamingAskText.value = ""
            } catch (_: CancellationException) {
                val partial = _streamingAskText.value
                _streamingAskText.value = ""
                if (partial.isNotBlank()) _localAiNotice.value = "Generation stopped."
            } catch (t: Throwable) {
                _streamingAskText.value = ""
                _askError.value = t.message?.takeIf { it.isNotBlank() } ?: "Unable to complete AI request on Vault."
            } finally {
                _askStageLabel.value = null
                _askStartedAtMs.value = null
            }
        }
    }

    fun startNewAskSession() {
        stopAskAi()
        _latestAskAnswer.value = null
        _askSessionTurns.value = emptyList()
        _streamingAskText.value = ""
        _askError.value = null
        _askStageLabel.value = null
        _askStartedAtMs.value = null
    }

    fun clearLatestAskAnswer() {
        _latestAskAnswer.value = null
        _streamingAskText.value = ""
        _askError.value = null
        _askStageLabel.value = null
        _askStartedAtMs.value = null
    }

    fun deleteSummary(summaryId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.deleteSummary(summaryId)
            syncExporter.recordDeletionTombstone("SUMMARY", summaryId)
            _storageNotice.value = "Digest deleted."
        }
    }

    fun deleteAskHistoryItem(queryId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.deleteAskHistoryItem(queryId)
            syncExporter.recordDeletionTombstone("ASK_AUDIT", queryId)
            if (_latestAskAnswer.value?.queryId == queryId) {
                _latestAskAnswer.value = null
            }
            _askSessionTurns.value = _askSessionTurns.value.filterNot { it.queryId == queryId }
        }
    }

    fun clearAskHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.clearAskHistory()
            syncExporter.recordDeletionTombstone("ASK_AUDIT_ALL", "*")
            _latestAskAnswer.value = null
            _askSessionTurns.value = emptyList()
            _storageNotice.value = "Cleared Ask history."
        }
    }

    fun stopAskAi() {
        activeAskJob?.cancel()
        activeAskJob = null
        memoryCoordinator.cancelActiveGeneration()
    }

    fun updateTaskStatus(taskId: String, status: TaskReminderStatus) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.updateTaskStatus(taskId, status)
            syncExporter.notifyVaultMutated("local_task_status")
        }
    }

    fun updateTaskPriority(taskId: String, priority: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.updateTaskPriority(taskId, priority)
            syncExporter.notifyVaultMutated("local_task_priority")
        }
    }

    fun createManualTask(title: String, notes: String, dueLabel: String?, priority: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.createManualTask(title, notes, dueLabel, priority)
            syncExporter.notifyVaultMutated("local_task_create")
        }
    }

    fun editTask(task: TaskReminderEntity, title: String, notes: String, dueLabel: String?, priority: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            memoryCoordinator.editTask(task, title, notes, dueLabel, priority)
            syncExporter.notifyVaultMutated("local_task_edit")
        }
    }

    fun wipeAllLocalData() {
        if (!kioskModeManager.canPerformDestructiveAction()) {
            _storageNotice.value = "Wiping Vault data is disabled in kiosk mode."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            SovereignVaultService.stop(context)
            pipelineCoordinator.cancelActiveProcessing()
            audioPlaybackHelper.stop()
            memoryCoordinator.clearSearchCache()
            executiveGraphDao.deleteAllGraphData()
            speakerMeetingDao.deleteAllSpeakerAndMeetingData()
            executiveDao.deleteAllExecutiveData()
            memoryDao.deleteAllAskAiHistory()
            memoryDao.deleteAllEmbeddings()
            memoryDao.deleteAllSummaries()
            memoryDao.deleteAllTasks()
            memoryDao.deleteAllMemories()
            memoryDao.deleteAllEntities()
            transcriptDao.deleteAll()
            syncedContentDao.deleteAllSegments()
            syncedContentDao.deleteAllSessions()
            audioStorage.wipeAllSyncedAudio()
            primarySettingsRepo.setCachedProductivityBrief(null)
            _latestAskAnswer.value = null
            _askSessionTurns.value = emptyList()
            _searchResultOverride.value = null
            _aiBrief.value = null
            _storageNotice.value = "All local audio, transcripts, and memories wiped."
        }
    }

    fun addActiveBookmark(label: String = "Highlight") {
        viewModelScope.launch(Dispatchers.IO) {
            val cap = stateMachine.captureSnapshot.value
            val sid = cap.sessionId ?: return@launch
            val now = System.currentTimeMillis()
            val conv = runCatching { executiveDao.getConversationSession(sid) }.getOrNull()
            val startMs = conv?.startTimestampMs?.takeIf { it > 0L } ?: cap.startedAtMs.takeIf { it > 0L } ?: now
            val bm = SessionBookmarkEntity(
                bookmarkId = java.util.UUID.randomUUID().toString(),
                sessionId = sid,
                timestampMs = now,
                relativeMs = (now - startMs).coerceAtLeast(0L),
                label = label.ifBlank { "Highlight" },
                note = "",
                createdAtMs = now
            )
            sessionBookmarkDao.insertBookmark(bm)
            syncExporter.notifyVaultMutated("bookmark_added")
            _storageNotice.value = "Bookmarked moment in active session."
        }
    }

    private data class HardwareTelemetry(
        val batteryPct: Int,
        val isCharging: Boolean,
        val freeBytes: Long,
        val totalBytes: Long,
        val thermalStatus: Int
    )

    private fun readHardwareTelemetry(): HardwareTelemetry {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = (intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val pct = if (level >= 0) (level * 100) / scale else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val stat = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()
        val thermal = deviceTierManager.readThermalStatus()
        return HardwareTelemetry(
            batteryPct = pct,
            isCharging = charging,
            freeBytes = stat?.availableBytes ?: 0L,
            totalBytes = stat?.totalBytes ?: 0L,
            thermalStatus = thermal
        )
    }

    fun prepareForRoleSwitch() {
        if (!kioskModeManager.canSwitchRole()) return
        activeAskJob?.cancel()
        audioPlaybackHelper.stop()
        pipelineCoordinator.cancelActiveProcessing()
        SovereignVaultService.stop(context)
        SovereignBleHostService.stop(context)
    }

    private data class CaptureBundle(
        val permissions: SovereignPermissionsState,
        val capture: SovereignCaptureSnapshot,
        val pipeline: SovereignPipelineSnapshot,
        val sovereignSettings: SovereignVaultSettings,
        val primarySettings: PrimaryAppSettings,
        val bleHostState: SovereignBleHostRuntimeState,
        val blePairingState: SovereignBlePairingUiState
    )

    private data class AudioBundle(
        val filtered: List<SegmentWithTranscript>,
        val spokenIds: Set<String>,
        val failedCount: Int,
        val totalSynced: Int,
        val pendingAsr: Int,
        val activeAudioCount: Int,
        val activeAudioBytes: Long,
        val searchQuery: String,
        val languageFilter: String,
        val modeFilter: String,
        val sessionMetadataById: Map<String, ConversationSessionEntity>,
        val playingSegId: String?,
        val exportingSegId: String?,
        val lastExported: ExportedAudioResult?,
        val storageNotice: String?,
        val highlightedTrId: String?
    )

    private data class MemoryBundle(
        val status: MemoryEngineStatusSnapshot,
        val memories: List<MemoryItemEntity>,
        val archived: List<MemoryItemEntity>,
        val filtered: List<MemoryItemEntity>,
        val vaultFilter: MemoryVaultFilter,
        val searchQuery: String,
        val selectedCategory: MemoryCategory?,
        val selectedEntity: String?,
        val topEntities: List<EntityNodeEntity>,
        val tasks: List<TaskReminderEntity>,
        val summaries: List<SummaryEntity>,
        val insights: SecondMindInsightsSnapshot,
        val aiBrief: String?,
        val isGeneratingBrief: Boolean,
        val latestAsk: AskAiAnswer?,
        val sessionTurns: List<AskAiAnswer>,
        val askHistory: List<AskAiAuditEntity>,
        val streamingAsk: String,
        val askStageLabel: String? = null,
        val askStartedAtMs: Long? = null,
        val askError: String? = null
    )

    private data class RuntimeBundle(
        val snapshot: RuntimeResidencySnapshot,
        val aiRuntimeState: AiRuntimeInstallState,
        val models: List<LocalModelStatus>,
        val notice: String?,
        val busyModelIds: Set<String> = emptySet(),
        val isLoadingAllModels: Boolean = false,
        val loadingStatusText: String? = null
    )

    private data class ExecutiveCountsSnapshot(
        val openCommitments: Int = 0,
        val overdueCommitments: Int = 0,
        val decisions: Int = 0,
        val opportunities: Int = 0,
        val risks: Int = 0
    )

    private data class MeetingAndModeBundle(
        val selectedMode: CaptureMode,
        val completedMeetingSessionId: String?,
        val meetings: List<ConversationSessionEntity>,
        val journals: List<ConversationSessionEntity> = emptyList(),
        val profiles: List<VoiceProfileEntity>,
        val peopleCount: Int,
        val companiesCount: Int,
        val execCounts: ExecutiveCountsSnapshot = ExecutiveCountsSnapshot()
    )
}
