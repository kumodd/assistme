package com.personalai.primary.remote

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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.asr.UoaiAsrScript
import com.personalai.primary.audio.AudioRetentionPolicy
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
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
import com.personalai.primary.ui.screens.SoftPillButton
import com.personalai.primary.ui.screens.StarEyebrowBadge
import com.personalai.primary.ui.screens.StatusPill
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

/**
 * Adaptive 5-tab Primary Phone workspace automatically active whenever Primary is paired to a
 * **Sovereign Vault** host device over Bluetooth. All audio capture, Silero VAD, transcription,
 * memory extraction, digests, and Ask Sunbo Gemma 4 inference execute strictly on the Sovereign
 * Vault device while Primary delivers instant Live, Ask, and 2nd Mind control.
 */
@Composable
fun RemoteSovereignShell(
    uiState: RemoteSovereignUiState,
    playbackProgressFlow: StateFlow<Float>,
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onConnectNow: () -> Unit,
    onDisconnect: () -> Unit,
    onPingVault: () -> Unit,
    onSyncDeltaNow: (Boolean) -> Unit,
    onClearBleError: () -> Unit,
    onClearNotice: () -> Unit,
    onStartListening: () -> Unit,
    onPauseMicStandby: () -> Unit,
    onResumeMicStandby: () -> Unit,
    onStopListening: () -> Unit,
    onRunPendingAsr: () -> Unit,
    onRetrySegmentAsr: (String) -> Unit,
    onRetryAllFailedAsr: () -> Unit,
    onExtractPendingMemories: () -> Unit,
    onRetryFailedExtraction: () -> Unit,
    onPurgeExpiredAudio: () -> Unit,
    onDeleteRemoteSegmentAudio: (SyncedSegmentEntity) -> Unit,
    onRefreshRemoteUoai: () -> Unit,
    onToggleRemoteAudioPlayback: (SyncedSegmentEntity) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onLanguageFilterChange: (String) -> Unit,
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
    onSetKeepBackgroundLinkAlive: (Boolean) -> Unit,
    onSetRemoteVadThreshold: (Float) -> Unit,
    onSetRemoteSilenceTimeoutMs: (Int) -> Unit,
    onSetRemoteMaxSegmentMs: (Int) -> Unit,
    onSetRemoteAudioSource: (AudioSourcePreset) -> Unit,
    onSetRemoteUseStreamingAsr: (Boolean) -> Unit,
    onSetRemotePrivacyKillSwitch: (Boolean) -> Unit,
    onSetRemoteAsrLanguage: (AsrLanguageMode) -> Unit,
    onSetRemoteUoaiAsrProviderId: (String) -> Unit,
    onSetRemoteUoaiAsrScript: (UoaiAsrScript) -> Unit,
    onSetRemoteAutoTranscribe: (Boolean) -> Unit,
    onSetRemoteAutoExtractMemory: (Boolean) -> Unit,
    onSetRemoteRetentionPolicy: (AudioRetentionPolicy) -> Unit,
    onUnpairSovereignVault: () -> Unit,
    onSwitchToSecondary: () -> Unit,
    onOpenRolePicker: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var memoryHubSubTab by rememberSaveable { mutableIntStateOf(0) }
    var showQuickCapture by remember { mutableStateOf(false) }
    var confirmStopRemoteMic by remember { mutableStateOf(false) }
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

    LaunchedEffect(uiState.notice) {
        val msg = uiState.notice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short, withDismissAction = true)
        onClearNotice()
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
            if (res == SnackbarResult.ActionPerformed) onUndo()
        }
    }

    val openTranscriptSource: (String) -> Unit = { transcriptId ->
        onHighlightTranscript(transcriptId)
        selectedTab = 3
    }

    val isBleReady = uiState.bleState == BleConnectionState.READY
    val capState = uiState.liveStatus?.captureStateName ?: "IDLE"
    val isVaultListening = capState in setOf("LISTENING", "SPEECH_DETECTED", "TRAILING_SILENCE", "STARTING")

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
                        StatusPill(
                            label = when {
                                isBleReady && isVaultListening -> "Vault Live"
                                isBleReady -> "Vault Ready"
                                uiState.bleState == BleConnectionState.CONNECTING ||
                                    uiState.bleState == BleConnectionState.AUTHENTICATING -> "Linking..."
                                else -> "Vault Offline"
                            },
                            dotColor = when {
                                isBleReady && isVaultListening -> SecondMindColors.HeroCoral
                                isBleReady -> SecondMindColors.EmeraldPrivacy
                                else -> SecondMindColors.AmberHighlight
                            },
                            containerColor = when {
                                isBleReady && isVaultListening -> SecondMindColors.HeroCoralSoft
                                isBleReady -> SecondMindColors.EmeraldContainer
                                else -> SecondMindColors.AmberContainer
                            },
                            onClick = { selectedTab = 4 }
                        )
                    }
                )
                1 -> GalleryTopBar(
                    title = "Ask Sunbo",
                    centered = false,
                    trailing = {
                        StatusPill(
                            label = if (isBleReady) "Vault Gemma 4" else "Offline",
                            dotColor = if (isBleReady) SecondMindColors.EmeraldPrivacy else SecondMindColors.AmberHighlight,
                            containerColor = if (isBleReady) SecondMindColors.EmeraldContainer else SecondMindColors.AmberContainer,
                            onClick = { if (!isBleReady) onConnectNow() }
                        )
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
                3 -> GalleryTopBar(title = "Vault Transcripts")
                else -> GalleryTopBar(title = "Vault Link & Settings")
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
            if (isBleReady && isVaultListening && selectedTab != 0) {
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
                            text = "Remote Vault • ${formatHumanEnum(capState)}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF6E1A14),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        SoftPillButton(
                            text = "Pause",
                            icon = Icons.Default.Pause,
                            compact = true,
                            containerColor = SecondMindColors.CardSurface,
                            contentColor = SecondMindColors.PrimaryInk,
                            onClick = onPauseMicStandby
                        )
                    }
                }
            }

            if (uiState.pendingOutboxCount > 0) {
                Surface(
                    color = SecondMindColors.AmberContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "${uiState.pendingOutboxCount} offline edit(s) queued for Sovereign Vault",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.PrimaryInk
                        )
                        if (isBleReady) {
                            TextButton(onClick = { onSyncDeltaNow(false) }) { Text("Sync", color = SecondMindColors.CyanAccent) }
                        }
                    }
                }
            }

            uiState.lastBleError?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(err, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        IconButton(onClick = onClearBleError) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            when (selectedTab) {
                0 -> RemoteSovereignLiveTab(
                    uiState = uiState,
                    onRequestPermissions = onRequestPermissions,
                    onConnectNow = onConnectNow,
                    onSyncDeltaNow = { onSyncDeltaNow(false) },
                    onStartListening = onStartListening,
                    onPauseMicStandby = onPauseMicStandby,
                    onResumeMicStandby = onResumeMicStandby,
                    onRequestStopListening = { confirmStopRemoteMic = true },
                    onRunPendingAsr = onRunPendingAsr,
                    onToggleAudioPlayback = onToggleRemoteAudioPlayback,
                    onToggleTaskDone = { id, done ->
                        onUpdateTaskStatus(id, if (done) TaskReminderStatus.DONE else TaskReminderStatus.OPEN)
                        if (done) showUndoSnackbar("Task marked complete") { onUpdateTaskStatus(id, TaskReminderStatus.OPEN) }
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
                    onLaunchUoaiRegistration = {},
                    onOpenUoaiProvider = {},
                    onRefreshUoaiConnection = onConnectNow,
                    onClearUoaiCredentials = {},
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
                    onRetryFailedExtraction = onRetryFailedExtraction,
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
                3 -> RemoteSovereignAudioTab(
                    uiState = uiState,
                    listState = audioListState,
                    playbackProgressFlow = playbackProgressFlow,
                    onSyncNow = { onSyncDeltaNow(false) },
                    onSearchQueryChange = onSearchQueryChange,
                    onLanguageFilterChange = onLanguageFilterChange,
                    onToggleRemoteAudioPlayback = onToggleRemoteAudioPlayback,
                    onDeleteRemoteSegmentAudio = onDeleteRemoteSegmentAudio,
                    onRetrySegmentAsr = onRetrySegmentAsr,
                    onRetryAllFailedAsr = onRetryAllFailedAsr,
                    onRunPendingAsr = onRunPendingAsr,
                    onClearHighlight = { onHighlightTranscript(null) }
                )
                4 -> RemoteSovereignSettingsTab(
                    uiState = uiState,
                    onOpenAppSettings = onOpenAppSettings,
                    onConnectNow = onConnectNow,
                    onDisconnect = onDisconnect,
                    onPingVault = onPingVault,
                    onSyncDeltaNow = onSyncDeltaNow,
                    onRefreshRemoteUoai = onRefreshRemoteUoai,
                    onSetKeepBackgroundLinkAlive = onSetKeepBackgroundLinkAlive,
                    onSetRemoteVadThreshold = onSetRemoteVadThreshold,
                    onSetRemoteSilenceTimeoutMs = onSetRemoteSilenceTimeoutMs,
                    onSetRemoteMaxSegmentMs = onSetRemoteMaxSegmentMs,
                    onSetRemoteAudioSource = onSetRemoteAudioSource,
                    onSetRemoteUseStreamingAsr = onSetRemoteUseStreamingAsr,
                    onSetRemotePrivacyKillSwitch = onSetRemotePrivacyKillSwitch,
                    onSetRemoteAsrLanguage = onSetRemoteAsrLanguage,
                    onSetRemoteUoaiAsrProviderId = onSetRemoteUoaiAsrProviderId,
                    onSetRemoteUoaiAsrScript = onSetRemoteUoaiAsrScript,
                    onSetRemoteAutoTranscribe = onSetRemoteAutoTranscribe,
                    onSetRemoteAutoExtractMemory = onSetRemoteAutoExtractMemory,
                    onSetRemoteRetentionPolicy = onSetRemoteRetentionPolicy,
                    onPurgeExpiredAudio = onPurgeExpiredAudio,
                    onUnpairSovereignVault = onUnpairSovereignVault,
                    onSwitchToSecondary = onSwitchToSecondary,
                    onOpenRolePicker = onOpenRolePicker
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

    if (confirmStopRemoteMic) {
        AlertDialog(
            onDismissRequest = { confirmStopRemoteMic = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Fully stop Sovereign Vault microphone?") },
            text = {
                Text(
                    "Full Stop ends the microphone service on your Sovereign Vault. On Android 14+, you'll need to tap Start on the Sovereign phone once to re-arm.\n\nTip: Use \"Pause Mic\" instead to stop listening with instant remote Resume anytime!"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmStopRemoteMic = false
                    onStopListening()
                }) { Text("Full Stop", color = SecondMindColors.CoralAlert, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        confirmStopRemoteMic = false
                        onPauseMicStandby()
                    }) { Text("Pause Mic (Standby)", color = SecondMindColors.CyanAccent) }
                    TextButton(onClick = { confirmStopRemoteMic = false }) { Text("Cancel") }
                }
            }
        )
    }
}

@Composable
private fun RemoteSovereignLiveTab(
    uiState: RemoteSovereignUiState,
    onRequestPermissions: () -> Unit,
    onConnectNow: () -> Unit,
    onSyncDeltaNow: () -> Unit,
    onStartListening: () -> Unit,
    onPauseMicStandby: () -> Unit,
    onResumeMicStandby: () -> Unit,
    onRequestStopListening: () -> Unit,
    onRunPendingAsr: () -> Unit,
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
    val isReady = uiState.bleState == BleConnectionState.READY
    val live = uiState.liveStatus
    val capState = live?.captureStateName ?: "IDLE"
    val isListening = capState in setOf("LISTENING", "SPEECH_DETECTED", "TRAILING_SILENCE", "STARTING")
    val isStandby = capState == "PAUSED_STANDBY"
    val isPrivacyOff = capState == "PRIVACY_DISABLED"
    val ins = uiState.insights
    val openTasks = remember(uiState.tasks) { uiState.tasks.filter { it.status == TaskReminderStatus.OPEN }.take(3) }
    val recentTranscribed = remember(uiState.segmentsWithTranscripts) {
        uiState.segmentsWithTranscripts.filter { it.transcript != null }.take(4)
    }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    val greeting = when {
        hour < 12 -> "Good morning"
        hour < 17 -> "Good afternoon"
        else -> "Good evening"
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = greeting,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = SecondMindColors.PrimaryInk
                )
                Text(
                    text = "Remote Control • ${uiState.pairedDevice?.deviceName ?: "Sovereign Vault"} • ${formatDurationFriendly(ins.todaySpokenSeconds)} today",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SecondMindColors.SecondaryInk
                )
            }
        }

        if (!uiState.permissions.canUseBle) {
            item {
                MindSurfaceCard(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    borderColor = SecondMindColors.CoralAlert.copy(alpha = 0.35f)
                ) {
                    Text("Bluetooth Permission Required", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                    SoftPillButton(
                        text = "Grant Bluetooth Access",
                        compact = true,
                        containerColor = SecondMindColors.PrimaryInk,
                        contentColor = Color.White,
                        onClick = onRequestPermissions
                    )
                }
            }
        }

        // Hero Remote Sovereign Vault Capture & AI Control Card
        item {
            MindSurfaceCard(
                containerColor = SecondMindColors.CardSurface,
                borderColor = when {
                    isReady && isListening -> SecondMindColors.HeroCoral.copy(alpha = 0.5f)
                    isReady && isStandby -> SecondMindColors.CyanAccent.copy(alpha = 0.45f)
                    !isReady -> SecondMindColors.AmberHighlight.copy(alpha = 0.5f)
                    else -> SecondMindColors.HairlineBorder
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isReady && isListening -> SecondMindColors.HeroCoral
                                    isReady -> SecondMindColors.EmeraldContainer
                                    else -> SecondMindColors.AmberContainer
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isReady) Icons.Default.Mic else Icons.Default.Bluetooth,
                            contentDescription = null,
                            tint = when {
                                isReady && isListening -> Color.White
                                isReady -> SecondMindColors.EmeraldPrivacy
                                else -> SecondMindColors.AmberHighlight
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                !isReady -> "Sovereign Vault Disconnected"
                                capState == "SPEECH_DETECTED" -> "Vault Capturing Speech"
                                capState == "TRAILING_SILENCE" -> "Finishing Utterance..."
                                capState == "LISTENING" -> "Vault Listening (Silero VAD)"
                                isStandby -> "Vault Standby (Instant Resume)"
                                capState == "AUDIO_SILENCED" -> "Vault Mic Silenced"
                                isPrivacyOff -> "Vault Privacy Kill-Switch On"
                                else -> "Vault Connected & Ready"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isReady && isListening) SecondMindColors.HeroCoral else SecondMindColors.PrimaryInk
                        )
                        val battStr = live?.batteryPct?.takeIf { it >= 0 }?.let { "$it%${if (live.isCharging) " ⚡" else ""}" } ?: "--"
                        Text(
                            text = if (isReady) {
                                "${live?.uoaiStatusLabel ?: "UOAI Ready"} • Battery $battStr • Session: ${live?.sessionClipsCount ?: 0} clips"
                            } else {
                                "Browsing cached 2nd Mind offline • Auto-reconnecting when nearby"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (!isReady) {
                    SoftPillButton(
                        text = if (uiState.bleState == BleConnectionState.CONNECTING || uiState.bleState == BleConnectionState.AUTHENTICATING) {
                            "Reconnecting to Sovereign Vault..."
                        } else {
                            "Connect to Sovereign Vault"
                        },
                        icon = Icons.Default.Bluetooth,
                        containerColor = SecondMindColors.PrimaryInk,
                        contentColor = Color.White,
                        onClick = onConnectNow,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        when {
                            isListening -> {
                                SoftPillButton(
                                    text = "Pause Mic",
                                    icon = Icons.Default.Pause,
                                    containerColor = SecondMindColors.CardElevated,
                                    contentColor = SecondMindColors.PrimaryInk,
                                    onClick = onPauseMicStandby,
                                    modifier = Modifier.weight(1f)
                                )
                                SoftPillButton(
                                    text = "Stop",
                                    icon = Icons.Default.Stop,
                                    containerColor = SecondMindColors.HeroCoralSoft,
                                    contentColor = SecondMindColors.HeroCoral,
                                    onClick = onRequestStopListening,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            isStandby -> {
                                SoftPillButton(
                                    text = "Resume Mic",
                                    icon = Icons.Default.Mic,
                                    containerColor = SecondMindColors.HeroCoral,
                                    contentColor = Color.White,
                                    onClick = onResumeMicStandby,
                                    modifier = Modifier.weight(1f)
                                )
                                SoftPillButton(
                                    text = "Full Stop",
                                    icon = Icons.Default.Stop,
                                    containerColor = SecondMindColors.HeroCoralSoft,
                                    contentColor = SecondMindColors.HeroCoral,
                                    onClick = onRequestStopListening,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            else -> {
                                SoftPillButton(
                                    text = "Start Listening & Processing",
                                    icon = Icons.Default.Mic,
                                    enabled = !isPrivacyOff,
                                    containerColor = SecondMindColors.HeroCoral,
                                    contentColor = Color.White,
                                    onClick = onStartListening,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }

        // Live Streaming Caption / Simultaneous UOAI Pipeline Card
        val liveCaptionText = uiState.liveCaption?.text.orEmpty()
        if (isReady && (live?.isTranscribing == true || live?.isExtracting == true || liveCaptionText.isNotBlank() || (live?.queuedCount ?: 0) > 0)) {
            item {
                MindSurfaceCard(
                    containerColor = SecondMindColors.BlueSoftContainer,
                    borderColor = SecondMindColors.CyanAccent.copy(alpha = 0.35f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when {
                                live?.isTranscribing == true -> "Vault Transcribing #${live.activeSegmentSequence ?: "-"}..."
                                live?.isExtracting == true -> "Vault Extracting Memories (Gemma 4)..."
                                else -> "Vault Queue (${live?.queuedCount ?: 0} pending)"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = SecondMindColors.CyanAccent
                        )
                        if ((live?.queuedCount ?: 0) > 0 && live?.isTranscribing != true) {
                            TextButton(onClick = onRunPendingAsr) {
                                Text("Run Now", color = SecondMindColors.CyanAccent)
                            }
                        }
                    }
                    if (live?.isTranscribing == true || live?.isExtracting == true) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = SecondMindColors.CyanAccent,
                            trackColor = Color.White
                        )
                    }
                    if (liveCaptionText.isNotBlank()) {
                        Text(
                            text = "\"$liveCaptionText\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SecondMindColors.PrimaryInk
                        )
                    }
                    live?.pipelineBackoffMessage?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.AmberHighlight)
                    }
                }
            }
        }

        // Compact Vault Sync Status Pill Row
        item {
            MindSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (isReady) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                        contentDescription = null,
                        tint = if (isReady) SecondMindColors.EmeraldPrivacy else SecondMindColors.MutedText,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (uiState.syncStatus.isSyncing) {
                                "Syncing 2nd Mind from Sovereign Vault..."
                            } else {
                                "Vault Rev #${uiState.syncStatus.lastSyncedRevision} • ${uiState.syncStatus.lastTransportLabel ?: "Cached"}"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = SecondMindColors.PrimaryInk
                        )
                        Text(
                            text = "All ASR & Gemma 4 AI runs strictly on Sovereign Vault",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText
                        )
                    }
                    SoftPillButton(
                        text = if (uiState.syncStatus.isSyncing) "Syncing" else "Sync",
                        icon = Icons.Default.Sync,
                        compact = true,
                        enabled = isReady && !uiState.syncStatus.isSyncing,
                        onClick = onSyncDeltaNow
                    )
                }
            }
        }

        // 4 Metric Tiles
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile(value = "${uiState.totalClipsCount}", label = "Clips", accent = SecondMindColors.CyanAccent, onClick = onOpenAudio, modifier = Modifier.weight(1f))
                MetricTile(value = "${uiState.memories.size}", label = "Memories", accent = SecondMindColors.HeroCoral, onClick = onOpenVault, modifier = Modifier.weight(1f))
                MetricTile(value = "${ins.openTasksCount}", label = "Tasks", accent = SecondMindColors.AmberHighlight, onClick = onOpenTasks, modifier = Modifier.weight(1f))
                MetricTile(value = "${ins.captureStreakDays}d", label = "Streak", accent = SecondMindColors.EmeraldPrivacy, onClick = onOpenInsights, modifier = Modifier.weight(1f))
            }
        }

        // Quick Action Row
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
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
                SoftPillButton(
                    text = "Vault Link",
                    icon = Icons.Default.Settings,
                    compact = true,
                    containerColor = SecondMindColors.CardSurface,
                    onClick = onOpenSettings
                )
            }
        }

        // Live Recent Transcripts
        if (recentTranscribed.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GallerySectionLabel("Recent Vault transcripts")
                    TextButton(onClick = onOpenAudio) {
                        Text("All (${uiState.totalClipsCount})", color = SecondMindColors.CyanAccent)
                    }
                }
            }
            items(recentTranscribed, key = { it.segment.segmentId }) { item ->
                val seg = item.segment
                val tr = item.transcript ?: return@items
                val isPlaying = uiState.playingSegmentId == seg.segmentId
                MindSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "#${seg.sequenceNumber} • ${timeFmt.format(Date(seg.startTimestampMs))} • ${"%.1f".format(seg.durationMs / 1000.0)}s",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = SecondMindColors.CyanAccent
                        )
                        if (!seg.audioDeleted) {
                            TextButton(
                                onClick = { onToggleAudioPlayback(seg) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    if (isPlaying) "Stop" else if (uiState.fetchingAudioSegmentId == seg.segmentId) "Fetching..." else "Play",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SecondMindColors.HeroCoral
                                )
                            }
                        }
                    }
                    Text(
                        tr.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = SecondMindColors.PrimaryInk,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${tr.asrProvider} • ${tr.language.uppercase()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.MutedText
                    )
                }
            }
        }

        // Focus Tasks
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GallerySectionLabel("Focus tasks")
                TextButton(onClick = onOpenTasks) {
                    Text("All (${ins.openTasksCount})", color = SecondMindColors.CyanAccent)
                }
            }
        }
        if (openTasks.isEmpty()) {
            item {
                MindSurfaceCard {
                    Text(
                        "No open tasks yet. Spoken commitments captured on Sovereign Vault appear here automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                }
            }
        } else {
            items(openTasks, key = { it.taskId }) { task ->
                MindSurfaceCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Checkbox(
                            checked = task.status == TaskReminderStatus.DONE,
                            onCheckedChange = { checked -> onToggleTaskDone(task.taskId, checked) }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(task.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                            task.dueLabel?.let {
                                Text(it, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteSovereignAudioTab(
    uiState: RemoteSovereignUiState,
    listState: LazyListState,
    playbackProgressFlow: StateFlow<Float>,
    onSyncNow: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onLanguageFilterChange: (String) -> Unit,
    onToggleRemoteAudioPlayback: (SyncedSegmentEntity) -> Unit,
    onDeleteRemoteSegmentAudio: (SyncedSegmentEntity) -> Unit,
    onRetrySegmentAsr: (String) -> Unit,
    onRetryAllFailedAsr: () -> Unit,
    onRunPendingAsr: () -> Unit,
    onClearHighlight: () -> Unit
) {
    val isReady = uiState.bleState == BleConnectionState.READY
    val formatter = remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()) }
    val chipColors = galleryFilterChipColors(onWhiteCard = false)
    var pendingDeleteAudio by remember { mutableStateOf<SyncedSegmentEntity?>(null) }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            MindSurfaceCard(containerColor = SecondMindColors.BlueSoftContainer, borderColor = SecondMindColors.CyanAccent.copy(alpha = 0.25f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Zero-Bloat Remote Transcripts", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                        Text(
                            "Raw encrypted WAV files stay on your Sovereign Vault. Tap Play on any clip to stream it on-demand over encrypted Bluetooth L2CAP.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                    SoftPillButton(
                        text = "Sync",
                        icon = Icons.Default.Sync,
                        compact = true,
                        enabled = isReady && !uiState.syncStatus.isSyncing,
                        onClick = onSyncNow
                    )
                }
            }
        }

        item {
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = galleryTextFieldColors(containerColor = SecondMindColors.CardSurface),
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = SecondMindColors.MutedText) },
                placeholder = { Text("Search mirrored transcripts or clip #...") },
                singleLine = true
            )
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "ALL" to "All (${uiState.totalClipsCount})",
                    "PENDING" to "Pending (${uiState.pendingAsrCount})",
                    "FAILED" to "Failed (${uiState.failedAsrCount})",
                    "EN" to "English",
                    "HI" to "Hindi",
                    "AUDIO_ONLY" to "Has Audio"
                ).forEach { (key, label) ->
                    FilterChip(
                        selected = uiState.languageFilter == key,
                        onClick = { onLanguageFilterChange(key) },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(label) }
                    )
                }
            }
        }

        if (isReady && (uiState.pendingAsrCount > 0 || uiState.failedAsrCount > 0)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (uiState.pendingAsrCount > 0) {
                        SoftPillButton(
                            text = "Run Pending ASR (${uiState.pendingAsrCount})",
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = onRunPendingAsr
                        )
                    }
                    if (uiState.failedAsrCount > 0) {
                        SoftPillButton(
                            text = "Retry Failed (${uiState.failedAsrCount})",
                            compact = true,
                            containerColor = SecondMindColors.HeroCoralSoft,
                            contentColor = SecondMindColors.HeroCoral,
                            onClick = onRetryAllFailedAsr
                        )
                    }
                }
            }
        }

        if (uiState.highlightedTranscriptId != null) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Showing cited transcript source", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.CyanAccent, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClearHighlight) { Text("Clear") }
                }
            }
        }

        if (uiState.segmentsWithTranscripts.isEmpty()) {
            item {
                MindSurfaceCard {
                    Text(
                        "No transcripts mirrored yet. Start listening on your Sovereign Vault and tap Sync.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                }
            }
        } else {
            val ordered = if (uiState.highlightedTranscriptId != null) {
                uiState.segmentsWithTranscripts.sortedByDescending { it.transcript?.transcriptId == uiState.highlightedTranscriptId }
            } else uiState.segmentsWithTranscripts

            items(ordered, key = { it.segment.segmentId }) { item ->
                val seg = item.segment
                val tr = item.transcript
                val isPlaying = uiState.playingSegmentId == seg.segmentId
                val isFetching = uiState.fetchingAudioSegmentId == seg.segmentId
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
                                "#${seg.sequenceNumber} • ${"%.1f".format(seg.durationMs / 1000.0)}s",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.CyanAccent
                            )
                            Text(
                                formatter.format(Date(seg.startTimestampMs)),
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText
                            )
                        }
                        StatusPill(
                            label = if (seg.audioDeleted) "Pruned" else formatStorageBytes(seg.wavSizeBytes),
                            dotColor = if (seg.audioDeleted) SecondMindColors.MutedText else SecondMindColors.EmeraldPrivacy,
                            containerColor = SecondMindColors.CardElevated
                        )
                    }

                    if (tr != null) {
                        SelectionContainer {
                            Text(tr.text, style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                        }
                        Text(
                            "Vault ASR: ${tr.asrProvider} • ${tr.language.uppercase()} • Memory: ${formatHumanEnum(tr.memoryExtractionStatus.name)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText
                        )
                    } else {
                        Text(
                            text = when (seg.asrStatus) {
                                AsrProcessingStatus.PENDING -> "Queued on Sovereign Vault for UOAI ASR..."
                                AsrProcessingStatus.PROCESSING -> "Transcribing on Sovereign Vault..."
                                AsrProcessingStatus.FAILED -> "Vault ASR Failed: ${seg.asrError ?: "Unknown"}"
                                AsrProcessingStatus.COMPLETED -> "No transcript text"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (seg.asrStatus == AsrProcessingStatus.FAILED) SecondMindColors.CoralAlert else SecondMindColors.SecondaryInk
                        )
                    }

                    if (isFetching) {
                        Text("Fetching audio over encrypted L2CAP (${(uiState.fetchingAudioProgress * 100).toInt()}%)...", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent)
                        LinearProgressIndicator(
                            progress = { uiState.fetchingAudioProgress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = SecondMindColors.CyanAccent
                        )
                    } else if (isPlaying) {
                        val prog by playbackProgressFlow.collectAsStateWithLifecycle()
                        LinearProgressIndicator(
                            progress = { prog.coerceIn(0f, 1f) },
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SoftPillButton(
                                text = when {
                                    isPlaying -> "Stop"
                                    isFetching -> "Fetching..."
                                    else -> "Play (On-Demand)"
                                },
                                icon = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                compact = true,
                                enabled = !isFetching,
                                containerColor = if (isPlaying) SecondMindColors.HeroCoralSoft else SecondMindColors.CardElevated,
                                contentColor = if (isPlaying) SecondMindColors.HeroCoral else SecondMindColors.PrimaryInk,
                                onClick = { onToggleRemoteAudioPlayback(seg) }
                            )
                            if (isReady) {
                                TextButton(onClick = { onRetrySegmentAsr(seg.segmentId) }) {
                                    Text(if (tr == null) "Transcribe" else "Re-ASR", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent)
                                }
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { pendingDeleteAudio = seg }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete remote audio", tint = SecondMindColors.CoralAlert, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteAudio?.let { seg ->
        AlertDialog(
            onDismissRequest = { pendingDeleteAudio = null },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Delete raw audio #${seg.sequenceNumber} on Sovereign Vault?") },
            text = { Text("Deletes the encrypted WAV on your Sovereign Vault device while keeping your transcript and extracted memories intact.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteAudio = null
                    onDeleteRemoteSegmentAudio(seg)
                }) { Text("Delete Audio", color = SecondMindColors.CoralAlert) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAudio = null }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RemoteSovereignSettingsTab(
    uiState: RemoteSovereignUiState,
    onOpenAppSettings: () -> Unit,
    onConnectNow: () -> Unit,
    onDisconnect: () -> Unit,
    onPingVault: () -> Unit,
    onSyncDeltaNow: (Boolean) -> Unit,
    onRefreshRemoteUoai: () -> Unit,
    onSetKeepBackgroundLinkAlive: (Boolean) -> Unit,
    onSetRemoteVadThreshold: (Float) -> Unit,
    onSetRemoteSilenceTimeoutMs: (Int) -> Unit,
    onSetRemoteMaxSegmentMs: (Int) -> Unit,
    onSetRemoteAudioSource: (AudioSourcePreset) -> Unit,
    onSetRemoteUseStreamingAsr: (Boolean) -> Unit,
    onSetRemotePrivacyKillSwitch: (Boolean) -> Unit,
    onSetRemoteAsrLanguage: (AsrLanguageMode) -> Unit,
    onSetRemoteUoaiAsrProviderId: (String) -> Unit,
    onSetRemoteUoaiAsrScript: (UoaiAsrScript) -> Unit,
    onSetRemoteAutoTranscribe: (Boolean) -> Unit,
    onSetRemoteAutoExtractMemory: (Boolean) -> Unit,
    onSetRemoteRetentionPolicy: (AudioRetentionPolicy) -> Unit,
    onPurgeExpiredAudio: () -> Unit,
    onUnpairSovereignVault: () -> Unit,
    onSwitchToSecondary: () -> Unit,
    onOpenRolePicker: () -> Unit
) {
    val isReady = uiState.bleState == BleConnectionState.READY
    val live = uiState.liveStatus
    val cardChipColors = galleryFilterChipColors(onWhiteCard = true)
    var confirmUnpair by remember { mutableStateOf(false) }
    var confirmSwitchRole by remember { mutableStateOf(false) }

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
                Text("Remote Sovereign Vault Control", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.EmeraldPrivacy)
            }
            Text(
                "Connected over end-to-end ECDH P-256 + AES-256-GCM Bluetooth. All audio recording, Silero VAD, UOAI Gemma 4 ASR, and Ask Sunbo inference run exclusively on your paired Sovereign Vault device.",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.PrimaryInk
            )
        }

        // Bluetooth Link & Health Card
        GallerySectionLabel("Paired Sovereign Vault")
        MindSurfaceCard {
            StarEyebrowBadge(label = "Encrypted BLE GATT + L2CAP CoC")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        uiState.pairedDevice?.deviceName ?: "Sovereign Vault",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        "Addr: ${uiState.pairedDevice?.bleAddress ?: "--"} • State: ${formatHumanEnum(uiState.bleState.name)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.MutedText
                    )
                }
                StatusPill(
                    label = if (isReady) "Linked" else formatHumanEnum(uiState.bleState.name),
                    dotColor = if (isReady) SecondMindColors.EmeraldPrivacy else SecondMindColors.AmberHighlight,
                    containerColor = if (isReady) SecondMindColors.EmeraldContainer else SecondMindColors.AmberContainer
                )
            }

            live?.let { st ->
                val freeMb = st.freeStorageBytes / (1024L * 1024L)
                val totalMb = st.totalStorageBytes / (1024L * 1024L)
                Text(
                    "UOAI: ${st.uoaiStatusLabel} • Battery: ${if (st.batteryPct >= 0) "${st.batteryPct}%" else "--"} • Free Storage: ${if (totalMb > 0) "$freeMb / $totalMb MB" else "--"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondMindColors.SecondaryInk
                )
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!isReady) {
                    SoftPillButton(
                        text = "Connect",
                        icon = Icons.Default.Bluetooth,
                        compact = true,
                        containerColor = SecondMindColors.PrimaryInk,
                        contentColor = Color.White,
                        onClick = onConnectNow
                    )
                } else {
                    SoftPillButton(text = "Sync Now", icon = Icons.Default.Sync, compact = true, onClick = { onSyncDeltaNow(false) })
                    SoftPillButton(text = "Full Resync", icon = Icons.Default.Refresh, compact = true, onClick = { onSyncDeltaNow(true) })
                    SoftPillButton(text = "Ping", compact = true, onClick = onPingVault)
                    SoftPillButton(text = "Disconnect", compact = true, onClick = onDisconnect)
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Keep Background Vault Link Alive", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                    Text("Runs 35s watchdog & live sync in background even when minimized.", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                }
                Switch(checked = uiState.keepBackgroundLinkAlive, onCheckedChange = onSetKeepBackgroundLinkAlive)
            }

            SoftPillButton(
                text = "Unpair Sovereign Vault (Return to Standard Primary)",
                compact = true,
                containerColor = SecondMindColors.HeroCoralSoft,
                contentColor = SecondMindColors.CoralAlert,
                onClick = { confirmUnpair = true },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Remote Vault AI & Capture Controls (only interactive when connected)
        if (live != null) {
            GallerySectionLabel("Remote Sovereign Vault AI & Mic Settings")
            MindSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("UOAI Transcription Engine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                    TextButton(enabled = isReady, onClick = onRefreshRemoteUoai) {
                        Text("Refresh UOAI", color = SecondMindColors.CyanAccent)
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        UoaiConstants.AUDIO_PROVIDER_GEMMA4 to "Gemma 4",
                        UoaiConstants.AUDIO_PROVIDER_AUTO to "Auto",
                        UoaiConstants.AUDIO_PROVIDER_WHISPER to "Whisper",
                        UoaiConstants.AUDIO_PROVIDER_CACTUS to "Cactus"
                    ).forEach { (id, label) ->
                        FilterChip(
                            selected = live.uoaiAsrProviderId.equals(id, ignoreCase = true),
                            onClick = { if (isReady) onSetRemoteUoaiAsrProviderId(id) },
                            enabled = isReady,
                            colors = cardChipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text(label) }
                        )
                    }
                }

                Text("Language Mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AsrLanguageMode.entries.forEach { mode ->
                        FilterChip(
                            selected = live.asrLanguageName == mode.name,
                            onClick = { if (isReady) onSetRemoteAsrLanguage(mode) },
                            enabled = isReady,
                            colors = cardChipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text(mode.displayName) }
                        )
                    }
                }

                Text("Hinglish Script Output", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    UoaiAsrScript.entries.forEach { sc ->
                        FilterChip(
                            selected = live.uoaiAsrScriptName == sc.name,
                            onClick = { if (isReady) onSetRemoteUoaiAsrScript(sc) },
                            enabled = isReady,
                            colors = cardChipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text(sc.displayName) }
                        )
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Live Streaming Captions (SSE)", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = live.useStreamingAsr, enabled = isReady, onCheckedChange = onSetRemoteUseStreamingAsr)
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Auto-Transcribe on Vault", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = live.autoTranscribe, enabled = isReady, onCheckedChange = onSetRemoteAutoTranscribe)
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Auto-Extract 2nd Mind Memories", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = live.autoExtractMemory, enabled = isReady, onCheckedChange = onSetRemoteAutoExtractMemory)
                }

                HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

                var draftVad by remember(live.vadThreshold) { mutableFloatStateOf(live.vadThreshold) }
                Text("Vault Silero VAD Threshold: ${"%.2f".format(draftVad)}", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)
                Slider(
                    value = draftVad,
                    onValueChange = { draftVad = it },
                    onValueChangeFinished = { if (isReady) onSetRemoteVadThreshold(draftVad) },
                    valueRange = 0.20f..0.85f,
                    enabled = isReady
                )

                var draftSil by remember(live.silenceTimeoutMs) { mutableFloatStateOf(live.silenceTimeoutMs.toFloat()) }
                Text("Vault Silence Timeout: ${draftSil.toInt()} ms", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)
                Slider(
                    value = draftSil,
                    onValueChange = { draftSil = it },
                    onValueChangeFinished = { if (isReady) onSetRemoteSilenceTimeoutMs(draftSil.toInt()) },
                    valueRange = 800f..3_500f,
                    enabled = isReady
                )

                var draftMax by remember(live.maxSegmentDurationMs) { mutableFloatStateOf(live.maxSegmentDurationMs / 1_000f) }
                Text("Vault Max Clip Length: ${draftMax.toInt()}s", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)
                Slider(
                    value = draftMax,
                    onValueChange = { draftMax = it },
                    onValueChangeFinished = { if (isReady) onSetRemoteMaxSegmentMs(draftMax.toInt() * 1_000) },
                    valueRange = 15f..60f,
                    enabled = isReady
                )

                Text("Vault Mic Audio Source", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AudioSourcePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = live.audioSourceName == preset.name,
                            onClick = { if (isReady) onSetRemoteAudioSource(preset) },
                            enabled = isReady,
                            colors = cardChipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text(formatHumanEnum(preset.name)) }
                        )
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Vault Privacy Kill-Switch", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.CoralAlert, fontWeight = FontWeight.SemiBold)
                        Text("Immediately halts & locks microphone capture on Sovereign Vault.", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                    }
                    Switch(checked = live.privacyKillSwitch, enabled = isReady, onCheckedChange = onSetRemotePrivacyKillSwitch)
                }
            }

            val remotePolicy = runCatching { AudioRetentionPolicy.valueOf(live.audioRetentionPolicyName) }
                .getOrDefault(AudioRetentionPolicy.DAYS_3)
            AudioRetentionBarCard(
                policy = remotePolicy,
                activeAudioChunkCount = live.activeAudioChunkCount,
                activeAudioBytes = live.activeAudioBytes,
                onSelectPolicy = { if (isReady) onSetRemoteRetentionPolicy(it) },
                onPurgeExpiredNow = { if (isReady) onPurgeExpiredAudio() },
                compact = false
            )
        }

        MindSurfaceCard {
            Text("Device Role", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
            Text("Primary phone currently linked in Remote Sovereign Control mode.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftPillButton(text = "Switch Role", onClick = { confirmSwitchRole = true }, modifier = Modifier.weight(1f))
                SoftPillButton(text = "App Settings", onClick = onOpenAppSettings, modifier = Modifier.weight(1f))
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    if (confirmUnpair) {
        AlertDialog(
            onDismissRequest = { confirmUnpair = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Unpair Sovereign Vault?") },
            text = { Text("Clears Bluetooth pairing keys and the local mirror cache on this phone, restoring standard Primary Mode. All data on your Sovereign Vault phone stays untouched.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnpair = false
                    onUnpairSovereignVault()
                }) { Text("Unpair", color = SecondMindColors.CoralAlert) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnpair = false }) { Text("Cancel") }
            }
        )
    }

    if (confirmSwitchRole) {
        AlertDialog(
            onDismissRequest = { confirmSwitchRole = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Change Device Role?") },
            text = { Text("Active Bluetooth sync will pause cleanly. Your paired link and cached data remain preserved.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmSwitchRole = false
                    onSwitchToSecondary()
                }) { Text("Switch to Secondary", color = SecondMindColors.CyanAccent) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        confirmSwitchRole = false
                        onOpenRolePicker()
                    }) { Text("All Roles", color = SecondMindColors.EmeraldPrivacy) }
                    TextButton(onClick = { confirmSwitchRole = false }) { Text("Cancel") }
                }
            }
        )
    }
}
