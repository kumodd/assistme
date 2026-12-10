package com.personalai.primary.remote

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.asr.UoaiAsrScript
import com.personalai.primary.audio.AudioRetentionPolicy
import com.personalai.primary.ble.BleClientController
import com.personalai.primary.data.db.AskAiAuditEntity
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.EntityNodeEntity
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.PairedRecorderDao
import com.personalai.primary.data.db.PairedRecorderEntity
import com.personalai.primary.data.db.SegmentWithTranscript
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.prefs.PrimaryAppSettings
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.memory.AskAiAnswer
import com.personalai.primary.memory.LlmProviderType
import com.personalai.primary.memory.MemoryEngineStatusSnapshot
import com.personalai.primary.memory.SecondMindInsightsEngine
import com.personalai.primary.memory.SecondMindInsightsSnapshot
import com.personalai.primary.memory.uoai.UoaiCapabilities
import com.personalai.primary.memory.uoai.UoaiConnectionState
import com.personalai.primary.memory.uoai.UoaiModelInfo
import com.personalai.primary.permissions.PrimaryPermissionManager
import com.personalai.primary.permissions.PrimaryPermissionsSnapshot
import com.personalai.primary.sync.PrimarySyncService
import com.personalai.primary.ui.MemoryVaultFilter
import com.personalai.primary.ui.PrimaryUiState
import com.personalai.protocol.AudioSourcePreset
import com.personalai.protocol.BleConnectionState
import com.personalai.protocol.SovereignCaptureAction
import com.personalai.protocol.SovereignConfigUpdatePayload
import com.personalai.protocol.SovereignLiveCaptionPayload
import com.personalai.protocol.SovereignLiveStatusPayload
import com.personalai.protocol.SovereignMutationType
import com.personalai.protocol.SovereignPipelineAction
import com.personalai.protocol.SovereignVaultMutationPayload
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class RemoteSovereignUiState(
    val permissions: PrimaryPermissionsSnapshot = PrimaryPermissionsSnapshot(canUseBle = false, items = emptyList()),
    val pairedDevice: PairedRecorderEntity? = null,
    val bleState: BleConnectionState = BleConnectionState.DISCONNECTED,
    val lastBleError: String? = null,
    val liveStatus: SovereignLiveStatusPayload? = null,
    val liveCaption: SovereignLiveCaptionPayload? = null,
    val syncStatus: RemoteSyncStatus = RemoteSyncStatus(),
    val pendingOutboxCount: Int = 0,
    val keepBackgroundLinkAlive: Boolean = true,
    val segmentsWithTranscripts: List<SegmentWithTranscript> = emptyList(),
    val totalClipsCount: Int = 0,
    val pendingAsrCount: Int = 0,
    val failedAsrCount: Int = 0,
    val activeAudioChunkCount: Int = 0,
    val activeAudioBytes: Long = 0L,
    val searchQuery: String = "",
    val languageFilter: String = "ALL",
    val playingSegmentId: String? = null,
    val fetchingAudioSegmentId: String? = null,
    val fetchingAudioProgress: Float = 0f,
    val highlightedTranscriptId: String? = null,
    val notice: String? = null,
    val insights: SecondMindInsightsSnapshot = SecondMindInsightsSnapshot(),
    val tasks: List<TaskReminderEntity> = emptyList(),
    val memories: List<MemoryItemEntity> = emptyList(),
    val sharedMemoryUiState: PrimaryUiState = PrimaryUiState(
        permissions = PrimaryPermissionsSnapshot(canUseBle = true, items = emptyList())
    )
)

