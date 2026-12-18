package com.personalai.primary.sovereign

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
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
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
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
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.ai.models.LocalModelScanner
import com.personalai.primary.ai.models.ModelCategory as AiModelCategory
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.audio.AudioRetentionPolicy
import com.personalai.primary.audio.ExportedAudioResult
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.prefs.DeviceTierOverride
import com.personalai.primary.memory.LlmProviderType
import com.personalai.primary.ui.MemoryVaultFilter
import com.personalai.primary.ui.screens.AskAiTab
import com.personalai.primary.ui.screens.AudioRetentionBarCard
import com.personalai.primary.ui.screens.GallerySectionLabel
import com.personalai.primary.ui.screens.GalleryTopBar
import com.personalai.primary.ui.screens.JournalHubScreen
import com.personalai.primary.ui.screens.LocalAiRuntimeStatusCard
import com.personalai.primary.ui.screens.MemoryHubTab
import com.personalai.primary.ui.screens.MetricTile
import com.personalai.primary.ui.screens.MindSurfaceCard
import com.personalai.primary.ui.screens.QuickCaptureThoughtDialog
import com.personalai.primary.ui.screens.SelectableOptionCard
import com.personalai.primary.ui.screens.SoftPillButton
import com.personalai.primary.ui.screens.StarEyebrowBadge
import com.personalai.primary.ui.screens.StatusPill
import com.personalai.primary.ui.screens.formatDurationFriendly
import com.personalai.primary.ui.screens.formatHumanEnum
import com.personalai.primary.ui.screens.formatStorageBytes
import com.personalai.primary.ui.screens.galleryFilterChipColors
import com.personalai.primary.ui.screens.galleryTextFieldColors
import android.os.PowerManager
import androidx.fragment.app.FragmentActivity
import androidx.compose.ui.platform.LocalContext
import com.personalai.primary.security.BiometricAppLockManager
import com.personalai.primary.ai.runtime.AiRuntimeInstallState
import com.personalai.primary.ui.components.AiRuntimePackCard
import com.personalai.primary.ui.theme.SecondMindColors
import com.personalai.primary.ui.theme.SovereignApplianceTheme
import com.personalai.primary.ui.theme.SovereignDarkColors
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
    onSelectCaptureMode: (CaptureMode) -> Unit = {},
    onStartListeningWithMode: (CaptureMode, String, String, String, Boolean) -> Unit = { _, _, _, _, _ -> onStartListening() },
    onSwitchCaptureMode: (CaptureMode, String, String, String, Boolean) -> Unit = { _, _, _, _, _ -> },
    onArmPendingCapture: () -> Unit = onStartListening,
    onDismissCompletedMeeting: () -> Unit = {},
    onOpenMeetingDetail: (String) -> Unit = {},
    onOpenJournalHub: () -> Unit = {},
    onOpenJournalDetail: (String) -> Unit = {},
    onOpenVoiceProfiles: () -> Unit = {},
    onOpenExecutiveDirectory: () -> Unit = {},
    onOpenExecutiveHub: (Int) -> Unit = {},
    onOpenDailyBriefing: () -> Unit = {},
    onOpenPrivacySecurity: () -> Unit = {},
    externalAskPrefill: String? = null,
    onConsumeExternalAskPrefill: () -> Unit = {},
    onPauseStandby: () -> Unit,
    onResumeStandby: () -> Unit,
    onStopListening: () -> Unit,
    onClearCaptureError: () -> Unit,
    onRefreshLocalAiRuntime: () -> Unit,
    onReleaseTransientAiModels: () -> Unit,
    onRunNightDeepBriefNow: () -> Unit,
    onOpenModelManager: () -> Unit,
    onOpenBenchmarkLab: () -> Unit,
    onRunPendingAsrNow: () -> Unit,
    onRetrySegmentAsr: (String) -> Unit,
    onRetryAllFailedAsr: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onLanguageFilterChange: (String) -> Unit,
    onModeFilterChange: (String) -> Unit = {},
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
    onSetAsrBackendId: (AsrBackendId) -> Unit,
    onSetAsrLanguage: (AsrLanguageMode) -> Unit,
    onSetAsrScriptMode: (AsrScriptMode) -> Unit,
    onSetPreferredLlmModelId: (String) -> Unit,
    onSetEmbeddingBackendId: (EmbeddingBackendId) -> Unit,
    onSetDeviceTierOverride: (DeviceTierOverride) -> Unit,
    onSetEnableMtp: (Boolean) -> Unit,
    onSetEodThinkingBudget: (Int) -> Unit,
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
    onUnpairRemotePrimary: () -> Unit = {},
    onBookmarkActiveMoment: () -> Unit = {},
    onInstallAiRuntime: () -> Unit = {},
    onCancelAiRuntimeInstall: () -> Unit = {},
    onConfirmAiRuntimeInstall: (android.app.Activity?, androidx.activity.result.ActivityResultLauncher<androidx.activity.result.IntentSenderRequest>) -> Unit = { _, _ -> }
) {
    SovereignApplianceTheme {
        var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Appliance Dashboard, 1 = Settings, 2 = Emergency Read-Only Vault
        var emergencyUnlocked by remember { mutableStateOf(false) }
        var emergencyError by remember { mutableStateOf<String?>(null) }
        var confirmStopCapture by remember { mutableStateOf(false) }
        var confirmPanicWipe by remember { mutableStateOf(false) }

        val context = LocalContext.current
        val activity = context as? FragmentActivity
        val audioListState = rememberLazyListState()
        val snackbarHostState = remember { SnackbarHostState() }

        BackHandler(enabled = selectedTab != 0) {
            selectedTab = 0
            emergencyUnlocked = false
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

        val triggerEmergencyUnlock = {
            if (activity == null) {
                emergencyUnlocked = true
            } else {
                emergencyError = null
                BiometricAppLockManager.authenticate(
                    activity = activity,
                    onSuccess = {
                        emergencyUnlocked = true
                        emergencyError = null
                        selectedTab = 2
                    },
                    onError = { msg -> emergencyError = msg }
                )
            }
        }

        Scaffold(
            containerColor = SovereignDarkColors.Obsidian,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                Surface(color = SovereignDarkColors.Surface) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (selectedTab != 0) {
                                IconButton(
                                    onClick = {
                                        selectedTab = 0
                                        emergencyUnlocked = false
                                    },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back",
                                        tint = SovereignDarkColors.Ink
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(SovereignDarkColors.EncryptedGreenBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Shield,
                                        contentDescription = null,
                                        tint = SovereignDarkColors.EncryptedGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = when (selectedTab) {
                                        1 -> "Vault Appliance Settings"
                                        2 -> "Emergency Read-Only Vault"
                                        else -> "Sovereign Vault"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = SovereignDarkColors.Ink
                                )
                                Text(
                                    text = "AIR-GAPPED · NO SIM / NO WI-FI",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SovereignDarkColors.EncryptedGreen
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            val bleHost = uiState.bleHostState
                            val bleReady = bleHost.bleState == BleConnectionState.READY
                            val pillLabel = when {
                                bleReady -> "BLE Sync"
                                bleHost.isAdvertising -> "Advertising"
                                !bleHost.lastHostError.isNullOrBlank() -> "BLE Off"
                                else -> "Standby"
                            }
                            val pillDot = when {
                                bleReady -> SovereignDarkColors.EncryptedGreen
                                bleHost.isAdvertising -> SovereignDarkColors.ThermalAmber
                                !bleHost.lastHostError.isNullOrBlank() -> SovereignDarkColors.AlertRed
                                else -> SovereignDarkColors.ThermalAmber
                            }
                            val pillBg = when {
                                bleReady -> SovereignDarkColors.EncryptedGreenBg
                                bleHost.isAdvertising -> SovereignDarkColors.ThermalAmberBg
                                !bleHost.lastHostError.isNullOrBlank() -> SovereignDarkColors.AlertRedBg
                                else -> SovereignDarkColors.ThermalAmberBg
                            }
                            StatusPill(
                                label = pillLabel,
                                dotColor = pillDot,
                                containerColor = pillBg
                            )
                            IconButton(
                                onClick = {
                                    if (selectedTab == 2) {
                                        selectedTab = 0
                                        emergencyUnlocked = false
                                    } else {
                                        triggerEmergencyUnlock()
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Default.Lock,
                                    contentDescription = "Emergency Read-Only Vault",
                                    tint = if (selectedTab == 2) SovereignDarkColors.EncryptedGreen else SovereignDarkColors.Muted
                                )
                            }
                            IconButton(
                                onClick = { selectedTab = if (selectedTab == 1) 0 else 1 }
                            ) {
                                Icon(
                                    Icons.Default.Settings,
                                    contentDescription = "Settings",
                                    tint = if (selectedTab == 1) SovereignDarkColors.InfoBlue else SovereignDarkColors.Ink
                                )
                            }
                        }
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                uiState.blePairingState.pendingPairing?.let { pending ->
                    Surface(
                        color = SovereignDarkColors.InfoBlueBg,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, SovereignDarkColors.InfoBlue),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Companion Pairing Request · ${pending.clientDeviceName}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = SovereignDarkColors.Ink
                            )
                            Text(
                                pending.sasCode,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = SovereignDarkColors.InfoBlue
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SoftPillButton(
                                    text = "Approve",
                                    compact = true,
                                    containerColor = SovereignDarkColors.EncryptedGreen,
                                    contentColor = Color.Black,
                                    onClick = onApproveBlePairing
                                )
                                SoftPillButton(
                                    text = "Reject",
                                    compact = true,
                                    containerColor = SovereignDarkColors.AlertRedBg,
                                    contentColor = SovereignDarkColors.AlertRed,
                                    onClick = onRejectBlePairing
                                )
                            }
                        }
                    }
                }

                emergencyError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = SovereignDarkColors.AlertRed,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                when (selectedTab) {
                    0 -> SovereignApplianceDashboard(
                        uiState = uiState,
                        liveMeterFlow = liveMeterFlow,
                        onRequestPermissions = onRequestPermissions,
                        onOpenModelManager = onOpenModelManager,
                        onInstallAiRuntime = onInstallAiRuntime,
                        onCancelAiRuntimeInstall = onCancelAiRuntimeInstall,
                        onConfirmAiRuntimeInstall = onConfirmAiRuntimeInstall,
                        onStartListening = onStartListening,
                        onPauseStandby = onPauseStandby,
                        onResumeStandby = onResumeStandby,
                        onRequestStopListening = { confirmStopCapture = true },
                        onBookmarkActiveMoment = onBookmarkActiveMoment,
                        onRunPendingAsrNow = onRunPendingAsrNow,
                        onRetryAllFailedAsr = onRetryAllFailedAsr,
                        onPurgeExpiredAudioNow = onPurgeExpiredAudioNow,
                        onSetPrivacyKillSwitch = onSetPrivacyKillSwitch,
                        onOpenEmergencyVault = triggerEmergencyUnlock,
                        onRequestPanicWipe = { confirmPanicWipe = true },
                        onOpenSettings = { selectedTab = 1 }
                    )
                    2 -> {
                        if (emergencyUnlocked) {
                            EmergencyReadOnlyVaultView(
                                uiState = uiState,
                                listState = audioListState,
                                playbackProgressFlow = playbackProgressFlow,
                                onOpenMeetingDetail = onOpenMeetingDetail,
                                onOpenJournalDetail = onOpenJournalDetail,
                                onSearchQueryChange = onSearchQueryChange,
                                onLanguageFilterChange = onLanguageFilterChange,
                                onModeFilterChange = onModeFilterChange,
                                onToggleAudioPlayback = onToggleAudioPlayback,
                                onDownloadSpecificChunk = onDownloadSpecificChunk,
                                onDeleteSpecificChunkAudio = onDeleteSpecificChunkAudio,
                                onSetAudioRetentionPolicy = onSetAudioRetentionPolicy,
                                onPurgeExpiredAudioNow = onPurgeExpiredAudioNow,
                                onRetrySegmentAsr = onRetrySegmentAsr,
                                onRetryAllFailedAsr = onRetryAllFailedAsr,
                                onRunPendingAsrNow = onRunPendingAsrNow,
                                onClearHighlight = { onHighlightTranscript(null) },
                                onOpenSettings = { selectedTab = 1 }
                            )
                        } else {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                SoftPillButton(
                                    text = "Unlock Emergency Read-Only Vault",
                                    icon = Icons.Default.Lock,
                                    containerColor = SovereignDarkColors.Card,
                                    contentColor = SovereignDarkColors.Ink,
                                    onClick = triggerEmergencyUnlock
                                )
                            }
                        }
                    }
                    else -> SovereignSettingsTab(
                        uiState = uiState,
                        onOpenBatterySettings = onOpenBatterySettings,
                        onOpenAppSettings = onOpenAppSettings,
                        onRefreshLocalAiRuntime = onRefreshLocalAiRuntime,
                        onReleaseTransientAiModels = onReleaseTransientAiModels,
                        onRunNightDeepBriefNow = onRunNightDeepBriefNow,
                        onOpenModelManager = onOpenModelManager,
                        onOpenBenchmarkLab = onOpenBenchmarkLab,
                        onOpenVoiceProfiles = onOpenVoiceProfiles,
                        onOpenExecutiveDirectory = onOpenExecutiveDirectory,
                        onOpenPrivacySecurity = onOpenPrivacySecurity,
                        onSetVadThreshold = onSetVadThreshold,
                        onSetSilenceTimeoutMs = onSetSilenceTimeoutMs,
                        onSetMaxSegmentDurationMs = onSetMaxSegmentDurationMs,
                        onSetAudioSource = onSetAudioSource,
                        onSetUseStreamingAsr = onSetUseStreamingAsr,
                        onSetPrivacyKillSwitch = onSetPrivacyKillSwitch,
                        onSetAsrBackendId = onSetAsrBackendId,
                        onSetAsrLanguage = onSetAsrLanguage,
                        onSetAsrScriptMode = onSetAsrScriptMode,
                        onSetPreferredLlmModelId = onSetPreferredLlmModelId,
                        onSetEmbeddingBackendId = onSetEmbeddingBackendId,
                        onSetDeviceTierOverride = onSetDeviceTierOverride,
                        onSetEnableMtp = onSetEnableMtp,
                        onSetEodThinkingBudget = onSetEodThinkingBudget,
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

        if (confirmStopCapture) {
            AlertDialog(
                onDismissRequest = { confirmStopCapture = false },
                containerColor = SovereignDarkColors.Card,
                title = { Text("Stop Sovereign Vault listening?", color = SovereignDarkColors.Ink) },
                text = {
                    Text(
                        "Microphone capture will stop and any queued speech will finish local ASR, diarization, and shred.",
                        color = SovereignDarkColors.Muted
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmStopCapture = false
                        onStopListening()
                    }) { Text("Stop Capture", color = SovereignDarkColors.AlertRed, fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmStopCapture = false }) { Text("Keep Listening") }
                }
            )
        }

        if (confirmPanicWipe) {
            AlertDialog(
                onDismissRequest = { confirmPanicWipe = false },
                containerColor = SovereignDarkColors.Card,
                title = { Text("Panic InfoSec Wipe?", color = SovereignDarkColors.AlertRed) },
                text = {
                    Text(
                        "This permanently shreds all encrypted audio, local transcripts, executive notes, and BLE pairings on this Vault.",
                        color = SovereignDarkColors.Muted
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmPanicWipe = false
                        onWipeAllLocalData()
                    }) { Text("Shred Everything", color = SovereignDarkColors.AlertRed, fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmPanicWipe = false }) { Text("Cancel") }
                }
            )
        }
    }
}

@Composable
private fun SovereignApplianceDashboard(
    uiState: SovereignVaultUiState,
    liveMeterFlow: StateFlow<SovereignLiveMeter>,
    onRequestPermissions: () -> Unit,
    onOpenModelManager: () -> Unit,
    onInstallAiRuntime: () -> Unit,
    onCancelAiRuntimeInstall: () -> Unit,
    onConfirmAiRuntimeInstall: (android.app.Activity?, androidx.activity.result.ActivityResultLauncher<androidx.activity.result.IntentSenderRequest>) -> Unit,
    onStartListening: () -> Unit,
    onPauseStandby: () -> Unit,
    onResumeStandby: () -> Unit,
    onRequestStopListening: () -> Unit,
    onBookmarkActiveMoment: () -> Unit,
    onRunPendingAsrNow: () -> Unit,
    onRetryAllFailedAsr: () -> Unit,
    onPurgeExpiredAudioNow: () -> Unit,
    onSetPrivacyKillSwitch: (Boolean) -> Unit,
    onOpenEmergencyVault: () -> Unit,
    onRequestPanicWipe: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val cap = uiState.capture
    val pipe = uiState.pipeline
    val meter by liveMeterFlow.collectAsStateWithLifecycle()
    val isActive = cap.state.isActiveSession
    val isPaused = cap.state == SovereignCaptureState.PAUSED_STANDBY
    val bleConnected = uiState.bleHostState.bleState == BleConnectionState.READY
    val hasMic = uiState.permissions.hasMicPermission
    val hasModels = uiState.residencySnapshot.asrResident || uiState.residencySnapshot.llmResident || uiState.localModels.any { it.isPresent }
    val thermalSevere = uiState.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE || pipe.thermalPaused
    val needsAiRuntimePack = uiState.aiRuntimeState !is AiRuntimeInstallState.Installed &&
        uiState.aiRuntimeState !is AiRuntimeInstallState.Checking

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (needsAiRuntimePack) {
            item {
                AiRuntimePackCard(
                    state = uiState.aiRuntimeState,
                    isDarkVault = true,
                    onInstall = onInstallAiRuntime,
                    onCancel = onCancelAiRuntimeInstall,
                    onConfirmIntent = onConfirmAiRuntimeInstall
                )
            }
        }
        if (!hasMic || !hasModels) {
            item {
                Surface(
                    color = SovereignDarkColors.ThermalAmberBg,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, SovereignDarkColors.ThermalAmber.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Appliance Pre-Flight Check", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SovereignDarkColors.ThermalAmber)
                        if (!hasMic) {
                            SoftPillButton(text = "Grant Microphone Permission", compact = true, containerColor = SovereignDarkColors.Card, contentColor = SovereignDarkColors.Ink, onClick = onRequestPermissions)
                        }
                        if (!hasModels) {
                            SoftPillButton(text = "Sideload Local AI Models", compact = true, containerColor = SovereignDarkColors.Card, contentColor = SovereignDarkColors.Ink, onClick = onOpenModelManager)
                        }
                    }
                }
            }
        }

        // Card 1: Companion BLE Link & Capture Control
        item {
            Surface(
                color = SovereignDarkColors.Card,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, SovereignDarkColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val bleHost = uiState.bleHostState
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Bluetooth, contentDescription = null, tint = if (bleConnected) SovereignDarkColors.EncryptedGreen else SovereignDarkColors.InfoBlue, modifier = Modifier.size(18.dp))
                            Text("Companion Link & Capture", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SovereignDarkColors.Ink)
                        }
                        val (linkLabel, linkDot, linkBg) = when {
                            bleConnected -> Triple("AES-256 Tunnel Live", SovereignDarkColors.EncryptedGreen, SovereignDarkColors.EncryptedGreenBg)
                            bleHost.isAdvertising -> Triple("Advertising BLE", SovereignDarkColors.ThermalAmber, SovereignDarkColors.ThermalAmberBg)
                            !bleHost.lastHostError.isNullOrBlank() && bleHost.lastHostError.contains("Bluetooth", ignoreCase = true) ->
                                Triple("Bluetooth Off", SovereignDarkColors.AlertRed, SovereignDarkColors.AlertRedBg)
                            !bleHost.lastHostError.isNullOrBlank() ->
                                Triple("BLE Host Error", SovereignDarkColors.AlertRed, SovereignDarkColors.AlertRedBg)
                            else -> Triple("BLE Standby", SovereignDarkColors.Muted, SovereignDarkColors.Surface)
                        }
                        StatusPill(
                            label = linkLabel,
                            dotColor = linkDot,
                            containerColor = linkBg
                        )
                    }
                    if (!bleConnected && !bleHost.lastHostError.isNullOrBlank()) {
                        Text(
                            text = bleHost.lastHostError,
                            style = MaterialTheme.typography.labelSmall,
                            color = SovereignDarkColors.AlertRed
                        )
                    }
                    Text(
                        text = if (isActive) {
                            "${formatHumanEnum(cap.state.name)} · ${cap.captureTitle.ifBlank { cap.captureMode.displayName }} · ${cap.sessionClipsCount} clip(s)"
                        } else {
                            "Idle · Awaiting capture trigger from Companion or hardware switch"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = SovereignDarkColors.Muted
                    )
                    if (isActive) {
                        LinearProgressIndicator(
                            progress = { meter.vadProbability.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                            color = SovereignDarkColors.EncryptedGreen,
                            trackColor = SovereignDarkColors.Obsidian
                        )
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!isActive) {
                            SoftPillButton(
                                text = "Start Mic",
                                icon = Icons.Default.Mic,
                                compact = true,
                                containerColor = SovereignDarkColors.EncryptedGreen,
                                contentColor = Color.Black,
                                onClick = onStartListening
                            )
                        } else {
                            if (isPaused) {
                                SoftPillButton(text = "Resume", icon = Icons.Default.PlayArrow, compact = true, containerColor = SovereignDarkColors.EncryptedGreen, contentColor = Color.Black, onClick = onResumeStandby)
                            } else {
                                SoftPillButton(text = "Pause", icon = Icons.Default.Pause, compact = true, containerColor = SovereignDarkColors.Surface, contentColor = SovereignDarkColors.Ink, onClick = onPauseStandby)
                            }
                            SoftPillButton(text = "Bookmark", icon = Icons.Default.Add, compact = true, containerColor = SovereignDarkColors.InfoBlueBg, contentColor = SovereignDarkColors.InfoBlue, onClick = onBookmarkActiveMoment)
                            SoftPillButton(text = "End & Process", icon = Icons.Default.Stop, compact = true, containerColor = SovereignDarkColors.AlertRedBg, contentColor = SovereignDarkColors.AlertRed, onClick = onRequestStopListening)
                        }
                    }
                }
            }
        }

        // Card 2: Hardware & Thermal Health
        item {
            Surface(
                color = SovereignDarkColors.Card,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, if (thermalSevere) SovereignDarkColors.ThermalAmber else SovereignDarkColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.BatteryChargingFull, contentDescription = null, tint = SovereignDarkColors.EncryptedGreen, modifier = Modifier.size(18.dp))
                            Text("Hardware & Thermal Health", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SovereignDarkColors.Ink)
                        }
                        StatusPill(
                            label = if (thermalSevere) "Thermal Cooldown" else "Nominal",
                            dotColor = if (thermalSevere) SovereignDarkColors.ThermalAmber else SovereignDarkColors.EncryptedGreen,
                            containerColor = if (thermalSevere) SovereignDarkColors.ThermalAmberBg else SovereignDarkColors.EncryptedGreenBg
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ApplianceStatTile(
                            value = if (uiState.batteryPct >= 0) "${uiState.batteryPct}%${if (uiState.isBatteryCharging) " ⚡" else ""}" else "—",
                            label = "Battery",
                            modifier = Modifier.weight(1f)
                        )
                        ApplianceStatTile(
                            value = formatStorageBytes(uiState.freeStorageBytes),
                            label = "Free Storage",
                            modifier = Modifier.weight(1f)
                        )
                        ApplianceStatTile(
                            value = "${uiState.residencySnapshot.totalPssMb} MB",
                            label = "Model RAM",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (thermalSevere) {
                        Text(
                            "Device thermal limit reached — inference temporarily paused while encrypted audio stays safe in queue.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SovereignDarkColors.ThermalAmber
                        )
                    }
                }
            }
        }

        // Card 3: Local AI Pipeline & FIFO Queue
        item {
            Surface(
                color = SovereignDarkColors.Card,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, SovereignDarkColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Local AI Pipeline & FIFO Queue", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SovereignDarkColors.Ink)
                        Text(
                            text = if (pipe.estimatedSecondsRemaining > 0) "~${pipe.estimatedSecondsRemaining}s left" else formatHumanEnum(pipe.currentStageName),
                            style = MaterialTheme.typography.labelSmall,
                            color = SovereignDarkColors.InfoBlue,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    val activeIdx = when (pipe.currentStageName) {
                        "CAPTURED" -> 0
                        "TRANSCRIBING" -> 1
                        "DIARIZING" -> 2
                        "SUMMARIZING" -> 3
                        "SYNCED" -> 4
                        "AUDIO_SHREDDED" -> 5
                        else -> if (pipe.isTranscribing) 1 else if (pipe.isExtracting) 3 else -1
                    }
                    if (pipe.isTranscribing || pipe.isExtracting || uiState.pendingAsrCount > 0 || pipe.queueItems.isNotEmpty() || pipe.thermalPaused) {
                        LinearProgressIndicator(
                            progress = { ((activeIdx + 1).coerceAtLeast(1).toFloat() / 6f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                            color = if (pipe.thermalPaused) SovereignDarkColors.ThermalAmber else SovereignDarkColors.InfoBlue,
                            trackColor = SovereignDarkColors.Obsidian
                        )
                    }
                    if (pipe.queueItems.isNotEmpty()) {
                        pipe.queueItems.take(2).forEach { q ->
                            Text(
                                "#${q.queuePosition} · ${q.sessionTitle} — ${formatHumanEnum(q.stageName)} (~${q.estimatedSecondsRemaining}s)",
                                style = MaterialTheme.typography.labelSmall,
                                color = SovereignDarkColors.Ink
                            )
                        }
                    } else {
                        Text(
                            "${uiState.pendingAsrCount} pending · ${uiState.failedAsrCount} failed · ${uiState.totalSyncedCount} clips processed",
                            style = MaterialTheme.typography.labelSmall,
                            color = SovereignDarkColors.Muted
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftPillButton(text = "Process Queue", icon = Icons.Default.Refresh, compact = true, containerColor = SovereignDarkColors.Surface, contentColor = SovereignDarkColors.Ink, onClick = onRunPendingAsrNow)
                        if (uiState.failedAsrCount > 0) {
                            SoftPillButton(text = "Retry Failed (${uiState.failedAsrCount})", compact = true, containerColor = SovereignDarkColors.ThermalAmberBg, contentColor = SovereignDarkColors.ThermalAmber, onClick = onRetryAllFailedAsr)
                        }
                    }
                }
            }
        }

        // Card 4: InfoSec & Emergency Controls
        item {
            Surface(
                color = SovereignDarkColors.Card,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, SovereignDarkColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("InfoSec & Emergency Fallback", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SovereignDarkColors.Ink)
                    val shreddedCount = uiState.segmentsWithTranscripts.count { it.segment.audioDeleted }
                    Text(
                        "Auto-Shred Policy: ${formatHumanEnum(uiState.primarySettings.audioRetentionPolicy.name)} · $shreddedCount audio clip(s) verified shredded · ${uiState.activeAudioChunkCount} awaiting shred (${formatStorageBytes(uiState.activeAudioBytes)})",
                        style = MaterialTheme.typography.bodySmall,
                        color = SovereignDarkColors.Muted
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Hardware Mic Kill Switch", style = MaterialTheme.typography.bodySmall, color = SovereignDarkColors.Ink)
                        Switch(checked = uiState.sovereignSettings.privacyKillSwitch, onCheckedChange = onSetPrivacyKillSwitch)
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftPillButton(text = "Shred Eligible Now", icon = Icons.Default.DeleteOutline, compact = true, containerColor = SovereignDarkColors.Surface, contentColor = SovereignDarkColors.Ink, onClick = onPurgeExpiredAudioNow)
                        SoftPillButton(text = "Emergency Read-Only Vault", icon = Icons.Default.Lock, compact = true, containerColor = SovereignDarkColors.InfoBlueBg, contentColor = SovereignDarkColors.InfoBlue, onClick = onOpenEmergencyVault)
                        SoftPillButton(text = "Settings", icon = Icons.Default.Settings, compact = true, containerColor = SovereignDarkColors.Surface, contentColor = SovereignDarkColors.Ink, onClick = onOpenSettings)
                        SoftPillButton(text = "Panic Wipe", icon = Icons.Default.DeleteForever, compact = true, containerColor = SovereignDarkColors.AlertRedBg, contentColor = SovereignDarkColors.AlertRed, onClick = onRequestPanicWipe)
                    }
                }
            }
        }
    }
}

