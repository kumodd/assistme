package com.personalai.primary

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personalai.primary.data.prefs.AppDeviceRole
import com.personalai.primary.remote.RemoteSovereignShell
import com.personalai.primary.remote.RemoteSovereignViewModel
import com.personalai.primary.sovereign.SovereignVaultShell
import com.personalai.primary.sovereign.SovereignVaultViewModel
import com.personalai.primary.ui.AppRoleViewModel
import com.personalai.primary.ui.PrimaryViewModel
import com.personalai.primary.ui.screens.AiBenchmarkScreen
import com.personalai.primary.ui.screens.LocalModelManagerScreen
import com.personalai.primary.ui.screens.PrimaryAppShell
import com.personalai.primary.ui.screens.RoleSelectionScreen
import com.personalai.primary.ui.theme.PrimaryTheme
import com.personalai.primary.ui.theme.SecondMindColors
import com.personalai.protocol.PeerRoleType
import com.personalai.recorder.ui.RecorderViewModel
import com.personalai.recorder.ui.screens.OnboardingFlowScreen
import com.personalai.recorder.ui.screens.RecorderOperationalShell
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val roleViewModel: AppRoleViewModel by viewModels()
    private var pendingArmSovereignMic by mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_ARM_SOVEREIGN_MIC, false)) {
            pendingArmSovereignMic = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(EXTRA_ARM_SOVEREIGN_MIC, false) == true) {
            pendingArmSovereignMic = true
        }
        setContent {
            val role by roleViewModel.selectedRole.collectAsStateWithLifecycle()

            PrimaryTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = SecondMindColors.Canvas
                ) {
                    when (role) {
                        null -> Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(SecondMindColors.Canvas),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(SecondMindColors.HeroCoral),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Psychology,
                                        contentDescription = "Sunbo",
                                        tint = Color.White,
                                        modifier = Modifier.size(34.dp)
                                    )
                                }
                                Text(
                                    text = "Sunbo",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = SecondMindColors.PrimaryInk
                                )
                                Text(
                                    text = "Your 2nd Mind",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = SecondMindColors.SecondaryInk
                                )
                            }
                        }
                        AppDeviceRole.UNSELECTED -> RoleSelectionScreen(
                            onSelectPrimary = { roleViewModel.selectRole(AppDeviceRole.PRIMARY) },
                            onSelectSecondary = { roleViewModel.selectRole(AppDeviceRole.SECONDARY) },
                            onSelectSovereignVault = { roleViewModel.selectRole(AppDeviceRole.SOVEREIGN_VAULT) }
                        )
                        AppDeviceRole.PRIMARY -> PrimaryModeHost(
                            onStartActivity = { intent -> runCatching { startActivity(intent) } },
                            onSwitchToSecondary = {
                                roleViewModel.selectRole(AppDeviceRole.SECONDARY)
                            },
                            onOpenRolePicker = {
                                roleViewModel.selectRole(AppDeviceRole.UNSELECTED)
                            }
                        )
                        AppDeviceRole.SECONDARY -> SecondaryModeHost(
                            onStartActivity = { intent -> runCatching { startActivity(intent) } },
                            onSwitchToPrimary = {
                                roleViewModel.selectRole(AppDeviceRole.PRIMARY)
                            },
                            onOpenRolePicker = {
                                roleViewModel.selectRole(AppDeviceRole.UNSELECTED)
                            }
                        )
                        AppDeviceRole.SOVEREIGN_VAULT -> SovereignVaultHost(
                            autoArmMicRequested = pendingArmSovereignMic,
                            onConsumeAutoArmMic = { pendingArmSovereignMic = false },
                            onStartActivity = { intent -> runCatching { startActivity(intent) } },
                            onOpenRolePicker = {
                                roleViewModel.selectRole(AppDeviceRole.UNSELECTED)
                            }
                        )
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_ARM_SOVEREIGN_MIC = "com.personalai.primary.EXTRA_ARM_SOVEREIGN_MIC"
    }
}

