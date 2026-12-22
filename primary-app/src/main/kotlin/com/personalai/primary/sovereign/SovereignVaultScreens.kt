package com.personalai.primary.sovereign

import android.os.PowerManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.ai.models.LocalModelScanner
import com.personalai.primary.ai.models.LocalModelStatus
import com.personalai.primary.ai.models.ModelCategory as AiModelCategory
import com.personalai.primary.BuildConfig
import com.personalai.primary.ai.runtime.AiRuntimeInstallState
import com.personalai.primary.speaker.SpeakerEmbeddingService
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.audio.AudioRetentionPolicy
import com.personalai.primary.audio.ExportedAudioResult
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.prefs.DeviceTierOverride
import com.personalai.primary.kiosk.KioskPolicyRules
import com.personalai.primary.kiosk.KioskRestrictions
import com.personalai.primary.memory.LlmProviderType
import com.personalai.primary.security.BiometricAppLockManager
import com.personalai.primary.ui.MemoryVaultFilter
import com.personalai.primary.ui.components.AiRuntimePackCard
import com.personalai.primary.ui.screens.MarkdownText
import com.personalai.primary.ui.screens.SoftPillButton
import com.personalai.primary.ui.screens.StatusPill
import com.personalai.primary.ui.screens.formatHumanEnum
import com.personalai.primary.ui.screens.formatStorageBytes
import com.personalai.primary.ui.screens.galleryFilterChipColors
import com.personalai.primary.ui.screens.galleryTextFieldColors
import com.personalai.primary.ui.theme.PrimaryTheme
import com.personalai.primary.ui.theme.SecondMindColors
import com.personalai.protocol.AudioSourcePreset
import com.personalai.protocol.BleConnectionState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAB_HOME = 0
private const val TAB_VAULT = 1
private const val TAB_AI = 2
private const val TAB_SETTINGS = 3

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
    onLoadModel: (LocalModelStatus) -> Unit = {},
    onUnloadModel: (LocalModelStatus) -> Unit = {},
    onLoadAllModels: () -> Unit = {},
    onSetAutoLoadAllModels: (Boolean) -> Unit = {},
    onRenameSession: (String, String) -> Unit = { _, _ -> },
    onSetVaultTabEnabledLocal: (Boolean) -> Unit = {},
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
    onConfirmAiRuntimeInstall: (android.app.Activity?, androidx.activity.result.ActivityResultLauncher<androidx.activity.result.IntentSenderRequest>) -> Unit = { _, _ -> },
    kioskRestrictions: KioskRestrictions = KioskRestrictions.standaloneDefaults(),
    onAdminGestureTap: () -> Unit = {},
    onOpenAndroidSettings: () -> Unit = {},
    onOpenDpcUpdateLink: () -> Unit = {}
) {
    PrimaryTheme {
        var selectedTab by rememberSaveable { mutableIntStateOf(TAB_HOME) }
        var vaultUnlocked by remember { mutableStateOf(false) }
        var vaultAuthError by remember { mutableStateOf<String?>(null) }
        var confirmStopCapture by remember { mutableStateOf(false) }
        var confirmPanicWipe by remember { mutableStateOf(false) }

        val context = LocalContext.current
        val activity = context as? FragmentActivity
        val audioListState = rememberLazyListState()
        val snackbarHostState = remember { SnackbarHostState() }
        var lockFlagEnabled by remember { mutableStateOf(BiometricAppLockManager.isLockEnforced(context)) }

        LaunchedEffect(selectedTab) {
            lockFlagEnabled = BiometricAppLockManager.isLockEnforced(context)
            if (selectedTab == TAB_VAULT && !lockFlagEnabled) {
                vaultUnlocked = true
                vaultAuthError = null
            }
        }

        BackHandler(enabled = selectedTab != TAB_HOME) {
            selectedTab = TAB_HOME
        }

        LaunchedEffect(uiState.storageNotice, uiState.lastExportedAudio) {
            val notice = uiState.storageNotice ?: return@LaunchedEffect
            val exported = uiState.lastExportedAudio
            val isImportant = exported != null ||
                notice.startsWith("Cannot") ||
                notice.startsWith("Load failed") ||
                notice.startsWith("Failed")
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = notice,
                actionLabel = if (exported != null) "Share" else null,
                withDismissAction = true,
                duration = if (isImportant) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed && exported != null) {
                onShareExportedAudio(exported)
            }
            onClearStorageNotice()
            onClearExportFeedback()
        }

        val triggerVaultUnlock = {
            val enforced = BiometricAppLockManager.isLockEnforced(context)
            lockFlagEnabled = enforced
            if (!enforced || activity == null) {
                vaultUnlocked = true
                vaultAuthError = null
                selectedTab = TAB_VAULT
            } else {
                vaultAuthError = null
                BiometricAppLockManager.authenticate(
                    activity = activity,
                    onSuccess = {
                        vaultUnlocked = true
                        vaultAuthError = null
                        selectedTab = TAB_VAULT
                    },
                    onError = { msg -> vaultAuthError = msg }
                )
            }
        }

        val bleHost = uiState.bleHostState
        val bleReady = bleHost.bleState == BleConnectionState.READY
        val subtitleText = when {
            bleReady -> "BLE LINKED · ENCRYPTED"
            bleHost.isAdvertising -> "BLE ADVERTISING · READY TO PAIR"
            else -> "STANDALONE OFFLINE · AES-256"
        }
        val subtitleColor = when {
            bleReady -> SecondMindColors.EmeraldPrivacy
            bleHost.isAdvertising -> SecondMindColors.AmberHighlight
            else -> SecondMindColors.CyanAccent
        }

        Scaffold(
            containerColor = SecondMindColors.Canvas,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                Surface(color = SecondMindColors.TopBarSurface) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(SecondMindColors.EmeraldContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Shield,
                                        contentDescription = null,
                                        tint = SecondMindColors.EmeraldPrivacy,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Column {
                                    Text(
                                        text = when (selectedTab) {
                                            TAB_VAULT -> "Vault Archive"
                                            TAB_AI -> "AI & Models"
                                            TAB_SETTINGS -> "Vault Settings"
                                            else -> "Sovereign Vault"
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = SecondMindColors.PrimaryInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = subtitleText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = subtitleColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            val pillLabel = when {
                                uiState.capture.state.isActiveSession -> "Mic Live"
                                bleReady -> "BLE Linked"
                                bleHost.isAdvertising -> "Advertising"
                                !bleHost.lastHostError.isNullOrBlank() -> "BLE Off"
                                else -> "Offline"
                            }
                            val pillDot = when {
                                uiState.capture.state.isActiveSession -> SecondMindColors.EmeraldPrivacy
                                bleReady -> SecondMindColors.EmeraldPrivacy
                                bleHost.isAdvertising -> SecondMindColors.AmberHighlight
                                !bleHost.lastHostError.isNullOrBlank() -> SecondMindColors.CoralAlert
                                else -> SecondMindColors.MutedText
                            }
                            val pillBg = when {
                                uiState.capture.state.isActiveSession || bleReady -> SecondMindColors.EmeraldContainer
                                bleHost.isAdvertising -> SecondMindColors.AmberContainer
                                !bleHost.lastHostError.isNullOrBlank() -> SecondMindColors.HeroCoralSoft
                                else -> SecondMindColors.CardSurface
                            }
                            StatusPill(
                                label = pillLabel,
                                dotColor = pillDot,
                                containerColor = pillBg
                            )
                        }
                        HorizontalDivider(thickness = 0.75.dp, color = SecondMindColors.HairlineBorder)
                    }
                }
            },
            bottomBar = {
                Surface(color = SecondMindColors.TopBarSurface) {
                    Column {
                        HorizontalDivider(thickness = 0.75.dp, color = SecondMindColors.HairlineBorder)
                        NavigationBar(
                            containerColor = SecondMindColors.TopBarSurface,
                            tonalElevation = 0.dp
                        ) {
                            val itemColors = NavigationBarItemDefaults.colors(
                                selectedIconColor = SecondMindColors.PrimaryInk,
                                selectedTextColor = SecondMindColors.PrimaryInk,
                                unselectedIconColor = SecondMindColors.MutedText,
                                unselectedTextColor = SecondMindColors.MutedText,
                                indicatorColor = SecondMindColors.CardElevated
                            )
                            NavigationBarItem(
                                selected = selectedTab == TAB_HOME,
                                onClick = { selectedTab = TAB_HOME },
                                colors = itemColors,
                                icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                                label = { Text("Home", maxLines = 1) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == TAB_VAULT,
                                onClick = {
                                    if (!uiState.sovereignSettings.vaultTabEnabled) {
                                        selectedTab = TAB_VAULT
                                    } else if (BiometricAppLockManager.isLockEnforced(context) && !vaultUnlocked) {
                                        triggerVaultUnlock()
                                    } else {
                                        vaultUnlocked = true
                                        selectedTab = TAB_VAULT
                                    }
                                },
                                colors = itemColors,
                                icon = {
                                    Icon(
                                        if (uiState.sovereignSettings.vaultTabEnabled) Icons.Default.Storage else Icons.Default.Lock,
                                        contentDescription = "Vault"
                                    )
                                },
                                label = { Text("Vault", maxLines = 1) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == TAB_AI,
                                onClick = { selectedTab = TAB_AI },
                                colors = itemColors,
                                icon = { Icon(Icons.Default.Memory, contentDescription = "AI & Models") },
                                label = { Text("AI & Models", maxLines = 1) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == TAB_SETTINGS,
                                onClick = { selectedTab = TAB_SETTINGS },
                                colors = itemColors,
                                icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                                label = { Text("Settings", maxLines = 1) }
                            )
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
                    VaultSectionCard(
                        containerColor = SecondMindColors.BlueSoftContainer,
                        borderColor = SecondMindColors.CyanAccent,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            "Companion Pairing Request · ${pending.clientDeviceName}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = SecondMindColors.PrimaryInk
                        )
                        Text(
                            pending.sasCode,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = SecondMindColors.CyanAccent
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SoftPillButton(
                                text = "Approve",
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

                vaultAuthError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.CoralAlert,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                when (selectedTab) {
                    TAB_HOME -> SovereignApplianceDashboard(
                        uiState = uiState,
                        liveMeterFlow = liveMeterFlow,
                        onRequestPermissions = onRequestPermissions,
                        onRequestBleHostPermissions = onRequestBleHostPermissions,
                        onStartRemoteBleHost = onStartRemoteBleHost,
                        onSetBlePairingWindow = onSetBlePairingWindow,
                        onOpenModelManager = onOpenModelManager,
                        onLoadModel = onLoadModel,
                        onUnloadModel = onUnloadModel,
                        onLoadAllModels = onLoadAllModels,
                        onSetAutoLoadAllModels = onSetAutoLoadAllModels,
                        onInstallAiRuntime = onInstallAiRuntime,
                        onCancelAiRuntimeInstall = onCancelAiRuntimeInstall,
                        onConfirmAiRuntimeInstall = onConfirmAiRuntimeInstall,
                        onStartListening = onStartListening,
                        onPauseStandby = onPauseStandby,
                        onResumeStandby = onResumeStandby,
                        onRequestStopListening = { confirmStopCapture = true },
                        onClearCaptureError = onClearCaptureError,
                        onBookmarkActiveMoment = onBookmarkActiveMoment,
                        onRunPendingAsrNow = onRunPendingAsrNow,
                        onRetryAllFailedAsr = onRetryAllFailedAsr,
                        onPurgeExpiredAudioNow = onPurgeExpiredAudioNow,
                        onSetPrivacyKillSwitch = onSetPrivacyKillSwitch,
                        onOpenSettings = { selectedTab = TAB_SETTINGS },
                        onOpenAiModels = { selectedTab = TAB_AI },
                        onOpenTimeline = {
                            if (!uiState.sovereignSettings.vaultTabEnabled) {
                                selectedTab = TAB_VAULT
                            } else if (BiometricAppLockManager.isLockEnforced(context) && !vaultUnlocked) {
                                triggerVaultUnlock()
                            } else {
                                vaultUnlocked = true
                                selectedTab = TAB_VAULT
                            }
                        }
                    )

                    TAB_VAULT -> SovereignVaultArchiveTab(
                        uiState = uiState,
                        isVaultTabEnabled = uiState.sovereignSettings.vaultTabEnabled,
                        isUnlocked = !lockFlagEnabled || vaultUnlocked,
                        listState = audioListState,
                        playbackProgressFlow = playbackProgressFlow,
                        onUnlock = triggerVaultUnlock,
                        onSetVaultTabEnabledLocal = onSetVaultTabEnabledLocal,
                        onRenameSession = onRenameSession,
                        onOpenDailyBriefing = onOpenDailyBriefing,
                        onOpenExecutiveHub = { onOpenExecutiveHub(0) },
                        onOpenJournalHub = onOpenJournalHub,
                        onOpenExecutiveDirectory = onOpenExecutiveDirectory,
                        onOpenVoiceProfiles = onOpenVoiceProfiles,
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
                        onOpenSettings = { selectedTab = TAB_SETTINGS },
                        onAskQuestion = onAskQuestion,
                        onStopAskAi = onStopAskAi,
                        onClearAskAnswer = onStartNewAskSession
                    )

                    TAB_AI -> SovereignAiModelsTab(
                        uiState = uiState,
                        onRefreshLocalAiRuntime = onRefreshLocalAiRuntime,
                        onReleaseTransientAiModels = onReleaseTransientAiModels,
                        onRunNightDeepBriefNow = onRunNightDeepBriefNow,
                        onOpenModelManager = onOpenModelManager,
                        onOpenBenchmarkLab = onOpenBenchmarkLab,
                        onSetAsrBackendId = onSetAsrBackendId,
                        onSetAsrLanguage = onSetAsrLanguage,
                        onSetAsrScriptMode = onSetAsrScriptMode,
                        onSetPreferredLlmModelId = onSetPreferredLlmModelId,
                        onSetEmbeddingBackendId = onSetEmbeddingBackendId,
                        onSetDeviceTierOverride = onSetDeviceTierOverride,
                        onSetEnableMtp = onSetEnableMtp,
                        onSetEodThinkingBudget = onSetEodThinkingBudget,
                        onSetLlmProvider = onSetLlmProvider,
                        onSetUseStreamingAsr = onSetUseStreamingAsr,
                        onSetAutoTranscribe = onSetAutoTranscribe,
                        onSetAutoExtractMemory = onSetAutoExtractMemory,
                        onLoadAllModels = onLoadAllModels,
                        onSetAutoLoadAllModels = onSetAutoLoadAllModels
                    )

                    else -> SovereignSettingsTab(
                        uiState = uiState,
                        lockFlagEnabled = lockFlagEnabled,
                        onToggleLockFlag = { enabled ->
                            BiometricAppLockManager.setLockFeatureFlag(context, enabled)
                            lockFlagEnabled = enabled
                            if (!enabled) {
                                vaultUnlocked = true
                                vaultAuthError = null
                            } else {
                                vaultUnlocked = false
                            }
                        },
                        onOpenBatterySettings = onOpenBatterySettings,
                        onOpenAppSettings = onOpenAppSettings,
                        onOpenPrivacySecurity = onOpenPrivacySecurity,
                        onSetVadThreshold = onSetVadThreshold,
                        onSetSilenceTimeoutMs = onSetSilenceTimeoutMs,
                        onSetMaxSegmentDurationMs = onSetMaxSegmentDurationMs,
                        onSetAudioSource = onSetAudioSource,
                        onSetPrivacyKillSwitch = onSetPrivacyKillSwitch,
                        onSetAudioRetentionPolicy = onSetAudioRetentionPolicy,
                        onPurgeExpiredAudioNow = onPurgeExpiredAudioNow,
                        onOpenRolePicker = onOpenRolePicker,
                        onRequestPanicWipe = { confirmPanicWipe = true },
                        onRequestBleHostPermissions = onRequestBleHostPermissions,
                        onStartRemoteBleHost = onStartRemoteBleHost,
                        onStopRemoteBleHost = onStopRemoteBleHost,
                        onSetBlePairingWindow = onSetBlePairingWindow,
                        onUnpairRemotePrimary = onUnpairRemotePrimary,
                        kioskRestrictions = kioskRestrictions,
                        onAdminGestureTap = onAdminGestureTap,
                        onOpenAndroidSettings = onOpenAndroidSettings,
                        onOpenDpcUpdateLink = onOpenDpcUpdateLink
                    )
                }
            }
        }

        if (confirmStopCapture) {
            AlertDialog(
                onDismissRequest = { confirmStopCapture = false },
                containerColor = SecondMindColors.CardSurface,
                title = { Text("Stop Sovereign Vault listening?", color = SecondMindColors.PrimaryInk) },
                text = {
                    Text(
                        "Microphone capture will stop and any queued speech will finish local ASR, diarization, and shred.",
                        color = SecondMindColors.MutedText
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmStopCapture = false
                        onStopListening()
                    }) { Text("Stop Capture", color = SecondMindColors.CoralAlert, fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmStopCapture = false }) {
                        Text("Keep Listening", color = SecondMindColors.PrimaryInk)
                    }
                }
            )
        }

        if (confirmPanicWipe) {
            AlertDialog(
                onDismissRequest = { confirmPanicWipe = false },
                containerColor = SecondMindColors.CardSurface,
                title = { Text("Panic InfoSec Wipe?", color = SecondMindColors.CoralAlert) },
                text = {
                    Text(
                        "This permanently shreds all encrypted audio, local transcripts, executive notes, and BLE pairings on this Vault.",
                        color = SecondMindColors.MutedText
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmPanicWipe = false
                        onWipeAllLocalData()
                    }) { Text("Shred Everything", color = SecondMindColors.CoralAlert, fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmPanicWipe = false }) {
                        Text("Cancel", color = SecondMindColors.PrimaryInk)
                    }
                }
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Cohesive Dark Vault Design Primitives
// ---------------------------------------------------------------------------

@Composable
private fun VaultSectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = SecondMindColors.PrimaryInk
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = SecondMindColors.MutedText
            )
        }
    }
}

@Composable
private fun VaultSectionCard(
    modifier: Modifier = Modifier,
    containerColor: Color = SecondMindColors.CardSurface,
    borderColor: Color = SecondMindColors.HairlineBorder,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(
            width = if (borderColor == SecondMindColors.HairlineBorder) 0.75.dp else 1.dp,
            color = if (borderColor == SecondMindColors.HairlineBorder) borderColor.copy(alpha = 0.85f) else borderColor
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun VaultSegmentedTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = SecondMindColors.CardElevated,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            labels.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) SecondMindColors.PrimaryInk else Color.Transparent)
                        .clickable { onSelect(idx) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) Color.White else SecondMindColors.PrimaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun VaultCompactRamStrip(
    residency: com.personalai.primary.ai.runtime.RuntimeResidencySnapshot,
    actionLabel: String,
    actionContainerColor: Color = SecondMindColors.PrimaryInk,
    actionContentColor: Color = Color.White,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val limitMb = residency.activeProfile.hardPssLimitMb.coerceAtLeast(1)
    val pssRatio = (residency.totalPssMb.toFloat() / limitMb).coerceIn(0f, 1f)
    val withinBudget = residency.totalPssMb <= residency.activeProfile.hardPssLimitMb

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = SecondMindColors.CardSurface,
        border = BorderStroke(0.75.dp, SecondMindColors.HairlineBorder.copy(alpha = 0.85f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "RAM ${residency.totalPssMb} / ${residency.activeProfile.hardPssLimitMb} MB",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        text = "· ${residency.activeProfile.label.substringBefore(" •")} (${"%.0f".format(residency.detectedRamGb)}GB)",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.MutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                SoftPillButton(
                    text = actionLabel,
                    compact = true,
                    containerColor = actionContainerColor,
                    contentColor = actionContentColor,
                    onClick = onAction
                )
            }
            LinearProgressIndicator(
                progress = { pssRatio },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = if (withinBudget) SecondMindColors.EmeraldPrivacy else SecondMindColors.CoralAlert,
                trackColor = SecondMindColors.CardElevated
            )
        }
    }
}

@Composable
private fun VaultSelectableOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) SecondMindColors.BlueSoftContainer else SecondMindColors.CardElevated,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 0.75.dp,
            color = if (selected) SecondMindColors.CyanAccent else SecondMindColors.HairlineBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = SecondMindColors.PrimaryInk
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.MutedText
                )
            }
            if (selected) {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "Selected",
                    tint = SecondMindColors.CyanAccent,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun vaultDarkChipColors() = galleryFilterChipColors(onWhiteCard = true)

@Composable
private fun vaultDarkSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = SecondMindColors.EmeraldPrivacy,
    uncheckedThumbColor = Color.White,
    uncheckedTrackColor = SecondMindColors.CardElevated,
    uncheckedBorderColor = SecondMindColors.HairlineBorder
)

@Composable
private fun ApplianceStatTile(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = SecondMindColors.CardElevated,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(0.5.dp, SecondMindColors.HairlineBorder),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = SecondMindColors.PrimaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = SecondMindColors.MutedText,
                maxLines = 1
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Tab 0 — Home (Appliance Dashboard)
// ---------------------------------------------------------------------------

@Composable
private fun SovereignApplianceDashboard(
    uiState: SovereignVaultUiState,
    liveMeterFlow: StateFlow<SovereignLiveMeter>,
    onRequestPermissions: () -> Unit,
    onRequestBleHostPermissions: () -> Unit,
    onStartRemoteBleHost: () -> Unit,
    onSetBlePairingWindow: (Boolean) -> Unit,
    onOpenModelManager: () -> Unit,
    onLoadModel: (LocalModelStatus) -> Unit,
    onUnloadModel: (LocalModelStatus) -> Unit,
    onLoadAllModels: () -> Unit,
    onSetAutoLoadAllModels: (Boolean) -> Unit,
    onInstallAiRuntime: () -> Unit,
    onCancelAiRuntimeInstall: () -> Unit,
    onConfirmAiRuntimeInstall: (android.app.Activity?, androidx.activity.result.ActivityResultLauncher<androidx.activity.result.IntentSenderRequest>) -> Unit,
    onStartListening: () -> Unit,
    onPauseStandby: () -> Unit,
    onResumeStandby: () -> Unit,
    onRequestStopListening: () -> Unit,
    onClearCaptureError: () -> Unit,
    onBookmarkActiveMoment: () -> Unit,
    onRunPendingAsrNow: () -> Unit,
    onRetryAllFailedAsr: () -> Unit,
    onPurgeExpiredAudioNow: () -> Unit,
    onSetPrivacyKillSwitch: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAiModels: () -> Unit,
    onOpenTimeline: () -> Unit
) {
    val cap = uiState.capture
    val pipe = uiState.pipeline
    val meter by liveMeterFlow.collectAsStateWithLifecycle()
    val isActive = cap.state.isActiveSession
    val isPaused = cap.state == SovereignCaptureState.PAUSED_STANDBY
    val bleHost = uiState.bleHostState
    val pairing = uiState.blePairingState
    val bleConnected = bleHost.bleState == BleConnectionState.READY
    val hasMic = uiState.permissions.hasMicPermission
    val hasBlePerms = uiState.permissions.hasBleHostPermissions
    val hasModels = uiState.residencySnapshot.asrResident ||
        uiState.residencySnapshot.llmResident ||
        uiState.localModels.any { it.isPresent }
    val thermalSevere = uiState.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE || pipe.thermalPaused
    val needsAiRuntimePack = uiState.aiRuntimeState !is AiRuntimeInstallState.Installed &&
        uiState.aiRuntimeState !is AiRuntimeInstallState.Checking
    var pendingUnloadModel by remember { mutableStateOf<LocalModelStatus?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (uiState.sovereignSettings.privacyKillSwitch) {
            item {
                VaultSectionCard(
                    containerColor = SecondMindColors.HeroCoralSoft,
                    borderColor = SecondMindColors.CoralAlert
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.MicOff, contentDescription = null, tint = SecondMindColors.CoralAlert, modifier = Modifier.size(20.dp))
                            Column {
                                Text("Hardware Mic Kill-Switch Active", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.CoralAlert)
                                Text("All microphone capture is blocked.", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.PrimaryInk)
                            }
                        }
                        SoftPillButton(
                            text = "Re-enable",
                            compact = true,
                            containerColor = SecondMindColors.CardSurface,
                            contentColor = SecondMindColors.PrimaryInk,
                            onClick = { onSetPrivacyKillSwitch(false) }
                        )
                    }
                }
            }
        }

        if (needsAiRuntimePack) {
            item {
                AiRuntimePackCard(
                    state = uiState.aiRuntimeState,
                    isDarkVault = false,
                    onInstall = onInstallAiRuntime,
                    onCancel = onCancelAiRuntimeInstall,
                    onConfirmIntent = onConfirmAiRuntimeInstall
                )
            }
        }

        if (!hasMic || !hasModels || !hasBlePerms) {
            item {
                VaultSectionCard(
                    containerColor = SecondMindColors.AmberContainer,
                    borderColor = SecondMindColors.AmberHighlight.copy(alpha = 0.55f)
                ) {
                    Text(
                        "Setup Checklist",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.AmberHighlight
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!hasMic) {
                            SoftPillButton(text = "Grant Mic", icon = Icons.Default.Mic, compact = true, containerColor = SecondMindColors.CardSurface, contentColor = SecondMindColors.PrimaryInk, onClick = onRequestPermissions)
                        }
                        if (!hasBlePerms) {
                            SoftPillButton(text = "Grant BLE", icon = Icons.Default.Bluetooth, compact = true, containerColor = SecondMindColors.CardSurface, contentColor = SecondMindColors.PrimaryInk, onClick = onRequestBleHostPermissions)
                        }
                        if (!hasModels) {
                            SoftPillButton(text = "Install Models", icon = Icons.Default.Download, compact = true, containerColor = SecondMindColors.CardSurface, contentColor = SecondMindColors.PrimaryInk, onClick = onOpenModelManager)
                        }
                    }
                }
            }
        }

        // Model Manager-style compact RAM strip
        item {
            VaultCompactRamStrip(
                residency = uiState.residencySnapshot,
                actionLabel = "Models",
                actionContainerColor = SecondMindColors.PrimaryInk,
                actionContentColor = Color.White,
                onAction = onOpenModelManager
            )
        }

        // Card 1: Capture & Companion Control
        item {
            VaultSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            Icons.Default.Bluetooth,
                            contentDescription = null,
                            tint = if (bleConnected) SecondMindColors.EmeraldPrivacy else SecondMindColors.CyanAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("Capture & Companion", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                    }
                    val (linkLabel, linkDot, linkBg) = when {
                        bleConnected -> Triple("Tunnel Live", SecondMindColors.EmeraldPrivacy, SecondMindColors.EmeraldContainer)
                        bleHost.isAdvertising -> Triple("Advertising", SecondMindColors.AmberHighlight, SecondMindColors.AmberContainer)
                        !bleHost.lastHostError.isNullOrBlank() -> Triple("BLE Error", SecondMindColors.CoralAlert, SecondMindColors.HeroCoralSoft)
                        else -> Triple("BLE Standby", SecondMindColors.MutedText, SecondMindColors.CardElevated)
                    }
                    StatusPill(label = linkLabel, dotColor = linkDot, containerColor = linkBg)
                }

                if (!cap.lastError.isNullOrBlank()) {
                    Surface(
                        color = SecondMindColors.HeroCoralSoft,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.75.dp, SecondMindColors.CoralAlert.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = SecondMindColors.CoralAlert, modifier = Modifier.size(18.dp))
                            Text(
                                text = cap.lastError,
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondMindColors.PrimaryInk,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onClearCaptureError, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                Text("Dismiss", color = SecondMindColors.CoralAlert, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                if (!bleConnected && !bleHost.lastHostError.isNullOrBlank()) {
                    Text(
                        text = bleHost.lastHostError,
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.CoralAlert
                    )
                }

                Text(
                    text = if (isActive) {
                        "${formatHumanEnum(cap.state.name)} · ${cap.captureTitle.ifBlank { cap.captureMode.displayName }} · ${cap.sessionClipsCount} clip(s)"
                    } else {
                        "Idle · Ready for local capture or encrypted Companion trigger"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondMindColors.MutedText
                )

                if (isActive) {
                    LinearProgressIndicator(
                        progress = { meter.vadProbability.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = SecondMindColors.EmeraldPrivacy,
                        trackColor = SecondMindColors.Canvas
                    )
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!isActive) {
                        SoftPillButton(
                            text = "Start Mic",
                            icon = Icons.Default.Mic,
                            compact = true,
                            containerColor = SecondMindColors.EmeraldPrivacy,
                            contentColor = Color.White,
                            enabled = !uiState.sovereignSettings.privacyKillSwitch,
                            onClick = onStartListening
                        )
                    } else {
                        if (isPaused) {
                            SoftPillButton(text = "Resume", icon = Icons.Default.PlayArrow, compact = true, containerColor = SecondMindColors.EmeraldPrivacy, contentColor = Color.White, onClick = onResumeStandby)
                        } else {
                            SoftPillButton(text = "Pause", icon = Icons.Default.Pause, compact = true, containerColor = SecondMindColors.CardElevated, contentColor = SecondMindColors.PrimaryInk, onClick = onPauseStandby)
                        }
                        SoftPillButton(text = "Bookmark", icon = Icons.Default.Add, compact = true, containerColor = SecondMindColors.BlueSoftContainer, contentColor = SecondMindColors.CyanAccent, onClick = onBookmarkActiveMoment)
                        SoftPillButton(text = "End & Process", icon = Icons.Default.Stop, compact = true, containerColor = SecondMindColors.HeroCoralSoft, contentColor = SecondMindColors.CoralAlert, onClick = onRequestStopListening)
                    }

                    if (uiState.sovereignSettings.vaultTabEnabled) {
                        SoftPillButton(
                            text = "Timeline",
                            icon = Icons.Default.AutoAwesome,
                            compact = true,
                            containerColor = SecondMindColors.BlueSoftContainer,
                            contentColor = SecondMindColors.CyanAccent,
                            onClick = onOpenTimeline
                        )
                    } else {
                        StatusPill(
                            label = "Vault Locked (Private)",
                            dotColor = SecondMindColors.CoralAlert,
                            containerColor = SecondMindColors.HeroCoralSoft
                        )
                    }
                    if (!bleHost.isHosting && hasBlePerms) {
                        SoftPillButton(text = "Start BLE Host", icon = Icons.Default.Bluetooth, compact = true, containerColor = SecondMindColors.BlueSoftContainer, contentColor = SecondMindColors.CyanAccent, onClick = onStartRemoteBleHost)
                    } else if (bleHost.isHosting && !pairing.isPaired && !pairing.pairingWindowOpen) {
                        SoftPillButton(text = "Open Pairing", icon = Icons.Default.Bluetooth, compact = true, containerColor = SecondMindColors.AmberContainer, contentColor = SecondMindColors.AmberHighlight, onClick = { onSetBlePairingWindow(true) })
                    }
                }
            }
        }

        // Card 2: System & AI Readiness
        item {
            VaultSectionCard(
                borderColor = if (thermalSevere) SecondMindColors.AmberHighlight else SecondMindColors.HairlineBorder
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.BatteryChargingFull, contentDescription = null, tint = SecondMindColors.EmeraldPrivacy, modifier = Modifier.size(18.dp))
                        Text("System & AI Readiness", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                    }
                    StatusPill(
                        label = if (thermalSevere) "Thermal Cooldown" else "Nominal",
                        dotColor = if (thermalSevere) SecondMindColors.AmberHighlight else SecondMindColors.EmeraldPrivacy,
                        containerColor = if (thermalSevere) SecondMindColors.AmberContainer else SecondMindColors.EmeraldContainer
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
                        label = "Free Space",
                        modifier = Modifier.weight(1f)
                    )
                    ApplianceStatTile(
                        value = "${uiState.residencySnapshot.totalPssMb} MB",
                        label = "Model RAM",
                        modifier = Modifier.weight(1f)
                    )
                }

                val activeLlm = uiState.residencySnapshot.activeLlmModelId ?: uiState.primarySettings.preferredLlmModelId
                val activeAsr = uiState.primarySettings.asrBackendId.displayName
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "LLM: $activeLlm · ASR: $activeAsr",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.MutedText,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    SoftPillButton(
                        text = "Models",
                        icon = Icons.Default.Memory,
                        compact = true,
                        containerColor = SecondMindColors.BlueSoftContainer,
                        contentColor = SecondMindColors.CyanAccent,
                        onClick = onOpenModelManager
                    )
                }

                if (thermalSevere) {
                    Text(
                        "Thermal limit reached — inference paused temporarily while encrypted audio stays safe in queue.",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.AmberHighlight
                    )
                }
            }
        }

        // Card 2b: Local AI Models (Status + Direct Load / Unload with Confirm)
        item {
            val res = uiState.residencySnapshot
            val downloadedModels = remember(uiState.localModels) {
                val categoryOrder = mapOf(
                    AiModelCategory.LLM to 0,
                    AiModelCategory.ASR to 1,
                    AiModelCategory.EMBEDDINGS to 2,
                    AiModelCategory.SPEAKER to 3
                )
                uiState.localModels
                    .filter { it.isPresent && !it.spec.isVirtualSharedLlm }
                    .sortedWith(compareBy({ categoryOrder[it.spec.category] ?: 9 }, { it.spec.displayName }))
            }
            val llmDownloaded = downloadedModels.any { it.spec.category == AiModelCategory.LLM }
            val asrDownloaded = downloadedModels.any { it.spec.category == AiModelCategory.ASR }
            val embDownloaded = downloadedModels.any { it.spec.category == AiModelCategory.EMBEDDINGS }
            val speakerDownloaded = downloadedModels.any { it.spec.category == AiModelCategory.SPEAKER }
            val isCompact4Gb = res.activeProfile.isLowRamCompact
            val anyModelLoaded = res.llmResident || res.asrResident || res.embeddingResident || res.speakerResident
            val hasUnloadedCoreModel = if (isCompact4Gb) {
                !anyModelLoaded && downloadedModels.isNotEmpty()
            } else {
                (llmDownloaded && !res.llmResident) ||
                    (asrDownloaded && !res.asrResident) ||
                    (embDownloaded && !res.embeddingResident) ||
                    (speakerDownloaded && !res.speakerResident)
            }

            VaultSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Memory, contentDescription = null, tint = SecondMindColors.CyanAccent, modifier = Modifier.size(18.dp))
                        Text("Local AI Models", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (downloadedModels.isNotEmpty()) {
                            if (uiState.isLoadingAllModels || uiState.busyModelIds.isNotEmpty()) {
                                SoftPillButton(
                                    text = if (uiState.isLoadingAllModels) "Loading All…" else "Loading…",
                                    compact = true,
                                    enabled = false,
                                    containerColor = SecondMindColors.CardElevated,
                                    contentColor = SecondMindColors.MutedText,
                                    onClick = {}
                                )
                            } else if (hasUnloadedCoreModel) {
                                SoftPillButton(
                                    text = if (isCompact4Gb) "Load Compact" else "Load All",
                                    icon = Icons.Default.PlayArrow,
                                    compact = true,
                                    containerColor = SecondMindColors.EmeraldPrivacy,
                                    contentColor = Color.White,
                                    onClick = onLoadAllModels
                                )
                            } else {
                                val loadedPillLabel = when {
                                    isCompact4Gb && uiState.primarySettings.autoLoadAllModels -> "4GB Solo · Auto"
                                    isCompact4Gb -> "4GB Solo · Active"
                                    uiState.primarySettings.autoLoadAllModels -> "All Loaded · Auto"
                                    else -> "All Loaded"
                                }
                                StatusPill(
                                    label = loadedPillLabel,
                                    dotColor = SecondMindColors.EmeraldPrivacy,
                                    containerColor = SecondMindColors.EmeraldContainer
                                )
                            }
                        }
                        SoftPillButton(
                            text = "Manage",
                            compact = true,
                            containerColor = SecondMindColors.BlueSoftContainer,
                            contentColor = SecondMindColors.CyanAccent,
                            onClick = onOpenModelManager
                        )
                    }
                }

                if (uiState.isLoadingAllModels || uiState.busyModelIds.isNotEmpty() || uiState.loadingStatusText != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = SecondMindColors.CyanAccent,
                            trackColor = SecondMindColors.CardElevated
                        )
                        uiState.loadingStatusText?.let { statusText ->
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.CyanAccent
                            )
                        }
                    }
                }

                // Auto-Load All Models toggle row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Auto-Load All Models",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = SecondMindColors.PrimaryInk
                        )
                        Text(
                            if (isCompact4Gb) {
                                "4GB solo mode: keeps 1 compact model loaded at a time"
                            } else {
                                "Automatically load & recover models if unloaded"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText
                        )
                    }
                    Switch(
                        checked = uiState.primarySettings.autoLoadAllModels,
                        onCheckedChange = onSetAutoLoadAllModels,
                        colors = vaultDarkSwitchColors()
                    )
                }

                // Category readiness pills
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val catStatuses = listOf(
                        Triple("Text LLM", res.llmResident, llmDownloaded),
                        Triple("Speech ASR", res.asrResident, asrDownloaded),
                        Triple("Search Emb", res.embeddingResident, embDownloaded)
                    )
                    catStatuses.forEach { (label, loaded, downloaded) ->
                        val suffix = when {
                            loaded -> "Loaded"
                            downloaded -> "Ready"
                            else -> "Missing"
                        }
                        val dot = when {
                            loaded -> SecondMindColors.EmeraldPrivacy
                            downloaded -> SecondMindColors.AmberHighlight
                            else -> SecondMindColors.MutedText
                        }
                        val bg = when {
                            loaded -> SecondMindColors.EmeraldContainer
                            downloaded -> SecondMindColors.AmberContainer
                            else -> SecondMindColors.CardElevated
                        }
                        StatusPill(label = "$label: $suffix", dotColor = dot, containerColor = bg)
                    }
                }

                if (downloadedModels.isEmpty()) {
                    Text(
                        "No local models downloaded yet. Open Model Manager to download models matched to your Vault RAM.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.MutedText
                    )
                    SoftPillButton(
                        text = "Download Models",
                        icon = Icons.Default.Download,
                        compact = true,
                        containerColor = SecondMindColors.CyanAccent,
                        contentColor = Color.White,
                        onClick = onOpenModelManager
                    )
                } else {
                    downloadedModels.forEachIndexed { idx, model ->
                        val isLoaded = when (model.spec.category) {
                            AiModelCategory.LLM -> res.llmResident && res.activeLlmModelId.equals(model.spec.id, ignoreCase = true)
                            AiModelCategory.ASR -> res.asrResident && res.activeAsrBackend?.wireId.equals(model.spec.id, ignoreCase = true)
                            AiModelCategory.EMBEDDINGS -> res.embeddingResident && res.activeEmbeddingModelId.equals(model.spec.id, ignoreCase = true)
                            AiModelCategory.SPEAKER -> res.speakerResident && model.spec.id == SpeakerEmbeddingService.EMBEDDING_MODEL_ID
                        }
                        val isBusy = model.spec.id in uiState.busyModelIds
                        val categoryLabel = when (model.spec.category) {
                            AiModelCategory.LLM -> "Text LLM"
                            AiModelCategory.ASR -> "Speech ASR"
                            AiModelCategory.EMBEDDINGS -> "Search Emb"
                            AiModelCategory.SPEAKER -> "Speaker"
                        }
                        val sizeLabel = if (model.sizeBytes > 0L) formatStorageBytes(model.sizeBytes) else "~${model.spec.approxDownloadSizeMb} MB"

                        if (idx > 0) {
                            HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(if (isLoaded) SecondMindColors.EmeraldPrivacy else SecondMindColors.AmberHighlight)
                                    )
                                    Text(
                                        text = model.spec.displayName,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = SecondMindColors.PrimaryInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "$categoryLabel · $sizeLabel · ${if (isLoaded) "Loaded in RAM" else "On Disk"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isLoaded) SecondMindColors.EmeraldPrivacy else SecondMindColors.MutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (isBusy) {
                                SoftPillButton(
                                    text = "Working…",
                                    compact = true,
                                    enabled = false,
                                    containerColor = SecondMindColors.CardElevated,
                                    contentColor = SecondMindColors.MutedText,
                                    onClick = {}
                                )
                            } else if (isLoaded) {
                                SoftPillButton(
                                    text = "Unload",
                                    compact = true,
                                    containerColor = SecondMindColors.HeroCoralSoft,
                                    contentColor = SecondMindColors.CoralAlert,
                                    onClick = { pendingUnloadModel = model }
                                )
                            } else {
                                SoftPillButton(
                                    text = "Load",
                                    compact = true,
                                    containerColor = SecondMindColors.EmeraldPrivacy,
                                    contentColor = Color.White,
                                    onClick = { onLoadModel(model) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Card 3: Local AI Pipeline & FIFO Queue
        item {
            VaultSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Pipeline & Queue", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                    Text(
                        text = if (pipe.estimatedSecondsRemaining > 0) "~${pipe.estimatedSecondsRemaining}s left" else formatHumanEnum(pipe.currentStageName),
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.CyanAccent,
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = if (pipe.thermalPaused) SecondMindColors.AmberHighlight else SecondMindColors.CyanAccent,
                        trackColor = SecondMindColors.Canvas
                    )
                }
                if (pipe.queueItems.isNotEmpty()) {
                    pipe.queueItems.take(2).forEach { q ->
                        Text(
                            "#${q.queuePosition} · ${q.sessionTitle} — ${formatHumanEnum(q.stageName)} (~${q.estimatedSecondsRemaining}s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.PrimaryInk
                        )
                    }
                } else {
                    Text(
                        "${uiState.pendingAsrCount} pending · ${uiState.failedAsrCount} failed · ${uiState.totalSyncedCount} processed",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.MutedText
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftPillButton(text = "Process Queue", icon = Icons.Default.Refresh, compact = true, containerColor = SecondMindColors.CardElevated, contentColor = SecondMindColors.PrimaryInk, onClick = onRunPendingAsrNow)
                    if (uiState.failedAsrCount > 0) {
                        SoftPillButton(text = "Retry Failed (${uiState.failedAsrCount})", compact = true, containerColor = SecondMindColors.AmberContainer, contentColor = SecondMindColors.AmberHighlight, onClick = onRetryAllFailedAsr)
                    }
                    SoftPillButton(text = "AI Tab", compact = true, containerColor = SecondMindColors.CardElevated, contentColor = SecondMindColors.MutedText, onClick = onOpenAiModels)
                }
            }
        }

        // Compact Retention Summary Strip (Kill-Switch & Panic Wipe live once in Settings)
        item {
            val shreddedCount = uiState.segmentsWithTranscripts.count { it.segment.audioDeleted }
            VaultSectionCard(containerColor = SecondMindColors.CardElevated) {
                Text(
                    "Auto-Shred: ${formatHumanEnum(uiState.primarySettings.audioRetentionPolicy.name)} · $shreddedCount verified shredded · ${uiState.activeAudioChunkCount} pending (${formatStorageBytes(uiState.activeAudioBytes)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.MutedText
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftPillButton(text = "Shred Eligible", icon = Icons.Default.DeleteOutline, compact = true, containerColor = SecondMindColors.CardSurface, contentColor = SecondMindColors.PrimaryInk, onClick = onPurgeExpiredAudioNow)
                    SoftPillButton(text = "Security Settings", icon = Icons.Default.Settings, compact = true, containerColor = SecondMindColors.CardSurface, contentColor = SecondMindColors.CyanAccent, onClick = onOpenSettings)
                }
            }
        }
    }

    pendingUnloadModel?.let { model ->
        val autoOn = uiState.primarySettings.autoLoadAllModels
        AlertDialog(
            onDismissRequest = { pendingUnloadModel = null },
            containerColor = SecondMindColors.CardSurface,
            title = {
                Text("Unload ${model.spec.displayName}?", color = SecondMindColors.PrimaryInk)
            },
            text = {
                Text(
                    if (autoOn) {
                        "This frees Vault RAM immediately. Auto-Load All Models is ON, so this model will reload automatically unless Auto-Load is turned off."
                    } else {
                        "This frees Vault RAM immediately. The next chat or transcription needing this model will take a few seconds to reload it from disk."
                    },
                    color = SecondMindColors.MutedText
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (autoOn) {
                        TextButton(onClick = {
                            val target = model
                            pendingUnloadModel = null
                            onSetAutoLoadAllModels(false)
                            onUnloadModel(target)
                        }) {
                            Text("Unload & Disable Auto", color = SecondMindColors.CoralAlert, fontWeight = FontWeight.Bold)
                        }
                    }
                    TextButton(onClick = {
                        val target = model
                        pendingUnloadModel = null
                        onUnloadModel(target)
                    }) {
                        Text("Unload", color = SecondMindColors.CoralAlert, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUnloadModel = null }) {
                    Text("Keep Loaded", color = SecondMindColors.PrimaryInk)
                }
            }
        )
    }
}

// ---------------------------------------------------------------------------
// Tab 1 — Vault (Quick Hubs + Sessions + Raw Transcripts)
// ---------------------------------------------------------------------------

@Composable
private fun SovereignVaultArchiveTab(
    uiState: SovereignVaultUiState,
    isVaultTabEnabled: Boolean,
    isUnlocked: Boolean,
    listState: LazyListState,
    playbackProgressFlow: StateFlow<Float>,
    onUnlock: () -> Unit,
    onSetVaultTabEnabledLocal: (Boolean) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onOpenDailyBriefing: () -> Unit,
    onOpenExecutiveHub: () -> Unit,
    onOpenJournalHub: () -> Unit,
    onOpenExecutiveDirectory: () -> Unit,
    onOpenVoiceProfiles: () -> Unit,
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
    onOpenSettings: () -> Unit,
    onAskQuestion: (String) -> Unit,
    onStopAskAi: () -> Unit,
    onClearAskAnswer: () -> Unit
) {
    // Hard zero-leak privacy shield when disabled from companion settings (no counts, titles, or snippets rendered).
    if (!isVaultTabEnabled) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            VaultSectionCard(
                containerColor = SecondMindColors.CardSurface,
                borderColor = SecondMindColors.CoralAlert.copy(alpha = 0.4f)
            ) {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = null,
                    tint = SecondMindColors.CoralAlert,
                    modifier = Modifier.size(32.dp)
                )
                Text(
                    "Vault Reading Disabled",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = SecondMindColors.PrimaryInk
                )
                Text(
                    "Viewing transcripts, sessions, and notes on this Android Vault is disabled for privacy. Re-enable 'Android Vault Tab Access' from your paired iPhone or Mac Companion Settings to unlock.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondMindColors.MutedText
                )
                if (!uiState.blePairingState.isPaired) {
                    SoftPillButton(
                        text = "Re-enable Locally",
                        icon = Icons.Default.Lock,
                        containerColor = SecondMindColors.CyanAccent,
                        contentColor = Color.White,
                        onClick = { onSetVaultTabEnabledLocal(true) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
        return
    }

    if (!isUnlocked) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            VaultSectionCard {
                Icon(Icons.Default.Lock, contentDescription = null, tint = SecondMindColors.CyanAccent, modifier = Modifier.size(28.dp))
                Text("Vault Locked", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                Text(
                    "App Lock feature flag is enabled. Authenticate with biometrics or device PIN to browse your local archive.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondMindColors.MutedText
                )
                SoftPillButton(
                    text = "Unlock Vault",
                    icon = Icons.Default.Lock,
                    containerColor = SecondMindColors.CyanAccent,
                    contentColor = Color.White,
                    onClick = onUnlock,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        return
    }

    var modeIdx by rememberSaveable { mutableIntStateOf(0) } // 0 = Capture Hub (default), 1 = Timeline, 2 = Clips
    var hubFilter by rememberSaveable { mutableStateOf("ALL") }
    var hubSearch by rememberSaveable { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<ConversationSessionEntity?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val shortDateFmt = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }

    val transcriptCount = remember(uiState.segmentsWithTranscripts) {
        uiState.segmentsWithTranscripts.count { !it.transcript?.text.isNullOrBlank() }
    }
    val allHubSessions = remember(uiState.allSessions, uiState.recentMeetings, uiState.recentJournalAndQuickSessions) {
        if (uiState.allSessions.isNotEmpty()) {
            uiState.allSessions
        } else {
            (uiState.recentMeetings + uiState.recentJournalAndQuickSessions)
                .distinctBy { it.sessionId }
                .sortedByDescending { maxOf(it.updatedAtMs, it.startTimestampMs) }
        }
    }
    val clipCountsBySession = remember(uiState.segmentsWithTranscripts) {
        uiState.segmentsWithTranscripts.groupingBy { it.segment.sessionId }.eachCount()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Spacer(Modifier.height(6.dp))
        VaultSegmentedTabs(
            labels = listOf(
                "Capture Hub (${allHubSessions.size})",
                "Timeline ($transcriptCount)",
                "Clips (${uiState.segmentsWithTranscripts.size})"
            ),
            selectedIndex = modeIdx,
            onSelect = { modeIdx = it },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        if (modeIdx == 0) {
            val filteredSessions = remember(allHubSessions, hubFilter, hubSearch) {
                val q = hubSearch.trim().lowercase(Locale.getDefault())
                allHubSessions.filter { s ->
                    val modeOk = when (hubFilter) {
                        "MEETING" -> s.captureMode == CaptureMode.MEETING
                        "AMBIENT" -> s.captureMode == CaptureMode.AMBIENT
                        "JOURNALS" -> s.captureMode == CaptureMode.VOICE_JOURNAL || s.captureMode == CaptureMode.QUICK_CAPTURE
                        else -> true
                    }
                    if (!modeOk) return@filter false
                    if (q.isEmpty()) return@filter true
                    val origin = when {
                        s.captureDevice.equals("MACOS", ignoreCase = true) || s.sourceDeviceId.startsWith("mac_", ignoreCase = true) || s.sessionId.startsWith("mac_") -> "mac"
                        s.captureDevice.equals("IPHONE", ignoreCase = true) || s.sourceDeviceId.startsWith("iphone", ignoreCase = true) || s.sessionId.startsWith("ip_") -> "iphone"
                        else -> "vault"
                    }
                    s.title.lowercase(Locale.getDefault()).contains(q) ||
                        s.captureMode.displayName.lowercase(Locale.getDefault()).contains(q) ||
                        origin.contains(q)
                }
            }
            val grouped = remember(filteredSessions) {
                val nowCal = java.util.Calendar.getInstance()
                val todayYear = nowCal.get(java.util.Calendar.YEAR)
                val todayDay = nowCal.get(java.util.Calendar.DAY_OF_YEAR)
                val yestCal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
                val weekStartMs = java.util.Calendar.getInstance().apply {
                    add(java.util.Calendar.DAY_OF_YEAR, -6)
                    set(java.util.Calendar.HOUR_OF_DAY, 0)
                    set(java.util.Calendar.MINUTE, 0)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                }.timeInMillis

                val today = mutableListOf<ConversationSessionEntity>()
                val yesterday = mutableListOf<ConversationSessionEntity>()
                val thisWeek = mutableListOf<ConversationSessionEntity>()
                val earlier = mutableListOf<ConversationSessionEntity>()
                for (s in filteredSessions) {
                    val ts = maxOf(s.updatedAtMs, s.startTimestampMs)
                    if (ts <= 0L) {
                        earlier.add(s)
                        continue
                    }
                    val cal = java.util.Calendar.getInstance().apply { timeInMillis = ts }
                    when {
                        cal.get(java.util.Calendar.YEAR) == todayYear && cal.get(java.util.Calendar.DAY_OF_YEAR) == todayDay -> today.add(s)
                        cal.get(java.util.Calendar.YEAR) == yestCal.get(java.util.Calendar.YEAR) && cal.get(java.util.Calendar.DAY_OF_YEAR) == yestCal.get(java.util.Calendar.DAY_OF_YEAR) -> yesterday.add(s)
                        ts >= weekStartMs -> thisWeek.add(s)
                        else -> earlier.add(s)
                    }
                }
                buildList {
                    if (today.isNotEmpty()) add("Today" to today)
                    if (yesterday.isNotEmpty()) add("Yesterday" to yesterday)
                    if (thisWeek.isNotEmpty()) add("This Week" to thisWeek)
                    if (earlier.isNotEmpty()) add("Earlier" to earlier)
                }
            }
            val filterOptions = listOf(
                "ALL" to "All (${allHubSessions.size})",
                "MEETING" to "Meetings (${allHubSessions.count { it.captureMode == CaptureMode.MEETING }})",
                "AMBIENT" to "Ambient (${allHubSessions.count { it.captureMode == CaptureMode.AMBIENT }})",
                "JOURNALS" to "Journals (${allHubSessions.count { it.captureMode == CaptureMode.VOICE_JOURNAL || it.captureMode == CaptureMode.QUICK_CAPTURE }})"
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
            ) {
                // Organized Intelligence Hubs card (moved out of Timeline/Clips)
                item {
                    VaultSectionCard {
                        Text(
                            "INTELLIGENCE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = SecondMindColors.MutedText
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SoftPillButton(text = "Daily Brief", icon = Icons.Default.AutoAwesome, compact = true, containerColor = SecondMindColors.BlueSoftContainer, contentColor = SecondMindColors.CyanAccent, onClick = onOpenDailyBriefing)
                            SoftPillButton(text = "Executive", icon = Icons.Default.Insights, compact = true, containerColor = SecondMindColors.CardElevated, contentColor = SecondMindColors.PrimaryInk, onClick = onOpenExecutiveHub)
                            SoftPillButton(text = "Journal", icon = Icons.AutoMirrored.Filled.MenuBook, compact = true, containerColor = SecondMindColors.CardElevated, contentColor = SecondMindColors.PrimaryInk, onClick = onOpenJournalHub)
                            SoftPillButton(text = "People (${uiState.peopleCount})", icon = Icons.Default.Groups, compact = true, containerColor = SecondMindColors.CardElevated, contentColor = SecondMindColors.PrimaryInk, onClick = onOpenExecutiveDirectory)
                            SoftPillButton(text = "Voices (${uiState.voiceProfiles.size})", icon = Icons.Default.RecordVoiceOver, compact = true, containerColor = SecondMindColors.CardElevated, contentColor = SecondMindColors.PrimaryInk, onClick = onOpenVoiceProfiles)
                        }
                    }
                }

                item {
                    OutlinedTextField(
                        value = hubSearch,
                        onValueChange = { hubSearch = it },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SecondMindColors.CyanAccent,
                            unfocusedBorderColor = SecondMindColors.HairlineBorder,
                            focusedContainerColor = SecondMindColors.CardSurface,
                            unfocusedContainerColor = SecondMindColors.CardSurface,
                            focusedTextColor = SecondMindColors.PrimaryInk,
                            unfocusedTextColor = SecondMindColors.PrimaryInk,
                            cursorColor = SecondMindColors.CyanAccent
                        ),
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = SecondMindColors.MutedText, modifier = Modifier.size(18.dp)) },
                        trailingIcon = {
                            if (hubSearch.isNotEmpty()) {
                                IconButton(onClick = { hubSearch = "" }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear", tint = SecondMindColors.MutedText, modifier = Modifier.size(16.dp))
                                }
                            }
                        },
                        placeholder = { Text("Search sessions, titles, devices…", color = SecondMindColors.MutedText, style = MaterialTheme.typography.bodySmall) }
                    )
                }

                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        filterOptions.forEach { (code, label) ->
                            val selected = hubFilter == code
                            SoftPillButton(
                                text = label,
                                compact = true,
                                containerColor = if (selected) SecondMindColors.CyanAccent else SecondMindColors.CardSurface,
                                contentColor = if (selected) Color.White else SecondMindColors.PrimaryInk,
                                onClick = { hubFilter = code }
                            )
                        }
                    }
                }

                if (grouped.isEmpty()) {
                    item {
                        VaultSectionCard {
                            Text("No captures match this filter", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                            Text(
                                "Start Ambient or Meeting capture on the Vault, Mac, or record a Voice Journal from your iPhone Companion — everything unifies here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondMindColors.MutedText
                            )
                        }
                    }
                } else {
                    grouped.forEach { (bucketTitle, sessions) ->
                        item(key = "hdr_$bucketTitle") {
                            Text(
                                "${bucketTitle.uppercase(Locale.getDefault())} (${sessions.size})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = SecondMindColors.MutedText,
                                modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                            )
                        }
                        items(sessions, key = { it.sessionId }) { session ->
                            val originLabel = when {
                                session.captureDevice.equals("MACOS", ignoreCase = true) ||
                                    session.sourceDeviceId.startsWith("mac_", ignoreCase = true) ||
                                    session.sessionId.startsWith("mac_") -> "Mac"
                                session.captureDevice.equals("IPHONE", ignoreCase = true) ||
                                    session.sourceDeviceId.startsWith("iphone", ignoreCase = true) ||
                                    session.sessionId.startsWith("ip_") -> "iPhone"
                                else -> "Vault"
                            }
                            val accentColor = when (session.captureMode) {
                                CaptureMode.MEETING -> Color(0xFFF26D5B)
                                CaptureMode.VOICE_JOURNAL, CaptureMode.QUICK_CAPTURE -> Color(0xFFA78BFA)
                                else -> SecondMindColors.CyanAccent
                            }
                            val ts = maxOf(session.updatedAtMs, session.startTimestampMs)
                            val whenText = if (ts > 0L) {
                                if (bucketTitle == "Today" || bucketTitle == "Yesterday") timeFmt.format(Date(ts))
                                else shortDateFmt.format(Date(ts))
                            } else ""
                            val clips = clipCountsBySession[session.sessionId] ?: 0
                            val metaLine = buildList {
                                add(session.captureMode.displayName)
                                if (whenText.isNotEmpty()) add(whenText)
                                if (clips > 0) add("$clips clip${if (clips == 1) "" else "s"}")
                                add(formatHumanEnum(session.processingState))
                            }.joinToString(" · ")

                            VaultSectionCard(
                                modifier = Modifier.clickable {
                                    when (session.captureMode) {
                                        CaptureMode.MEETING -> onOpenMeetingDetail(session.sessionId)
                                        CaptureMode.VOICE_JOURNAL, CaptureMode.QUICK_CAPTURE -> onOpenJournalDetail(session.sessionId)
                                        else -> modeIdx = 1
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        session.title.ifBlank { session.captureMode.displayName },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = SecondMindColors.PrimaryInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            renameDraft = session.title.ifBlank { session.captureMode.displayName }
                                            renameTarget = session
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = "Rename Session",
                                            tint = SecondMindColors.MutedText,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    StatusPill(
                                        label = originLabel,
                                        dotColor = accentColor,
                                        containerColor = SecondMindColors.CardElevated
                                    )
                                }
                                Text(
                                    metaLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SecondMindColors.MutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        } else if (modeIdx == 1) {
            SovereignTranscriptTimelineView(
                uiState = uiState,
                onToggleAudioPlayback = onToggleAudioPlayback,
                onAskQuestion = onAskQuestion,
                onStopAskAi = onStopAskAi,
                onClearAskAnswer = onClearAskAnswer
            )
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

    renameTarget?.let { session ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Rename Session", color = SecondMindColors.PrimaryInk) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    placeholder = { Text("Session title") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameDraft.trim().isNotEmpty(),
                    onClick = {
                        val clean = renameDraft.trim()
                        val sid = session.sessionId
                        renameTarget = null
                        onRenameSession(sid, clean)
                    }
                ) {
                    Text("Save", color = SecondMindColors.CyanAccent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Cancel", color = SecondMindColors.MutedText)
                }
            }
        )
    }
}

@Composable
private fun SovereignTranscriptTimelineView(
    uiState: SovereignVaultUiState,
    onToggleAudioPlayback: (SyncedSegmentEntity) -> Unit,
    onAskQuestion: (String) -> Unit,
    onStopAskAi: () -> Unit,
    onClearAskAnswer: () -> Unit
) {
    val formatter = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }
    val dayFmt = remember { SimpleDateFormat("EEE, MMM d", Locale.getDefault()) }
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    var askDraft by rememberSaveable { mutableStateOf("") }
    var searchDraft by rememberSaveable { mutableStateOf("") }
    var lastQuestionSent by rememberSaveable { mutableStateOf("") }
    var elapsedSec by remember { mutableIntStateOf(0) }

    val chronological = remember(uiState.segmentsWithTranscripts, searchDraft) {
        val q = searchDraft.trim().lowercase(Locale.getDefault())
        uiState.segmentsWithTranscripts
            .filter { row ->
                val text = row.transcript?.text.orEmpty()
                if (text.isBlank()) return@filter false
                if (q.isEmpty()) return@filter true
                text.lowercase(Locale.getDefault()).contains(q) ||
                    row.transcript?.speakerLabel.orEmpty().lowercase(Locale.getDefault()).contains(q)
            }
            .sortedBy { it.segment.startTimestampMs }
    }

    val memState = uiState.sharedMemoryUiState
    val isAsking = memState.memoryStatus.isAnswering || uiState.askStartedAtMs != null
    val streamingText = memState.streamingAskText
    val latestAnswer = memState.latestAskAiAnswer
    val askError = uiState.askError

    LaunchedEffect(isAsking, uiState.askStartedAtMs) {
        val startMs = uiState.askStartedAtMs ?: run {
            elapsedSec = 0
            return@LaunchedEffect
        }
        while (isAsking) {
            elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(0)
            delay(1_000L)
        }
    }

    val commonPrompts = remember {
        listOf(
            "Summarize" to "Summarize the key takeaways from my recent transcripts in crisp bullets.",
            "Action Items" to "List all action items, owners, and deadlines from my transcripts.",
            "Decisions" to "What confirmed decisions versus tentative ideas came up?",
            "Risks & Blockers" to "What risks or unresolved blockers were mentioned?",
            "Follow-up Email" to "Draft a concise follow-up email summarizing next steps.",
            "Deadlines" to "Extract every date, deadline, and time commitment mentioned.",
            "Key Quotes" to "Pull the 3 most important verbatim quotes with speakers.",
            "Vault Status" to "Vault status"
        )
    }

    val sendAsk: (String) -> Unit = { q ->
        val clean = q.trim()
        if (clean.isNotEmpty()) {
            lastQuestionSent = clean
            onAskQuestion(clean)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Compact Search Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchDraft,
                onValueChange = { searchDraft = it },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(18.dp),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = SecondMindColors.CyanAccent,
                    unfocusedBorderColor = SecondMindColors.HairlineBorder,
                    focusedContainerColor = SecondMindColors.CardSurface,
                    unfocusedContainerColor = SecondMindColors.CardSurface,
                    focusedTextColor = SecondMindColors.PrimaryInk,
                    unfocusedTextColor = SecondMindColors.PrimaryInk,
                    cursorColor = SecondMindColors.CyanAccent
                ),
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = SecondMindColors.MutedText, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (searchDraft.isNotEmpty()) {
                        IconButton(onClick = { searchDraft = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Clear", tint = SecondMindColors.MutedText, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                placeholder = { Text("Search speaker or quote…", color = SecondMindColors.MutedText, style = MaterialTheme.typography.bodySmall) }
            )
            StatusPill(
                label = "${chronological.size}",
                dotColor = SecondMindColors.EmeraldPrivacy,
                containerColor = SecondMindColors.CardSurface
            )
        }

        // Chronological Transcript Chat Bubbles
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (chronological.isEmpty()) {
                item {
                    VaultSectionCard {
                        Text(
                            if (searchDraft.isBlank()) "No transcript messages yet" else "No matching quotes",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = SecondMindColors.PrimaryInk
                        )
                        Text(
                            if (searchDraft.isBlank()) {
                                "Start capturing speech on Home or sync from iPhone Companion to view your chronological transcript chat timeline."
                            } else {
                                "Try clearing your search filter to view all recorded speech bubbles."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.MutedText
                        )
                    }
                }
            } else {
                items(chronological.size, key = { idx -> "tl_${chronological[idx].segment.segmentId}" }) { idx ->
                    val item = chronological[idx]
                    val seg = item.segment
                    val tr = item.transcript ?: return@items
                    val dayLabel = dayFmt.format(Date(seg.startTimestampMs))
                    val prevDayLabel = if (idx > 0) dayFmt.format(Date(chronological[idx - 1].segment.startTimestampMs)) else null
                    if (dayLabel != prevDayLabel) {
                        Text(
                            text = dayLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = SecondMindColors.CyanAccent,
                            modifier = Modifier.padding(top = if (idx == 0) 0.dp else 6.dp, bottom = 2.dp)
                        )
                    }

                    val isPlaying = uiState.playingSegmentId == seg.segmentId
                    val speaker = tr.speakerLabel?.takeIf { it.isNotBlank() } ?: "Speaker"
                    val accent = when {
                        speaker.contains("1") -> SecondMindColors.CyanAccent
                        speaker.contains("2") -> SecondMindColors.EmeraldPrivacy
                        speaker.contains("3") -> SecondMindColors.AmberHighlight
                        else -> SecondMindColors.CyanAccent
                    }
                    val initial = speaker.firstOrNull()?.uppercaseChar()?.toString() ?: "S"

                    VaultSectionCard(
                        containerColor = SecondMindColors.CardSurface,
                        borderColor = accent.copy(alpha = 0.3f)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(initial, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = accent)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(speaker, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = accent, maxLines = 1)
                                Text(
                                    text = "${formatter.format(Date(seg.startTimestampMs))} · ${seg.captureMode.displayName}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SecondMindColors.MutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!seg.audioDeleted) {
                                IconButton(
                                    onClick = { onToggleAudioPlayback(seg) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                        contentDescription = if (isPlaying) "Stop clip" else "Play clip",
                                        tint = if (isPlaying) SecondMindColors.CoralAlert else SecondMindColors.CyanAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            SoftPillButton(
                                text = "Ask AI",
                                icon = Icons.Default.AutoAwesome,
                                compact = true,
                                containerColor = SecondMindColors.BlueSoftContainer,
                                contentColor = SecondMindColors.CyanAccent,
                                enabled = !isAsking,
                                onClick = {
                                    val snippet = tr.text.take(180)
                                    sendAsk("Regarding this quote by $speaker: \"$snippet\" — explain the context, decisions, or follow-ups.")
                                }
                            )
                        }
                        SelectionContainer {
                            Text(tr.text, style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                        }
                    }
                }
            }
        }

        // DOCKED, ALWAYS-VISIBLE AI Response Panel above the prompt rail
        if (isAsking || streamingText.isNotBlank() || latestAnswer != null || !askError.isNullOrBlank()) {
            val isErr = !askError.isNullOrBlank() && !isAsking
            Surface(
                color = if (isErr) SecondMindColors.HeroCoralSoft else SecondMindColors.CardSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isErr) SecondMindColors.CoralAlert.copy(alpha = 0.55f) else SecondMindColors.CyanAccent.copy(alpha = 0.45f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Column(
                    modifier = Modifier
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val header = when {
                            isAsking -> "${uiState.askStageLabel ?: "Vault AI Responding…"} (${elapsedSec}s)"
                            isErr -> "AI Request Failed"
                            else -> latestAnswer?.providerUsed ?: "Vault AI"
                        }
                        Text(
                            text = header,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isErr) SecondMindColors.CoralAlert else SecondMindColors.CyanAccent,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isAsking) {
                            TextButton(onClick = onStopAskAi, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                                Text("Stop", color = SecondMindColors.CoralAlert, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (latestAnswer != null) {
                                    TextButton(
                                        onClick = { clipboard.setText(AnnotatedString(latestAnswer.answer)) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                    ) {
                                        Text("Copy", color = SecondMindColors.CyanAccent, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (isErr && lastQuestionSent.isNotBlank()) {
                                    TextButton(
                                        onClick = { sendAsk(lastQuestionSent) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                    ) {
                                        Text("Retry", color = SecondMindColors.EmeraldPrivacy, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                TextButton(
                                    onClick = onClearAskAnswer,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text("Clear", color = SecondMindColors.MutedText, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    if (isAsking) {
                        if (streamingText.isBlank()) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                                color = SecondMindColors.CyanAccent,
                                trackColor = SecondMindColors.CardElevated
                            )
                            if (elapsedSec >= 6) {
                                Text(
                                    "Running locally on CPU — typically takes 12–30s on-device. You can Stop anytime.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SecondMindColors.MutedText
                                )
                            }
                        } else {
                            MarkdownText(
                                text = streamingText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = SecondMindColors.PrimaryInk
                            )
                        }
                    } else if (isErr) {
                        Text(askError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
                    } else if (latestAnswer != null) {
                        Text(latestAnswer.question, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                        SelectionContainer {
                            MarkdownText(
                                text = latestAnswer.answer,
                                style = MaterialTheme.typography.bodyMedium,
                                color = SecondMindColors.PrimaryInk
                            )
                        }
                    }
                }
            }
        }

        // Collapsible Quick Prompts rail so Timeline stays clean and scannable
        var showQuickPrompts by rememberSaveable { mutableStateOf(false) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = showQuickPrompts,
                onClick = { showQuickPrompts = !showQuickPrompts },
                colors = vaultDarkChipColors(),
                border = BorderStroke(0.5.dp, SecondMindColors.CyanAccent.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(50),
                label = {
                    Text(
                        if (showQuickPrompts) "Hide Prompts" else "Quick Prompts",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.CyanAccent
                    )
                }
            )
            if (showQuickPrompts) {
                commonPrompts.forEach { (label, prompt) ->
                    FilterChip(
                        selected = false,
                        enabled = !isAsking,
                        onClick = { sendAsk(prompt) },
                        colors = vaultDarkChipColors(),
                        border = BorderStroke(0.5.dp, SecondMindColors.CyanAccent.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(50),
                        label = { Text(label, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent) }
                    )
                }
            }
        }

        // Bottom Ask composer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = askDraft,
                onValueChange = { askDraft = it },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(24.dp),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = SecondMindColors.CyanAccent,
                    unfocusedBorderColor = SecondMindColors.HairlineBorder,
                    focusedContainerColor = SecondMindColors.CardSurface,
                    unfocusedContainerColor = SecondMindColors.CardSurface,
                    focusedTextColor = SecondMindColors.PrimaryInk,
                    unfocusedTextColor = SecondMindColors.PrimaryInk,
                    cursorColor = SecondMindColors.CyanAccent
                ),
                placeholder = { Text("Ask about these transcripts…", color = SecondMindColors.MutedText, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    val q = askDraft.trim()
                    if (q.isNotEmpty() && !isAsking) {
                        askDraft = ""
                        sendAsk(q)
                    }
                })
            )
            if (isAsking) {
                SoftPillButton(
                    text = "Stop",
                    icon = Icons.Default.Stop,
                    compact = true,
                    containerColor = SecondMindColors.HeroCoralSoft,
                    contentColor = SecondMindColors.CoralAlert,
                    onClick = onStopAskAi
                )
            } else {
                SoftPillButton(
                    text = "Ask",
                    icon = Icons.Default.AutoAwesome,
                    compact = true,
                    enabled = askDraft.isNotBlank(),
                    containerColor = SecondMindColors.PrimaryInk,
                    contentColor = Color.White,
                    onClick = {
                        val q = askDraft.trim()
                        if (q.isNotEmpty()) {
                            askDraft = ""
                            sendAsk(q)
                        }
                    }
                )
            }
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
    val chipColors = vaultDarkChipColors()

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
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
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = SecondMindColors.CyanAccent,
                    unfocusedBorderColor = SecondMindColors.HairlineBorder,
                    focusedContainerColor = SecondMindColors.CardSurface,
                    unfocusedContainerColor = SecondMindColors.CardSurface,
                    focusedTextColor = SecondMindColors.PrimaryInk,
                    unfocusedTextColor = SecondMindColors.PrimaryInk,
                    cursorColor = SecondMindColors.CyanAccent
                ),
                placeholder = { Text("Search transcripts or clip #…", color = SecondMindColors.MutedText, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = SecondMindColors.MutedText) },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search", tint = SecondMindColors.MutedText)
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
                    .padding(top = 4.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "ALL" to "All Modes",
                    "AMBIENT" to "Ambient",
                    "MEETING" to "Meetings",
                    "IPHONE" to "iPhone Sync",
                    "VOICE_JOURNAL" to "Journal",
                    "QUICK_CAPTURE" to "Quick"
                ).forEach { (key, label) ->
                    FilterChip(
                        selected = uiState.modeFilter == key,
                        onClick = { onModeFilterChange(key) },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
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
                    containerColor = SecondMindColors.BlueSoftContainer,
                    contentColor = SecondMindColors.CyanAccent,
                    onClick = onRunPendingAsrNow
                )
                SoftPillButton(
                    text = if (uiState.failedAsrCount > 0) "Retry Failed (${uiState.failedAsrCount})" else "Retry Failed",
                    compact = true,
                    containerColor = if (uiState.failedAsrCount > 0) SecondMindColors.HeroCoralSoft else SecondMindColors.CardSurface,
                    contentColor = if (uiState.failedAsrCount > 0) SecondMindColors.CoralAlert else SecondMindColors.MutedText,
                    onClick = onRetryAllFailedAsr
                )
            }
            if (uiState.pipeline.isTranscribing) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = SecondMindColors.CyanAccent,
                    trackColor = SecondMindColors.CardElevated
                )
            }
        }

        if (uiState.segmentsWithTranscripts.isEmpty()) {
            item {
                val hasFilters = uiState.searchQuery.isNotBlank() || uiState.languageFilter != "ALL" || uiState.modeFilter != "ALL"
                VaultSectionCard {
                    if (uiState.totalSyncedCount > 0 && hasFilters) {
                        Text("No clips match your current filter.", fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                        SoftPillButton(
                            text = "Clear Filters",
                            compact = true,
                            containerColor = SecondMindColors.CardElevated,
                            contentColor = SecondMindColors.PrimaryInk,
                            onClick = {
                                onSearchQueryChange("")
                                onLanguageFilterChange("ALL")
                                onModeFilterChange("ALL")
                            }
                        )
                    } else {
                        Text("No captured clips yet.", fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                        Text(
                            "Tap Start Mic on the Home tab and speak — Silero VAD captures speech locally and in-process ASR transcribes it offline.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.MutedText
                        )
                        SoftPillButton(text = "Open Settings", compact = true, containerColor = SecondMindColors.CardElevated, contentColor = SecondMindColors.CyanAccent, onClick = onOpenSettings)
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
                val origin = when {
                    isFromIphone -> "iPhone"
                    effectiveMode == CaptureMode.VOICE_JOURNAL || effectiveMode == CaptureMode.QUICK_CAPTURE -> "Historical"
                    else -> "Android"
                }

                VaultSectionCard(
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
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.CyanAccent,
                                maxLines = 1
                            )
                            Text(
                                text = "${formatter.format(Date(seg.startTimestampMs))} • ${effectiveMode.displayName} • $origin",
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
                            "Transcribing via ${uiState.primarySettings.asrBackendId.displayName}…",
                            color = SecondMindColors.CyanAccent,
                            style = MaterialTheme.typography.bodySmall
                        )
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = SecondMindColors.CyanAccent,
                            trackColor = SecondMindColors.CardElevated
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
                                AsrProcessingStatus.PENDING -> "Queued for local offline transcription…"
                                AsrProcessingStatus.PROCESSING -> "Transcribing in-process…"
                                AsrProcessingStatus.FAILED -> if (seg.audioDeleted) {
                                    "ASR Failed (audio pruned): ${seg.asrError ?: "Audio was deleted before transcription"}"
                                } else {
                                    "ASR Failed (audio preserved): ${seg.asrError ?: "Unknown error"}"
                                }
                                AsrProcessingStatus.COMPLETED -> "No transcript text"
                            },
                            color = if (seg.asrStatus == AsrProcessingStatus.FAILED) SecondMindColors.CoralAlert else SecondMindColors.MutedText,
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
                            color = SecondMindColors.EmeraldPrivacy,
                            trackColor = SecondMindColors.CardElevated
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
                                contentColor = if (isPlaying) SecondMindColors.CoralAlert else SecondMindColors.PrimaryInk,
                                onClick = { onToggleAudioPlayback(seg) }
                            )
                            SoftPillButton(
                                text = if (isExporting) "Saving" else "Save",
                                icon = Icons.Default.Download,
                                compact = true,
                                enabled = !isExporting,
                                containerColor = SecondMindColors.CardElevated,
                                contentColor = SecondMindColors.PrimaryInk,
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
                            text = if (tr != null) "Audio chunk pruned — transcript & memories preserved." else "Raw audio chunk deleted.",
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
            title = { Text("Delete audio for clip #${seg.sequenceNumber}?", color = SecondMindColors.PrimaryInk) },
            text = { Text("Deletes the encrypted WAV (${formatStorageBytes(seg.wavSizeBytes)}). Your transcript and extracted memories remain intact.", color = SecondMindColors.MutedText) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteAudioSegment = null
                    onDeleteSpecificChunkAudio(seg)
                }) { Text("Delete Audio", color = SecondMindColors.CoralAlert) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAudioSegment = null }) { Text("Cancel", color = SecondMindColors.PrimaryInk) }
            }
        )
    }
}

// ---------------------------------------------------------------------------
// Tab 2 — AI & Models (Dedicated Dark Controls)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SovereignAiModelsTab(
    uiState: SovereignVaultUiState,
    onRefreshLocalAiRuntime: () -> Unit,
    onReleaseTransientAiModels: () -> Unit,
    onRunNightDeepBriefNow: () -> Unit,
    onOpenModelManager: () -> Unit,
    onOpenBenchmarkLab: () -> Unit,
    onSetAsrBackendId: (AsrBackendId) -> Unit,
    onSetAsrLanguage: (AsrLanguageMode) -> Unit,
    onSetAsrScriptMode: (AsrScriptMode) -> Unit,
    onSetPreferredLlmModelId: (String) -> Unit,
    onSetEmbeddingBackendId: (EmbeddingBackendId) -> Unit,
    onSetDeviceTierOverride: (DeviceTierOverride) -> Unit,
    onSetEnableMtp: (Boolean) -> Unit,
    onSetEodThinkingBudget: (Int) -> Unit,
    onSetLlmProvider: (LlmProviderType) -> Unit,
    onSetUseStreamingAsr: (Boolean) -> Unit,
    onSetAutoTranscribe: (Boolean) -> Unit,
    onSetAutoExtractMemory: (Boolean) -> Unit,
    onLoadAllModels: () -> Unit = {},
    onSetAutoLoadAllModels: (Boolean) -> Unit = {}
) {
    val pri = uiState.primarySettings
    val sv = uiState.sovereignSettings
    val chipColors = vaultDarkChipColors()
    val switchColors = vaultDarkSwitchColors()
    val res = uiState.residencySnapshot

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))

        // Model Manager-style RAM strip
        VaultCompactRamStrip(
            residency = res,
            actionLabel = if (res.llmResident || res.embeddingResident) "Free RAM" else "Refresh",
            actionContainerColor = if (res.llmResident || res.embeddingResident) SecondMindColors.HeroCoralSoft else SecondMindColors.CardElevated,
            actionContentColor = if (res.llmResident || res.embeddingResident) SecondMindColors.CoralAlert else SecondMindColors.PrimaryInk,
            onAction = if (res.llmResident || res.embeddingResident) onReleaseTransientAiModels else onRefreshLocalAiRuntime
        )

        // Local AI Runtime Summary
        VaultSectionCard {
            VaultSectionHeader(
                "Local AI Runtime",
                subtitle = uiState.localAiNotice ?: "In-process LiteRT-LM & sherpa-onnx"
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ApplianceStatTile(value = if (res.llmResident) "Loaded" else "Idle", label = "LLM", modifier = Modifier.weight(1f))
                ApplianceStatTile(value = if (res.asrResident) "Loaded" else "Idle", label = "ASR", modifier = Modifier.weight(1f))
                ApplianceStatTile(value = "${uiState.localModels.count { it.isPresent }}", label = "Installed", modifier = Modifier.weight(1f))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftPillButton(text = "Model Manager", icon = Icons.Default.Memory, compact = true, containerColor = SecondMindColors.PrimaryInk, contentColor = Color.White, onClick = onOpenModelManager)
                SoftPillButton(text = "Benchmark Lab", compact = true, containerColor = SecondMindColors.CardElevated, contentColor = SecondMindColors.PrimaryInk, onClick = onOpenBenchmarkLab)
                SoftPillButton(text = "Refresh", icon = Icons.Default.Refresh, compact = true, containerColor = SecondMindColors.CardElevated, contentColor = SecondMindColors.PrimaryInk, onClick = onRefreshLocalAiRuntime)
            }
        }

        // ASR Configuration
        VaultSectionCard {
            VaultSectionHeader("Speech Recognition (ASR)", subtitle = "Offline transcription engine & Hinglish script")
            AsrBackendId.entries.forEach { backend ->
                val modelPresent = backend == AsrBackendId.ANDROID_ON_DEVICE_FALLBACK ||
                    (backend == AsrBackendId.GEMMA4_NATIVE_AUDIO && uiState.localModels.any { it.spec.category == AiModelCategory.LLM && it.isPresent }) ||
                    uiState.localModels.firstOrNull { it.spec.id == backend.wireId }?.isPresent == true
                VaultSelectableOptionRow(
                    title = "${backend.displayName}${if (modelPresent) " · Ready" else " · Not Downloaded"}",
                    subtitle = backend.subtitle,
                    selected = pri.asrBackendId == backend,
                    onClick = { onSetAsrBackendId(backend) }
                )
            }
            Text("Language Mode", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.MutedText)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AsrLanguageMode.entries.forEach { mode ->
                    FilterChip(
                        selected = pri.asrLanguageMode == mode,
                        onClick = { onSetAsrLanguage(mode) },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(mode.displayName, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
            Text("Hinglish Script", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.MutedText)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AsrScriptMode.entries.forEach { script ->
                    FilterChip(
                        selected = pri.asrScriptMode == script,
                        onClick = { onSetAsrScriptMode(script) },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(script.displayName, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Live Streaming Captions", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                    Text("Progressive partial transcripts during active capture.", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                }
                Switch(checked = sv.useStreamingAsr, onCheckedChange = onSetUseStreamingAsr, colors = switchColors)
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Auto-Transcribe New Speech", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                Switch(checked = pri.autoTranscribeSynced, onCheckedChange = onSetAutoTranscribe, colors = switchColors)
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Auto-Extract Memories", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                Switch(checked = pri.autoExtractMemory, onCheckedChange = onSetAutoExtractMemory, colors = switchColors)
            }
        }

        // LLM & Reasoning Configuration
        VaultSectionCard {
            VaultSectionHeader("LLM & Thinking Budget", subtitle = "On-device reasoning & nightly briefs")
            LlmProviderType.entries.forEach { llm ->
                VaultSelectableOptionRow(
                    title = llm.displayName,
                    subtitle = if (llm == LlmProviderType.LOCAL_LITERT_LM) {
                        "In-process Qwen3 / Gemma 4 / LFM3 via LiteRT-LM"
                    } else {
                        "Built-in deterministic fallback extractor"
                    },
                    selected = pri.llmProviderType == llm,
                    onClick = { onSetLlmProvider(llm) }
                )
            }

            if (pri.llmProviderType == LlmProviderType.LOCAL_LITERT_LM) {
                Text("Preferred Model", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.MutedText)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val llmSlots = listOf("auto" to "Auto (Tier Aware)") +
                        LocalModelScanner.CATALOG.filter { it.category == AiModelCategory.LLM }.map { it.id to it.displayName }
                    llmSlots.forEach { (id, label) ->
                        FilterChip(
                            selected = pri.preferredLlmModelId == id,
                            onClick = { onSetPreferredLlmModelId(id) },
                            colors = chipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Multi-Token Prediction (GPU MTP)", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                    Switch(checked = pri.enableMtp, onCheckedChange = onSetEnableMtp, colors = switchColors)
                }
                HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Load All Models", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                        Text("Automatically load installed models on startup and reload if somehow unloaded.", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                    }
                    Switch(checked = pri.autoLoadAllModels, onCheckedChange = onSetAutoLoadAllModels, colors = switchColors)
                }
                SoftPillButton(
                    text = if (uiState.isLoadingAllModels) "Loading All Models…" else "Load All Installed Models",
                    icon = Icons.Default.PlayArrow,
                    enabled = !uiState.isLoadingAllModels,
                    containerColor = SecondMindColors.EmeraldPrivacy,
                    contentColor = Color.White,
                    onClick = onLoadAllModels,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Thinking Token Budget (EOD & Analytical)", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.MutedText)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 256, 512, 1024, 2048).forEach { budget ->
                        FilterChip(
                            selected = pri.eodThinkingBudget == budget,
                            onClick = { onSetEodThinkingBudget(budget) },
                            colors = chipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text(if (budget == 0) "Off (0)" else "$budget tok", style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                SoftPillButton(
                    text = "Run Night EOD Deep Brief Now",
                    icon = Icons.Default.AutoAwesome,
                    compact = true,
                    containerColor = SecondMindColors.BlueSoftContainer,
                    contentColor = SecondMindColors.CyanAccent,
                    onClick = onRunNightDeepBriefNow
                )
            }
        }

        // Embeddings & Device Tier
        VaultSectionCard {
            VaultSectionHeader("Embeddings & Device Tier")
            Text("RAG Embedding Engine", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.MutedText)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                EmbeddingBackendId.entries.forEach { emb ->
                    FilterChip(
                        selected = pri.embeddingBackendId == emb,
                        onClick = { onSetEmbeddingBackendId(emb) },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(emb.displayName, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
            Text("Developer Device Tier Override", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.MutedText)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DeviceTierOverride.entries.forEach { tier ->
                    FilterChip(
                        selected = pri.deviceTierOverride == tier,
                        onClick = { onSetDeviceTierOverride(tier) },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(tier.displayName, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

// ---------------------------------------------------------------------------
// Tab 3 — Settings (4 Clean Non-Duplicate Dark Sections)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SovereignSettingsTab(
    uiState: SovereignVaultUiState,
    lockFlagEnabled: Boolean,
    onToggleLockFlag: (Boolean) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenPrivacySecurity: () -> Unit,
    onSetVadThreshold: (Float) -> Unit,
    onSetSilenceTimeoutMs: (Int) -> Unit,
    onSetMaxSegmentDurationMs: (Int) -> Unit,
    onSetAudioSource: (AudioSourcePreset) -> Unit,
    onSetPrivacyKillSwitch: (Boolean) -> Unit,
    onSetAudioRetentionPolicy: (AudioRetentionPolicy) -> Unit,
    onPurgeExpiredAudioNow: () -> Unit,
    onOpenRolePicker: () -> Unit,
    onRequestPanicWipe: () -> Unit,
    onRequestBleHostPermissions: () -> Unit,
    onStartRemoteBleHost: () -> Unit,
    onStopRemoteBleHost: () -> Unit,
    onSetBlePairingWindow: (Boolean) -> Unit,
    onUnpairRemotePrimary: () -> Unit,
    kioskRestrictions: KioskRestrictions = KioskRestrictions.standaloneDefaults(),
    onAdminGestureTap: () -> Unit = {},
    onOpenAndroidSettings: () -> Unit = {},
    onOpenDpcUpdateLink: () -> Unit = {}
) {
    val sv = uiState.sovereignSettings
    val pri = uiState.primarySettings
    val chipColors = vaultDarkChipColors()
    val switchColors = vaultDarkSwitchColors()
    var confirmSwitchRole by remember { mutableStateOf(false) }
    var confirmUnpairRemote by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))

        // Section 1: Companion BLE Link
        VaultSectionCard {
            val host = uiState.bleHostState
            val pairing = uiState.blePairingState
            val hasBlePerms = uiState.permissions.hasBleHostPermissions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                VaultSectionHeader("Companion BLE Link", subtitle = "Encrypted ECDH P-256 + AES-256-GCM", modifier = Modifier.weight(1f))
                StatusPill(
                    label = when {
                        host.bleState == BleConnectionState.READY -> "Linked"
                        host.isHosting && pairing.pairingWindowOpen -> "Pairing"
                        host.isHosting -> "Hosting"
                        else -> "Off"
                    },
                    dotColor = when {
                        host.bleState == BleConnectionState.READY -> SecondMindColors.EmeraldPrivacy
                        host.isHosting -> SecondMindColors.CyanAccent
                        else -> SecondMindColors.MutedText
                    },
                    containerColor = SecondMindColors.CardElevated
                )
            }

            if (!hasBlePerms) {
                SoftPillButton(
                    text = "Grant Bluetooth Permissions",
                    icon = Icons.Default.Bluetooth,
                    containerColor = SecondMindColors.CyanAccent,
                    contentColor = Color.White,
                    onClick = onRequestBleHostPermissions,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Host Encrypted BLE Server", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                        Text(
                            if (host.isHosting) "Broadcasting as ${pairing.serverDeviceName.ifBlank { "Sunbo Vault" }} (MTU ${host.negotiatedMtu})"
                            else "Off — standalone mode",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText
                        )
                    }
                    Switch(
                        checked = host.isHosting,
                        onCheckedChange = { enable -> if (enable) onStartRemoteBleHost() else onStopRemoteBleHost() },
                        colors = switchColors
                    )
                }

                if (host.isHosting) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Open Pairing Window (6-Digit SAS)", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                            Text("Enable briefly when pairing from iPhone or Mac.", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                        }
                        Switch(checked = pairing.pairingWindowOpen, onCheckedChange = onSetBlePairingWindow, colors = switchColors)
                    }
                }

                if (pairing.isPaired) {
                    val pairedSummary = if (pairing.pairedClients.size > 1) {
                        pairing.pairedClients.joinToString(", ") { it.clientName }
                    } else {
                        pairing.pairedClients.firstOrNull()?.clientName
                            ?: pairing.pairedClientName
                            ?: "Primary Companion"
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Paired: $pairedSummary",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.EmeraldPrivacy
                            )
                            Text("AES-256-GCM authenticated", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                        }
                        if (KioskPolicyRules.canPerformDestructiveAction(kioskRestrictions)) {
                            TextButton(onClick = { confirmUnpairRemote = true }) {
                                Text("Unpair", color = SecondMindColors.CoralAlert)
                            }
                        }
                    }
                }

                host.lastHostError?.let { err ->
                    Text(err, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CoralAlert)
                }
            }
        }

        // Section 2: Microphone, Silero VAD & Audio Retention
        VaultSectionCard {
            VaultSectionHeader("Capture, VAD & Retention", subtitle = "${uiState.activeAudioChunkCount} WAV files · ${formatStorageBytes(uiState.activeAudioBytes)}")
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

            Text("Silence Split Timeout: ${(draftSilence.toInt() / 100) * 100} ms", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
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
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(formatHumanEnum(preset.name), style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

            Text("Auto-Shred Retention Policy", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.MutedText)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AudioRetentionPolicy.entries.forEach { policy ->
                    FilterChip(
                        selected = pri.audioRetentionPolicy == policy,
                        onClick = { onSetAudioRetentionPolicy(policy) },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(formatHumanEnum(policy.name), style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
            SoftPillButton(
                text = "Shred Eligible Audio Now",
                icon = Icons.Default.DeleteOutline,
                compact = true,
                containerColor = SecondMindColors.CardElevated,
                contentColor = SecondMindColors.PrimaryInk,
                onClick = onPurgeExpiredAudioNow
            )
        }

        // Section 3: Privacy, Security & Power
        VaultSectionCard {
            VaultSectionHeader("Privacy, Security & Power", subtitle = "On-device encryption · SQLCipher AES-256")
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("App Lock Feature Flag", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                    Text(
                        if (lockFlagEnabled) "Enabled — biometric/PIN required for Vault."
                        else "Disabled by default — toggle on anytime without rebuilding.",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (lockFlagEnabled) SecondMindColors.EmeraldPrivacy else SecondMindColors.AmberHighlight
                    )
                }
                Switch(checked = lockFlagEnabled, onCheckedChange = onToggleLockFlag, colors = switchColors)
            }

            HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Hardware Mic Kill-Switch", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                    Text("Immediately halts capture and blocks mic start.", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                }
                Switch(
                    checked = sv.privacyKillSwitch,
                    onCheckedChange = onSetPrivacyKillSwitch,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = SecondMindColors.CoralAlert,
                        uncheckedThumbColor = SecondMindColors.MutedText,
                        uncheckedTrackColor = SecondMindColors.CardElevated
                    )
                )
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftPillButton(text = "Privacy & Security", icon = Icons.Default.Lock, compact = true, containerColor = SecondMindColors.BlueSoftContainer, contentColor = SecondMindColors.CyanAccent, onClick = onOpenPrivacySecurity)
                if (KioskPolicyRules.canLaunchExternalIntent(kioskRestrictions)) {
                    SoftPillButton(
                        text = if (uiState.permissions.isBatteryOptimizationIgnored) "Battery Unrestricted" else "Battery Exemption",
                        icon = Icons.Default.BatteryChargingFull,
                        compact = true,
                        containerColor = SecondMindColors.CardElevated,
                        contentColor = SecondMindColors.PrimaryInk,
                        onClick = onOpenBatterySettings
                    )
                    SoftPillButton(text = "App Info", compact = true, containerColor = SecondMindColors.CardElevated, contentColor = SecondMindColors.PrimaryInk, onClick = onOpenAppSettings)
                }
            }
        }

        // Section 4: Device Role & Danger Zone
        VaultSectionCard(borderColor = SecondMindColors.CoralAlert.copy(alpha = 0.35f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                VaultSectionHeader(
                    if (KioskPolicyRules.canSwitchRole(kioskRestrictions)) "Device Role & Data Wipe" else "Device Role",
                    subtitle = if (KioskPolicyRules.canSwitchRole(kioskRestrictions)) {
                        "Current role: Sovereign Vault"
                    } else {
                        "Locked to Sovereign Vault by kiosk policy"
                    },
                    modifier = Modifier.weight(1f)
                )
                if (KioskPolicyRules.canSwitchRole(kioskRestrictions)) {
                    SoftPillButton(
                        text = "Switch Role",
                        compact = true,
                        containerColor = SecondMindColors.CardElevated,
                        contentColor = SecondMindColors.PrimaryInk,
                        onClick = { confirmSwitchRole = true }
                    )
                }
            }
            if (KioskPolicyRules.canPerformDestructiveAction(kioskRestrictions)) {
                Button(
                    onClick = onRequestPanicWipe,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SecondMindColors.HeroCoralSoft,
                        contentColor = SecondMindColors.CoralAlert
                    ),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Delete All Local Data (Panic Wipe)", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (kioskRestrictions.kioskModeEnabled &&
            kioskRestrictions.adminMaintenanceEnabled &&
            KioskPolicyRules.canLaunchExternalIntent(kioskRestrictions)
        ) {
            VaultSectionCard {
                VaultSectionHeader(
                    "Admin Maintenance Tools",
                    subtitle = "Visible only during authenticated maintenance with external intents allowed."
                )
                SoftPillButton(
                    text = "Open Android Settings",
                    compact = true,
                    containerColor = SecondMindColors.BlueSoftContainer,
                    contentColor = SecondMindColors.CyanAccent,
                    onClick = onOpenAndroidSettings,
                    modifier = Modifier.fillMaxWidth()
                )
                SoftPillButton(
                    text = "Update Kiosk DPC (Browser)",
                    compact = true,
                    containerColor = SecondMindColors.CardElevated,
                    contentColor = SecondMindColors.PrimaryInk,
                    onClick = onOpenDpcUpdateLink,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Hidden 7-tap entry (within 4 seconds) to open Sunbo Kiosk DPC PIN-protected admin console.
        Text(
            text = "Sunbo Vault v${BuildConfig.VERSION_NAME} • ${if (kioskRestrictions.kioskModeEnabled) "Managed Kiosk" else "Standalone"} • On-Device Only",
            style = MaterialTheme.typography.labelSmall,
            color = SecondMindColors.MutedText,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    indication = null,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    onClick = onAdminGestureTap
                )
                .padding(top = 8.dp, bottom = 24.dp)
        )
    }

    if (confirmUnpairRemote) {
        AlertDialog(
            onDismissRequest = { confirmUnpairRemote = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Unpair Primary phone?", color = SecondMindColors.PrimaryInk) },
            text = { Text("The paired Primary phone will lose Bluetooth control access until you pair again with a new 6-digit SAS code.", color = SecondMindColors.MutedText) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnpairRemote = false
                    onUnpairRemotePrimary()
                }) { Text("Unpair", color = SecondMindColors.CoralAlert) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnpairRemote = false }) { Text("Cancel", color = SecondMindColors.PrimaryInk) }
            }
        )
    }

    if (confirmSwitchRole) {
        AlertDialog(
            onDismissRequest = { confirmSwitchRole = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Change Device Role?", color = SecondMindColors.PrimaryInk) },
            text = { Text("Sovereign Vault listening and playback will stop cleanly. All local transcripts, memories, and encrypted audio stay preserved.", color = SecondMindColors.MutedText) },
            confirmButton = {
                TextButton(onClick = {
                    confirmSwitchRole = false
                    onOpenRolePicker()
                }) { Text("Choose Role", color = SecondMindColors.CyanAccent) }
            },
            dismissButton = {
                TextButton(onClick = { confirmSwitchRole = false }) { Text("Cancel", color = SecondMindColors.PrimaryInk) }
            }
        )
    }
}