@OptIn(FlowPreview::class)
@HiltViewModel
class RemoteSovereignViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bleClient: BleClientController,
    private val pairedDao: PairedRecorderDao,
    private val mirrorDao: SovereignMirrorDao,
    private val remoteController: RemoteSovereignController,
    private val remoteAudioPlayer: RemoteSovereignAudioPlayer,
    private val permissionManager: PrimaryPermissionManager,
    private val primarySettingsRepo: PrimarySettingsRepository
) : ViewModel() {

    val playbackProgressFlow: StateFlow<Float> = remoteAudioPlayer.playbackProgress

    private val _permissions = MutableStateFlow(permissionManager.getSnapshot())
    private val _searchQuery = MutableStateFlow("")
    private val _languageFilter = MutableStateFlow("ALL")
    private val _memoryVaultFilter = MutableStateFlow(MemoryVaultFilter.ACTIVE)
    private val _memorySearchQuery = MutableStateFlow("")
    private val _selectedMemoryCategory = MutableStateFlow<MemoryCategory?>(null)
    private val _selectedEntityFilter = MutableStateFlow<String?>(null)
    private val _highlightedTranscriptId = MutableStateFlow<String?>(null)

    private val rawSegmentsFlow = mirrorDao.observeSegmentsWithTranscripts(300)
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    private val insightsFlow: StateFlow<SecondMindInsightsSnapshot> = combine(
        rawSegmentsFlow,
        mirrorDao.observeActiveMemories(300),
        mirrorDao.observeTasks(),
        mirrorDao.observeTopEntities(50)
    ) { segs, mems, tasks, ents ->
        SecondMindInsightsEngine.compute(segs, mems, tasks, ents)
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), SecondMindInsightsSnapshot())

    private val filteredSegmentsFlow = combine(
        rawSegmentsFlow,
        _searchQuery.debounce(110L),
        _languageFilter
    ) { list, q, lang ->
        val query = q.trim()
        list.filter { item ->
            val seg = item.segment
            val tr = item.transcript
            val langOk = when (lang) {
                "EN" -> tr?.language?.startsWith("en", ignoreCase = true) == true
                "HI" -> tr?.language?.startsWith("hi", ignoreCase = true) == true
                "AUDIO_ONLY" -> !seg.audioDeleted
                "FAILED" -> seg.asrStatus == AsrProcessingStatus.FAILED
                "PENDING" -> seg.asrStatus == AsrProcessingStatus.PENDING || seg.asrStatus == AsrProcessingStatus.PROCESSING
                else -> true
            }
            val queryOk = query.isEmpty() ||
                tr?.text?.contains(query, ignoreCase = true) == true ||
                "#${seg.sequenceNumber}".contains(query, ignoreCase = true)
            langOk && queryOk
        }
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    private val filteredMemoriesFlow = combine(
        mirrorDao.observeActiveMemories(300),
        mirrorDao.observeArchivedMemories(200),
        _memoryVaultFilter,
        _memorySearchQuery.debounce(110L),
        _selectedMemoryCategory,
        _selectedEntityFilter
    ) { v ->
        @Suppress("UNCHECKED_CAST")
        val active = v[0] as List<MemoryItemEntity>
        @Suppress("UNCHECKED_CAST")
        val archived = v[1] as List<MemoryItemEntity>
        val vaultFilter = v[2] as MemoryVaultFilter
        val query = (v[3] as String).trim()
        val cat = v[4] as MemoryCategory?
        val entity = v[5] as String?

        val base = when (vaultFilter) {
            MemoryVaultFilter.ARCHIVED -> archived
            MemoryVaultFilter.PINNED -> active.filter { it.isPinned }
            MemoryVaultFilter.ACTIVE -> active
        }
        base.filter { mem ->
            val catOk = cat == null || mem.category == cat
            val entOk = entity.isNullOrBlank() ||
                mem.entitiesCsv.contains(entity, ignoreCase = true) ||
                mem.content.contains(entity, ignoreCase = true) ||
                mem.title.contains(entity, ignoreCase = true)
            val qOk = query.isEmpty() ||
                mem.title.contains(query, ignoreCase = true) ||
                mem.content.contains(query, ignoreCase = true) ||
                mem.entitiesCsv.contains(query, ignoreCase = true)
            catOk && entOk && qOk
        }
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    private val linkBundleFlow = combine(
        _permissions,
        pairedDao.observePairedDevice(),
        bleClient.bleState,
        bleClient.lastError,
        bleClient.sovereignLiveStatus,
        bleClient.sovereignLiveCaption,
        remoteController.syncStatus,
        mirrorDao.observePendingMutationCount(),
        primarySettingsRepo.settingsFlow
    ) { v ->
        LinkBundle(
            perms = v[0] as PrimaryPermissionsSnapshot,
            paired = v[1] as PairedRecorderEntity?,
            ble = v[2] as BleConnectionState,
            bleErr = v[3] as String?,
            live = v[4] as SovereignLiveStatusPayload?,
            caption = v[5] as SovereignLiveCaptionPayload?,
            sync = v[6] as RemoteSyncStatus,
            outbox = v[7] as Int,
            primarySettings = v[8] as PrimaryAppSettings
        )
    }

    private val audioBundleFlow = combine(
        filteredSegmentsFlow,
        rawSegmentsFlow,
        mirrorDao.observeTotalSegmentCount(),
        mirrorDao.observePendingAsrCount(),
        mirrorDao.observeActiveAudioChunkCount(),
        mirrorDao.observeActiveAudioBytes(),
        _searchQuery,
        _languageFilter,
        remoteAudioPlayer.playingSegmentId,
        remoteController.fetchingAudioSegmentId,
        remoteController.fetchingAudioProgress,
        _highlightedTranscriptId,
        remoteController.notice
    ) { v ->
        @Suppress("UNCHECKED_CAST")
        val filtered = v[0] as List<SegmentWithTranscript>
        @Suppress("UNCHECKED_CAST")
        val rawAll = v[1] as List<SegmentWithTranscript>
        AudioBundle(
            filtered = filtered,
            spokenIds = rawAll.mapNotNull { it.transcript?.transcriptId }.toSet(),
            failedCount = rawAll.count { it.segment.asrStatus == AsrProcessingStatus.FAILED },
            totalClips = v[2] as Int,
            pendingAsr = v[3] as Int,
            activeAudioCount = v[4] as Int,
            activeAudioBytes = v[5] as Long,
            searchQuery = v[6] as String,
            languageFilter = v[7] as String,
            playingId = v[8] as String?,
            fetchingId = v[9] as String?,
            fetchingProgress = v[10] as Float,
            highlightedTrId = v[11] as String?,
            notice = v[12] as String?
        )
    }

    private val memoryBundleFlow = combine(
        mirrorDao.observeActiveMemories(300),
        mirrorDao.observeArchivedMemories(200),
        filteredMemoriesFlow,
        _memoryVaultFilter,
        _memorySearchQuery,
        _selectedMemoryCategory,
        _selectedEntityFilter,
        mirrorDao.observeTopEntities(50),
        mirrorDao.observeTasks(),
        mirrorDao.observeSummaries(60),
        insightsFlow,
        remoteController.aiBrief,
        remoteController.isGeneratingReport,
        remoteController.latestAskAnswer,
        remoteController.askSessionTurns,
        mirrorDao.observeAskHistory(40),
        remoteController.streamingAskText,
        remoteController.isAskingRemote
    ) { v ->
        @Suppress("UNCHECKED_CAST")
        MemoryBundle(
            memories = v[0] as List<MemoryItemEntity>,
            archived = v[1] as List<MemoryItemEntity>,
            filtered = v[2] as List<MemoryItemEntity>,
            vaultFilter = v[3] as MemoryVaultFilter,
            searchQuery = v[4] as String,
            selectedCategory = v[5] as MemoryCategory?,
            selectedEntity = v[6] as String?,
            topEntities = v[7] as List<EntityNodeEntity>,
            tasks = v[8] as List<TaskReminderEntity>,
            summaries = v[9] as List<SummaryEntity>,
            insights = v[10] as SecondMindInsightsSnapshot,
            aiBrief = v[11] as String?,
            isGeneratingReport = v[12] as Boolean,
            latestAsk = v[13] as AskAiAnswer?,
            sessionTurns = v[14] as List<AskAiAnswer>,
            askHistory = v[15] as List<AskAiAuditEntity>,
            streamingAsk = v[16] as String,
            isAskingRemote = v[17] as Boolean
        )
    }

    val uiState: StateFlow<RemoteSovereignUiState> = combine(
        linkBundleFlow,
        audioBundleFlow,
        memoryBundleFlow
    ) { link, aud, mem ->
        val remoteModelName = link.live?.uoaiActiveModelName?.takeIf { it.isNotBlank() }
            ?: link.live?.uoaiStatusLabel
            ?: "Sovereign Vault AI"
        // Synthesize connected UOAI state when paired over BLE so reused AskAiTab & MemoryHubTab
        // route cleanly to Sovereign Vault without ever prompting to install UOAI on Primary!
        val remoteUoaiProxy: UoaiConnectionState = if (link.ble == BleConnectionState.READY) {
            UoaiConnectionState.Connected(
                activeModel = UoaiModelInfo(
                    id = "sovereign-vault",
                    name = "Vault • $remoteModelName",
                    ready = link.live?.uoaiReady != false
                ),
                capabilities = UoaiCapabilities(features = listOf("streaming", "cancellation", "gemma4-audio"))
            )
        } else {
            UoaiConnectionState.Error(
                message = "Waiting for Bluetooth link to ${link.paired?.deviceName ?: "Sovereign Vault"}..."
            )
        }

        val sharedPrimaryAdapter = PrimaryUiState(
            permissions = link.perms,
            pairedDevice = link.paired,
            bleState = link.ble,
            appSettings = link.primarySettings.copy(llmProviderType = LlmProviderType.UOAI_OFFLINE),
            segmentsWithTranscripts = aud.filtered,
            spokenTranscriptIds = aud.spokenIds,
            totalSyncedCount = aud.totalClips,
            pendingAsrCount = aud.pendingAsr,
            failedAsrCount = aud.failedCount,
            activeAudioChunkCount = aud.activeAudioCount,
            activeAudioBytes = aud.activeAudioBytes,
            memoryStatus = MemoryEngineStatusSnapshot(
                isExtracting = link.live?.isExtracting == true,
                isSummarizing = mem.isGeneratingReport,
                isAnswering = mem.isAskingRemote,
                lastProviderUsed = "Sovereign Vault • $remoteModelName"
            ),
            memories = mem.memories,
            archivedMemories = mem.archived,
            filteredMemories = mem.filtered,
            memoryVaultFilter = mem.vaultFilter,
            memorySearchQuery = mem.searchQuery,
            selectedMemoryCategory = mem.selectedCategory,
            selectedEntityFilter = mem.selectedEntity,
            topEntities = mem.topEntities,
            tasks = mem.tasks,
            summaries = mem.summaries,
            insights = mem.insights,
            aiProductivityBrief = mem.aiBrief ?: link.primarySettings.cachedProductivityBrief,
            isGeneratingBrief = mem.isGeneratingReport,
            latestAskAiAnswer = mem.latestAsk,
            askSessionTurns = mem.sessionTurns,
            askAiHistory = mem.askHistory,
            highlightedTranscriptId = aud.highlightedTrId,
            uoaiConnection = remoteUoaiProxy,
            streamingAskText = mem.streamingAsk
        )

        RemoteSovereignUiState(
            permissions = link.perms,
            pairedDevice = link.paired,
            bleState = link.ble,
            lastBleError = link.bleErr,
            liveStatus = link.live,
            liveCaption = link.caption,
            syncStatus = link.sync,
            pendingOutboxCount = link.outbox,
            keepBackgroundLinkAlive = link.primarySettings.keepBackgroundLinkAlive,
            segmentsWithTranscripts = aud.filtered,
            totalClipsCount = aud.totalClips,
            pendingAsrCount = aud.pendingAsr,
            failedAsrCount = aud.failedCount,
            activeAudioChunkCount = aud.activeAudioCount,
            activeAudioBytes = aud.activeAudioBytes,
            searchQuery = aud.searchQuery,
            languageFilter = aud.languageFilter,
            playingSegmentId = aud.playingId,
            fetchingAudioSegmentId = aud.fetchingId,
            fetchingAudioProgress = aud.fetchingProgress,
            highlightedTranscriptId = aud.highlightedTrId,
            notice = aud.notice,
            insights = mem.insights,
            tasks = mem.tasks,
            memories = mem.memories,
            sharedMemoryUiState = sharedPrimaryAdapter
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = RemoteSovereignUiState(permissions = permissionManager.getSnapshot())
    )

    init {
        ensureConnectedAndLinkAlive()
    }

    fun requiredPermissions(): Array<String> = permissionManager.requiredRuntimePermissions().toTypedArray()

    fun refreshPermissions() {
        _permissions.value = permissionManager.getSnapshot()
    }

    fun appDetailsIntent(): Intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}")
    )

    fun ensureConnectedAndLinkAlive() {
        refreshPermissions()
        viewModelScope.launch(Dispatchers.IO) {
            val paired = pairedDao.getPairedDevice() ?: return@launch
            val settings = primarySettingsRepo.getSettings()
            if (settings.keepBackgroundLinkAlive && permissionManager.hasBlePermissions()) {
                PrimarySyncService.start(context)
            }
            if (permissionManager.hasBlePermissions()) {
                bleClient.ensureConnectedToPaired()
            }
        }
    }

    // --- Bluetooth Link Controls ---
    fun connectNow() = bleClient.connectToPairedRecorder(autoConnect = false)
    fun disconnect() = bleClient.disconnect(userInitiated = true)
    fun pingVault() = bleClient.ping()
    fun syncDeltaNow(forceFull: Boolean = false) = remoteController.syncDeltaNow(forceFull)
    fun clearBleError() = bleClient.clearError()
    fun clearNotice() = remoteController.clearNotice()

    fun setKeepBackgroundLinkAlive(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            primarySettingsRepo.setKeepBackgroundLinkAlive(enabled)
            if (enabled) {
                if (pairedDao.getPairedDevice() != null && permissionManager.hasBlePermissions()) {
                    PrimarySyncService.start(context)
                }
            } else {
                PrimarySyncService.stop(context)
            }
        }
    }

    fun unpairSovereignVault() {
        PrimarySyncService.stop(context)
        remoteController.unpairSovereignVault()
    }

    // --- Remote Live Capture Controls ---
    fun startListening() = remoteController.controlCapture(SovereignCaptureAction.START)
    fun pauseMicStandby() = remoteController.controlCapture(SovereignCaptureAction.PAUSE_STANDBY)
    fun resumeMicStandby() = remoteController.controlCapture(SovereignCaptureAction.RESUME_STANDBY)
    fun stopListening() = remoteController.controlCapture(SovereignCaptureAction.STOP)

    // --- Remote Pipeline & Audio Controls ---
    fun runPendingAsr() = remoteController.triggerRemotePipeline(SovereignPipelineAction.RUN_PENDING_ASR)
    fun retrySegmentAsr(segId: String) = remoteController.triggerRemotePipeline(SovereignPipelineAction.RETRY_SEGMENT_ASR, segId)
    fun retryAllFailedAsr() = remoteController.triggerRemotePipeline(SovereignPipelineAction.RETRY_ALL_FAILED_ASR)
    fun extractPendingMemories() = remoteController.triggerRemotePipeline(SovereignPipelineAction.EXTRACT_MEMORIES)
    fun retryFailedExtraction() = remoteController.triggerRemotePipeline(SovereignPipelineAction.RETRY_FAILED_EXTRACTION)
    fun purgeExpiredAudio() = remoteController.triggerRemotePipeline(SovereignPipelineAction.PURGE_EXPIRED_AUDIO)
    fun deleteRemoteSegmentAudio(seg: SyncedSegmentEntity) =
        remoteController.triggerRemotePipeline(SovereignPipelineAction.DELETE_SEGMENT_AUDIO, seg.segmentId)
    fun refreshRemoteUoai() = remoteController.triggerRemotePipeline(SovereignPipelineAction.REFRESH_UOAI)

    fun toggleRemoteAudioPlayback(seg: SyncedSegmentEntity) = remoteController.toggleRemoteAudioPlayback(seg)

    // --- Remote Settings ---
    fun setRemoteVadThreshold(v: Float) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(vadThreshold = v))
    fun setRemoteSilenceTimeoutMs(ms: Int) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(silenceTimeoutMs = ms))
    fun setRemoteMaxSegmentMs(ms: Int) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(maxSegmentDurationMs = ms))
    fun setRemoteAudioSource(preset: AudioSourcePreset) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(audioSourceName = preset.name))
    fun setRemoteUseStreamingAsr(enabled: Boolean) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(useStreamingAsr = enabled))
    fun setRemotePrivacyKillSwitch(enabled: Boolean) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(privacyKillSwitch = enabled))
    fun setRemoteAsrLanguage(mode: AsrLanguageMode) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(asrLanguageName = mode.name))
    fun setRemoteUoaiAsrProviderId(id: String) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(uoaiAsrProviderId = id))
    fun setRemoteUoaiAsrScript(script: UoaiAsrScript) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(uoaiAsrScriptName = script.name))
    fun setRemoteAutoTranscribe(enabled: Boolean) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(autoTranscribe = enabled))
    fun setRemoteAutoExtractMemory(enabled: Boolean) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(autoExtractMemory = enabled))
    fun setRemoteRetentionPolicy(policy: AudioRetentionPolicy) = remoteController.updateRemoteConfig(SovereignConfigUpdatePayload(audioRetentionPolicyName = policy.name))

    // --- Remote Ask Sunbo ---
    fun askQuestion(question: String) = remoteController.askRemote(question)
    fun stopAskAi() = remoteController.stopRemoteAsk()
    fun startNewAskSession() = remoteController.startNewAskSession()

    fun deleteSummary(summaryId: String) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.DELETE_SUMMARY,
            summaryId = summaryId,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun deleteAskHistoryItem(queryId: String) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.DELETE_ASK_HISTORY_ITEM,
            queryId = queryId,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun clearAskHistory() {
        remoteController.startNewAskSession()
        submitMutation(
            SovereignVaultMutationPayload(
                mutationId = UUID.randomUUID().toString(),
                type = SovereignMutationType.CLEAR_ASK_HISTORY,
                clientTimestampMs = System.currentTimeMillis()
            )
        )
    }

    // --- Mirrored Filters ---
    fun setSearchQuery(q: String) { _searchQuery.value = q }
    fun setLanguageFilter(f: String) { _languageFilter.value = f }
    fun highlightTranscript(id: String?) { _highlightedTranscriptId.value = id }
    fun setMemorySearchQuery(q: String) { _memorySearchQuery.value = q }
    fun setMemoryCategoryFilter(c: MemoryCategory?) { _selectedMemoryCategory.value = c }
    fun setMemoryVaultFilter(f: MemoryVaultFilter) { _memoryVaultFilter.value = f }
    fun setEntityFilter(e: String?) { _selectedEntityFilter.value = if (_selectedEntityFilter.value == e) null else e }

    // --- Authoritative Remote 2nd Mind Mutations (with Offline Outbox) ---
    fun togglePinMemory(memoryId: String, currentlyPinned: Boolean) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.TOGGLE_PIN_MEMORY,
            memoryId = memoryId,
            pinned = !currentlyPinned,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun editMemory(memoryId: String, title: String, content: String, category: MemoryCategory) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.EDIT_MEMORY,
            memoryId = memoryId,
            title = title,
            content = content,
            categoryName = category.name,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun archiveMemory(memoryId: String) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.ARCHIVE_MEMORY,
            memoryId = memoryId,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun restoreArchivedMemory(memoryId: String) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.RESTORE_MEMORY,
            memoryId = memoryId,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun deleteMemoryPermanently(memoryId: String) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.DELETE_MEMORY_PERMANENTLY,
            memoryId = memoryId,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun promoteMemoryToTask(memory: MemoryItemEntity) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.PROMOTE_MEMORY_TO_TASK,
            memoryId = memory.memoryId,
            priority = 2,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun captureManualMemory(
        title: String,
        content: String,
        category: MemoryCategory,
        pin: Boolean,
        createTask: Boolean
    ) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.CAPTURE_MANUAL_MEMORY,
            title = title,
            content = content,
            categoryName = category.name,
            pinned = pin,
            createTask = createTask,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun updateTaskStatus(taskId: String, status: TaskReminderStatus) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.UPDATE_TASK_STATUS,
            taskId = taskId,
            taskStatusName = status.name,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun updateTaskPriority(taskId: String, priority: Int) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.UPDATE_TASK_PRIORITY,
            taskId = taskId,
            priority = priority,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun createManualTask(title: String, notes: String, dueLabel: String?, priority: Int) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.CREATE_MANUAL_TASK,
            title = title,
            notes = notes,
            dueLabel = dueLabel,
            priority = priority,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun editTask(task: TaskReminderEntity, title: String, notes: String, dueLabel: String?, priority: Int) = submitMutation(
        SovereignVaultMutationPayload(
            mutationId = UUID.randomUUID().toString(),
            type = SovereignMutationType.EDIT_TASK,
            taskId = task.taskId,
            title = title,
            notes = notes,
            dueLabel = dueLabel,
            priority = priority,
            clientTimestampMs = System.currentTimeMillis()
        )
    )

    fun generateSummary(type: SummaryType) = remoteController.generateRemoteDigest(type)
    fun generateProductivityBrief() = remoteController.generateRemoteProductivityBrief()

    fun prepareForRoleSwitch() {
        PrimarySyncService.stop(context)
        remoteController.prepareForRoleSwitch()
        bleClient.disconnect(userInitiated = true)
    }

    private fun submitMutation(payload: SovereignVaultMutationPayload) {
        remoteController.submitVaultMutation(payload)
    }

    private data class LinkBundle(
        val perms: PrimaryPermissionsSnapshot,
        val paired: PairedRecorderEntity?,
        val ble: BleConnectionState,
        val bleErr: String?,
        val live: SovereignLiveStatusPayload?,
        val caption: SovereignLiveCaptionPayload?,
        val sync: RemoteSyncStatus,
        val outbox: Int,
        val primarySettings: PrimaryAppSettings
    )

    private data class AudioBundle(
        val filtered: List<SegmentWithTranscript>,
        val spokenIds: Set<String>,
        val failedCount: Int,
        val totalClips: Int,
        val pendingAsr: Int,
        val activeAudioCount: Int,
        val activeAudioBytes: Long,
        val searchQuery: String,
        val languageFilter: String,
        val playingId: String?,
        val fetchingId: String?,
        val fetchingProgress: Float,
        val highlightedTrId: String?,
        val notice: String?
    )

    private data class MemoryBundle(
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
        val isGeneratingReport: Boolean,
        val latestAsk: AskAiAnswer?,
        val sessionTurns: List<AskAiAnswer>,
        val askHistory: List<AskAiAuditEntity>,
        val streamingAsk: String,
        val isAskingRemote: Boolean
    )
}