@Composable
private fun PrimaryModeHost(
    onStartActivity: (Intent) -> Unit,
    onSwitchToSecondary: () -> Unit,
    onOpenRolePicker: () -> Unit,
    viewModel: PrimaryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    if (uiState.pairedDevice?.peerRole == PeerRoleType.SOVEREIGN_VAULT) {
        RemoteSovereignHost(
            onStartActivity = onStartActivity,
            onSwitchToSecondary = onSwitchToSecondary,
            onOpenRolePicker = onOpenRolePicker
        )
        return
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions()
    }
    var activeToolOverlay by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(activeToolOverlay) {
        if (activeToolOverlay == null) {
            viewModel.refreshLocalAiRuntime()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
                viewModel.refreshLocalAiRuntime()
                viewModel.refreshOfflineSpeechPacks()
                viewModel.ensureBackgroundLinkIfNeeded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (activeToolOverlay == "MODEL_MANAGER") {
        LocalModelManagerScreen(onBack = { activeToolOverlay = null })
        return
    }
    if (activeToolOverlay == "BENCHMARK_LAB") {
        AiBenchmarkScreen(onBack = { activeToolOverlay = null })
        return
    }

    PrimaryAppShell(
        uiState = uiState,
        playbackProgressFlow = viewModel.playbackProgressFlow,
        onRequestPermissions = {
            permissionLauncher.launch(viewModel.requiredPermissions())
        },
        onOpenAppSettings = {
            onStartActivity(viewModel.appDetailsIntent())
        },
        onStartScan = viewModel::startScan,
        onStopScan = viewModel::stopScan,
        onBeginPairing = viewModel::beginPairing,
        onConfirmSas = viewModel::confirmSas,
        onCancelSas = viewModel::cancelSas,
        onConnectPaired = viewModel::connectPaired,
        onDisconnect = viewModel::disconnect,
        onUnpair = viewModel::unpair,
        onStartRecording = viewModel::startRecording,
        onStopRecording = viewModel::stopRecording,
        onRefreshAll = viewModel::refreshAll,
        onPing = viewModel::ping,
        onSyncNow = viewModel::syncNow,
        onSetConfig = viewModel::setConfig,
        onSetLocalOnlyPauseSync = viewModel::setLocalOnlyPauseSync,
        onClearFeedback = viewModel::clearFeedback,
        onClearError = viewModel::clearLastError,
        onSearchQueryChange = viewModel::setSearchQuery,
        onLanguageFilterChange = viewModel::setLanguageFilter,
        onToggleAudioPlayback = viewModel::toggleAudioPlayback,
        onRetrySegmentAsr = viewModel::retrySegmentAsr,
        onRetryAllFailedAsr = viewModel::retryAllFailedAsr,
        onRunPendingAsrNow = viewModel::runPendingAsrNow,
        onRefreshOfflineSpeechPacks = viewModel::refreshOfflineSpeechPacks,
        onDownloadOfflineSpeechPacks = viewModel::downloadOfflineSpeechPacks,
        onDownloadSpecificChunk = viewModel::downloadSpecificChunk,
        onShareExportedAudio = { exported ->
            onStartActivity(viewModel.buildShareExportedIntent(exported))
        },
        onDeleteSpecificChunkAudio = viewModel::deleteSpecificChunkAudio,
        onSetAudioRetentionPolicy = viewModel::setAudioRetentionPolicy,
        onPurgeExpiredAudioNow = viewModel::purgeExpiredAudioNow,
        onClearStorageNotice = viewModel::clearStorageNotice,
        onClearExportFeedback = viewModel::clearExportFeedback,
        onAskQuestion = viewModel::askAi,
        onStopAskAi = viewModel::stopAskAi,
        onStartNewAskSession = viewModel::startNewAskSession,
        onDeleteAskHistoryItem = viewModel::deleteAskHistoryItem,
        onClearAskHistory = viewModel::clearAskHistory,
        onDeleteSummary = viewModel::deleteSummary,
        onRefreshLocalAiRuntime = viewModel::refreshLocalAiRuntime,
        onReleaseTransientAiModels = viewModel::releaseTransientAiModels,
        onRunNightDeepBriefNow = viewModel::runNightDeepBriefNow,
        onOpenModelManager = { activeToolOverlay = "MODEL_MANAGER" },
        onOpenBenchmarkLab = { activeToolOverlay = "BENCHMARK_LAB" },
        onMemorySearchChange = viewModel::setMemorySearchQuery,
        onMemoryCategoryChange = viewModel::setMemoryCategoryFilter,
        onMemoryVaultFilterChange = viewModel::setMemoryVaultFilter,
        onEntityFilterChange = viewModel::setEntityFilter,
        onExtractPendingMemories = viewModel::extractPendingMemories,
        onRetryFailedMemoryExtraction = viewModel::retryFailedMemoryExtraction,
        onTogglePinMemory = viewModel::togglePinMemory,
        onEditMemory = viewModel::editMemory,
        onArchiveMemory = viewModel::archiveMemory,
        onRestoreMemory = viewModel::restoreArchivedMemory,
        onDeleteMemoryPermanently = viewModel::deleteMemoryPermanently,
        onPromoteMemoryToTask = viewModel::promoteMemoryToTask,
        onCaptureManualMemory = viewModel::captureManualMemory,
        onGenerateSummary = viewModel::generateSummary,
        onGenerateProductivityBrief = viewModel::generateProductivityBrief,
        onUpdateTaskStatus = viewModel::updateTaskStatus,
        onUpdateTaskPriority = viewModel::updateTaskPriority,
        onCreateManualTask = viewModel::createManualTask,
        onEditTask = viewModel::editTask,
        onHighlightTranscript = viewModel::highlightTranscript,
        onSetAsrBackendId = viewModel::setAsrBackendId,
        onSetAsrLanguage = viewModel::setAsrLanguage,
        onSetAsrScriptMode = viewModel::setAsrScriptMode,
        onSetPreferredLlmModelId = viewModel::setPreferredLlmModelId,
        onSetEmbeddingBackendId = viewModel::setEmbeddingBackendId,
        onSetDeviceTierOverride = viewModel::setDeviceTierOverride,
        onSetEnableMtp = viewModel::setEnableMtp,
        onSetEodThinkingBudget = viewModel::setEodThinkingBudget,
        onSetLlmProvider = viewModel::setLlmProvider,
        onSetAutoExtractMemory = viewModel::setAutoExtractMemory,
        onSetKeepBackgroundLinkAlive = viewModel::setKeepBackgroundLinkAlive,
        onSetAutoSync = viewModel::setAutoSyncOnReconnect,
        onSetAutoTranscribe = viewModel::setAutoTranscribeSynced,
        onWipeAllLocalData = viewModel::wipeAllLocalSyncedData,
        onSwitchToSecondary = {
            viewModel.prepareForRoleSwitch()
            onSwitchToSecondary()
        },
        onOpenRolePicker = {
            viewModel.prepareForRoleSwitch()
            onOpenRolePicker()
        }
    )
}

@Composable
private fun SecondaryModeHost(
    onStartActivity: (Intent) -> Unit,
    onSwitchToPrimary: () -> Unit,
    onOpenRolePicker: () -> Unit,
    viewModel: RecorderViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissionsAndHealth()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionsAndHealth()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (!uiState.settings.onboardingCompleted) {
        OnboardingFlowScreen(
            uiState = uiState,
            onRequestPermissions = {
                permissionLauncher.launch(viewModel.requiredPermissions())
            },
            onOpenBatterySettings = {
                runCatching { onStartActivity(viewModel.createBatteryOptimizationIntent()) }
                    .onFailure { onStartActivity(viewModel.createAppDetailsIntent()) }
            },
            onOpenAppSettings = {
                onStartActivity(viewModel.createAppDetailsIntent())
            },
            onInitializeIdentity = viewModel::initializeStorageAndIdentity,
            onStartBleHost = viewModel::startBleHost,
            onStopBleHost = viewModel::stopBleHost,
            onTogglePairingWindow = viewModel::togglePairingWindow,
            onApprovePairing = viewModel::approvePendingPairing,
            onRejectPairing = viewModel::rejectPendingPairing,
            onToggleMicTest = {
                if (uiState.micTestRunning) viewModel.stopMicTest() else viewModel.startMicTest()
            },
            onStopMicTest = viewModel::stopMicTest,
            onCompleteAndArm = {
                viewModel.completeOnboarding()
                viewModel.armAndStartRecording()
            },
            onCompleteOnly = viewModel::completeOnboarding,
            onSwitchRole = {
                viewModel.prepareForRoleSwitch()
                onOpenRolePicker()
            }
        )
    } else {
        RecorderOperationalShell(
            uiState = uiState,
            liveMeterFlow = viewModel.liveMeter,
            onArmAndStart = viewModel::armAndStartRecording,
            onEmergencyStop = viewModel::emergencyStop,
            onAcknowledgeInterruption = viewModel::acknowledgeInterruption,
            onVerifySegment = viewModel::verifySegment,
            onClearIntegrityMsg = viewModel::clearIntegrityMessage,
            onRequestPermissions = {
                permissionLauncher.launch(viewModel.requiredPermissions())
            },
            onOpenBatterySettings = {
                runCatching { onStartActivity(viewModel.createBatteryOptimizationIntent()) }
                    .onFailure { onStartActivity(viewModel.createAppDetailsIntent()) }
            },
            onOpenAppSettings = {
                onStartActivity(viewModel.createAppDetailsIntent())
            },
            onUpdateConfig = viewModel::updateConfig,
            onSetAudioSource = viewModel::setAudioSource,
            onSetPrivacyKillSwitch = viewModel::setPrivacyKillSwitch,
            onSetAutoDeleteSynced = viewModel::setAutoDeleteSynced,
            onSetLocalOnlyPauseSync = viewModel::setLocalOnlyPauseSync,
            onStartBleHost = viewModel::startBleHost,
            onStopBleHost = viewModel::stopBleHost,
            onTogglePairingWindow = viewModel::togglePairingWindow,
            onApprovePairing = viewModel::approvePendingPairing,
            onRejectPairing = viewModel::rejectPendingPairing,
            onUnpair = viewModel::unpairDevice,
            onWipeAll = viewModel::wipeAllRecordings,
            onReopenOnboarding = viewModel::reopenOnboarding,
            onToggleMicTest = {
                if (uiState.micTestRunning) viewModel.stopMicTest() else viewModel.startMicTest()
            },
            onSwitchToPrimary = {
                viewModel.prepareForRoleSwitch()
                onSwitchToPrimary()
            },
            onOpenRolePicker = {
                viewModel.prepareForRoleSwitch()
                onOpenRolePicker()
            }
        )
    }
}

@Composable
private fun SovereignVaultHost(
    autoArmMicRequested: Boolean,
    onConsumeAutoArmMic: () -> Unit,
    onStartActivity: (Intent) -> Unit,
    onOpenRolePicker: () -> Unit,
    viewModel: SovereignVaultViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions()
    }
    var activeToolOverlay by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(activeToolOverlay) {
        if (activeToolOverlay == null) {
            viewModel.refreshLocalAiAndResumeQueue()
        }
    }

    LaunchedEffect(autoArmMicRequested) {
        if (autoArmMicRequested) {
            onConsumeAutoArmMic()
            viewModel.clearCaptureError()
            viewModel.startListening()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
                viewModel.refreshLocalAiAndResumeQueue()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (activeToolOverlay == "MODEL_MANAGER") {
        LocalModelManagerScreen(onBack = { activeToolOverlay = null })
        return
    }
    if (activeToolOverlay == "BENCHMARK_LAB") {
        AiBenchmarkScreen(onBack = { activeToolOverlay = null })
        return
    }

    SovereignVaultShell(
        uiState = uiState,
        liveMeterFlow = viewModel.liveMeterFlow,
        playbackProgressFlow = viewModel.playbackProgressFlow,
        onRequestPermissions = {
            permissionLauncher.launch(viewModel.requiredPermissions())
        },
        onOpenBatterySettings = {
            runCatching { onStartActivity(viewModel.createBatteryOptimizationIntent()) }
                .onFailure { onStartActivity(viewModel.createAppDetailsIntent()) }
        },
        onOpenAppSettings = {
            onStartActivity(viewModel.createAppDetailsIntent())
        },
        onStartListening = viewModel::startListening,
        onPauseStandby = viewModel::pauseStandby,
        onResumeStandby = viewModel::resumeStandby,
        onStopListening = viewModel::stopListening,
        onClearCaptureError = viewModel::clearCaptureError,
        onRefreshLocalAiRuntime = viewModel::refreshLocalAiAndResumeQueue,
        onReleaseTransientAiModels = viewModel::releaseTransientAiModels,
        onRunNightDeepBriefNow = viewModel::runNightDeepBriefNow,
        onOpenModelManager = { activeToolOverlay = "MODEL_MANAGER" },
        onOpenBenchmarkLab = { activeToolOverlay = "BENCHMARK_LAB" },
        onRunPendingAsrNow = viewModel::runPendingAsrNow,
        onRetrySegmentAsr = viewModel::retrySegmentAsr,
        onRetryAllFailedAsr = viewModel::retryAllFailedAsr,
        onSearchQueryChange = viewModel::setSearchQuery,
        onLanguageFilterChange = viewModel::setLanguageFilter,
        onToggleAudioPlayback = viewModel::toggleAudioPlayback,
        onDownloadSpecificChunk = viewModel::downloadSpecificChunk,
        onShareExportedAudio = { exported ->
            onStartActivity(viewModel.buildShareExportedIntent(exported))
        },
        onDeleteSpecificChunkAudio = viewModel::deleteSpecificChunkAudio,
        onSetAudioRetentionPolicy = viewModel::setAudioRetentionPolicy,
        onPurgeExpiredAudioNow = viewModel::purgeExpiredAudioNow,
        onClearStorageNotice = viewModel::clearStorageNotice,
        onClearExportFeedback = viewModel::clearExportFeedback,
        onHighlightTranscript = viewModel::highlightTranscript,
        onAskQuestion = viewModel::askAi,
        onStopAskAi = viewModel::stopAskAi,
        onStartNewAskSession = viewModel::startNewAskSession,
        onDeleteAskHistoryItem = viewModel::deleteAskHistoryItem,
        onClearAskHistory = viewModel::clearAskHistory,
        onDeleteSummary = viewModel::deleteSummary,
        onMemorySearchChange = viewModel::setMemorySearchQuery,
        onMemoryCategoryChange = viewModel::setMemoryCategoryFilter,
        onMemoryVaultFilterChange = viewModel::setMemoryVaultFilter,
        onEntityFilterChange = viewModel::setEntityFilter,
        onExtractPendingMemories = viewModel::extractPendingMemories,
        onRetryFailedMemoryExtraction = viewModel::retryFailedMemoryExtraction,
        onTogglePinMemory = viewModel::togglePinMemory,
        onEditMemory = viewModel::editMemory,
        onArchiveMemory = viewModel::archiveMemory,
        onRestoreMemory = viewModel::restoreArchivedMemory,
        onDeleteMemoryPermanently = viewModel::deleteMemoryPermanently,
        onPromoteMemoryToTask = viewModel::promoteMemoryToTask,
        onCaptureManualMemory = viewModel::captureManualMemory,
        onGenerateSummary = viewModel::generateSummary,
        onGenerateProductivityBrief = viewModel::generateProductivityBrief,
        onUpdateTaskStatus = viewModel::updateTaskStatus,
        onUpdateTaskPriority = viewModel::updateTaskPriority,
        onCreateManualTask = viewModel::createManualTask,
        onEditTask = viewModel::editTask,
        onSetVadThreshold = viewModel::setVadThreshold,
        onSetSilenceTimeoutMs = viewModel::setSilenceTimeoutMs,
        onSetMaxSegmentDurationMs = viewModel::setMaxSegmentDurationMs,
        onSetAudioSource = viewModel::setAudioSource,
        onSetUseStreamingAsr = viewModel::setUseStreamingAsr,
        onSetPrivacyKillSwitch = viewModel::setPrivacyKillSwitch,
        onSetAsrBackendId = viewModel::setAsrBackendId,
        onSetAsrLanguage = viewModel::setAsrLanguage,
        onSetAsrScriptMode = viewModel::setAsrScriptMode,
        onSetPreferredLlmModelId = viewModel::setPreferredLlmModelId,
        onSetEmbeddingBackendId = viewModel::setEmbeddingBackendId,
        onSetDeviceTierOverride = viewModel::setDeviceTierOverride,
        onSetEnableMtp = viewModel::setEnableMtp,
        onSetEodThinkingBudget = viewModel::setEodThinkingBudget,
        onSetLlmProvider = viewModel::setLlmProvider,
        onSetAutoTranscribe = viewModel::setAutoTranscribe,
        onSetAutoExtractMemory = viewModel::setAutoExtractMemory,
        onWipeAllLocalData = viewModel::wipeAllLocalData,
        onOpenRolePicker = {
            viewModel.prepareForRoleSwitch()
            onOpenRolePicker()
        },
        onRequestBleHostPermissions = {
            permissionLauncher.launch(viewModel.requiredBleHostPermissions())
        },
        onStartRemoteBleHost = viewModel::startRemoteBleHost,
        onStopRemoteBleHost = viewModel::stopRemoteBleHost,
        onSetBlePairingWindow = viewModel::setBlePairingWindowOpen,
        onApproveBlePairing = viewModel::approvePendingBlePairing,
        onRejectBlePairing = viewModel::rejectPendingBlePairing,
        onUnpairRemotePrimary = viewModel::unpairRemotePrimary
    )
}

@Composable
private fun RemoteSovereignHost(
    onStartActivity: (Intent) -> Unit,
    onSwitchToSecondary: () -> Unit,
    onOpenRolePicker: () -> Unit,
    viewModel: RemoteSovereignViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions()
        viewModel.ensureConnectedAndLinkAlive()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.ensureConnectedAndLinkAlive()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    RemoteSovereignShell(
        uiState = uiState,
        playbackProgressFlow = viewModel.playbackProgressFlow,
        onRequestPermissions = {
            permissionLauncher.launch(viewModel.requiredPermissions())
        },
        onOpenAppSettings = {
            onStartActivity(viewModel.appDetailsIntent())
        },
        onConnectNow = viewModel::connectNow,
        onDisconnect = viewModel::disconnect,
        onPingVault = viewModel::pingVault,
        onSyncDeltaNow = viewModel::syncDeltaNow,
        onClearBleError = viewModel::clearBleError,
        onClearNotice = viewModel::clearNotice,
        onStartListening = viewModel::startListening,
        onPauseMicStandby = viewModel::pauseMicStandby,
        onResumeMicStandby = viewModel::resumeMicStandby,
        onStopListening = viewModel::stopListening,
        onRunPendingAsr = viewModel::runPendingAsr,
        onRetrySegmentAsr = viewModel::retrySegmentAsr,
        onRetryAllFailedAsr = viewModel::retryAllFailedAsr,
        onExtractPendingMemories = viewModel::extractPendingMemories,
        onRetryFailedExtraction = viewModel::retryFailedExtraction,
        onPurgeExpiredAudio = viewModel::purgeExpiredAudio,
        onDeleteRemoteSegmentAudio = viewModel::deleteRemoteSegmentAudio,
        onRefreshRemoteLocalAi = viewModel::refreshRemoteLocalAi,
        onToggleRemoteAudioPlayback = viewModel::toggleRemoteAudioPlayback,
        onSearchQueryChange = viewModel::setSearchQuery,
        onLanguageFilterChange = viewModel::setLanguageFilter,
        onHighlightTranscript = viewModel::highlightTranscript,
        onAskQuestion = viewModel::askQuestion,
        onStopAskAi = viewModel::stopAskAi,
        onStartNewAskSession = viewModel::startNewAskSession,
        onDeleteAskHistoryItem = viewModel::deleteAskHistoryItem,
        onClearAskHistory = viewModel::clearAskHistory,
        onDeleteSummary = viewModel::deleteSummary,
        onMemorySearchChange = viewModel::setMemorySearchQuery,
        onMemoryCategoryChange = viewModel::setMemoryCategoryFilter,
        onMemoryVaultFilterChange = viewModel::setMemoryVaultFilter,
        onEntityFilterChange = viewModel::setEntityFilter,
        onTogglePinMemory = viewModel::togglePinMemory,
        onEditMemory = viewModel::editMemory,
        onArchiveMemory = viewModel::archiveMemory,
        onRestoreMemory = viewModel::restoreArchivedMemory,
        onDeleteMemoryPermanently = viewModel::deleteMemoryPermanently,
        onPromoteMemoryToTask = viewModel::promoteMemoryToTask,
        onCaptureManualMemory = viewModel::captureManualMemory,
        onGenerateSummary = viewModel::generateSummary,
        onGenerateProductivityBrief = viewModel::generateProductivityBrief,
        onUpdateTaskStatus = viewModel::updateTaskStatus,
        onUpdateTaskPriority = viewModel::updateTaskPriority,
        onCreateManualTask = viewModel::createManualTask,
        onEditTask = viewModel::editTask,
        onSetKeepBackgroundLinkAlive = viewModel::setKeepBackgroundLinkAlive,
        onSetRemoteVadThreshold = viewModel::setRemoteVadThreshold,
        onSetRemoteSilenceTimeoutMs = viewModel::setRemoteSilenceTimeoutMs,
        onSetRemoteMaxSegmentMs = viewModel::setRemoteMaxSegmentMs,
        onSetRemoteAudioSource = viewModel::setRemoteAudioSource,
        onSetRemoteUseStreamingAsr = viewModel::setRemoteUseStreamingAsr,
        onSetRemotePrivacyKillSwitch = viewModel::setRemotePrivacyKillSwitch,
        onSetRemoteAsrLanguage = viewModel::setRemoteAsrLanguage,
        onSetRemoteAsrBackendId = viewModel::setRemoteAsrBackendId,
        onSetRemoteAsrScript = viewModel::setRemoteAsrScriptMode,
        onSetRemoteAutoTranscribe = viewModel::setRemoteAutoTranscribe,
        onSetRemoteAutoExtractMemory = viewModel::setRemoteAutoExtractMemory,
        onSetRemoteRetentionPolicy = viewModel::setRemoteRetentionPolicy,
        onUnpairSovereignVault = viewModel::unpairSovereignVault,
        onSwitchToSecondary = {
            viewModel.prepareForRoleSwitch()
            onSwitchToSecondary()
        },
        onOpenRolePicker = {
            viewModel.prepareForRoleSwitch()
            onOpenRolePicker()
        }
    )
}