@Composable
private fun ApplianceStatTile(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = SovereignDarkColors.Surface,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SovereignDarkColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label, style = MaterialTheme.typography.labelSmall, color = SovereignDarkColors.Muted, maxLines = 1)
        }
    }
}

@Composable
private fun EmergencyReadOnlyVaultView(
    uiState: SovereignVaultUiState,
    listState: LazyListState,
    playbackProgressFlow: StateFlow<Float>,
    onOpenMeetingDetail: (String) -> Unit,
    onOpenJournalDetail: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onLanguageFilterChange: (String) -> Unit,
    onModeFilterChange: (String) -> Unit,
    onToggleAudioPlayback: (SyncedSegmentEntity) -> Unit,
    onDownloadSpecificChunk: (SyncedSegmentEntity) -> Unit,
    onDeleteSpecificChunkAudio: (SyncedSegmentEntity) -> Unit,
    onSetAudioRetentionPolicy: (AudioRetentionPolicy) -> Unit,
    onPurgeExpiredAudioNow: () -> Unit,
    onRetrySegmentAsr: (String) -> Unit,
    onRetryAllFailedAsr: () -> Unit,
    onRunPendingAsrNow: () -> Unit,
    onClearHighlight: () -> Unit,
    onOpenSettings: () -> Unit
) {
    var modeIdx by rememberSaveable { mutableIntStateOf(0) } // 0 = Sessions, 1 = Raw Transcripts
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = modeIdx == 0,
                onClick = { modeIdx = 0 },
                label = { Text("Sessions (${uiState.recentMeetings.size + uiState.recentJournalAndQuickSessions.size})") }
            )
            FilterChip(
                selected = modeIdx == 1,
                onClick = { modeIdx = 1 },
                label = { Text("Transcripts (${uiState.segmentsWithTranscripts.size})") }
            )
        }
        if (modeIdx == 0) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                val combined = (uiState.recentMeetings + uiState.recentJournalAndQuickSessions).sortedByDescending { it.updatedAtMs }
                if (combined.isEmpty()) {
                    item {
                        Text("No sessions stored on the Sovereign Vault yet.", style = MaterialTheme.typography.bodySmall, color = SovereignDarkColors.Muted)
                    }
                } else {
                    items(combined, key = { it.sessionId }) { session ->
                        Surface(
                            color = SovereignDarkColors.Card,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (session.captureMode == CaptureMode.MEETING) onOpenMeetingDetail(session.sessionId)
                                else onOpenJournalDetail(session.sessionId)
                            }
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(session.title.ifBlank { session.captureMode.displayName }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SovereignDarkColors.Ink)
                                Text("${session.captureMode.displayName} · ${formatHumanEnum(session.processingState)}", style = MaterialTheme.typography.labelSmall, color = SovereignDarkColors.Muted)
                            }
                        }
                    }
                }
            }
        } else {
            SovereignAudioTab(
                uiState = uiState,
                listState = listState,
                playbackProgressFlow = playbackProgressFlow,
                onSearchQueryChange = onSearchQueryChange,
                onLanguageFilterChange = onLanguageFilterChange,
                onModeFilterChange = onModeFilterChange,
                onToggleAudioPlayback = onToggleAudioPlayback,
                onDownloadSpecificChunk = onDownloadSpecificChunk,
                onDeleteSpecificChunkAudio = onDeleteSpecificChunkAudio,
                onSetAudioRetentionPolicy = onSetAudioRetentionPolicy,
                onPurgeExpiredAudioNow = onPurgeExpiredAudioNow,
                onRetrySegmentAsr = onRetrySegmentAsr,
                onRetryAllFailedAsr = onRetryAllFailedAsr,
                onRunPendingAsrNow = onRunPendingAsrNow,
                onClearHighlight = onClearHighlight,
                onOpenSettings = onOpenSettings
            )
        }
    }
}

