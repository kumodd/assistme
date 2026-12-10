package com.personalai.primary.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.personalai.primary.ai.models.ModelSlotSpec
import com.personalai.primary.ui.theme.SecondMindColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalModelManagerScreen(
    onBack: () -> Unit,
    viewModel: AiBenchmarkViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingImportSlot by remember { mutableStateOf<ModelSlotSpec?>(null) }
    var shaDialogSlot by remember { mutableStateOf<LocalModelStatus?>(null) }
    var expectedHashInput by remember { mutableStateOf("") }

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
        snackbarHostState.showSnackbar(msg)
        viewModel.clearNotice()
    }

    Scaffold(
        containerColor = SecondMindColors.Canvas,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            GalleryTopBar(
                title = "Local Model Manager",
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
                    IconButton(onClick = viewModel::refreshAll) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Models",
                            tint = SecondMindColors.PrimaryInk
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                val res = uiState.residency
                MindSurfaceCard(
                    containerColor = SecondMindColors.EmeraldContainer,
                    borderColor = SecondMindColors.EmeraldPrivacy.copy(alpha = 0.25f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Shield, contentDescription = null, tint = SecondMindColors.EmeraldPrivacy, modifier = Modifier.size(18.dp))
                            Text("Zero-Network Local Storage", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.EmeraldPrivacy)
                        }
                        StatusPill(
                            label = res.activeProfile.label.substringBefore(" "),
                            dotColor = SecondMindColors.EmeraldPrivacy,
                            containerColor = SecondMindColors.CardSurface
                        )
                    }
                    Text(
                        "Device RAM: ${"%.1f".format(res.detectedRamGb)} GB • Process PSS: ${res.totalPssMb} / ${res.activeProfile.hardPssLimitMb} MB",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        "Sideload path: ${uiState.sideloadDirectoryHint}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = SecondMindColors.SecondaryInk
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftPillButton(
                            text = "Copy adb push cmds",
                            icon = Icons.Default.ContentCopy,
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Sunbo adb push", viewModel.buildAdbPushCommandBlock()))
                            }
                        )
                        if (res.llmResident || res.embeddingResident) {
                            SoftPillButton(
                                text = "Release RAM",
                                icon = Icons.Default.DeleteOutline,
                                compact = true,
                                containerColor = SecondMindColors.HeroCoralSoft,
                                contentColor = SecondMindColors.CoralAlert,
                                onClick = viewModel::unloadTransientModels
                            )
                        }
                    }
                }
            }

            if (uiState.isImportingFile || uiState.isTestingModelLoad) {
                item {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            ModelCategory.entries.forEach { category ->
                val group = uiState.models.filter { it.spec.category == category }
                if (group.isNotEmpty()) {
                    item {
                        GallerySectionLabel("${category.displayName} Models (${group.count { it.isPresent }}/${group.size} Ready)")
                    }
                    items(group, key = { it.spec.id }) { status ->
                        LocalModelSlotCard(
                            status = status,
                            isVerifying = uiState.verifyingModelIds.contains(status.spec.id),
                            isBusy = uiState.isImportingFile || uiState.isTestingModelLoad,
                            onImport = {
                                pendingImportSlot = status.spec
                                filePickerLauncher.launch(arrayOf("*/*"))
                            },
                            onVerifySha256 = {
                                expectedHashInput = status.computedSha256.orEmpty()
                                shaDialogSlot = status
                            },
                            onTestLoad = { viewModel.testLoadModel(status) }
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocalModelSlotCard(
    status: LocalModelStatus,
    isVerifying: Boolean,
    isBusy: Boolean,
    onImport: () -> Unit,
    onVerifySha256: () -> Unit,
    onTestLoad: () -> Unit
) {
    val sizeLabel = when {
        status.sizeBytes >= 1024L * 1024L * 1024L -> "%.2f GB".format(status.sizeBytes / (1024.0 * 1024.0 * 1024.0))
        status.sizeBytes > 0L -> "%.1f MB".format(status.sizeBytes / (1024.0 * 1024.0))
        else -> "0 MB"
    }

    MindSurfaceCard(
        containerColor = if (status.isPresent) SecondMindColors.CardSurface else SecondMindColors.CardElevated,
        borderColor = if (status.isPresent) SecondMindColors.EmeraldPrivacy.copy(alpha = 0.28f) else SecondMindColors.HairlineBorder
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    status.spec.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = SecondMindColors.PrimaryInk
                )
                Text(
                    "${status.spec.recommendedTier} • ${status.spec.relativePath}",
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.MutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusPill(
                label = if (status.isPresent) sizeLabel else "Missing",
                dotColor = if (status.isPresent) SecondMindColors.EmeraldPrivacy else SecondMindColors.AmberHighlight,
                containerColor = if (status.isPresent) SecondMindColors.EmeraldContainer else SecondMindColors.AmberContainer
            )
        }

        Text(status.spec.description, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)

        if (status.isPresent) {
            Text(
                "Location: ${status.storageRootLabel} (${status.detailNote})",
                style = MaterialTheme.typography.labelSmall,
                color = SecondMindColors.SecondaryInk
            )
        } else {
            Text(
                status.detailNote,
                style = MaterialTheme.typography.labelSmall,
                color = SecondMindColors.MutedText
            )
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

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!status.spec.isVirtualSharedLlm) {
                SoftPillButton(
                    text = if (status.isPresent) "Replace File" else "Import File",
                    icon = Icons.Default.UploadFile,
                    compact = true,
                    enabled = !isBusy,
                    containerColor = SecondMindColors.CardElevated,
                    onClick = onImport
                )
            }
            if (status.isPresent && !status.spec.isVirtualSharedLlm) {
                SoftPillButton(
                    text = if (isVerifying) "Hashing..." else "SHA-256",
                    icon = Icons.Default.CheckCircle,
                    compact = true,
                    enabled = !isVerifying,
                    containerColor = SecondMindColors.BlueSoftContainer,
                    contentColor = SecondMindColors.PrimaryInk,
                    onClick = onVerifySha256
                )
                SoftPillButton(
                    text = "Test Load",
                    icon = Icons.Default.PlayArrow,
                    compact = true,
                    enabled = !isBusy,
                    containerColor = SecondMindColors.PrimaryInk,
                    contentColor = Color.White,
                    onClick = onTestLoad
                )
            }
        }
    }
}
