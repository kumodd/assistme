package com.personalai.primary

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.WindowManager
import com.google.android.play.core.splitcompat.SplitCompat
import androidx.fragment.app.FragmentActivity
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personalai.primary.data.prefs.AppDeviceRole
import com.personalai.primary.kiosk.InternalArmMicToken
import com.personalai.primary.kiosk.KioskAdminBridge
import com.personalai.primary.kiosk.KioskLifecycleCoordinator
import com.personalai.primary.kiosk.KioskModeManager
import com.personalai.primary.kiosk.KioskPolicyRules
import com.personalai.primary.kiosk.KioskRestrictions
import com.personalai.primary.remote.RemoteSovereignShell
import com.personalai.primary.remote.RemoteSovereignViewModel
import com.personalai.primary.security.BiometricAppLockManager
import com.personalai.primary.sovereign.SovereignVaultShell
import com.personalai.primary.sovereign.SovereignVaultViewModel
import com.personalai.primary.ui.AppRoleViewModel
import com.personalai.primary.ui.PrimaryViewModel
import com.personalai.primary.ui.screens.AiBenchmarkScreen
import com.personalai.primary.ui.screens.DailyBriefingScreen
import com.personalai.primary.ui.screens.ExecutiveDirectoryScreen
import com.personalai.primary.ui.screens.ExecutiveIntelligenceHubScreen
import com.personalai.primary.ui.screens.JournalDetailScreen
import com.personalai.primary.ui.screens.JournalHubScreen
import com.personalai.primary.ui.screens.LocalModelManagerScreen
import com.personalai.primary.ui.screens.MeetingDetailScreen
import com.personalai.primary.ui.screens.PrimaryAppShell
import com.personalai.primary.ui.screens.PrivacySecurityScreen
import com.personalai.primary.ui.screens.RoleSelectionScreen
import com.personalai.primary.ui.screens.VoiceProfilesScreen
import com.personalai.primary.ui.theme.PrimaryTheme
import com.personalai.primary.ui.theme.SecondMindColors
import com.personalai.protocol.PeerRoleType
import com.personalai.recorder.ui.RecorderViewModel
import com.personalai.recorder.ui.screens.OnboardingFlowScreen
import com.personalai.recorder.ui.screens.RecorderOperationalShell
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject
    lateinit var kioskModeManager: KioskModeManager

    @Inject
    lateinit var kioskAdminBridge: KioskAdminBridge

    @Inject
    lateinit var kioskLifecycleCoordinator: KioskLifecycleCoordinator

    private val roleViewModel: AppRoleViewModel by viewModels()
    private var pendingArmSovereignMic by mutableStateOf(false)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        SplitCompat.installActivity(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleArmMicIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::kioskModeManager.isInitialized) {
            kioskModeManager.refresh()
        }
    }

    private fun handleArmMicIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_ARM_SOVEREIGN_MIC, false) != true) return
        val token = intent.getStringExtra(EXTRA_ARM_SOVEREIGN_MIC_TOKEN)
        if (InternalArmMicToken.verify(token)) {
            pendingArmSovereignMic = true
        }
        if (intent.hasExtra(EXTRA_VAULT_LOCK_ENABLED)) {
            BiometricAppLockManager.setLockFeatureFlag(
                this,
                intent.getBooleanExtra(EXTRA_VAULT_LOCK_ENABLED, false)
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        BiometricAppLockManager.init(this)
        if (intent?.hasExtra(EXTRA_VAULT_LOCK_ENABLED) == true) {
            BiometricAppLockManager.setLockFeatureFlag(
                this,
                intent.getBooleanExtra(EXTRA_VAULT_LOCK_ENABLED, false)
            )
        }
        if (intent?.getBooleanExtra(EXTRA_ARM_SOVEREIGN_MIC, false) == true) {
            pendingArmSovereignMic = true
        }
        setContent {
            val role by roleViewModel.selectedRole.collectAsStateWithLifecycle()
            val lockConfig by roleViewModel.appLockConfig.collectAsStateWithLifecycle()
            val kioskRestrictions by roleViewModel.kioskRestrictions.collectAsStateWithLifecycle()
            var isVaultLocked by rememberSaveable { mutableStateOf(false) }
            var lockBootstrapped by rememberSaveable { mutableStateOf(false) }
            var backgroundedAtMs by rememberSaveable { mutableLongStateOf(0L) }
            var lockError by rememberSaveable { mutableStateOf<String?>(null) }

            LaunchedEffect(kioskRestrictions) {
                if (KioskPolicyRules.shouldSecureScreen(kioskRestrictions)) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            val safeStartActivity: (Intent) -> Unit = { targetIntent ->
                if (kioskModeManager.canLaunchExternalIntent()) {
                    runCatching { startActivity(targetIntent) }
                }
            }

            val triggerUnlock = {
                lockError = null
                BiometricAppLockManager.authenticate(
                    activity = this@MainActivity,
                    onSuccess = {
                        isVaultLocked = false
                        lockError = null
                    },
                    onError = { err -> lockError = err }
                )
            }

            LaunchedEffect(lockConfig) {
                val cfg = lockConfig ?: return@LaunchedEffect
                if (!BiometricAppLockManager.isLockEnforced) {
                    lockBootstrapped = true
                    isVaultLocked = false
                } else if (!lockBootstrapped) {
                    lockBootstrapped = true
                    if (cfg.first) {
                        isVaultLocked = true
                    }
                } else if (!cfg.first) {
                    isVaultLocked = false
                }
            }

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner, lockConfig) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_STOP -> {
                            backgroundedAtMs = System.currentTimeMillis()
                        }
                        Lifecycle.Event.ON_START -> {
                            val cfg = lockConfig
                            if (BiometricAppLockManager.isLockEnforced && cfg?.first == true && backgroundedAtMs > 0L) {
                                val elapsedSec = (System.currentTimeMillis() - backgroundedAtMs) / 1_000L
                                if (elapsedSec >= cfg.second.toLong()) {
                                    isVaultLocked = true
                                }
                            }
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            LaunchedEffect(role) {
                if (role == AppDeviceRole.SOVEREIGN_VAULT) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    )
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    )
                }
            }

            PrimaryTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = SecondMindColors.Canvas
                ) {
                    if (BiometricAppLockManager.isLockEnforced && isVaultLocked && lockConfig?.first == true) {
                        VaultLockShieldScreen(
                            errorMessage = lockError,
                            onUnlockClick = triggerUnlock
                        )
                    } else {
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
                                onStartActivity = safeStartActivity,
                                onOpenRolePicker = {
                                    if (kioskModeManager.canSwitchRole()) {
                                        roleViewModel.selectRole(AppDeviceRole.UNSELECTED)
                                    }
                                },
                                onLockVaultNow = {
                                    if (BiometricAppLockManager.isLockEnforced) {
                                        isVaultLocked = true
                                        lockError = null
                                    }
                                },
                                kioskRestrictions = kioskRestrictions,
                                onAdminGestureTap = { kioskAdminBridge.onVersionLabelTap(this@MainActivity) },
                                onForegroundResumeKiosk = { kioskLifecycleCoordinator.onSovereignForegroundResume() },
                                onOpenAndroidSettings = {
                                    launchMaintenanceExternalIntent(
                                        intent = Intent(android.provider.Settings.ACTION_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        label = "Android Settings"
                                    )
                                },
                                onOpenDpcUpdateLink = {
                                    launchMaintenanceExternalIntent(
                                        intent = Intent(
                                            Intent.ACTION_VIEW,
                                            android.net.Uri.parse(
                                                "https://github.com/kumodd/assistme/releases/download/kiosk-dpc-v1.0.0-debug/kiosk-dpc-debug.apk"
                                            )
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        label = "Kiosk DPC update link"
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun launchMaintenanceExternalIntent(intent: Intent, label: String) {
        if (!kioskModeManager.isMaintenanceAuthorized() || !kioskModeManager.canLaunchExternalIntent()) return
        runCatching { stopLockTask() }
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        if (activityManager != null && activityManager.lockTaskModeState != android.app.ActivityManager.LOCK_TASK_MODE_NONE) {
            android.widget.Toast.makeText(
                this,
                "Lock Task Mode is still active. Reboot in Maintenance Mode, then retry.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return
        }
        runCatching { startActivity(intent) }.onFailure { err ->
            android.widget.Toast.makeText(
                this,
                "Unable to open $label: ${err.message ?: "no handler"}",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    companion object {
        const val EXTRA_ARM_SOVEREIGN_MIC = "com.personalai.primary.EXTRA_ARM_SOVEREIGN_MIC"
        const val EXTRA_ARM_SOVEREIGN_MIC_TOKEN = "com.personalai.primary.EXTRA_ARM_SOVEREIGN_MIC_TOKEN"
        const val EXTRA_VAULT_LOCK_ENABLED = "com.personalai.primary.EXTRA_VAULT_LOCK_ENABLED"
    }
}

@Composable
private fun VaultLockShieldScreen(
    errorMessage: String?,
    onUnlockClick: () -> Unit
) {
    LaunchedEffect(Unit) {
        onUnlockClick()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SecondMindColors.Canvas)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(SecondMindColors.PrimaryInk),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = "Vault Locked",
                    tint = Color.White,
                    modifier = Modifier.size(34.dp)
                )
            }
            Text(
                text = "Sunbo Vault Locked",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = SecondMindColors.PrimaryInk
            )
            Text(
                text = "Your executive transcripts, memories, commitments, and SQLCipher database are encrypted.",
                style = MaterialTheme.typography.bodyMedium,
                color = SecondMindColors.SecondaryInk,
                textAlign = TextAlign.Center
            )
            errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.labelMedium,
                    color = SecondMindColors.CoralAlert,
                    textAlign = TextAlign.Center
                )
            }
            Button(onClick = onUnlockClick) {
                Text("Unlock with Biometrics / PIN")
            }
        }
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
    var hasRequestedPermsOnce by rememberSaveable { mutableStateOf(false) }
    val activityRef = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasRequestedPermsOnce = true
        viewModel.refreshPermissions()
        val anyBlocked = activityRef != null && results.any { (perm, granted) ->
            !granted && !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(activityRef, perm)
        }
        if (anyBlocked) {
            onStartActivity(viewModel.appDetailsIntent())
        }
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
            val perms = viewModel.requiredPermissions()
            val blocked = hasRequestedPermsOnce && activityRef != null && perms.all { perm ->
                androidx.core.content.ContextCompat.checkSelfPermission(activityRef, perm) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                    !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(activityRef, perm)
            }
            if (blocked) {
                onStartActivity(viewModel.appDetailsIntent())
            } else {
                permissionLauncher.launch(perms)
            }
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
    onLockVaultNow: () -> Unit = {},
    kioskRestrictions: KioskRestrictions = KioskRestrictions.standaloneDefaults(),
    onAdminGestureTap: () -> Unit = {},
    onForegroundResumeKiosk: suspend () -> Unit = {},
    onOpenAndroidSettings: () -> Unit = {},
    onOpenDpcUpdateLink: () -> Unit = {},
    viewModel: SovereignVaultViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var hasRequestedSvPermsOnce by rememberSaveable { mutableStateOf(false) }
    val svActivityRef = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasRequestedSvPermsOnce = true
        viewModel.refreshPermissions()
        val anyBlocked = svActivityRef != null && results.any { (perm, granted) ->
            !granted && !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(svActivityRef, perm)
        }
        if (anyBlocked) {
            onStartActivity(viewModel.createAppDetailsIntent())
        }
    }
    val blePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.onBlePermissionsResult()
    }
    var activeToolOverlay by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(uiState.sovereignSettings.vaultTabEnabled) {
        if (!uiState.sovereignSettings.vaultTabEnabled) {
            val current = activeToolOverlay
            if (current != null &&
                current != "MODEL_MANAGER" &&
                current != "BENCHMARK_LAB" &&
                current != "VOICE_PROFILES" &&
                current != "PRIVACY_SECURITY"
            ) {
                activeToolOverlay = null
            }
        }
    }

    LaunchedEffect(activeToolOverlay) {
        if (activeToolOverlay == null) {
            viewModel.refreshLocalAiAndResumeQueue()
        }
    }

    LaunchedEffect(autoArmMicRequested) {
        if (autoArmMicRequested) {
            onConsumeAutoArmMic()
            viewModel.clearCaptureError()
            viewModel.armPendingOrStart()
        }
    }

    LaunchedEffect(Unit) {
        onForegroundResumeKiosk()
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
        LocalModelManagerScreen(
            onBack = { activeToolOverlay = null },
            kioskRestrictions = kioskRestrictions
        )
        return
    }
    if (activeToolOverlay == "BENCHMARK_LAB") {
        AiBenchmarkScreen(onBack = { activeToolOverlay = null })
        return
    }
    if (activeToolOverlay == "VOICE_PROFILES") {
        VoiceProfilesScreen(
            onBack = { activeToolOverlay = null },
            onOpenModelManager = { activeToolOverlay = "MODEL_MANAGER" }
        )
        return
    }
    if (activeToolOverlay?.startsWith("MEETING_DETAIL:") == true) {
        val sid = activeToolOverlay!!.removePrefix("MEETING_DETAIL:")
        MeetingDetailScreen(
            sessionId = sid,
            onBack = { activeToolOverlay = null },
            onOpenModelManager = { activeToolOverlay = "MODEL_MANAGER" },
            onOpenVoiceProfiles = { activeToolOverlay = "VOICE_PROFILES" }
        )
        return
    }
    if (activeToolOverlay == "EXECUTIVE_DIRECTORY") {
        ExecutiveDirectoryScreen(
            onBack = { activeToolOverlay = null },
            onOpenMeetingDetail = { sid -> activeToolOverlay = "MEETING_DETAIL:$sid" },
            onOpenVoiceProfiles = { activeToolOverlay = "VOICE_PROFILES" }
        )
        return
    }
    var pendingExecutiveAsk by rememberSaveable { mutableStateOf<String?>(null) }
    if (activeToolOverlay == "JOURNAL_HUB") {
        JournalHubScreen(
            onBack = { activeToolOverlay = null },
            onOpenDetail = { sid -> activeToolOverlay = "JOURNAL_DETAIL:$sid" },
            onAskAboutContext = { prompt ->
                pendingExecutiveAsk = prompt
                activeToolOverlay = null
            }
        )
        return
    }
    if (activeToolOverlay?.startsWith("JOURNAL_DETAIL:") == true) {
        val sid = activeToolOverlay!!.removePrefix("JOURNAL_DETAIL:")
        JournalDetailScreen(
            sessionId = sid,
            onBack = { activeToolOverlay = null },
            onAskAboutContext = { prompt ->
                pendingExecutiveAsk = prompt
                activeToolOverlay = null
            }
        )
        return
    }
    if (activeToolOverlay?.startsWith("EXECUTIVE_HUB:") == true) {
        val tabIdx = activeToolOverlay!!.removePrefix("EXECUTIVE_HUB:").toIntOrNull() ?: 0
        ExecutiveIntelligenceHubScreen(
            initialTab = tabIdx,
            onBack = { activeToolOverlay = null },
            onOpenMeetingDetail = { sid -> activeToolOverlay = "MEETING_DETAIL:$sid" },
            onOpenExecutiveDirectory = { activeToolOverlay = "EXECUTIVE_DIRECTORY" },
            onAskAboutContext = { prompt ->
                pendingExecutiveAsk = prompt
                activeToolOverlay = null
            }
        )
        return
    }
    if (activeToolOverlay == "DAILY_BRIEFING") {
        DailyBriefingScreen(
            onBack = { activeToolOverlay = null },
            onOpenExecutiveHub = { tabIdx -> activeToolOverlay = "EXECUTIVE_HUB:$tabIdx" },
            onOpenExecutiveDirectory = { activeToolOverlay = "EXECUTIVE_DIRECTORY" },
            onOpenMeetingDetail = { sid -> activeToolOverlay = "MEETING_DETAIL:$sid" },
            onAskAboutContext = { prompt ->
                pendingExecutiveAsk = prompt
                activeToolOverlay = null
            }
        )
        return
    }
    if (activeToolOverlay == "PRIVACY_SECURITY") {
        PrivacySecurityScreen(
            onBack = { activeToolOverlay = null },
            onLockVaultNow = onLockVaultNow,
            kioskRestrictions = kioskRestrictions
        )
        return
    }

    SovereignVaultShell(
        uiState = uiState,
        liveMeterFlow = viewModel.liveMeterFlow,
        playbackProgressFlow = viewModel.playbackProgressFlow,
        onRequestPermissions = {
            val perms = viewModel.requiredPermissions()
            val blocked = hasRequestedSvPermsOnce && svActivityRef != null && perms.all { perm ->
                androidx.core.content.ContextCompat.checkSelfPermission(svActivityRef, perm) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                    !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(svActivityRef, perm)
            }
            if (blocked) {
                onStartActivity(viewModel.createAppDetailsIntent())
            } else {
                permissionLauncher.launch(perms)
            }
        },
        onOpenBatterySettings = {
            runCatching { onStartActivity(viewModel.createBatteryOptimizationIntent()) }
                .onFailure { onStartActivity(viewModel.createAppDetailsIntent()) }
        },
        onOpenAppSettings = {
            onStartActivity(viewModel.createAppDetailsIntent())
        },
        onStartListening = { viewModel.startListening() },
        onSelectCaptureMode = viewModel::setSelectedCaptureMode,
        onStartListeningWithMode = { mode, title, category, participantsCsv, consentConfirmed ->
            viewModel.startListening(mode, title, category, participantsCsv, consentConfirmed)
        },
        onSwitchCaptureMode = { mode, title, category, participantsCsv, consentConfirmed ->
            viewModel.switchMode(mode, title, category, participantsCsv, consentConfirmed)
        },
        onArmPendingCapture = viewModel::armPendingOrStart,
        onDismissCompletedMeeting = viewModel::dismissCompletedMeetingBanner,
        onOpenMeetingDetail = { sid -> if (uiState.sovereignSettings.vaultTabEnabled) activeToolOverlay = "MEETING_DETAIL:$sid" },
        onOpenJournalHub = { if (uiState.sovereignSettings.vaultTabEnabled) activeToolOverlay = "JOURNAL_HUB" },
        onOpenJournalDetail = { sid -> if (uiState.sovereignSettings.vaultTabEnabled) activeToolOverlay = "JOURNAL_DETAIL:$sid" },
        onOpenVoiceProfiles = { activeToolOverlay = "VOICE_PROFILES" },
        onOpenExecutiveDirectory = { if (uiState.sovereignSettings.vaultTabEnabled) activeToolOverlay = "EXECUTIVE_DIRECTORY" },
        onOpenExecutiveHub = { tabIdx -> if (uiState.sovereignSettings.vaultTabEnabled) activeToolOverlay = "EXECUTIVE_HUB:$tabIdx" },
        onOpenDailyBriefing = { if (uiState.sovereignSettings.vaultTabEnabled) activeToolOverlay = "DAILY_BRIEFING" },
        onOpenPrivacySecurity = { activeToolOverlay = "PRIVACY_SECURITY" },
        onRenameSession = viewModel::renameSession,
        onSetVaultTabEnabledLocal = viewModel::setVaultTabEnabledLocallyIfUnpaired,
        externalAskPrefill = pendingExecutiveAsk,
        onConsumeExternalAskPrefill = { pendingExecutiveAsk = null },
        onPauseStandby = viewModel::pauseStandby,
        onResumeStandby = viewModel::resumeStandby,
        onStopListening = viewModel::stopListening,
        onClearCaptureError = viewModel::clearCaptureError,
        onRefreshLocalAiRuntime = viewModel::refreshLocalAiAndResumeQueue,
        onReleaseTransientAiModels = viewModel::releaseTransientAiModels,
        onRunNightDeepBriefNow = viewModel::runNightDeepBriefNow,
        onLoadModel = viewModel::loadModelFromHome,
        onUnloadModel = viewModel::unloadModelFromHome,
        onLoadAllModels = viewModel::loadAllModelsFromHome,
        onSetAutoLoadAllModels = viewModel::setAutoLoadAllModels,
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
            blePermissionLauncher.launch(viewModel.requiredBleHostPermissions())
        },
        onStartRemoteBleHost = {
            if (!viewModel.isBluetoothEnabled() && viewModel.canPromptBluetoothEnable()) {
                runCatching { onStartActivity(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            }
            viewModel.startRemoteBleHost()
        },
        onStopRemoteBleHost = viewModel::stopRemoteBleHost,
        onSetBlePairingWindow = viewModel::setBlePairingWindowOpen,
        onApproveBlePairing = viewModel::approvePendingBlePairing,
        onRejectBlePairing = viewModel::rejectPendingBlePairing,
        onUnpairRemotePrimary = viewModel::unpairRemotePrimary,
        onBookmarkActiveMoment = viewModel::addActiveBookmark,
        onInstallAiRuntime = viewModel::installAiRuntime,
        onCancelAiRuntimeInstall = viewModel::cancelAiRuntimeInstall,
        onConfirmAiRuntimeInstall = viewModel::launchAiRuntimeConfirmation,
        kioskRestrictions = kioskRestrictions,
        onAdminGestureTap = onAdminGestureTap,
        onOpenAndroidSettings = onOpenAndroidSettings,
        onOpenDpcUpdateLink = onOpenDpcUpdateLink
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
