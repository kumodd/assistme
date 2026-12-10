package com.personalai.primary.sovereign

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.asr.UoaiAsrScript
import com.personalai.primary.audio.AudioRetentionPolicy
import com.personalai.primary.audio.ExportedAudioResult
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.memory.LlmProviderType
import com.personalai.primary.memory.uoai.UoaiConnectionState
import com.personalai.primary.memory.uoai.UoaiConstants
import com.personalai.primary.ui.MemoryVaultFilter
import com.personalai.primary.ui.screens.AskAiTab
import com.personalai.primary.ui.screens.AudioRetentionBarCard
import com.personalai.primary.ui.screens.GallerySectionLabel
import com.personalai.primary.ui.screens.GalleryTopBar
import com.personalai.primary.ui.screens.MemoryHubTab
import com.personalai.primary.ui.screens.MetricTile
import com.personalai.primary.ui.screens.MindSurfaceCard
import com.personalai.primary.ui.screens.QuickCaptureThoughtDialog
import com.personalai.primary.ui.screens.SelectableOptionCard
import com.personalai.primary.ui.screens.SoftPillButton
import com.personalai.primary.ui.screens.StarEyebrowBadge
import com.personalai.primary.ui.screens.StatusPill
import com.personalai.primary.ui.screens.UoaiConnectionStatusCard
import com.personalai.primary.ui.screens.formatDurationFriendly
import com.personalai.primary.ui.screens.formatHumanEnum
import com.personalai.primary.ui.screens.formatStorageBytes
import com.personalai.primary.ui.screens.galleryFilterChipColors
import com.personalai.primary.ui.screens.galleryTextFieldColors
import com.personalai.primary.ui.theme.SecondMindColors
import com.personalai.protocol.AudioSourcePreset
import com.personalai.protocol.BleConnectionState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SovereignVaultShell(
    uiState: SovereignVaultUiState,
    liveMeterFlow: StateFlow<SovereignLiveMeter>,
    playbackProgressFlow: StateFlow<Float>,
    onRequestPermissions: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onStartListening: () -> Unit,
    onPauseStandby: () -> Unit,
    onResumeStandby: () -> Unit,
    onStopListening: () -> Unit,
    onClearCaptureError: () -> Unit,
    onLaunchUoaiRegistration: (Intent) -> Unit,
    onOpenUoaiProvider: (Intent?) -> Unit,
    onRefreshUoai: () -> Unit,
    onClearUoaiCredentials: () -> Unit,
    onLoadUoaiAudioModel: (String) -> Unit,
    onUnloadUoaiAudioModels: () -> Unit,
    onRunPendingAsrNow: () -> Unit,
    onRetrySegmentAsr: (String) -> Unit,
    onRetryAllFailedAsr: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onLanguageFilterChange: (String) -> Unit,
    onToggleAudioPlayback: (SyncedSegmentEntity) -> Unit,
    onDownloadSpecificChunk: (SyncedSegmentEntity) -> Unit,
    onShareExportedAudio: (ExportedAudioResult) -> Unit,
    onDeleteSpecificChunkAudio: (SyncedSegmentEntity) -> Unit,
    onSetAudioRetentionPolicy: (AudioRetentionPolicy) -> Unit,
    onPurgeExpiredAudioNow: () -> Unit,
    onClearStorageNotice: () -> Unit,
    onClearExportFeedback: () -> Unit,
    onHighlightTranscript: (String?) -> Unit,
    onAskQuestion: (String) -> Unit,
    onStopAskAi: () -> Unit,
    onStartNewAskSession: () -> Unit = {},
    onDeleteAskHistoryItem: (String) -> Unit = {},
    onClearAskHistory: () -> Unit = {},
    onDeleteSummary: (String) -> Unit = {},
    onMemorySearchChange: (String) -> Unit,
    onMemoryCategoryChange: (MemoryCategory?) -> Unit,
    onMemoryVaultFilterChange: (MemoryVaultFilter) -> Unit,
    onEntityFilterChange: (String?) -> Unit,
    onExtractPendingMemories: () -> Unit,
    onRetryFailedMemoryExtraction: () -> Unit,
    onTogglePinMemory: (String, Boolean) -> Unit,
    onEditMemory: (String, String, String, MemoryCategory) -> Unit,
    onArchiveMemory: (String) -> Unit,
    onRestoreMemory: (String) -> Unit,
    onDeleteMemoryPermanently: (String) -> Unit,
    onPromoteMemoryToTask: (MemoryItemEntity) -> Unit,
    onCaptureManualMemory: (String, String, MemoryCategory, Boolean, Boolean) -> Unit,
    onGenerateSummary: (SummaryType) -> Unit,
    onGenerateProductivityBrief: () -> Unit,
    onUpdateTaskStatus: (String, TaskReminderStatus) -> Unit,
    onUpdateTaskPriority: (String, Int) -> Unit,
    onCreateManualTask: (String, String, String?, Int) -> Unit,
    onEditTask: (TaskReminderEntity, String, String, String?, Int) -> Unit,
    onSetVadThreshold: (Float) -> Unit,
    onSetSilenceTimeoutMs: (Int) -> Unit,
    onSetMaxSegmentDurationMs: (Int) -> Unit,
    onSetAudioSource: (AudioSourcePreset) -> Unit,
    onSetUseStreamingAsr: (Boolean) -> Unit,
    onSetPrivacyKillSwitch: (Boolean) -> Unit,
    onSetAsrLanguage: (AsrLanguageMode) -> Unit,
    onSetUoaiAsrProviderId: (String) -> Unit,
    onSetUoaiAsrScript: (UoaiAsrScript) -> Unit,
    onSetLlmProvider: (LlmProviderType) -> Unit,
    onSetAutoTranscribe: (Boolean) -> Unit,
    onSetAutoExtractMemory: (Boolean) -> Unit,
    onWipeAllLocalData: () -> Unit,
    onOpenRolePicker: () -> Unit,
    onRequestBleHostPermissions: () -> Unit = {},
    onStartRemoteBleHost: () -> Unit = {},
    onStopRemoteBleHost: () -> Unit = {},
    onSetBlePairingWindow: (Boolean) -> Unit = {},
    onApproveBlePairing: () -> Unit = {},
    onRejectBlePairing: () -> Unit = {},
    onUnpairRemotePrimary: () -> Unit = {}
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var memoryHubSubTab by rememberSaveable { mutableIntStateOf(0) }
    var showQuickCapture by remember { mutableStateOf(false) }
    var confirmStopCapture by remember { mutableStateOf(false) }
    var highlightedVaultMemoryId by remember { mutableStateOf<String?>(null) }
    var prefillAskQuestion by remember { mutableStateOf<String?>(null) }

    val askListState = rememberLazyListState()
    val vaultListState = rememberLazyListState()
    val audioListState = rememberLazyListState()

    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    BackHandler(enabled = selectedTab != 0) {
        selectedTab = 0
    }

    LaunchedEffect(uiState.storageNotice, uiState.lastExportedAudio) {
        val notice = uiState.storageNotice ?: return@LaunchedEffect
        val exported = uiState.lastExportedAudio
        val result = snackbarHostState.showSnackbar(
            message = notice,
            actionLabel = if (exported != null) "Share" else null,
            withDismissAction = true,
            duration = if (exported != null) SnackbarDuration.Long else SnackbarDuration.Short
        )
        if (result == SnackbarResult.ActionPerformed && exported != null) {
            onShareExportedAudio(exported)
        }
        onClearStorageNotice()
        onClearExportFeedback()
    }

    val showUndoSnackbar: (String, () -> Unit) -> Unit = { message, onUndo ->
        uiScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val res = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = "Undo",
                withDismissAction = true,
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed) {
                onUndo()
            }
        }
    }

    val openTranscriptSource: (String) -> Unit = { transcriptId ->
        onHighlightTranscript(transcriptId)
        selectedTab = 3
    }

    val navItemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = SecondMindColors.HeroCoral,
        selectedTextColor = SecondMindColors.PrimaryInk,
        indicatorColor = SecondMindColors.HeroCoralSoft,
        unselectedIconColor = SecondMindColors.MutedText,
        unselectedTextColor = SecondMindColors.MutedText
    )

    Scaffold(
        containerColor = SecondMindColors.Canvas,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            when (selectedTab) {
                0 -> GalleryTopBar(
                    title = "Sunbo",
                    centered = false,
                    trailing = {
                        val conn = uiState.uoaiConnection
                        val ready = conn is UoaiConnectionState.Connected
                        StatusPill(
                            label = when {
                                conn is UoaiConnectionState.Connected ->
                                    conn.activeModel?.name?.takeIf { it.isNotBlank() }?.take(12) ?: "Gemma 4"
                                else -> "Setup UOAI"
                            },
                            dotColor = if (ready) SecondMindColors.EmeraldPrivacy else SecondMindColors.AmberHighlight,
                            containerColor = if (ready) SecondMindColors.EmeraldContainer else SecondMindColors.AmberContainer,
                            onClick = { selectedTab = 4 }
                        )
                    }
                )
                1 -> GalleryTopBar(
                    title = "Ask Sunbo",
                    centered = false,
                    trailing = {
                        val conn = uiState.uoaiConnection
                        if (conn is UoaiConnectionState.Connected) {
                            StatusPill(
                                label = conn.activeModel?.name?.take(12) ?: "Gemma 4",
                                dotColor = SecondMindColors.EmeraldPrivacy,
                                containerColor = SecondMindColors.EmeraldContainer
                            )
                        }
                    }
                )
                2 -> GalleryTopBar(
                    title = "Your 2nd Mind",
                    centered = false,
                    trailing = {
                        SoftPillButton(
                            text = "Capture",
                            icon = Icons.Default.Add,
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = { showQuickCapture = true }
                        )
                    }
                )
                3 -> GalleryTopBar(title = "Audio & Transcripts")
                else -> GalleryTopBar(title = "Sovereign Vault")
            }
        },
        bottomBar = {
            Column {
                HorizontalDivider(thickness = 0.75.dp, color = SecondMindColors.HairlineBorder)
                NavigationBar(
                    containerColor = SecondMindColors.TopBarSurface,
                    tonalElevation = 0.dp
                ) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        colors = navItemColors,
                        icon = { Icon(Icons.Default.Mic, contentDescription = null) },
                        label = { Text("Live") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        colors = navItemColors,
                        icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                        label = { Text("Ask") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        colors = navItemColors,
                        icon = { Icon(Icons.Default.Psychology, contentDescription = null) },
                        label = { Text("2nd Mind") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        colors = navItemColors,
                        icon = { Icon(Icons.Default.GraphicEq, contentDescription = null) },
                        label = { Text("Audio") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 4,
                        onClick = { selectedTab = 4 },
                        colors = navItemColors,
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = { Text("Settings") }
                    )
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Surface incoming 6-digit SAS pairing request immediately on any Sovereign tab!
            uiState.blePairingState.pendingPairing?.let { pending ->
                MindSurfaceCard(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    containerColor = SecondMindColors.BlueSoftContainer,
                    borderColor = SecondMindColors.CyanAccent
                ) {
                    Text(
                        "Primary Phone Pairing Request",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        "${pending.clientDeviceName} wants remote control access. Confirm matching 6-digit code:",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                    Text(
                        pending.sasCode,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.CyanAccent
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftPillButton(
                            text = "Approve Pairing",
                            compact = true,
                            containerColor = SecondMindColors.EmeraldPrivacy,
                            contentColor = Color.White,
                            onClick = onApproveBlePairing
                        )
                        SoftPillButton(
                            text = "Reject",
                            compact = true,
                            containerColor = SecondMindColors.HeroCoralSoft,
                            contentColor = SecondMindColors.CoralAlert,
                            onClick = onRejectBlePairing
                        )
                    }
                }
            }

            // Persistent compact red recording banner visible across all tabs whenever listening is active
            if (uiState.capture.state.isActiveSession && selectedTab != 0) {
                Surface(
                    color = SecondMindColors.HeroCoralSoft,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, SecondMindColors.HeroCoral.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(SecondMindColors.HeroCoral)
                        )
                        Text(
                            text = "Sovereign Vault • ${formatHumanEnum(uiState.capture.state.name)}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF6E1A14),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        SoftPillButton(
                            text = "Stop",
                            icon = Icons.Default.Stop,
                            compact = true,
                            containerColor = SecondMindColors.HeroCoral,
                            contentColor = Color.White,
                            onClick = { confirmStopCapture = true }
                        )
                    }
                }
            }

            when (selectedTab) {
                0 -> SovereignLiveTab(
                    uiState = uiState,
                    liveMeterFlow = liveMeterFlow,
                    onRequestPermissions = onRequestPermissions,
                    onStartListening = onStartListening,
                    onPauseStandby = onPauseStandby,
                    onResumeStandby = onResumeStandby,
                    onRequestStopListening = { confirmStopCapture = true },
                    onClearCaptureError = onClearCaptureError,
                    onLaunchUoaiRegistration = onLaunchUoaiRegistration,
                    onOpenUoaiProvider = onOpenUoaiProvider,
                    onRefreshUoai = onRefreshUoai,
                    onToggleAudioPlayback = onToggleAudioPlayback,
                    onToggleTaskDone = { id, done ->
                        onUpdateTaskStatus(id, if (done) TaskReminderStatus.DONE else TaskReminderStatus.OPEN)
                        if (done) {
                            showUndoSnackbar("Task marked complete") {
                                onUpdateTaskStatus(id, TaskReminderStatus.OPEN)
                            }
                        }
                    },
                    onCaptureThoughtClick = { showQuickCapture = true },
                    onGenerateDailyDigest = {
                        onGenerateSummary(SummaryType.DAILY)
                        memoryHubSubTab = 2
                        selectedTab = 2
                    },
                    onOpenAskAi = { selectedTab = 1 },
                    onOpenVault = { memoryHubSubTab = 0; selectedTab = 2 },
                    onOpenInsights = { memoryHubSubTab = 1; selectedTab = 2 },
                    onOpenTasks = { memoryHubSubTab = 3; selectedTab = 2 },
                    onOpenAudio = { selectedTab = 3 },
                    onOpenSettings = { selectedTab = 4 }
                )
                1 -> AskAiTab(
                    uiState = uiState.sharedMemoryUiState,
                    listState = askListState,
                    onAskQuestion = onAskQuestion,
                    onStopAskAi = onStopAskAi,
                    onLaunchUoaiRegistration = onLaunchUoaiRegistration,
                    onOpenUoaiProvider = onOpenUoaiProvider,
                    onRefreshUoaiConnection = onRefreshUoai,
                    onClearUoaiCredentials = onClearUoaiCredentials,
                    onInspectSourceTranscript = openTranscriptSource,
                    onInspectMemoryInVault = { memId ->
                        onMemoryVaultFilterChange(MemoryVaultFilter.ACTIVE)
                        onMemoryCategoryChange(null)
                        onEntityFilterChange(null)
                        highlightedVaultMemoryId = memId
                        memoryHubSubTab = 0
                        selectedTab = 2
                    },
                    onStartNewAskSession = onStartNewAskSession,
                    onSaveAnswerToVault = { title, content ->
                        onCaptureManualMemory(title, content, MemoryCategory.FACT, true, false)
                    },
                    onCreateTaskFromAnswer = { title, notes ->
                        onCreateManualTask(title, notes, null, 1)
                    },
                    onDeleteAskHistoryItem = onDeleteAskHistoryItem,
                    onClearAskHistory = onClearAskHistory,
                    prefillQuestion = prefillAskQuestion,
                    onConsumePrefillQuestion = { prefillAskQuestion = null }
                )
                2 -> MemoryHubTab(
                    uiState = uiState.sharedMemoryUiState,
                    selectedSubTab = memoryHubSubTab,
                    onSelectSubTab = { memoryHubSubTab = it },
                    vaultListState = vaultListState,
                    onMemorySearchChange = onMemorySearchChange,
                    onMemoryCategoryChange = onMemoryCategoryChange,
                    onMemoryVaultFilterChange = onMemoryVaultFilterChange,
                    onEntityFilterChange = onEntityFilterChange,
                    onExtractPending = onExtractPendingMemories,
                    onRetryFailedExtraction = onRetryFailedMemoryExtraction,
                    onTogglePinMemory = onTogglePinMemory,
                    onEditMemory = onEditMemory,
                    onArchiveMemory = onArchiveMemory,
                    onRestoreMemory = onRestoreMemory,
                    onDeleteMemoryPermanently = onDeleteMemoryPermanently,
                    onPromoteMemoryToTask = onPromoteMemoryToTask,
                    onCaptureManualMemory = onCaptureManualMemory,
                    onGenerateSummary = onGenerateSummary,
                    onGenerateProductivityBrief = onGenerateProductivityBrief,
                    onUpdateTaskStatus = onUpdateTaskStatus,
                    onUpdateTaskPriority = onUpdateTaskPriority,
                    onCreateManualTask = onCreateManualTask,
                    onEditTask = onEditTask,
                    onShowUndoSnackbar = showUndoSnackbar,
                    onInspectSourceTranscript = openTranscriptSource,
                    onOpenAudioStorage = { selectedTab = 3 },
                    onDeleteSummary = onDeleteSummary,
                    onAskAboutContext = { prompt ->
                        prefillAskQuestion = prompt
                        selectedTab = 1
                    },
                    highlightedMemoryId = highlightedVaultMemoryId,
                    onClearHighlightedMemory = { highlightedVaultMemoryId = null }
                )
                3 -> SovereignAudioTab(
                    uiState = uiState,
                    listState = audioListState,
                    playbackProgressFlow = playbackProgressFlow,
                    onSearchQueryChange = onSearchQueryChange,
                    onLanguageFilterChange = onLanguageFilterChange,
                    onToggleAudioPlayback = onToggleAudioPlayback,
                    onDownloadSpecificChunk = onDownloadSpecificChunk,
                    onDeleteSpecificChunkAudio = onDeleteSpecificChunkAudio,
                    onSetAudioRetentionPolicy = onSetAudioRetentionPolicy,
                    onPurgeExpiredAudioNow = onPurgeExpiredAudioNow,
                    onRetrySegmentAsr = onRetrySegmentAsr,
                    onRetryAllFailedAsr = onRetryAllFailedAsr,
                    onRunPendingAsrNow = onRunPendingAsrNow,
                    onLaunchUoaiRegistration = onLaunchUoaiRegistration,
                    onOpenUoaiProvider = onOpenUoaiProvider,
                    onClearHighlight = { onHighlightTranscript(null) },
                    onOpenSettings = { selectedTab = 4 }
                )
                4 -> SovereignSettingsTab(
                    uiState = uiState,
                    onOpenBatterySettings = onOpenBatterySettings,
                    onOpenAppSettings = onOpenAppSettings,
                    onLaunchUoaiRegistration = onLaunchUoaiRegistration,
                    onOpenUoaiProvider = onOpenUoaiProvider,
                    onRefreshUoai = onRefreshUoai,
                    onClearUoaiCredentials = onClearUoaiCredentials,
                    onLoadUoaiAudioModel = onLoadUoaiAudioModel,
                    onUnloadUoaiAudioModels = onUnloadUoaiAudioModels,
                    onSetVadThreshold = onSetVadThreshold,
                    onSetSilenceTimeoutMs = onSetSilenceTimeoutMs,
                    onSetMaxSegmentDurationMs = onSetMaxSegmentDurationMs,
                    onSetAudioSource = onSetAudioSource,
                    onSetUseStreamingAsr = onSetUseStreamingAsr,
                    onSetPrivacyKillSwitch = onSetPrivacyKillSwitch,
                    onSetAsrLanguage = onSetAsrLanguage,
                    onSetUoaiAsrProviderId = onSetUoaiAsrProviderId,
                    onSetUoaiAsrScript = onSetUoaiAsrScript,
                    onSetLlmProvider = onSetLlmProvider,
                    onSetAutoTranscribe = onSetAutoTranscribe,
                    onSetAutoExtractMemory = onSetAutoExtractMemory,
                    onSetAudioRetentionPolicy = onSetAudioRetentionPolicy,
                    onPurgeExpiredAudioNow = onPurgeExpiredAudioNow,
                    onWipeAllLocalData = onWipeAllLocalData,
                    onOpenRolePicker = onOpenRolePicker,
                    onRequestBleHostPermissions = onRequestBleHostPermissions,
                    onStartRemoteBleHost = onStartRemoteBleHost,
                    onStopRemoteBleHost = onStopRemoteBleHost,
                    onSetBlePairingWindow = onSetBlePairingWindow,
                    onApproveBlePairing = onApproveBlePairing,
                    onRejectBlePairing = onRejectBlePairing,
                    onUnpairRemotePrimary = onUnpairRemotePrimary
                )
            }
        }
    }

    if (showQuickCapture) {
        QuickCaptureThoughtDialog(
            onDismiss = { showQuickCapture = false },
            onSave = { title, content, cat, pin, createTask ->
                showQuickCapture = false
                onCaptureManualMemory(title, content, cat, pin, createTask)
            }
        )
    }

    if (confirmStopCapture) {
        AlertDialog(
            onDismissRequest = { confirmStopCapture = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Stop Sovereign Vault listening?") },
            text = { Text("Microphone capture will stop cleanly and any in-progress speech will be encrypted and sent to UOAI Provider.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmStopCapture = false
                    onStopListening()
                }) { Text("Stop Listening", color = SecondMindColors.CoralAlert, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmStopCapture = false }) { Text("Keep Listening") }
            }
        )
    }
}

@Composable
private fun SovereignLiveTab(
    uiState: SovereignVaultUiState,
    liveMeterFlow: StateFlow<SovereignLiveMeter>,
    onRequestPermissions: () -> Unit,
    onStartListening: () -> Unit,
    onPauseStandby: () -> Unit,
    onResumeStandby: () -> Unit,
    onRequestStopListening: () -> Unit,
    onClearCaptureError: () -> Unit,
    onLaunchUoaiRegistration: (Intent) -> Unit,
    onOpenUoaiProvider: (Intent?) -> Unit,
    onRefreshUoai: () -> Unit,
    onToggleAudioPlayback: (SyncedSegmentEntity) -> Unit,
    onToggleTaskDone: (String, Boolean) -> Unit,
    onCaptureThoughtClick: () -> Unit,
    onGenerateDailyDigest: () -> Unit,
    onOpenAskAi: () -> Unit,
    onOpenVault: () -> Unit,
    onOpenInsights: () -> Unit,
    onOpenTasks: () -> Unit,
    onOpenAudio: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val ins = uiState.insights
    val cap = uiState.capture
    val pipe = uiState.pipeline
    val isActive = cap.state.isActiveSession
    val isPaused = cap.state == SovereignCaptureState.PAUSED_STANDBY
    val hasMic = uiState.permissions.hasMicPermission
    val uoaiReady = uiState.uoaiConnection is UoaiConnectionState.Connected
    val showQuickSetup = !hasMic || !uoaiReady

    val recentTranscribed = remember(uiState.segmentsWithTranscripts) {
        uiState.segmentsWithTranscripts.filter { it.transcript != null }.take(4)
    }
    val openTasks = remember(uiState.tasks) {
        uiState.tasks.filter { it.status == TaskReminderStatus.OPEN }.take(3)
    }
    val formatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(Modifier.height(2.dp))

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                ins.greeting,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = SecondMindColors.PrimaryInk
            )
            Text(
                "Sovereign Vault • Single-device listen & UOAI AI • ${formatDurationFriendly(ins.todaySpokenSeconds)} today",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.SecondaryInk
            )
        }

        // Hero Sovereign Capture & Live Silero VAD Card
        MindSurfaceCard(
            borderColor = if (isActive) SecondMindColors.HeroCoral.copy(alpha = 0.45f) else SecondMindColors.HairlineBorder
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(if (isActive) SecondMindColors.HeroCoral else SecondMindColors.HeroCoralSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = null,
                            tint = if (isActive) Color.White else SecondMindColors.HeroCoral,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (cap.state) {
                                SovereignCaptureState.IDLE -> "Ready to Listen"
                                SovereignCaptureState.SPEECH_DETECTED -> "Capturing Speech"
                                SovereignCaptureState.LISTENING -> "Listening (Silero VAD)"
                                SovereignCaptureState.TRAILING_SILENCE -> "Sealing Speech Clip..."
                                SovereignCaptureState.PAUSED_STANDBY -> "Mic Paused"
                                SovereignCaptureState.PLAYBACK_GATED -> "Paused During Playback"
                                SovereignCaptureState.AUDIO_SILENCED -> "Silenced by System"
                                SovereignCaptureState.PRIVACY_DISABLED -> "Privacy Kill-Switch ON"
                                else -> formatHumanEnum(cap.state.name)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isActive) SecondMindColors.HeroCoral else SecondMindColors.PrimaryInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${cap.vadBackendLabel} • ${cap.inputDeviceName} • Session: ${cap.sessionClipsCount} clips",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                StatusPill(
                    label = if (isActive) "LIVE" else "OFF",
                    dotColor = if (isActive) SecondMindColors.HeroCoral else SecondMindColors.MutedText,
                    containerColor = if (isActive) SecondMindColors.HeroCoralSoft else SecondMindColors.CardElevated
                )
            }

            if (cap.state.isCapturingMic) {
                SovereignLiveMeterSection(
                    liveMeterFlow = liveMeterFlow,
                    vadThreshold = uiState.sovereignSettings.vadThreshold
                )
            }

            val err = cap.lastError ?: cap.interruptionReason
            if (!err.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(err, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = SecondMindColors.CoralAlert)
                    TextButton(onClick = onClearCaptureError) { Text("OK", color = SecondMindColors.CyanAccent) }
                }
            }

            if (!hasMic) {
                SoftPillButton(
                    text = "Grant Microphone Permission",
                    icon = Icons.Default.Mic,
                    containerColor = SecondMindColors.PrimaryInk,
                    contentColor = Color.White,
                    onClick = onRequestPermissions,
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (!isActive) {
                SoftPillButton(
                    text = if (uiState.sovereignSettings.privacyKillSwitch) "Privacy Kill-Switch Active" else "Start Listening & Processing",
                    icon = Icons.Default.Mic,
                    enabled = !uiState.sovereignSettings.privacyKillSwitch,
                    containerColor = SecondMindColors.HeroCoral,
                    contentColor = Color.White,
                    onClick = onStartListening,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SoftPillButton(
                        text = if (isPaused) "Resume Mic" else "Pause Mic",
                        icon = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        onClick = { if (isPaused) onResumeStandby() else onPauseStandby() },
                        modifier = Modifier.weight(1f)
                    )
                    SoftPillButton(
                        text = "Stop",
                        icon = Icons.Default.Stop,
                        containerColor = SecondMindColors.HeroCoralSoft,
                        contentColor = SecondMindColors.CoralAlert,
                        onClick = onRequestStopListening,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Live Simultaneous UOAI Processing Strip
        if (pipe.isTranscribing || pipe.isExtracting || pipe.streamingTranscriptText.isNotBlank() || !pipe.backoffMessage.isNullOrBlank() || pipe.queuedCount > 0) {
            MindSurfaceCard(borderColor = SecondMindColors.CyanAccent.copy(alpha = 0.35f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Simultaneous UOAI Pipeline",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = SecondMindColors.PrimaryInk
                    )
                    if (pipe.queuedCount > 0) {
                        StatusPill(
                            label = "Queued: ${pipe.queuedCount}",
                            dotColor = SecondMindColors.CyanAccent,
                            containerColor = SecondMindColors.BlueSoftContainer
                        )
                    }
                }
                if (pipe.isTranscribing) {
                    Text(
                        "Transcribing clip #${pipe.activeSegmentSequence ?: "-"} via UOAI (${uiState.primarySettings.uoaiAsrProviderId})...",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.CyanAccent
                    )
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp)),
                        color = SecondMindColors.HeroCoral,
                        trackColor = SecondMindColors.HeroCoralSoft
                    )
                }
                if (pipe.streamingTranscriptText.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = SecondMindColors.CardElevated,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = pipe.streamingTranscriptText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = SecondMindColors.PrimaryInk,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                if (pipe.isExtracting) {
                    Text(
                        "Distilling memories & tasks via UOAI Gemma 4...",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.VioletAi
                    )
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp)),
                        color = SecondMindColors.VioletAi,
                        trackColor = SecondMindColors.VioletContainer
                    )
                }
                pipe.backoffMessage?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.AmberHighlight)
                }
            }
        }

        // Guided 2-Step Quick Setup (Mic + UOAI Provider — zero Bluetooth needed!)
        if (showQuickSetup) {
            MindSurfaceCard {
                StarEyebrowBadge(label = "Single-device setup (no Bluetooth needed)")
                Text(
                    "Sovereign Vault Setup",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = SecondMindColors.PrimaryInk
                )
                SovereignChecklistRow(
                    done = hasMic,
                    label = "Grant Microphone & Notification permissions",
                    actionLabel = "Grant",
                    onAction = onRequestPermissions
                )
                val conn = uiState.uoaiConnection
                SovereignChecklistRow(
                    done = uoaiReady,
                    label = "Connect running UOAI Provider (Gemma 4 / Whisper / Cactus)",
                    actionLabel = when (conn) {
                        is UoaiConnectionState.NeedsRegistration -> "Approve"
                        is UoaiConnectionState.ProviderNotRunning,
                        is UoaiConnectionState.ModelNotReady -> "Open UOAI"
                        else -> "Setup"
                    },
                    onAction = {
                        when (conn) {
                            is UoaiConnectionState.NeedsRegistration -> onLaunchUoaiRegistration(conn.registrationIntent)
                            is UoaiConnectionState.ProviderNotRunning -> onOpenUoaiProvider(conn.launchProviderIntent)
                            is UoaiConnectionState.ModelNotReady -> onOpenUoaiProvider(conn.launchProviderIntent)
                            else -> onOpenSettings()
                        }
                    }
                )
            }
        }

        // KPI Pulse Tiles
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile("${ins.todayClipsCount}", "Clips", SecondMindColors.CyanAccent, Modifier.weight(1f), onOpenAudio)
            MetricTile("${uiState.memories.size}", "Memories", SecondMindColors.HeroCoral, Modifier.weight(1f), onOpenVault)
            MetricTile("${ins.openTasksCount}", "Tasks", SecondMindColors.AmberHighlight, Modifier.weight(1f), onOpenTasks)
            MetricTile("${ins.captureStreakDays}d", "Streak", SecondMindColors.EmeraldPrivacy, Modifier.weight(1f), onOpenInsights)
        }

        // Quick Actions
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SoftPillButton(
                text = "Capture",
                icon = Icons.Default.Add,
                compact = true,
                containerColor = SecondMindColors.PrimaryInk,
                contentColor = Color.White,
                onClick = onCaptureThoughtClick
            )
            SoftPillButton(
                text = "Ask Sunbo",
                icon = Icons.Default.AutoAwesome,
                compact = true,
                containerColor = SecondMindColors.CardSurface,
                onClick = onOpenAskAi
            )
            SoftPillButton(
                text = "Daily Digest",
                compact = true,
                containerColor = SecondMindColors.CardSurface,
                onClick = onGenerateDailyDigest
            )
            SoftPillButton(
                text = "Insights",
                icon = Icons.Default.Insights,
                compact = true,
                containerColor = SecondMindColors.CardSurface,
                onClick = onOpenInsights
            )
        }

        // Live Transcripts Feed
        if (recentTranscribed.isNotEmpty()) {
            GallerySectionLabel("Recent live transcripts")
            MindSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Transcribed On-Device",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = SecondMindColors.PrimaryInk
                    )
                    TextButton(onClick = onOpenAudio) {
                        Text("All (${uiState.totalSyncedCount})", color = SecondMindColors.CyanAccent)
                    }
                }
                recentTranscribed.forEachIndexed { idx, item ->
                    val seg = item.segment
                    val tr = item.transcript ?: return@forEachIndexed
                    val isPlaying = uiState.playingSegmentId == seg.segmentId
                    if (idx > 0) {
                        HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "#${seg.sequenceNumber} • ${formatter.format(Date(seg.startTimestampMs))} • ${tr.language.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.CyanAccent
                            )
                            Text(
                                text = tr.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondMindColors.PrimaryInk,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!seg.audioDeleted) {
                            IconButton(onClick = { onToggleAudioPlayback(seg) }) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "Stop playback" else "Play clip",
                                    tint = if (isPlaying) SecondMindColors.HeroCoral else SecondMindColors.SecondaryInk
                                )
                            }
                        }
                    }
                }
            }
        }

        // Focus Tasks Spotlight
        GallerySectionLabel("Focus tasks")
        MindSurfaceCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(SecondMindColors.AmberContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = SecondMindColors.AmberHighlight, modifier = Modifier.size(18.dp))
                    }
                    Text("Upcoming Commitments", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                }
                TextButton(onClick = onOpenTasks) {
                    Text("All (${uiState.tasks.size})", color = SecondMindColors.CyanAccent)
                }
            }
            if (openTasks.isEmpty()) {
                Text(
                    "Speak naturally — commitments, tasks, and deadlines appear here automatically via UOAI Gemma 4.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondMindColors.SecondaryInk
                )
            } else {
                openTasks.forEach { task ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Checkbox(checked = false, onCheckedChange = { onToggleTaskDone(task.taskId, true) })
                        Column(modifier = Modifier.weight(1f)) {
                            Text(task.title, style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            task.dueLabel?.let {
                                Text(it, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.AmberHighlight)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun SovereignLiveMeterSection(
    liveMeterFlow: StateFlow<SovereignLiveMeter>,
    vadThreshold: Float
) {
    val meter by liveMeterFlow.collectAsStateWithLifecycle()
    val segSec = meter.activeSegmentDurationMs / 1000.0
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Audio: ${"%.1f".format(meter.audioLevelDb)} dBFS • Active Clip: ${"%.1f".format(segSec)}s",
            style = MaterialTheme.typography.bodySmall,
            color = SecondMindColors.PrimaryInk
        )
        Text(
            "Silero VAD Prob: ${"%.2f".format(meter.vadProbability)} (threshold ${"%.2f".format(vadThreshold)})",
            style = MaterialTheme.typography.labelSmall,
            color = SecondMindColors.MutedText
        )
        LinearProgressIndicator(
            progress = { meter.vadProbability.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = SecondMindColors.HeroCoral,
            trackColor = SecondMindColors.HeroCoralSoft
        )
    }
}

@Composable
private fun SovereignChecklistRow(
    done: Boolean,
    label: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = if (done) "Completed" else "Pending",
            tint = if (done) SecondMindColors.EmeraldPrivacy else SecondMindColors.MutedText.copy(alpha = 0.45f),
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = if (done) SecondMindColors.MutedText else SecondMindColors.PrimaryInk
        )
        if (!done) {
            SoftPillButton(text = actionLabel, compact = true, onClick = onAction)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SovereignAudioTab(
    uiState: SovereignVaultUiState,
    listState: LazyListState,
    playbackProgressFlow: StateFlow<Float>,
    onSearchQueryChange: (String) -> Unit,
    onLanguageFilterChange: (String) -> Unit,
    onToggleAudioPlayback: (SyncedSegmentEntity) -> Unit,
    onDownloadSpecificChunk: (SyncedSegmentEntity) -> Unit,
    onDeleteSpecificChunkAudio: (SyncedSegmentEntity) -> Unit,
    onSetAudioRetentionPolicy: (AudioRetentionPolicy) -> Unit,
    onPurgeExpiredAudioNow: () -> Unit,
    onRetrySegmentAsr: (String) -> Unit,
    onRetryAllFailedAsr: () -> Unit,
    onRunPendingAsrNow: () -> Unit,
    onLaunchUoaiRegistration: (Intent) -> Unit,
    onOpenUoaiProvider: (Intent?) -> Unit,
    onClearHighlight: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val formatter = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }
    val focusManager = LocalFocusManager.current
    var pendingDeleteAudioSegment by remember { mutableStateOf<SyncedSegmentEntity?>(null) }
    val chipColors = galleryFilterChipColors(onWhiteCard = false)

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "Play local recordings, save WAVs to Downloads/Sunbo, or auto-prune verified audio while keeping transcripts forever.",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.SecondaryInk
            )
        }

        item {
            AudioRetentionBarCard(
                policy = uiState.primarySettings.audioRetentionPolicy,
                activeAudioChunkCount = uiState.activeAudioChunkCount,
                activeAudioBytes = uiState.activeAudioBytes,
                onSelectPolicy = onSetAudioRetentionPolicy,
                onPurgeExpiredNow = onPurgeExpiredAudioNow,
                compact = true
            )
        }

        item {
            uiState.highlightedTranscriptId?.let {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Highlighting cited source transcript", color = SecondMindColors.CyanAccent, style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = onClearHighlight) { Text("Clear", color = SecondMindColors.CyanAccent) }
                }
            }
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(50),
                colors = galleryTextFieldColors(),
                placeholder = { Text("Search transcripts or clip #...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() })
            )

            Row(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val failedLabel = if (uiState.failedAsrCount > 0) "Failed (${uiState.failedAsrCount})" else "Failed"
                listOf(
                    "ALL" to "All",
                    "AUDIO_ONLY" to "Has Audio",
                    "FAILED" to failedLabel,
                    "PENDING" to "Pending",
                    "EN" to "English",
                    "HI" to "Hindi"
                ).forEach { (key, label) ->
                    FilterChip(
                        selected = uiState.languageFilter == key,
                        onClick = { onLanguageFilterChange(key) },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (key == "FAILED" && uiState.failedAsrCount > 0 && uiState.languageFilter != key) {
                                    SecondMindColors.CoralAlert
                                } else Color.Unspecified,
                                maxLines = 1
                            )
                        }
                    )
                }
            }

            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SoftPillButton(
                    text = "Transcribe Pending",
                    compact = true,
                    containerColor = SecondMindColors.PrimaryInk,
                    contentColor = Color.White,
                    onClick = onRunPendingAsrNow
                )
                if (uiState.failedAsrCount > 0) {
                    SoftPillButton(
                        text = "Retry Failed (${uiState.failedAsrCount})",
                        compact = true,
                        containerColor = SecondMindColors.HeroCoralSoft,
                        contentColor = SecondMindColors.CoralAlert,
                        onClick = onRetryAllFailedAsr
                    )
                } else {
                    SoftPillButton(
                        text = "Retry Failed",
                        compact = true,
                        containerColor = SecondMindColors.CardSurface,
                        onClick = onRetryAllFailedAsr
                    )
                }
                when (val conn = uiState.uoaiConnection) {
                    is UoaiConnectionState.NeedsRegistration -> SoftPillButton(
                        text = "Approve UOAI",
                        compact = true,
                        containerColor = SecondMindColors.BlueSoftContainer,
                        contentColor = SecondMindColors.CyanAccent,
                        onClick = { onLaunchUoaiRegistration(conn.registrationIntent) }
                    )
                    is UoaiConnectionState.ProviderNotRunning -> SoftPillButton(
                        text = "Open UOAI",
                        compact = true,
                        containerColor = SecondMindColors.BlueSoftContainer,
                        contentColor = SecondMindColors.CyanAccent,
                        onClick = { onOpenUoaiProvider(conn.launchProviderIntent) }
                    )
                    is UoaiConnectionState.ModelNotReady -> SoftPillButton(
                        text = "Load UOAI Model",
                        compact = true,
                        containerColor = SecondMindColors.BlueSoftContainer,
                        contentColor = SecondMindColors.CyanAccent,
                        onClick = { onOpenUoaiProvider(conn.launchProviderIntent) }
                    )
                    else -> Unit
                }
            }
            if (uiState.pipeline.isTranscribing) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = SecondMindColors.HeroCoral,
                    trackColor = SecondMindColors.HeroCoralSoft
                )
            }
        }

        if (uiState.segmentsWithTranscripts.isEmpty()) {
            item {
                val hasFilters = uiState.searchQuery.isNotBlank() || uiState.languageFilter != "ALL"
                MindSurfaceCard {
                    if (uiState.totalSyncedCount > 0 && hasFilters) {
                        Text("No clips match your current filter.", fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                        SoftPillButton(
                            text = "Clear Filters",
                            compact = true,
                            onClick = {
                                onSearchQueryChange("")
                                onLanguageFilterChange("ALL")
                            }
                        )
                    } else {
                        Text("No captured clips yet.", fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                        Text(
                            "Tap Start Listening on the Live tab and speak — Silero VAD captures speech locally and UOAI Provider transcribes it in real time.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                        SoftPillButton(text = "Open Sovereign Settings", compact = true, onClick = onOpenSettings)
                    }
                }
            }
        } else {
            val ordered = if (uiState.highlightedTranscriptId != null) {
                uiState.segmentsWithTranscripts.sortedByDescending {
                    it.transcript?.transcriptId == uiState.highlightedTranscriptId
                }
            } else uiState.segmentsWithTranscripts

            items(ordered, key = { it.segment.segmentId }) { item ->
                val seg = item.segment
                val tr = item.transcript
                val isPlaying = uiState.playingSegmentId == seg.segmentId
                val isExporting = uiState.exportingSegmentId == seg.segmentId
                val isHighlighted = tr != null && tr.transcriptId == uiState.highlightedTranscriptId

                MindSurfaceCard(
                    containerColor = if (isHighlighted) SecondMindColors.BlueSoftContainer else SecondMindColors.CardSurface,
                    borderColor = if (isHighlighted) SecondMindColors.CyanAccent else SecondMindColors.HairlineBorder
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "#${seg.sequenceNumber} • ${"%.1f".format(seg.durationMs / 1000.0)}s",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.CyanAccent,
                                maxLines = 1
                            )
                            Text(
                                text = formatter.format(Date(seg.startTimestampMs)),
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText,
                                maxLines = 1
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(
                                label = if (seg.audioDeleted) "Pruned" else formatStorageBytes(seg.wavSizeBytes),
                                dotColor = if (seg.audioDeleted) SecondMindColors.MutedText else SecondMindColors.EmeraldPrivacy,
                                containerColor = SecondMindColors.CardElevated
                            )
                            Text(
                                text = tr?.language?.uppercase() ?: seg.asrStatus.name,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (seg.asrStatus == AsrProcessingStatus.FAILED) SecondMindColors.CoralAlert else SecondMindColors.PrimaryInk
                            )
                        }
                    }

                    if (seg.asrStatus == AsrProcessingStatus.PROCESSING) {
                        Text(
                            "Transcribing via UOAI (${uiState.primarySettings.uoaiAsrProviderId})...",
                            color = SecondMindColors.CyanAccent,
                            style = MaterialTheme.typography.bodySmall
                        )
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = SecondMindColors.HeroCoral,
                            trackColor = SecondMindColors.HeroCoralSoft
                        )
                    } else if (tr != null) {
                        SelectionContainer {
                            Text(tr.text, style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                        }
                        Text(
                            "ASR: ${tr.asrProvider} (${(tr.confidence * 100).toInt()}%) • Memory: ${formatHumanEnum(tr.memoryExtractionStatus.name)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText
                        )
                    } else {
                        Text(
                            text = when (seg.asrStatus) {
                                AsrProcessingStatus.PENDING -> "Queued for UOAI offline transcription..."
                                AsrProcessingStatus.PROCESSING -> "Transcribing via UOAI..."
                                AsrProcessingStatus.FAILED -> "ASR Failed (audio preserved): ${seg.asrError ?: "Unknown error"}"
                                AsrProcessingStatus.COMPLETED -> "No transcript text"
                            },
                            color = if (seg.asrStatus == AsrProcessingStatus.FAILED) SecondMindColors.CoralAlert else SecondMindColors.SecondaryInk,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    if (isPlaying) {
                        val liveProgress by playbackProgressFlow.collectAsStateWithLifecycle()
                        LinearProgressIndicator(
                            progress = { liveProgress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = SecondMindColors.HeroCoral,
                            trackColor = SecondMindColors.HeroCoralSoft
                        )
                    }

                    if (!seg.audioDeleted) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SoftPillButton(
                                text = if (isPlaying) "Stop" else "Play",
                                icon = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                compact = true,
                                containerColor = if (isPlaying) SecondMindColors.HeroCoralSoft else SecondMindColors.CardElevated,
                                contentColor = if (isPlaying) SecondMindColors.HeroCoral else SecondMindColors.PrimaryInk,
                                onClick = { onToggleAudioPlayback(seg) }
                            )
                            SoftPillButton(
                                text = if (isExporting) "Saving" else "Save",
                                icon = Icons.Default.Download,
                                compact = true,
                                enabled = !isExporting,
                                onClick = { onDownloadSpecificChunk(seg) }
                            )
                            TextButton(
                                onClick = { onRetrySegmentAsr(seg.segmentId) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Text(if (tr == null) "Transcribe" else "Re-ASR", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent)
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { pendingDeleteAudioSegment = seg }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete audio", tint = SecondMindColors.CoralAlert, modifier = Modifier.size(20.dp))
                            }
                        }
                    } else {
                        Text(
                            "Audio chunk pruned to save storage — transcript & extracted memories remain intact.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText
                        )
                    }
                }
            }
        }
    }

    pendingDeleteAudioSegment?.let { seg ->
        AlertDialog(
            onDismissRequest = { pendingDeleteAudioSegment = null },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Delete audio for clip #${seg.sequenceNumber}?") },
            text = { Text("This deletes the encrypted WAV (${formatStorageBytes(seg.wavSizeBytes)}). Your transcript and extracted memories remain intact.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteAudioSegment = null
                    onDeleteSpecificChunkAudio(seg)
                }) { Text("Delete Audio", color = SecondMindColors.CoralAlert) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAudioSegment = null }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SovereignSettingsTab(
    uiState: SovereignVaultUiState,
    onOpenBatterySettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onLaunchUoaiRegistration: (Intent) -> Unit,
    onOpenUoaiProvider: (Intent?) -> Unit,
    onRefreshUoai: () -> Unit,
    onClearUoaiCredentials: () -> Unit,
    onLoadUoaiAudioModel: (String) -> Unit,
    onUnloadUoaiAudioModels: () -> Unit,
    onSetVadThreshold: (Float) -> Unit,
    onSetSilenceTimeoutMs: (Int) -> Unit,
    onSetMaxSegmentDurationMs: (Int) -> Unit,
    onSetAudioSource: (AudioSourcePreset) -> Unit,
    onSetUseStreamingAsr: (Boolean) -> Unit,
    onSetPrivacyKillSwitch: (Boolean) -> Unit,
    onSetAsrLanguage: (AsrLanguageMode) -> Unit,
    onSetUoaiAsrProviderId: (String) -> Unit,
    onSetUoaiAsrScript: (UoaiAsrScript) -> Unit,
    onSetLlmProvider: (LlmProviderType) -> Unit,
    onSetAutoTranscribe: (Boolean) -> Unit,
    onSetAutoExtractMemory: (Boolean) -> Unit,
    onSetAudioRetentionPolicy: (AudioRetentionPolicy) -> Unit,
    onPurgeExpiredAudioNow: () -> Unit,
    onWipeAllLocalData: () -> Unit,
    onOpenRolePicker: () -> Unit,
    onRequestBleHostPermissions: () -> Unit,
    onStartRemoteBleHost: () -> Unit,
    onStopRemoteBleHost: () -> Unit,
    onSetBlePairingWindow: (Boolean) -> Unit,
    onApproveBlePairing: () -> Unit,
    onRejectBlePairing: () -> Unit,
    onUnpairRemotePrimary: () -> Unit
) {
    val sv = uiState.sovereignSettings
    val pri = uiState.primarySettings
    val cardChipColors = galleryFilterChipColors(onWhiteCard = true)
    var confirmWipe by remember { mutableStateOf(false) }
    var confirmSwitchRole by remember { mutableStateOf(false) }
    var confirmUnpairRemote by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(Modifier.height(2.dp))

        MindSurfaceCard(
            containerColor = SecondMindColors.EmeraldContainer,
            borderColor = SecondMindColors.EmeraldPrivacy.copy(alpha = 0.25f)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Shield, contentDescription = null, tint = SecondMindColors.EmeraldPrivacy, modifier = Modifier.size(18.dp))
                Text("100% On-Device Sovereign Vault", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.EmeraldPrivacy)
            }
            Text(
                "Single-device zero-cloud architecture. Microphone capture, Silero VAD, AES-256-GCM encryption, UOAI Provider Gemma 4 ASR/LLM (127.0.0.1:8765), and semantic search all run strictly on this phone.",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.PrimaryInk
            )
        }

        MindSurfaceCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Device Role", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                StatusPill(label = "Sovereign Vault", dotColor = SecondMindColors.HeroCoral, containerColor = SecondMindColors.HeroCoralSoft)
            }
            Text(
                "Listening and processing simultaneously on this single device via UOAI Provider. Switch to Primary or Secondary role anytime without losing local data.",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.SecondaryInk
            )
            SoftPillButton(
                text = "Change Device Role",
                onClick = { confirmSwitchRole = true },
                modifier = Modifier.fillMaxWidth()
            )
        }

        GallerySectionLabel("Remote Bluetooth Access (Primary Phone)")
        MindSurfaceCard {
            val host = uiState.bleHostState
            val pairing = uiState.blePairingState
            val hasBlePerms = uiState.permissions.hasBleHostPermissions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Bluetooth,
                        contentDescription = null,
                        tint = SecondMindColors.CyanAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        "Primary Remote Control",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk
                    )
                }
                StatusPill(
                    label = when {
                        host.bleState == BleConnectionState.READY -> "Primary Linked"
                        host.isHosting && pairing.pairingWindowOpen -> "Pairing Open"
                        host.isHosting -> "Host Ready"
                        else -> "Off"
                    },
                    dotColor = when {
                        host.bleState == BleConnectionState.READY -> SecondMindColors.EmeraldPrivacy
                        host.isHosting -> SecondMindColors.CyanAccent
                        else -> SecondMindColors.MutedText
                    },
                    containerColor = when {
                        host.bleState == BleConnectionState.READY -> SecondMindColors.EmeraldContainer
                        host.isHosting -> SecondMindColors.BlueSoftContainer
                        else -> SecondMindColors.CardElevated
                    }
                )
            }
            Text(
                "Allow your Primary phone to control Live listening, stream Ask Sunbo answers, and browse/edit 2nd Mind over encrypted Bluetooth while 100% of audio & AI runs on this Sovereign Vault.",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.SecondaryInk
            )
            if (!hasBlePerms) {
                SoftPillButton(
                    text = "Grant Bluetooth Permissions",
                    icon = Icons.Default.Bluetooth,
                    containerColor = SecondMindColors.PrimaryInk,
                    contentColor = Color.White,
                    onClick = onRequestBleHostPermissions,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Host Encrypted BLE Control Server", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                        Text(
                            if (host.isHosting) "Broadcasting as ${pairing.serverDeviceName.ifBlank { "Sunbo Vault" }} (MTU ${host.negotiatedMtu})"
                            else "Off — single-phone mode only",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText
                        )
                    }
                    Switch(
                        checked = host.isHosting,
                        onCheckedChange = { enable -> if (enable) onStartRemoteBleHost() else onStopRemoteBleHost() }
                    )
                }

                if (host.isHosting) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Open Pairing Window (6-Digit SAS)", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                            Text(
                                "Turn on briefly when scanning from your Primary phone.",
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText
                            )
                        }
                        Switch(
                            checked = pairing.pairingWindowOpen,
                            onCheckedChange = onSetBlePairingWindow
                        )
                    }
                }

                if (pairing.isPaired) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Paired Primary: ${pairing.pairedClientName ?: "Primary Phone"}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.EmeraldPrivacy
                            )
                            Text(
                                "End-to-end ECDH P-256 + AES-256-GCM",
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText
                            )
                        }
                        TextButton(onClick = { confirmUnpairRemote = true }) {
                            Text("Unpair", color = SecondMindColors.CoralAlert)
                        }
                    }
                }

                host.lastHostError?.let { err ->
                    Text(err, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CoralAlert)
                }
            }
        }

        if (confirmUnpairRemote) {
            AlertDialog(
                onDismissRequest = { confirmUnpairRemote = false },
                containerColor = SecondMindColors.CardSurface,
                title = { Text("Unpair Primary phone?") },
                text = { Text("The paired Primary phone will lose Bluetooth control access until you pair again with a new 6-digit SAS code.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmUnpairRemote = false
                        onUnpairRemotePrimary()
                    }) { Text("Unpair", color = SecondMindColors.CoralAlert) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmUnpairRemote = false }) { Text("Cancel") }
                }
            )
        }

        GallerySectionLabel("UOAI Provider & Offline AI")
        MindSurfaceCard {
            StarEyebrowBadge(label = "Direct Gemma 4 Multimodal + Local LLM")
            UoaiConnectionStatusCard(
                connection = uiState.uoaiConnection,
                notice = uiState.uoaiNotice,
                onLaunchRegistration = onLaunchUoaiRegistration,
                onOpenProvider = onOpenUoaiProvider,
                onRefresh = onRefreshUoai,
                onClearCredentials = onClearUoaiCredentials,
                compact = false
            )

            val discoveredProviders = uiState.uoaiAudioProviders
            val audioStatus = uiState.uoaiAudioStatus
            val providerById = remember(discoveredProviders) { discoveredProviders.associateBy { it.id.lowercase() } }
            val engineOptions = remember(discoveredProviders) {
                val builtins = listOf(
                    UoaiConstants.AUDIO_PROVIDER_GEMMA4 to "Gemma 4 (Preferred)",
                    UoaiConstants.AUDIO_PROVIDER_AUTO to "Auto",
                    UoaiConstants.AUDIO_PROVIDER_WHISPER to "Whisper",
                    UoaiConstants.AUDIO_PROVIDER_CACTUS to "Cactus Hinglish"
                )
                val extras = discoveredProviders
                    .filter { !it.builtin && it.enabled && it.id.isNotBlank() }
                    .map { it.id to it.name.ifBlank { it.id } }
                builtins + extras
            }

            Text("UOAI Transcription Engine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                engineOptions.forEach { (id, label) ->
                    val liveInfo = providerById[id.lowercase()]
                    val readySuffix = if (liveInfo?.ready == true || (id == UoaiConstants.AUDIO_PROVIDER_GEMMA4 && audioStatus?.gemma4AudioReady == true)) " • Ready" else ""
                    FilterChip(
                        selected = pri.uoaiAsrProviderId.equals(id, ignoreCase = true),
                        onClick = { onSetUoaiAsrProviderId(id) },
                        colors = cardChipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text("$label$readySuffix", style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            if (pri.uoaiAsrProviderId.equals(UoaiConstants.AUDIO_PROVIDER_WHISPER, ignoreCase = true) ||
                pri.uoaiAsrProviderId.equals(UoaiConstants.AUDIO_PROVIDER_CACTUS, ignoreCase = true)
            ) {
                val quickModels = if (pri.uoaiAsrProviderId.equals(UoaiConstants.AUDIO_PROVIDER_WHISPER, ignoreCase = true)) {
                    listOf("fast" to "Load Tiny", "balanced" to "Load Base", "accurate" to "Load Small")
                } else {
                    listOf("akshar-v4" to "Load Akshar v4", "akshar-lite-v4" to "Load Lite", "shruti-hi" to "Load Shruti")
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickModels.forEach { (modelKey, btnLabel) ->
                        SoftPillButton(
                            text = btnLabel,
                            compact = true,
                            enabled = !uiState.isManagingUoaiAudioModel,
                            onClick = { onLoadUoaiAudioModel(modelKey) }
                        )
                    }
                    TextButton(onClick = onUnloadUoaiAudioModels, enabled = !uiState.isManagingUoaiAudioModel) {
                        Text("Unload", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            Text("Language Mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AsrLanguageMode.entries.forEach { mode ->
                    FilterChip(
                        selected = pri.asrLanguageMode == mode,
                        onClick = { onSetAsrLanguage(mode) },
                        colors = cardChipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(mode.displayName) }
                    )
                }
            }

            Text("Hinglish Script Output", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UoaiAsrScript.entries.forEach { script ->
                    FilterChip(
                        selected = pri.uoaiAsrScript == script,
                        onClick = { onSetUoaiAsrScript(script) },
                        colors = cardChipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(script.displayName, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            Text("Memory & Q&A LLM Engine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
            LlmProviderType.entries.forEach { llm ->
                SelectableOptionCard(
                    title = llm.displayName,
                    subtitle = if (llm == LlmProviderType.UOAI_OFFLINE) {
                        "On-device Gemma 4 via local loopback (127.0.0.1:8765)"
                    } else {
                        "Zero-dependency built-in extractor & search fallback"
                    },
                    selected = pri.llmProviderType == llm,
                    onClick = { onSetLlmProvider(llm) }
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Live SSE Streaming Transcription", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                    Text("Shows progressive live text via /v1/audio/stream (auto-falls back to WAV fast path).", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                }
                Switch(checked = sv.useStreamingAsr, onCheckedChange = onSetUseStreamingAsr)
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Auto-Transcribe Captured Speech", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                Switch(checked = pri.autoTranscribeSynced, onCheckedChange = onSetAutoTranscribe)
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Auto-Extract Personal Memories", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                Switch(checked = pri.autoExtractMemory, onCheckedChange = onSetAutoExtractMemory)
            }
        }

        GallerySectionLabel("On-Device Microphone & Silero VAD")
        MindSurfaceCard {
            var draftVad by remember(sv.vadThreshold) { mutableFloatStateOf(sv.vadThreshold) }
            var draftSilence by remember(sv.silenceTimeoutMs) { mutableFloatStateOf(sv.silenceTimeoutMs.toFloat()) }
            var draftMaxSec by remember(sv.maxSegmentDurationMs) { mutableFloatStateOf((sv.maxSegmentDurationMs / 1000).toFloat()) }

            Text("Silero Speech Threshold: ${"%.2f".format(draftVad)}", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
            Slider(
                value = draftVad,
                onValueChange = { draftVad = it },
                onValueChangeFinished = { onSetVadThreshold(draftVad) },
                valueRange = 0.20f..0.85f
            )

            Text("Silence Timeout: ${(draftSilence.toInt() / 100) * 100} ms", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
            Slider(
                value = draftSilence,
                onValueChange = { draftSilence = it },
                onValueChangeFinished = { onSetSilenceTimeoutMs((draftSilence.toInt() / 100) * 100) },
                valueRange = 800f..3500f
            )

            Text("Max Clip Duration: ${draftMaxSec.toInt()} s", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
            Slider(
                value = draftMaxSec,
                onValueChange = { draftMaxSec = it },
                onValueChangeFinished = { onSetMaxSegmentDurationMs(draftMaxSec.toInt() * 1000) },
                valueRange = 15f..60f
            )

            Text("Audio Source Preset", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.MutedText)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AudioSourcePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = sv.audioSource == preset,
                        onClick = { onSetAudioSource(preset) },
                        colors = cardChipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(formatHumanEnum(preset.name), style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Privacy Kill-Switch (Disable Mic)", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                    Text("Immediately stops capture and blocks mic start until disabled.", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                }
                Switch(checked = sv.privacyKillSwitch, onCheckedChange = onSetPrivacyKillSwitch)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftPillButton(
                    text = if (uiState.permissions.isBatteryOptimizationIgnored) "Battery Unrestricted" else "Battery Exemption",
                    icon = Icons.Default.BatteryChargingFull,
                    compact = true,
                    onClick = onOpenBatterySettings
                )
                SoftPillButton(text = "App Info", compact = true, onClick = onOpenAppSettings)
            }
        }

        AudioRetentionBarCard(
            policy = pri.audioRetentionPolicy,
            activeAudioChunkCount = uiState.activeAudioChunkCount,
            activeAudioBytes = uiState.activeAudioBytes,
            onSelectPolicy = onSetAudioRetentionPolicy,
            onPurgeExpiredNow = onPurgeExpiredAudioNow,
            compact = false
        )

        GallerySectionLabel("Privacy & Data Management")
        Button(
            onClick = { confirmWipe = true },
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(
                containerColor = SecondMindColors.HeroCoralSoft,
                contentColor = SecondMindColors.CoralAlert
            ),
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Delete All Local Audio, Transcripts & Memories", fontWeight = FontWeight.Medium)
        }
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Delete all local data?") },
            text = { Text("Stops listening and deletes all encrypted audio, transcripts, extracted memories, tasks, summaries, and Q&A history on this device.") },
            confirmButton = {
                TextButton(onClick = { confirmWipe = false; onWipeAllLocalData() }) {
                    Text("Delete All", color = SecondMindColors.CoralAlert)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmWipe = false }) { Text("Cancel") }
            }
        )
    }

    if (confirmSwitchRole) {
        AlertDialog(
            onDismissRequest = { confirmSwitchRole = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Change Device Role?") },
            text = { Text("Sovereign Vault listening and playback will stop cleanly. All local transcripts, memories, and encrypted audio stay preserved.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmSwitchRole = false
                    onOpenRolePicker()
                }) { Text("Choose Role", color = SecondMindColors.CyanAccent) }
            },
            dismissButton = {
                TextButton(onClick = { confirmSwitchRole = false }) { Text("Cancel") }
            }
        )
    }
}
