package com.personalai.primary.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personalai.primary.kiosk.KioskPolicyRules
import com.personalai.primary.kiosk.KioskRestrictions
import com.personalai.primary.ui.theme.SecondMindColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrivacySecurityScreen(
    onBack: () -> Unit,
    onLockVaultNow: () -> Unit,
    kioskRestrictions: KioskRestrictions = KioskRestrictions.standaloneDefaults(),
    viewModel: PrivacySecurityViewModel = hiltViewModel()
) {
    val canExternal = KioskPolicyRules.canLaunchExternalIntent(kioskRestrictions)
    val canDestructive = KioskPolicyRules.canPerformDestructiveAction(kioskRestrictions)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingBackupExportUri by remember { mutableStateOf<Uri?>(null) }
    var pendingBackupImportUri by remember { mutableStateOf<Uri?>(null) }
    var confirmWipe by remember { mutableStateOf(false) }
    var confirmVoiceWipe by remember { mutableStateOf(false) }

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) pendingBackupExportUri = uri
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) pendingBackupImportUri = uri
    }

    BackHandler { onBack() }

    LaunchedEffect(Unit) {
        viewModel.refreshStatus()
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
                title = "Privacy & Security",
                centered = false,
                leading = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = SecondMindColors.PrimaryInk)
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
            contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (uiState.isBusy) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            }

            // 1. Encryption at Rest Verification
            item {
                MindSurfaceCard(
                    containerColor = SecondMindColors.EmeraldContainer,
                    borderColor = SecondMindColors.EmeraldPrivacy.copy(alpha = 0.25f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Shield, contentDescription = null, tint = SecondMindColors.EmeraldPrivacy, modifier = Modifier.size(18.dp))
                            Text("Encryption at Rest", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.EmeraldPrivacy)
                        }
                        StatusPill(
                            label = if (uiState.dbStatus.isEncryptedOnDisk) "SQLCipher AES-256" else "Pending",
                            dotColor = SecondMindColors.EmeraldPrivacy,
                            containerColor = Color.White
                        )
                    }
                    Text(
                        text = uiState.dbStatus.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        text = "• Database keys protected by Android Keystore AES-256-GCM\n" +
                            "• Synced audio & speaker voiceprints envelope-encrypted per item with AAD binding\n" +
                            "• Zero cloud APIs or external model telemetry",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.SecondaryInk
                    )
                }
            }

            // 2. Biometric & PIN App Lock (Feature-Flagged)
            item {
                val lockCtx = androidx.compose.ui.platform.LocalContext.current
                var lockFlagEnforced by remember {
                    mutableStateOf(com.personalai.primary.security.BiometricAppLockManager.isLockEnforced(lockCtx))
                }
                MindSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("App Lock Feature Flag", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                            Text(
                                if (lockFlagEnforced) {
                                    "Enforced: biometric/PIN prompts are active for Vault access."
                                } else {
                                    "Disabled by default for fast access & testing. Toggle on anytime without code changes."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (lockFlagEnforced) SecondMindColors.EmeraldPrivacy else SecondMindColors.AmberHighlight
                            )
                        }
                        Switch(
                            checked = lockFlagEnforced,
                            onCheckedChange = { enabled ->
                                com.personalai.primary.security.BiometricAppLockManager.setLockFeatureFlag(lockCtx, enabled)
                                lockFlagEnforced = enabled
                            }
                        )
                    }

                    androidx.compose.material3.HorizontalDivider(color = SecondMindColors.HairlineBorder)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Biometric & PIN Vault Lock", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                            Text(
                                if (uiState.biometricsAvailable) {
                                    "Requires fingerprint, face, or device PIN when opening Sunbo."
                                } else {
                                    "Enable a screen lock in Android Settings to activate Vault Lock."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText
                            )
                        }
                        Switch(
                            checked = uiState.appLockEnabled,
                            enabled = lockFlagEnforced,
                            onCheckedChange = viewModel::setAppLockEnabled
                        )
                    }

                    if (lockFlagEnforced && uiState.appLockEnabled) {
                        Text("Relock after background", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.MutedText)
                        val timeouts = listOf(0 to "Immediate", 60 to "1 min", 300 to "5 min")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            timeouts.forEach { (sec, label) ->
                                FilterChip(
                                    selected = uiState.appLockTimeoutSeconds == sec,
                                    onClick = { viewModel.setAppLockTimeoutSeconds(sec) },
                                    shape = RoundedCornerShape(50),
                                    label = { Text(label) }
                                )
                            }
                        }
                        SoftPillButton(
                            text = "Lock Vault Now",
                            icon = Icons.Default.Lock,
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = {
                                onBack()
                                onLockVaultNow()
                            }
                        )
                    }
                }
            }

            // 3. Offline Encrypted Backup & Restore
            item {
                MindSurfaceCard {
                    Text("Encrypted Offline Backup & Restore", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                    Text(
                        "Exports transcripts, structured memories, commitments, decisions, deals, and relationship graph protected with PBKDF2 + AES-256-GCM (.sunbo.enc). Sensitive biometric voiceprints are excluded by default.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftPillButton(
                            text = if (canExternal) "Export Backup" else "Export (Admin)",
                            icon = Icons.Default.Upload,
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            enabled = !uiState.isBusy && canExternal,
                            onClick = {
                                if (!canExternal) return@SoftPillButton
                                val ts = System.currentTimeMillis() / 1000L
                                createBackupLauncher.launch("sunbo_vault_$ts.sunbo.enc")
                            },
                            modifier = Modifier.weight(1f)
                        )
                        SoftPillButton(
                            text = if (canExternal) "Restore Backup" else "Restore (Admin)",
                            icon = Icons.Default.Download,
                            compact = true,
                            containerColor = SecondMindColors.BlueSoftContainer,
                            contentColor = SecondMindColors.PrimaryInk,
                            enabled = !uiState.isBusy && canExternal,
                            onClick = {
                                if (!canExternal) return@SoftPillButton
                                openBackupLauncher.launch(arrayOf("*/*"))
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 4. Biometric & Companion Governance
            item {
                MindSurfaceCard {
                    Text("Biometric & Companion Controls", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                    Text(
                        "Enrolled voiceprints: ${uiState.voiceProfileCount} • Paired companion: ${uiState.pairedRemoteLabel ?: "None"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.MutedText
                    )
                    if (canDestructive) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SoftPillButton(
                                text = "Delete Voiceprints",
                                compact = true,
                                enabled = uiState.voiceProfileCount > 0,
                                onClick = { confirmVoiceWipe = true },
                                modifier = Modifier.weight(1f)
                            )
                            SoftPillButton(
                                text = "Revoke Companion",
                                compact = true,
                                enabled = uiState.pairedRemoteLabel != null,
                                onClick = viewModel::revokePairedCompanion,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        SoftPillButton(
                            text = "Secure Wipe All Local Vault Data",
                            icon = Icons.Default.DeleteForever,
                            compact = true,
                            containerColor = SecondMindColors.HeroCoralSoft,
                            contentColor = SecondMindColors.CoralAlert,
                            onClick = { confirmWipe = true },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            "Destructive controls (voiceprint delete, unpair, secure wipe) are locked in kiosk mode.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText
                        )
                    }
                }
            }
        }
    }

    pendingBackupExportUri?.let { uri ->
        BackupPassphraseDialog(
            title = "Encrypt Offline Backup",
            subtitle = "Choose a strong passphrase (at least 6 characters). You will need this exact passphrase to restore.",
            confirmLabel = "Encrypt & Export",
            onDismiss = { pendingBackupExportUri = null },
            onConfirm = { pass ->
                viewModel.exportBackup(uri, pass)
                pendingBackupExportUri = null
            }
        )
    }

    pendingBackupImportUri?.let { uri ->
        BackupPassphraseDialog(
            title = "Restore Encrypted Backup",
            subtitle = "Enter the passphrase used when this .sunbo.enc file was exported.",
            confirmLabel = "Decrypt & Restore",
            onDismiss = { pendingBackupImportUri = null },
            onConfirm = { pass ->
                viewModel.importBackup(uri, pass)
                pendingBackupImportUri = null
            }
        )
    }

    if (confirmVoiceWipe) {
        AlertDialog(
            onDismissRequest = { confirmVoiceWipe = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Delete biometric voiceprints?") },
            text = { Text("Removes all enrolled speaker voice embeddings from local storage while preserving transcripts and people names.") },
            confirmButton = {
                TextButton(onClick = { confirmVoiceWipe = false; viewModel.clearAllVoiceprints() }) {
                    Text("Delete", color = SecondMindColors.CoralAlert)
                }
            },
            dismissButton = { TextButton(onClick = { confirmVoiceWipe = false }) { Text("Cancel") } }
        )
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Securely wipe all vault data?") },
            text = { Text("Overwrites encrypted audio files before unlinking and permanently erases all local transcripts, executive records, biometric voiceprints, and memories.") },
            confirmButton = {
                TextButton(onClick = { confirmWipe = false; viewModel.secureWipeAllLocalData() }) {
                    Text("Wipe Everything", color = SecondMindColors.CoralAlert)
                }
            },
            dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun BackupPassphraseDialog(
    title: String,
    subtitle: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var pass by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Passphrase (min 6 chars)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(pass) }, enabled = pass.length >= 6) {
                Text(confirmLabel)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