@Suppress("unused")
private suspend fun unusedLegacySuppressor() {}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SovereignLiveTab(
    uiState: SovereignVaultUiState,
    liveMeterFlow: StateFlow<SovereignLiveMeter>,
    onRequestPermissions: () -> Unit,
    onSelectCaptureMode: (CaptureMode) -> Unit,
    onStartListening: (CaptureMode, String, String, String, Boolean) -> Unit,
    onSwitchCaptureMode: (CaptureMode, String, String, String, Boolean) -> Unit,
    onArmPendingCapture: () -> Unit,
    onDismissCompletedMeeting: () -> Unit,
    onOpenMeetingDetail: (String) -> Unit,
    onOpenJournalHub: () -> Unit = {},
    onOpenJournalDetail: (String) -> Unit = {},
    onOpenVoiceProfiles: () -> Unit,
    onOpenExecutiveDirectory: () -> Unit,
    onOpenExecutiveHub: (Int) -> Unit = {},
    onOpenDailyBriefing: () -> Unit = {},
    onPauseStandby: () -> Unit,
    onResumeStandby: () -> Unit,
    onRequestStopListening: () -> Unit,
    onClearCaptureError: () -> Unit,
    onOpenModelManager: () -> Unit,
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
    val hasLocalModels = uiState.residencySnapshot.asrResident ||
        uiState.residencySnapshot.llmResident ||
        uiState.localModels.any { it.isPresent }
    val showQuickSetup = !hasMic || !hasLocalModels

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
                "Sovereign Vault • Standalone Local AI (${uiState.residencySnapshot.activeProfile.label.substringBefore(" ")}) • ${formatDurationFriendly(ins.todaySpokenSeconds)} today",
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
                                SovereignCaptureState.WAITING_FOR_USER_ACTION -> "Tap to Arm Android Mic"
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
                            text = if (isActive && cap.captureMode != CaptureMode.AMBIENT) {
                                "${cap.captureMode.displayName}${if (cap.captureTitle.isNotBlank()) " · ${cap.captureTitle}" else ""} • ${cap.sessionClipsCount} clips"
                            } else {
                                "${cap.vadBackendLabel} • ${cap.inputDeviceName} • Session: ${cap.sessionClipsCount} clips"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                StatusPill(
                    label = if (isActive) {
                        if (cap.captureMode == CaptureMode.AMBIENT) "LIVE" else cap.captureMode.displayName.uppercase()
                    } else "OFF",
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

            if (!cap.waitingReason.isNullOrBlank() && cap.state == SovereignCaptureState.WAITING_FOR_USER_ACTION) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SecondMindColors.AmberHighlight.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            cap.waitingReason,
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.PrimaryInk
                        )
                        SoftPillButton(
                            text = "Tap to Start ${cap.captureMode.displayName}",
                            icon = Icons.Default.Mic,
                            containerColor = SecondMindColors.HeroCoral,
                            contentColor = Color.White,
                            onClick = onArmPendingCapture,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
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
                var captureTitleDraft by rememberSaveable { mutableStateOf("") }
                var meetingCategoryDraft by rememberSaveable { mutableStateOf("General") }
                var meetingParticipantsDraft by rememberSaveable { mutableStateOf("") }
                var meetingConsentChecked by rememberSaveable { mutableStateOf(true) }

                val modeChoices = listOf(
                    CaptureMode.AMBIENT to "Ambient (Android)",
                    CaptureMode.MEETING to "Meeting (Android)"
                )
                val activeAndroidMode = if (uiState.selectedCaptureMode == CaptureMode.MEETING) {
                    CaptureMode.MEETING
                } else {
                    CaptureMode.AMBIENT
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    modeChoices.forEach { (mode, label) ->
                        FilterChip(
                            selected = activeAndroidMode == mode,
                            onClick = { onSelectCaptureMode(mode) },
                            label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Text(
                    "Voice Journal & Quick Capture record from iPhone mic and sync securely over Bluetooth.",
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.MutedText
                )
                if (uiState.selectedCaptureMode == CaptureMode.MEETING) {
                    OutlinedTextField(
                        value = captureTitleDraft,
                        onValueChange = { captureTitleDraft = it },
                        label = { Text("Meeting title (e.g. Investor Sync)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("General", "Investor", "Board", "Client", "Strategy", "1:1").forEach { cat ->
                            FilterChip(
                                selected = meetingCategoryDraft.equals(cat, ignoreCase = true),
                                onClick = { meetingCategoryDraft = cat },
                                label = { Text(cat, style = MaterialTheme.typography.labelSmall) },
                                shape = RoundedCornerShape(50)
                            )
                        }
                    }
                    if (uiState.voiceProfiles.isNotEmpty()) {
                        Text("Enrolled Speakers:", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            uiState.voiceProfiles.forEach { vp ->
                                val alreadyIncluded = meetingParticipantsDraft.split(",").any {
                                    it.trim().equals(vp.displayName, ignoreCase = true)
                                }
                                FilterChip(
                                    selected = alreadyIncluded,
                                    onClick = {
                                        val current = meetingParticipantsDraft.split(",")
                                            .map { it.trim() }
                                            .filter { it.isNotEmpty() }
                                            .toMutableList()
                                        if (alreadyIncluded) {
                                            current.removeAll { it.equals(vp.displayName, ignoreCase = true) }
                                        } else {
                                            current.add(vp.displayName)
                                        }
                                        meetingParticipantsDraft = current.joinToString(", ")
                                    },
                                    label = { Text(vp.displayName, style = MaterialTheme.typography.labelSmall) },
                                    shape = RoundedCornerShape(50)
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = meetingParticipantsDraft,
                        onValueChange = { meetingParticipantsDraft = it },
                        label = { Text("Participants (comma-separated, optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { meetingConsentChecked = !meetingConsentChecked },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Checkbox(checked = meetingConsentChecked, onCheckedChange = { meetingConsentChecked = it })
                        Text(
                            "Visible recording & participant consent confirmed (raw meeting audio preserved)",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                }
                val startButtonLabel = when {
                    uiState.sovereignSettings.privacyKillSwitch -> "Privacy Kill-Switch Active"
                    activeAndroidMode == CaptureMode.MEETING -> "Start Meeting Recording"
                    else -> "Start Ambient Listening"
                }
                val canStartNow = !uiState.sovereignSettings.privacyKillSwitch &&
                    (activeAndroidMode != CaptureMode.MEETING || meetingConsentChecked)
                SoftPillButton(
                    text = startButtonLabel,
                    icon = Icons.Default.Mic,
                    enabled = canStartNow,
                    containerColor = SecondMindColors.HeroCoral,
                    contentColor = Color.White,
                    onClick = {
                        val title = captureTitleDraft.trim()
                        val cat = if (activeAndroidMode == CaptureMode.MEETING) meetingCategoryDraft else ""
                        val parts = if (activeAndroidMode == CaptureMode.MEETING) meetingParticipantsDraft.trim() else ""
                        val consent = if (activeAndroidMode == CaptureMode.MEETING) meetingConsentChecked else true
                        onStartListening(activeAndroidMode, title, cat, parts, consent)
                        if (title.isNotEmpty()) captureTitleDraft = ""
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    val nextSwitchMode = if (cap.captureMode == CaptureMode.MEETING) CaptureMode.AMBIENT else CaptureMode.MEETING
                    SoftPillButton(
                        text = "Switch to ${nextSwitchMode.displayName} (New Session)",
                        compact = true,
                        onClick = {
                            onSwitchCaptureMode(
                                nextSwitchMode,
                                if (nextSwitchMode == CaptureMode.MEETING) "Meeting" else "",
                                "General",
                                "",
                                true
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Live Simultaneous In-Process Pipeline Strip
        if (pipe.isTranscribing || pipe.isExtracting || pipe.streamingTranscriptText.isNotBlank() || !pipe.backoffMessage.isNullOrBlank() || pipe.queuedCount > 0) {
            MindSurfaceCard(borderColor = SecondMindColors.CyanAccent.copy(alpha = 0.35f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Simultaneous In-Process AI Pipeline",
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
                        "Transcribing clip #${pipe.activeSegmentSequence ?: "-"} via ${uiState.primarySettings.asrBackendId.displayName}...",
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
                        "Distilling memories & tasks via LiteRT-LM...",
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

        uiState.completedMeetingSessionId?.let { completedId ->
            MindSurfaceCard(
                containerColor = SecondMindColors.BlueSoftContainer,
                borderColor = SecondMindColors.CyanAccent.copy(alpha = 0.45f)
            ) {
                Text(
                    "Meeting Recording Saved",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = SecondMindColors.PrimaryInk
                )
                Text(
                    "Audio preserved offline. Inspect transcript, identify speakers, and generate a structured summary.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondMindColors.SecondaryInk
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftPillButton(
                        text = "Open Meeting",
                        icon = Icons.Default.RecordVoiceOver,
                        compact = true,
                        containerColor = SecondMindColors.PrimaryInk,
                        contentColor = Color.White,
                        onClick = {
                            onDismissCompletedMeeting()
                            onOpenMeetingDetail(completedId)
                        }
                    )
                    TextButton(onClick = onDismissCompletedMeeting) { Text("Dismiss") }
                }
            }
        }

        // Meetings & Speaker Intelligence spotlight
        MindSurfaceCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Meetings & Speaker Intelligence",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        "${uiState.recentMeetings.size} meeting(s) • ${uiState.voiceProfiles.size} enrolled voice(s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.MutedText
                    )
                }
                SoftPillButton(
                    text = "Voice Profiles",
                    icon = Icons.Default.RecordVoiceOver,
                    compact = true,
                    onClick = onOpenVoiceProfiles
                )
            }
            SoftPillButton(
                text = "People (${uiState.peopleCount}) & Companies (${uiState.companiesCount})",
                icon = Icons.Default.Groups,
                compact = true,
                containerColor = SecondMindColors.BlueSoftContainer,
                contentColor = SecondMindColors.PrimaryInk,
                onClick = onOpenExecutiveDirectory,
                modifier = Modifier.fillMaxWidth()
            )
            if (uiState.recentMeetings.isNotEmpty()) {
                uiState.recentMeetings.take(3).forEachIndexed { idx, meeting ->
                    if (idx > 0) {
                        HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenMeetingDetail(meeting.sessionId) }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = meeting.title.ifBlank { "Untitled Meeting" },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.PrimaryInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = listOf(
                                    meeting.category.takeIf { it.isNotBlank() },
                                    formatter.format(Date(meeting.createdAtMs)),
                                    formatHumanEnum(meeting.diarizationStatus.name)
                                ).filterNotNull().joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text("Open", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.CyanAccent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Dedicated iPhone Voice Journals & Quick Captures Spotlight Card
        MindSurfaceCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Journals & Quick Captures",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        "Recorded natively on iPhone mic & synced via encrypted Bluetooth.",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.MutedText
                    )
                }
                SoftPillButton(
                    text = "Open All (${uiState.recentJournalAndQuickSessions.size})",
                    compact = true,
                    containerColor = SecondMindColors.HeroCoralSoft,
                    contentColor = SecondMindColors.HeroCoral,
                    onClick = onOpenJournalHub
                )
            }
            if (uiState.recentJournalAndQuickSessions.isNotEmpty()) {
                uiState.recentJournalAndQuickSessions.take(3).forEachIndexed { idx, sess ->
                    if (idx > 0) {
                        HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenJournalDetail(sess.sessionId) }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = sess.title.ifBlank { sess.userContext.ifBlank { sess.captureMode.displayName } },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.PrimaryInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = listOf(
                                    sess.captureMode.displayName,
                                    if (sess.captureDevice.equals("IPHONE", ignoreCase = true) || sess.sessionId.startsWith("ip_")) "iPhone" else "Historical",
                                    formatter.format(Date(sess.updatedAtMs))
                                ).joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText,
                                maxLines = 1
                            )
                        }
                        Text("Open", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.CyanAccent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Today's Executive Briefing card
        MindSurfaceCard(
            containerColor = SecondMindColors.BlueSoftContainer.copy(alpha = 0.7f),
            borderColor = SecondMindColors.CyanAccent.copy(alpha = 0.25f)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Today's Executive Briefing",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk
                    )
                    val summaryLine = if (uiState.openCommitmentsCount == 0 && uiState.decisionsCount == 0 && uiState.activeRisksCount == 0) {
                        "Tap to backfill past clips or view daily priorities"
                    } else {
                        "${uiState.overdueCommitmentsCount} overdue • ${uiState.openCommitmentsCount} open commitments • ${uiState.decisionsCount} decisions"
                    }
                    Text(
                        text = summaryLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (uiState.overdueCommitmentsCount > 0) SecondMindColors.CoralAlert else SecondMindColors.SecondaryInk
                    )
                }
                SoftPillButton(
                    text = "Briefing",
                    compact = true,
                    containerColor = SecondMindColors.PrimaryInk,
                    contentColor = Color.White,
                    onClick = onOpenDailyBriefing
                )
            }
        }

        // Executive Intelligence Modules spotlight
        MindSurfaceCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Executive Intelligence",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        if (uiState.overdueCommitmentsCount > 0) {
                            "${uiState.overdueCommitmentsCount} overdue commitment(s) • ${uiState.opportunitiesCount} active deal(s)"
                        } else {
                            "Commitments, decisions, investments & business blockers"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (uiState.overdueCommitmentsCount > 0) SecondMindColors.CoralAlert else SecondMindColors.MutedText
                    )
                }
                Text(
                    "Open Hub",
                    style = MaterialTheme.typography.labelMedium,
                    color = SecondMindColors.CyanAccent,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { onOpenExecutiveHub(0) }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    value = "${uiState.openCommitmentsCount}",
                    label = "Commitments",
                    accent = if (uiState.overdueCommitmentsCount > 0) SecondMindColors.CoralAlert else SecondMindColors.HeroCoral,
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenExecutiveHub(0) }
                )
                MetricTile(
                    value = "${uiState.decisionsCount}",
                    label = "Decisions",
                    accent = SecondMindColors.EmeraldPrivacy,
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenExecutiveHub(1) }
                )
                MetricTile(
                    value = "${uiState.opportunitiesCount}",
                    label = "Deals",
                    accent = SecondMindColors.CyanAccent,
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenExecutiveHub(2) }
                )
                MetricTile(
                    value = "${uiState.activeRisksCount}",
                    label = "Risks",
                    accent = SecondMindColors.AmberHighlight,
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenExecutiveHub(3) }
                )
            }
        }

        // Guided 2-Step Quick Setup (Mic + Local Model Sideload)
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
                SovereignChecklistRow(
                    done = hasLocalModels,
                    label = "Sideload local models (Gemma 4 + Maya/Whisper ASR)",
                    actionLabel = "Model Manager",
                    onAction = onOpenModelManager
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
                    "Speak naturally — commitments, tasks, and deadlines appear here automatically via LiteRT-LM Gemma 4.",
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
    onModeFilterChange: (String) -> Unit,
    onToggleAudioPlayback: (SyncedSegmentEntity) -> Unit,
    onDownloadSpecificChunk: (SyncedSegmentEntity) -> Unit,
    onDeleteSpecificChunkAudio: (SyncedSegmentEntity) -> Unit,
    onSetAudioRetentionPolicy: (AudioRetentionPolicy) -> Unit,
    onPurgeExpiredAudioNow: () -> Unit,
    onRetrySegmentAsr: (String) -> Unit,
    onRetryAllFailedAsr: () -> Unit,
    onRunPendingAsrNow: () -> Unit,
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

            Row(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "ALL" to "All Modes",
                    "AMBIENT" to "Ambient",
                    "MEETING" to "Meetings",
                    "IPHONE" to "iPhone Sync",
                    "VOICE_JOURNAL" to "Journal (Hist/iOS)",
                    "QUICK_CAPTURE" to "Quick (Hist/iOS)"
                ).forEach { (key, label) ->
                    FilterChip(
                        selected = uiState.modeFilter == key,
                        onClick = { onModeFilterChange(key) },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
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
                val hasFilters = uiState.searchQuery.isNotBlank() || uiState.languageFilter != "ALL" || uiState.modeFilter != "ALL"
                MindSurfaceCard {
                    if (uiState.totalSyncedCount > 0 && hasFilters) {
                        Text("No clips match your current filter.", fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                        SoftPillButton(
                            text = "Clear Filters",
                            compact = true,
                            onClick = {
                                onSearchQueryChange("")
                                onLanguageFilterChange("ALL")
                                onModeFilterChange("ALL")
                            }
                        )
                    } else {
                        Text("No captured clips yet.", fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                        Text(
                            "Tap Start Listening on the Live tab and speak — Silero VAD captures speech locally and in-process ASR transcribes it offline.",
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
                val convSession = uiState.sessionMetadataById[seg.sessionId]
                val effectiveMode = convSession?.captureMode ?: seg.captureMode
                val isFromIphone = convSession?.captureDevice.equals("IPHONE", ignoreCase = true) ||
                    seg.sourceDeviceId.startsWith("iphone", ignoreCase = true) ||
                    seg.sessionId.startsWith("ip_")
                val modeOriginLabel = buildString {
                    append(effectiveMode.displayName)
                    append(" • ")
                    append(
                        when {
                            isFromIphone -> "iPhone"
                            effectiveMode == CaptureMode.VOICE_JOURNAL || effectiveMode == CaptureMode.QUICK_CAPTURE -> "Historical"
                            else -> "Android"
                        }
                    )
                }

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
                                text = "${formatter.format(Date(seg.startTimestampMs))} • $modeOriginLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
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
                            "Transcribing via ${uiState.primarySettings.asrBackendId.displayName}...",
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
                        if (!tr.speakerLabel.isNullOrBlank()) {
                            StatusPill(
                                label = tr.speakerLabel,
                                dotColor = SecondMindColors.CyanAccent,
                                containerColor = SecondMindColors.BlueSoftContainer
                            )
                        }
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
                                AsrProcessingStatus.PENDING -> "Queued for local offline transcription..."
                                AsrProcessingStatus.PROCESSING -> "Transcribing in-process..."
                                AsrProcessingStatus.FAILED -> if (seg.audioDeleted) {
                                    "ASR Failed (audio pruned): ${seg.asrError ?: "Audio was deleted before transcription"}"
                                } else {
                                    "ASR Failed (audio preserved): ${seg.asrError ?: "Unknown error"}"
                                }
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
                            text = if (tr != null) {
                                "Audio chunk pruned to save storage — transcript & extracted memories remain intact."
                            } else {
                                "Raw audio chunk was deleted from storage."
                            },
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
    onRefreshLocalAiRuntime: () -> Unit,
    onReleaseTransientAiModels: () -> Unit,
    onRunNightDeepBriefNow: () -> Unit,
    onOpenModelManager: () -> Unit,
    onOpenBenchmarkLab: () -> Unit,
    onOpenVoiceProfiles: () -> Unit,
    onOpenExecutiveDirectory: () -> Unit,
    onOpenPrivacySecurity: () -> Unit = {},
    onSetVadThreshold: (Float) -> Unit,
    onSetSilenceTimeoutMs: (Int) -> Unit,
    onSetMaxSegmentDurationMs: (Int) -> Unit,
    onSetAudioSource: (AudioSourcePreset) -> Unit,
    onSetUseStreamingAsr: (Boolean) -> Unit,
    onSetPrivacyKillSwitch: (Boolean) -> Unit,
    onSetAsrBackendId: (AsrBackendId) -> Unit,
    onSetAsrLanguage: (AsrLanguageMode) -> Unit,
    onSetAsrScriptMode: (AsrScriptMode) -> Unit,
    onSetPreferredLlmModelId: (String) -> Unit,
    onSetEmbeddingBackendId: (EmbeddingBackendId) -> Unit,
    onSetDeviceTierOverride: (DeviceTierOverride) -> Unit,
    onSetEnableMtp: (Boolean) -> Unit,
    onSetEodThinkingBudget: (Int) -> Unit,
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
                "Single-device zero-network architecture. Microphone capture, Silero VAD, SQLCipher AES-256 database encryption, Keystore AES-256-GCM audio & voiceprints, Hinglish ASR, and LiteRT-LM Gemma 4 all run in-process on this phone.",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.PrimaryInk
            )
            SoftPillButton(
                text = if (pri.appLockEnabled) {
                    "Privacy & Security • App Lock ON"
                } else {
                    "Privacy, App Lock & Encrypted Backup"
                },
                icon = Icons.Default.Lock,
                compact = true,
                containerColor = SecondMindColors.PrimaryInk,
                contentColor = Color.White,
                onClick = onOpenPrivacySecurity,
                modifier = Modifier.fillMaxWidth()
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
                "Listening and processing simultaneously on this single device with zero external provider apps. Switch to Primary or Secondary role anytime without losing local data.",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.SecondaryInk
            )
            SoftPillButton(
                text = "Change Device Role",
                onClick = { confirmSwitchRole = true },
                modifier = Modifier.fillMaxWidth()
            )
        }

        GallerySectionLabel("Meeting & Speaker Intelligence")
        MindSurfaceCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.RecordVoiceOver, contentDescription = null, tint = SecondMindColors.CyanAccent, modifier = Modifier.size(20.dp))
                    Text("Voice Profiles & Diarization", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                }
                StatusPill(
                    label = "${uiState.voiceProfiles.size} Enrolled",
                    dotColor = SecondMindColors.EmeraldPrivacy,
                    containerColor = SecondMindColors.EmeraldContainer
                )
            }
            Text(
                "Enroll Principal & key contact voiceprints (Keystore AES-256-GCM encrypted) for offline sherpa-onnx speaker diarization in Meetings.",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.SecondaryInk
            )
            SoftPillButton(
                text = "Manage Voice Profiles & Models",
                icon = Icons.Default.RecordVoiceOver,
                compact = true,
                containerColor = SecondMindColors.PrimaryInk,
                contentColor = Color.White,
                onClick = onOpenVoiceProfiles,
                modifier = Modifier.fillMaxWidth()
            )
            SoftPillButton(
                text = "People (${uiState.peopleCount}) & Companies (${uiState.companiesCount})",
                icon = Icons.Default.Groups,
                compact = true,
                containerColor = SecondMindColors.BlueSoftContainer,
                contentColor = SecondMindColors.PrimaryInk,
                onClick = onOpenExecutiveDirectory,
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

        GallerySectionLabel("Standalone Local AI Runtime")
        MindSurfaceCard {
            LocalAiRuntimeStatusCard(
                snapshot = uiState.residencySnapshot,
                localModels = uiState.localModels,
                appSettings = pri,
                notice = uiState.localAiNotice,
                isRemoteProxy = false,
                compact = false,
                onRefresh = onRefreshLocalAiRuntime,
                onOpenModelManager = onOpenModelManager,
                onOpenBenchmark = onOpenBenchmarkLab,
                onReleaseTransient = onReleaseTransientAiModels
            )

            Text("On-Device ASR Backend (CPU 4-Thread / QNN)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
            AsrBackendId.entries.forEach { backend ->
                val modelPresent = backend == AsrBackendId.ANDROID_ON_DEVICE_FALLBACK ||
                    (backend == AsrBackendId.GEMMA4_NATIVE_AUDIO && uiState.localModels.any { it.spec.category == AiModelCategory.LLM && it.isPresent }) ||
                    uiState.localModels.firstOrNull { it.spec.id == backend.wireId }?.isPresent == true
                SelectableOptionCard(
                    title = "${backend.displayName}${if (modelPresent) " • Ready" else " • Not Pushed"}",
                    subtitle = backend.subtitle,
                    selected = pri.asrBackendId == backend,
                    onClick = { onSetAsrBackendId(backend) }
                )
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AsrScriptMode.entries.forEach { script ->
                    FilterChip(
                        selected = pri.asrScriptMode == script,
                        onClick = { onSetAsrScriptMode(script) },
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
                    subtitle = if (llm == LlmProviderType.LOCAL_LITERT_LM) {
                        "In-process Gemma 4 / Qwen3 / LFM3 via LiteRT-LM (GPU + MTP)"
                    } else {
                        "Zero-dependency built-in extractor & search fallback"
                    },
                    selected = pri.llmProviderType == llm,
                    onClick = { onSetLlmProvider(llm) }
                )
            }

            if (pri.llmProviderType == LlmProviderType.LOCAL_LITERT_LM) {
                Text("Preferred .litertlm Model", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val llmSlots = listOf("auto" to "Auto (Tier Aware)") +
                        LocalModelScanner.CATALOG.filter { it.category == AiModelCategory.LLM }.map { it.id to it.displayName }
                    llmSlots.forEach { (id, label) ->
                        FilterChip(
                            selected = pri.preferredLlmModelId == id,
                            onClick = { onSetPreferredLlmModelId(id) },
                            colors = cardChipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Multi-Token Prediction (MTP on GPU)", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = pri.enableMtp, onCheckedChange = onSetEnableMtp)
                }
                Text("EOD Deep Brief Thinking Budget", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 512, 1024, 2048).forEach { budget ->
                        FilterChip(
                            selected = pri.eodThinkingBudget == budget,
                            onClick = { onSetEodThinkingBudget(budget) },
                            colors = cardChipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text(if (budget == 0) "Off (0)" else "$budget tok", style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                SoftPillButton(
                    text = "Run Night EOD Deep Brief Now",
                    compact = true,
                    containerColor = SecondMindColors.BlueSoftContainer,
                    contentColor = SecondMindColors.PrimaryInk,
                    onClick = onRunNightDeepBriefNow
                )
            }

            Text("Full-Day RAG Embedding Engine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                EmbeddingBackendId.entries.forEach { emb ->
                    FilterChip(
                        selected = pri.embeddingBackendId == emb,
                        onClick = { onSetEmbeddingBackendId(emb) },
                        colors = cardChipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(emb.displayName, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            Text("Developer Device Tier Override", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DeviceTierOverride.entries.forEach { tier ->
                    FilterChip(
                        selected = pri.deviceTierOverride == tier,
                        onClick = { onSetDeviceTierOverride(tier) },
                        colors = cardChipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(tier.displayName, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SoftPillButton(
                    text = "Local Model Manager",
                    compact = true,
                    containerColor = SecondMindColors.PrimaryInk,
                    contentColor = Color.White,
                    onClick = onOpenModelManager,
                    modifier = Modifier.weight(1f)
                )
                SoftPillButton(
                    text = "AI Benchmark Lab",
                    compact = true,
                    containerColor = SecondMindColors.BlueSoftContainer,
                    contentColor = SecondMindColors.PrimaryInk,
                    onClick = onOpenBenchmarkLab,
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Live Streaming Transcription", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                    Text("Shows progressive live partial text from the in-process ASR engine.", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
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
