package com.personalai.primary.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personalai.primary.ai.models.LocalModelStatus
import com.personalai.primary.ai.models.ModelCategory
import com.personalai.primary.ai.models.ModelDownloadProgress
import com.personalai.primary.ai.models.ModelDownloadState
import com.personalai.primary.ai.models.ModelSlotSpec
import com.personalai.primary.ai.models.RecommendedPackPlan
import com.personalai.primary.ai.models.RecommendedPackResolver
import com.personalai.primary.ai.runtime.RuntimeResidencySnapshot
import com.personalai.primary.kiosk.KioskPolicyRules
import com.personalai.primary.kiosk.KioskRestrictions
import com.personalai.primary.ui.components.AiRuntimePackCard
import com.personalai.primary.ui.theme.SecondMindColors
import kotlinx.coroutines.launch

private val MODEL_MANAGER_TABS = listOf(
    ModelCategory.LLM to "LLM",
    ModelCategory.ASR to "ASR",
    ModelCategory.EMBEDDINGS to "Emb",
    ModelCategory.SPEAKER to "Speaker"
)

@Composable
fun LocalModelManagerScreen(
    onBack: () -> Unit,
    kioskRestrictions: KioskRestrictions = KioskRestrictions.standaloneDefaults(),
    viewModel: AiBenchmarkViewModel = hiltViewModel()
) {
    val canDownload = KioskPolicyRules.canDownloadModels(kioskRestrictions)
    val canExternal = KioskPolicyRules.canLaunchExternalIntent(kioskRestrictions)
    val canDestructive = KioskPolicyRules.canPerformDestructiveAction(kioskRestrictions)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var selectedCategory by rememberSaveable { mutableStateOf(ModelCategory.LLM) }
    var showHeaderMenu by remember { mutableStateOf(false) }
    var showRecommendedPackDialog by remember { mutableStateOf(false) }

    var pendingImportSlot by remember { mutableStateOf<ModelSlotSpec?>(null) }
    var shaDialogSlot by remember { mutableStateOf<LocalModelStatus?>(null) }
    var expectedHashInput by remember { mutableStateOf("") }
    var showHfTokenDialog by remember { mutableStateOf(false) }
    var hfTokenInput by remember { mutableStateOf("") }
    var customUrlSlot by remember { mutableStateOf<LocalModelStatus?>(null) }
    var customUrlInput by remember { mutableStateOf("") }
    var deleteConfirmSlot by remember { mutableStateOf<LocalModelStatus?>(null) }

    BackHandler(onBack = onBack)

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val slot = pendingImportSlot
        pendingImportSlot = null
        if (uri != null && slot != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            viewModel.importModelFile(slot, uri)
        }
    }

    LaunchedEffect(uiState.notice) {
        val msg = uiState.notice ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarHostState.showSnackbar(
            message = msg,
            duration = SnackbarDuration.Long,
            withDismissAction = true
        )
        viewModel.clearNotice()
    }

    val activeDownloads = uiState.downloads.values.count { it.state.isActive }
    val res = uiState.residency
    val recommendedPack = remember(res.activeProfile, res.detectedRamGb) {
        RecommendedPackResolver.resolve(
            isModeA = res.activeProfile.isModeA,
            detectedRamGb = res.detectedRamGb
        )
    }
    val recommendedIds = remember(recommendedPack) {
        recommendedPack.items.map { it.modelId }.toSet()
    }
    val allRecommendedReady = recommendedPack.items.all { item ->
        uiState.models.any { it.spec.id == item.modelId && it.isPresent }
    }

    Scaffold(
        containerColor = SecondMindColors.Canvas,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            GalleryTopBar(
                title = "Models",
                centered = false,
                leading = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = SecondMindColors.PrimaryInk
                        )
                    }
                },
                trailing = {
                    IconButton(onClick = { viewModel.refreshAll(showNotice = true) }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Models",
                            tint = SecondMindColors.PrimaryInk
                        )
                    }
                    Box {
                        IconButton(onClick = { showHeaderMenu = true }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "More actions",
                                tint = SecondMindColors.PrimaryInk
                            )
                        }
                        DropdownMenu(
                            expanded = showHeaderMenu,
                            onDismissRequest = { showHeaderMenu = false },
                            containerColor = SecondMindColors.CardSurface
                        ) {
                            DropdownMenuItem(
                                text = { Text("Recommended Pack") },
                                onClick = {
                                    showHeaderMenu = false
                                    showRecommendedPackDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Download All Missing") },
                                onClick = {
                                    showHeaderMenu = false
                                    viewModel.downloadAllMissing()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (uiState.hasHfToken) "HF Token (Set)" else "Add HF Token") },
                                onClick = {
                                    showHeaderMenu = false
                                    hfTokenInput = ""
                                    showHfTokenDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Copy adb push Commands") },
                                onClick = {
                                    showHeaderMenu = false
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Sunbo adb push", viewModel.buildAdbPushCommandBlock()))
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar("Copied adb push commands")
                                    }
                                }
                            )
                            if (res.llmResident || res.embeddingResident) {
                                DropdownMenuItem(
                                    text = { Text("Release Transient RAM") },
                                    onClick = {
                                        showHeaderMenu = false
                                        viewModel.unloadTransientModels()
                                    }
                                )
                            }
                            if (activeDownloads > 0) {
                                DropdownMenuItem(
                                    text = { Text("Cancel All Downloads ($activeDownloads)", color = SecondMindColors.CoralAlert) },
                                    onClick = {
                                        showHeaderMenu = false
                                        viewModel.cancelAllDownloads()
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            CompactRamStatusStrip(
                residency = res,
                activeDownloads = activeDownloads,
                showStarterPackButton = !allRecommendedReady,
                onCancelDownloads = viewModel::cancelAllDownloads,
                onReleaseRam = viewModel::unloadTransientModels,
                onOpenStarterPack = { showRecommendedPackDialog = true }
            )

            if (kioskRestrictions.kioskModeEnabled && (!canDownload || !canDestructive || !canExternal)) {
                val activeLocks = buildList {
                    if (!canDownload) add("Downloads locked")
                    if (!canDestructive) add("Delete locked")
                    if (!canExternal) add("Import locked")
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = SecondMindColors.HeroCoralSoft
                ) {
                    Text(
                        text = "Kiosk locks active: ${activeLocks.joinToString(" · ")}. Enable in Kiosk Admin Maintenance (7-tap version in Settings).",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.CoralAlert,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            AiRuntimePackCard(
                state = uiState.aiRuntimeState,
                isDarkVault = false,
                onInstall = viewModel::installAiRuntime,
                onCancel = viewModel::cancelAiRuntimeInstall,
                onConfirmIntent = viewModel::launchAiRuntimeConfirmation,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )

            ModelCategoryTabs(
                selectedCategory = selectedCategory,
                models = uiState.models,
                residency = res,
                downloads = uiState.downloads,
                onSelect = { selectedCategory = it }
            )

            if (uiState.isImportingFile || uiState.isTestingModelLoad || uiState.loadingStatusText != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    uiState.loadingStatusText?.let { statusText ->
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.CyanAccent
                        )
                    }
                }
            }

            val visibleModels = uiState.models.filter { it.spec.category == selectedCategory }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(visibleModels, key = { it.spec.id }) { status ->
                    LocalModelSlotCard(
                        status = status,
                        isRecommended = recommendedIds.contains(status.spec.id),
                        isLoadedInRam = isModelLoadedInRam(status, res),
                        downloadProgress = uiState.downloads[status.spec.id],
                        isVerifying = uiState.verifyingModelIds.contains(status.spec.id),
                        isLoadingThisModel = uiState.loadingModelIds.contains(status.spec.id),
                        isBusy = uiState.isImportingFile || uiState.isTestingModelLoad,
                        onDownload = {
                            if (canDownload) {
                                viewModel.downloadModel(status.spec.id)
                            } else {
                                viewModel.postNotice("Download blocked by Kiosk Mode. Open Kiosk Admin (7-tap version in Settings) → enable Allow Model Downloads.")
                            }
                        },
                        onDownloadCustomUrl = {
                            if (canDownload) {
                                customUrlInput = status.spec.downloadFiles.firstOrNull()?.url.orEmpty()
                                customUrlSlot = status
                            } else {
                                viewModel.postNotice("Custom URL download blocked by Kiosk Mode. Enable Allow Model Downloads in Kiosk Admin Maintenance.")
                            }
                        },
                        onCancelDownload = { viewModel.cancelDownload(status.spec.id) },
                        onImport = {
                            if (canExternal) {
                                pendingImportSlot = status.spec
                                filePickerLauncher.launch(arrayOf("*/*"))
                            } else {
                                viewModel.postNotice("Local file import blocked by Kiosk Mode. Enable Allow External Intents in Kiosk Admin Maintenance.")
                            }
                        },
                        onVerifySha256 = {
                            expectedHashInput = status.computedSha256.orEmpty()
                            shaDialogSlot = status
                        },
                        onLoad = { viewModel.testLoadModel(status) },
                        onUnload = { viewModel.unloadSpecificModel(status) },
                        onDelete = {
                            if (canDestructive) {
                                deleteConfirmSlot = status
                            } else {
                                viewModel.postNotice("Delete blocked by Kiosk Mode. Open Kiosk Admin (7-tap version in Settings) → enable Allow Destructive Actions.")
                            }
                        }
                    )
                }
            }
        }
    }

    if (showRecommendedPackDialog) {
        RecommendedPackDialog(
            plan = recommendedPack,
            models = uiState.models,
            downloads = uiState.downloads,
            onDismiss = { showRecommendedPackDialog = false },
            onDownloadPack = {
                viewModel.downloadRecommendedPack()
                showRecommendedPackDialog = false
            }
        )
    }

    shaDialogSlot?.let { target ->
        AlertDialog(
            onDismissRequest = { shaDialogSlot = null },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Verify SHA-256: ${target.spec.displayName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Computes full SHA-256 digest of ${target.spec.relativePath}. Optionally paste an expected hex checksum to validate.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                    OutlinedTextField(
                        value = expectedHashInput,
                        onValueChange = { expectedHashInput = it },
                        label = { Text("Expected SHA-256 (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val expected = expectedHashInput.trim().takeIf { it.isNotEmpty() }
                        viewModel.verifySha256(target.spec.id, expected)
                        shaDialogSlot = null
                    }
                ) { Text("Compute SHA-256") }
            },
            dismissButton = {
                TextButton(onClick = { shaDialogSlot = null }) { Text("Cancel") }
            }
        )
    }

    if (showHfTokenDialog) {
        AlertDialog(
            onDismissRequest = { showHfTokenDialog = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Hugging Face Access Token") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Optional — only needed for gated repos such as FunctionGemma 270M. Stored encrypted in Android Keystore.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                    OutlinedTextField(
                        value = hfTokenInput,
                        onValueChange = { hfTokenInput = it },
                        label = { Text("hf_...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.saveHuggingFaceToken(hfTokenInput)
                        showHfTokenDialog = false
                    }
                ) { Text("Save Token") }
            },
            dismissButton = {
                Row {
                    if (uiState.hasHfToken) {
                        TextButton(onClick = {
                            viewModel.saveHuggingFaceToken("")
                            showHfTokenDialog = false
                        }) { Text("Clear", color = SecondMindColors.CoralAlert) }
                    }
                    TextButton(onClick = { showHfTokenDialog = false }) { Text("Cancel") }
                }
            }
        )
    }

    customUrlSlot?.let { target ->
        AlertDialog(
            onDismissRequest = { customUrlSlot = null },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Custom HTTPS URL: ${target.spec.displayName}") },
            text = {
                OutlinedTextField(
                    value = customUrlInput,
                    onValueChange = { customUrlInput = it },
                    label = { Text("https://...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.downloadModel(target.spec.id, customUrl = customUrlInput, forceRedownload = true)
                    customUrlSlot = null
                }) { Text("Download") }
            },
            dismissButton = {
                TextButton(onClick = { customUrlSlot = null }) { Text("Cancel") }
            }
        )
    }

    deleteConfirmSlot?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirmSlot = null },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Delete ${target.spec.displayName}?") },
            text = { Text("Unloads the model if active and removes local weights from storage.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteModel(target)
                    deleteConfirmSlot = null
                }) { Text("Delete", color = SecondMindColors.CoralAlert) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmSlot = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun RecommendedPackDialog(
    plan: RecommendedPackPlan,
    models: List<LocalModelStatus>,
    downloads: Map<String, ModelDownloadProgress>,
    onDismiss: () -> Unit,
    onDownloadPack: () -> Unit
) {
    val modelsById = models.associateBy { it.spec.id }
    val missingItems = plan.items.filter { modelsById[it.modelId]?.isPresent != true }
    val missingDownloadMb = missingItems.sumOf { modelsById[it.modelId]?.spec?.approxDownloadSizeMb ?: 0 }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text(plan.tierTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = plan.capabilitySummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondMindColors.SecondaryInk
                )
                Text(
                    text = "Only 1 model is needed per category (LLM, ASR, Emb).",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = SecondMindColors.PrimaryInk
                )

                HorizontalDivider(color = SecondMindColors.HairlineBorder)

                plan.items.forEach { item ->
                    val status = modelsById[item.modelId]
                    val dl = downloads[item.modelId]
                    val shortCategory = MODEL_MANAGER_TABS.firstOrNull { it.first == item.category }?.second ?: item.category.displayName
                    val sizeText = formatModelSize(status)
                    val stateText = when {
                        dl?.state?.isActive == true -> dl.state.name.lowercase().replaceFirstChar { it.uppercase() }
                        status?.isPresent == true -> "Installed"
                        else -> "To download"
                    }
                    val stateColor = when {
                        dl?.state?.isActive == true -> SecondMindColors.CyanAccent
                        status?.isPresent == true -> SecondMindColors.EmeraldPrivacy
                        else -> SecondMindColors.AmberHighlight
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "$shortCategory · ${status?.spec?.displayName ?: item.modelId}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.PrimaryInk,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "$stateText · $sizeText",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = stateColor
                            )
                        }
                        Text(
                            text = item.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                }

                HorizontalDivider(color = SecondMindColors.HairlineBorder)

                Text(
                    text = if (missingItems.isEmpty()) {
                        "All recommended models for your device are installed."
                    } else {
                        val sizeLabel = if (missingDownloadMb >= 1024) {
                            "%.2f GB".format(missingDownloadMb / 1024.0)
                        } else {
                            "~$missingDownloadMb MB"
                        }
                        "One-time HTTPS download: $sizeLabel (${missingItems.size} model${if (missingItems.size == 1) "" else "s"})."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.MutedText
                )
            }
        },
        confirmButton = {
            if (missingItems.isNotEmpty()) {
                TextButton(onClick = onDownloadPack) {
                    Text("Download Pack")
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("Done")
                }
            }
        },
        dismissButton = {
            if (missingItems.isNotEmpty()) {
                TextButton(onClick = onDismiss) {
                    Text("Close")
                }
            }
        }
    )
}

@Composable
private fun CompactRamStatusStrip(
    residency: RuntimeResidencySnapshot,
    activeDownloads: Int,
    showStarterPackButton: Boolean,
    onCancelDownloads: () -> Unit,
    onReleaseRam: () -> Unit,
    onOpenStarterPack: () -> Unit
) {
    val limitMb = residency.activeProfile.hardPssLimitMb.coerceAtLeast(1)
    val pssRatio = (residency.totalPssMb.toFloat() / limitMb).coerceIn(0f, 1f)
    val withinBudget = residency.totalPssMb <= residency.activeProfile.hardPssLimitMb

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        shape = RoundedCornerShape(16.dp),
        color = SecondMindColors.CardSurface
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

                when {
                    activeDownloads > 0 -> {
                        SoftPillButton(
                            text = "Cancel ($activeDownloads)",
                            icon = Icons.Default.Close,
                            compact = true,
                            containerColor = SecondMindColors.HeroCoralSoft,
                            contentColor = SecondMindColors.CoralAlert,
                            onClick = onCancelDownloads
                        )
                    }
                    residency.llmResident || residency.embeddingResident -> {
                        SoftPillButton(
                            text = "Free RAM",
                            compact = true,
                            containerColor = SecondMindColors.HeroCoralSoft,
                            contentColor = SecondMindColors.CoralAlert,
                            onClick = onReleaseRam
                        )
                    }
                    showStarterPackButton -> {
                        SoftPillButton(
                            text = "Starter Pack",
                            icon = Icons.Default.Download,
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = onOpenStarterPack
                        )
                    }
                }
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
private fun ModelCategoryTabs(
    selectedCategory: ModelCategory,
    models: List<LocalModelStatus>,
    residency: RuntimeResidencySnapshot,
    downloads: Map<String, ModelDownloadProgress>,
    onSelect: (ModelCategory) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = SecondMindColors.CardElevated,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            MODEL_MANAGER_TABS.forEach { (category, shortLabel) ->
                val selected = selectedCategory == category
                val group = models.filter { it.spec.category == category }
                val hasReady = group.any { it.isPresent && !it.spec.isVirtualSharedLlm }
                val hasLoaded = group.any { isModelLoadedInRam(it, residency) }
                val hasDownloading = group.any { downloads[it.spec.id]?.state?.isActive == true }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) SecondMindColors.PrimaryInk else Color.Transparent)
                        .clickable { onSelect(category) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        when {
                            hasDownloading -> {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(SecondMindColors.CyanAccent)
                                )
                            }
                            hasLoaded -> {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(SecondMindColors.EmeraldPrivacy)
                                )
                            }
                            hasReady -> {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = if (selected) Color.White.copy(alpha = 0.85f) else SecondMindColors.EmeraldPrivacy,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                        Text(
                            text = shortLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) Color.White else SecondMindColors.PrimaryInk,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

private fun isModelLoadedInRam(status: LocalModelStatus, res: RuntimeResidencySnapshot): Boolean {
    return when (status.spec.category) {
        ModelCategory.LLM -> res.llmResident && res.activeLlmModelId.equals(status.spec.id, ignoreCase = true)
        ModelCategory.ASR -> res.asrResident && res.activeAsrBackend?.wireId.equals(status.spec.id, ignoreCase = true)
        ModelCategory.EMBEDDINGS -> res.embeddingResident && res.activeEmbeddingModelId.equals(status.spec.id, ignoreCase = true)
        ModelCategory.SPEAKER -> res.speakerResident && status.isPresent
    }
}

private fun formatModelSize(status: LocalModelStatus?): String {
    if (status == null) return "—"
    return when {
        status.sizeBytes >= 1024L * 1024L * 1024L -> "%.2f GB".format(status.sizeBytes / (1024.0 * 1024.0 * 1024.0))
        status.sizeBytes > 0L -> "%.1f MB".format(status.sizeBytes / (1024.0 * 1024.0))
        else -> if (status.spec.approxDownloadSizeMb > 0) "~${status.spec.approxDownloadSizeMb} MB" else if (status.isPresent) "Shared" else "Needs Gemma 4"
    }
}

@Composable
private fun LocalModelSlotCard(
    status: LocalModelStatus,
    isRecommended: Boolean,
    isLoadedInRam: Boolean,
    downloadProgress: ModelDownloadProgress?,
    isVerifying: Boolean,
    isLoadingThisModel: Boolean = false,
    isBusy: Boolean,
    onDownload: () -> Unit,
    onDownloadCustomUrl: () -> Unit,
    onCancelDownload: () -> Unit,
    onImport: () -> Unit,
    onVerifySha256: () -> Unit,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onDelete: () -> Unit
) {
    var showOverflowMenu by remember { mutableStateOf(false) }

    val sizeLabel = formatModelSize(status)
    val isDownloading = downloadProgress?.state?.isActive == true

    val (stateLabel, dotColor) = when {
        isDownloading -> "Downloading" to SecondMindColors.CyanAccent
        isLoadedInRam -> "Loaded" to SecondMindColors.EmeraldPrivacy
        status.spec.isVirtualSharedLlm -> (if (status.isPresent) "Shared" else "Requires Gemma 4") to SecondMindColors.MutedText
        status.isPresent -> "Ready" to SecondMindColors.EmeraldPrivacy
        else -> "Not installed" to SecondMindColors.AmberHighlight
    }

    val tierTag = if (isRecommended) "Recommended" else status.spec.recommendedTier

    MindSurfaceCard(
        containerColor = if (isLoadedInRam) SecondMindColors.EmeraldContainer.copy(alpha = 0.45f) else SecondMindColors.CardSurface,
        borderColor = when {
            isLoadedInRam -> SecondMindColors.EmeraldPrivacy.copy(alpha = 0.65f)
            status.isPresent -> SecondMindColors.EmeraldPrivacy.copy(alpha = 0.22f)
            isRecommended -> SecondMindColors.CyanAccent.copy(alpha = 0.30f)
            else -> SecondMindColors.HairlineBorder
        }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = status.spec.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = SecondMindColors.PrimaryInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = "$stateLabel · $sizeLabel · $tierTag",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isRecommended) SecondMindColors.CyanAccent else SecondMindColors.SecondaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                when {
                    isDownloading -> {
                        SoftPillButton(
                            text = "Cancel",
                            icon = Icons.Default.Close,
                            compact = true,
                            containerColor = SecondMindColors.HeroCoralSoft,
                            contentColor = SecondMindColors.CoralAlert,
                            onClick = onCancelDownload
                        )
                    }
                    status.spec.isVirtualSharedLlm -> {
                        StatusPill(
                            label = if (status.isPresent) "Shared" else "Unavailable",
                            dotColor = SecondMindColors.CyanAccent,
                            containerColor = SecondMindColors.BlueSoftContainer
                        )
                    }
                    !status.isPresent -> {
                        SoftPillButton(
                            text = "Download",
                            icon = Icons.Default.Download,
                            compact = true,
                            enabled = !isBusy,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = onDownload
                        )
                    }
                    isLoadingThisModel -> {
                        SoftPillButton(
                            text = "Loading…",
                            compact = true,
                            enabled = false,
                            containerColor = SecondMindColors.CardElevated,
                            contentColor = SecondMindColors.MutedText,
                            onClick = {}
                        )
                    }
                    isLoadedInRam -> {
                        SoftPillButton(
                            text = "Unload",
                            icon = Icons.Default.Stop,
                            compact = true,
                            enabled = !isBusy,
                            containerColor = SecondMindColors.HeroCoralSoft,
                            contentColor = SecondMindColors.CoralAlert,
                            onClick = onUnload
                        )
                    }
                    else -> {
                        SoftPillButton(
                            text = "Load",
                            icon = Icons.Default.PlayArrow,
                            compact = true,
                            enabled = !isBusy,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = onLoad
                        )
                    }
                }

                if (!status.spec.isVirtualSharedLlm && !isDownloading) {
                    Box {
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Model actions",
                                tint = SecondMindColors.SecondaryInk,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                            containerColor = SecondMindColors.CardSurface
                        ) {
                            if (!status.isPresent) {
                                DropdownMenuItem(
                                    text = { Text("Import Local File") },
                                    enabled = !isBusy,
                                    onClick = {
                                        showOverflowMenu = false
                                        onImport()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Download from URL") },
                                    onClick = {
                                        showOverflowMenu = false
                                        onDownloadCustomUrl()
                                    }
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text(if (isVerifying) "Hashing..." else "Verify SHA-256") },
                                    enabled = !isVerifying,
                                    onClick = {
                                        showOverflowMenu = false
                                        onVerifySha256()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Replace Local File") },
                                    enabled = !isBusy,
                                    onClick = {
                                        showOverflowMenu = false
                                        onImport()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Redownload from URL") },
                                    onClick = {
                                        showOverflowMenu = false
                                        onDownloadCustomUrl()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete Model", color = SecondMindColors.CoralAlert) },
                                    enabled = !isBusy,
                                    onClick = {
                                        showOverflowMenu = false
                                        onDelete()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = status.spec.description,
            style = MaterialTheme.typography.bodySmall,
            color = SecondMindColors.SecondaryInk,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (downloadProgress != null && downloadProgress.state != ModelDownloadState.IDLE && downloadProgress.state != ModelDownloadState.COMPLETED) {
            val dlMb = downloadProgress.bytesDownloaded / (1024.0 * 1024.0)
            val totMb = downloadProgress.totalBytes / (1024.0 * 1024.0)
            val spdMb = downloadProgress.speedBytesPerSec / (1024.0 * 1024.0)
            if (isDownloading) {
                if (downloadProgress.state == ModelDownloadState.DOWNLOADING && downloadProgress.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { downloadProgress.progressFraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Text(
                    "${downloadProgress.state.name}: ${"%.1f".format(dlMb)} / ${"%.1f".format(totMb)} MB (${"%.1f".format(spdMb)} MB/s) · ${downloadProgress.currentFileName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.CyanAccent
                )
            } else if (downloadProgress.state == ModelDownloadState.FAILED || downloadProgress.state == ModelDownloadState.CANCELLED) {
                Text(
                    downloadProgress.errorMessage ?: downloadProgress.state.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.CoralAlert
                )
            }
        }

        status.computedSha256?.let { sha ->
            val verifiedBadge = when (status.sha256Verified) {
                true -> "MATCH"
                false -> "MISMATCH"
                null -> "COMPUTED"
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SecondMindColors.Canvas, RoundedCornerShape(8.dp))
                    .padding(8.dp)
            ) {
                Text(
                    "SHA-256 [$verifiedBadge]: $sha",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (status.sha256Verified == false) SecondMindColors.CoralAlert else SecondMindColors.PrimaryInk
                )
            }
        }
    }
}
