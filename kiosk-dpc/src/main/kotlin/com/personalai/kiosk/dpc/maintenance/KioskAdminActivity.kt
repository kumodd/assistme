package com.personalai.kiosk.dpc.maintenance

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.personalai.kiosk.dpc.KioskDpcApp
import com.personalai.kiosk.dpc.maintenance.ApkInstallState
import com.personalai.kiosk.dpc.policy.KioskManagedConfig
import com.personalai.kiosk.dpc.policy.KioskPolicyProfile
import com.personalai.kiosk.dpc.policy.RebootSecurityMode
import com.personalai.kiosk.dpc.security.AdminAuthResult

/**
 * PIN-authenticated administrator maintenance console.
 * No privileged action is reachable before passing [KioskDpcApp.adminManager] verification.
 */
class KioskAdminActivity : ComponentActivity() {

    private val app: KioskDpcApp get() = application as KioskDpcApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF6F7F9)) {
                    var authenticated by remember { mutableStateOf(false) }
                    if (!authenticated) {
                        AdminPinGateScreen(
                            pinConfigured = app.adminManager.isPinConfigured(),
                            lockoutSeconds = app.adminManager.getLockoutRemainingSeconds(),
                            onVerifyPin = { pin -> app.adminManager.verifyPin(pin) },
                            onSetupInitialPin = { pin -> app.adminManager.setupInitialPin(pin) },
                            onResetWithRecovery = { code, newPin -> app.adminManager.resetPinWithRecoveryCode(code, newPin) },
                            onAuthenticated = {
                                app.diagnosticsManager.recordSafeEvent("ADMIN_LOGIN", "authenticated")
                                authenticated = true
                            },
                            onClose = { finish() }
                        )
                    } else {
                        AdminMaintenanceConsole(
                            app = app,
                            onCopyText = { label, text ->
                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText(label, text))
                            },
                            onOpenSystemNetworkSettings = {
                                runCatching { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
                            },
                            onExitToKiosk = {
                                val pkg = app.appLauncher.resolveInstalledSunboPackage()
                                if (pkg != null) {
                                    app.policyManager.exitMaintenanceModeAndRestoreKiosk(
                                        sunboPackage = pkg,
                                        pinConfigured = app.adminManager.isPinConfigured()
                                    )
                                    app.recoveryManager.resetAfterAdminIntervention()
                                    app.diagnosticsManager.recordSafeEvent("MAINTENANCE_EXIT", "restored_kiosk")
                                    app.appLauncher.launchSunbo(lockTaskEnabled = true)
                                }
                                finish()
                            },
                            onLockConsole = {
                                authenticated = false
                                finish()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminPinGateScreen(
    pinConfigured: Boolean,
    lockoutSeconds: Long,
    onVerifyPin: (String) -> AdminAuthResult,
    onSetupInitialPin: (String) -> Result<String>,
    onResetWithRecovery: (String, String) -> Result<String>,
    onAuthenticated: () -> Unit,
    onClose: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var statusError by remember { mutableStateOf<String?>(if (lockoutSeconds > 0) "Locked out for ${lockoutSeconds}s." else null) }
    var showRecoveryDialog by remember { mutableStateOf(false) }
    var newRecoveryCode by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Sunbo Kiosk Admin Gate", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (!pinConfigured && newRecoveryCode == null) {
            Text("No admin PIN is configured yet. Create a 6–16 character PIN to manage this device.")
            OutlinedTextField(
                value = pin,
                onValueChange = { pin = it },
                label = { Text("New Admin PIN") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = confirmPin,
                onValueChange = { confirmPin = it },
                label = { Text("Confirm Admin PIN") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            statusError?.let { Text(it, color = Color(0xFFDC2626), style = MaterialTheme.typography.bodySmall) }
            Button(
                onClick = {
                    if (pin != confirmPin) {
                        statusError = "PIN entries do not match."
                        return@Button
                    }
                    onSetupInitialPin(pin)
                        .onSuccess { code ->
                            newRecoveryCode = code
                            pin = ""
                            confirmPin = ""
                            statusError = null
                        }
                        .onFailure { statusError = it.message }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Create Admin PIN") }
        } else if (newRecoveryCode != null) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF3C7))) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("One-Time Recovery Code", fontWeight = FontWeight.Bold)
                    Text(newRecoveryCode!!, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleLarge)
                    Text("Store offline securely. It will not be shown again.", style = MaterialTheme.typography.bodySmall)
                }
            }
            Button(onClick = onAuthenticated, modifier = Modifier.fillMaxWidth()) { Text("Continue to Console") }
        } else {
            Text("Enter administrator PIN to unlock maintenance controls.")
            OutlinedTextField(
                value = pin,
                onValueChange = { pin = it },
                label = { Text("Administrator PIN") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            statusError?.let { Text(it, color = Color(0xFFDC2626), style = MaterialTheme.typography.bodySmall) }
            Button(
                onClick = {
                    when (val res = onVerifyPin(pin)) {
                        AdminAuthResult.Success -> {
                            pin = ""
                            onAuthenticated()
                        }
                        is AdminAuthResult.Invalid -> {
                            pin = ""
                            statusError = if (res.lockoutSeconds > 0) {
                                "Incorrect PIN (attempt ${res.failedAttempts}). Locked out for ${res.lockoutSeconds}s."
                            } else {
                                "Incorrect PIN (attempt ${res.failedAttempts})."
                            }
                        }
                        is AdminAuthResult.LockedOut -> {
                            pin = ""
                            statusError = "Too many attempts. Try again in ${res.remainingSeconds}s."
                        }
                        AdminAuthResult.NotConfigured -> statusError = "PIN not configured."
                        AdminAuthResult.StorageLocked -> statusError = "Device storage is locked."
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Unlock Maintenance Console") }
            TextButton(onClick = { showRecoveryDialog = true }) { Text("Forgot PIN? Use Recovery Code") }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
    }

    if (showRecoveryDialog) {
        var code by remember { mutableStateOf("") }
        var replacementPin by remember { mutableStateOf("") }
        var recErr by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showRecoveryDialog = false },
            title = { Text("Reset Admin PIN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Recovery Code") }, singleLine = true)
                    OutlinedTextField(
                        value = replacementPin,
                        onValueChange = { replacementPin = it },
                        label = { Text("New PIN (6–16 chars)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                    recErr?.let { Text(it, color = Color(0xFFDC2626), style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onResetWithRecovery(code, replacementPin)
                        .onSuccess { freshCode ->
                            newRecoveryCode = freshCode
                            showRecoveryDialog = false
                            statusError = null
                        }
                        .onFailure { recErr = it.message }
                }) { Text("Reset PIN") }
            },
            dismissButton = { TextButton(onClick = { showRecoveryDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AdminMaintenanceConsole(
    app: KioskDpcApp,
    onCopyText: (String, String) -> Unit,
    onOpenSystemNetworkSettings: () -> Unit,
    onExitToKiosk: () -> Unit,
    onLockConsole: () -> Unit
) {
    var refreshTick by remember { mutableStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showQrPayload by remember { mutableStateOf(false) }
    var showProfileConfirm by remember { mutableStateOf<KioskPolicyProfile?>(null) }
    var showUnattendedConfirm by remember { mutableStateOf(false) }

    val caps = remember(refreshTick) { app.capabilities.inspect() }
    val sunboPkg = remember(refreshTick) { app.appLauncher.resolveInstalledSunboPackage() }
    val sunboVer = remember(refreshTick) { app.appLauncher.getInstalledSunboVersion(sunboPkg) }
    val isDeviceOwner = remember(refreshTick) { app.policyManager.isDeviceOwner() }
    val maintenance = remember(refreshTick) { app.policyManager.isMaintenanceMode() }
    val recovery = remember(refreshTick) { app.recoveryManager.snapshot() }
    val activeCfg = remember(refreshTick) { app.managedConfigManager.getActiveConfig() }
    val baseCfg = remember(refreshTick) { app.managedConfigManager.getDesiredBaseConfig() }
    val perms = remember(refreshTick) {
        if (sunboPkg != null) app.policyManager.verifyRuntimePermissions(sunboPkg) else emptyList()
    }
    val auditEntries = remember(refreshTick) { app.diagnosticsManager.getAuditEntries() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Sunbo Kiosk Maintenance", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        notice?.let {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFDBEAFE))) {
                Text(it, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = Color(0xFF1E3A8A))
            }
        }

        Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Status Overview", fontWeight = FontWeight.Bold)
                Text("Device Owner: $isDeviceOwner | Maintenance: $maintenance")
                Text("Sunbo: ${sunboPkg ?: "NOT INSTALLED"} ${sunboVer ?: ""}")
                Text("RAM: ${"%.1f".format(caps.totalRamGb)} GB (${caps.availableRamMb} MB free) — ${caps.ramTier.displayName}")
                Text("Thermal: ${caps.thermalLabel} | Storage Free: ${caps.availableStorageMb} MB")
                Text("BLE: ${caps.hasBle} | Peripheral Adv: ${caps.hasBlePeripheralAdvertising} | Battery Exempt: ${caps.isBatteryOptimizationIgnored}")
                Text("Crash Recovery: launches=${recovery.recentLaunchesInWindow} halted=${recovery.haltedCrashLoop}")
                if (perms.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("Sunbo Permissions:", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                    perms.forEach { p ->
                        Text(
                            "${if (p.granted) "OK" else "MISSING"} — ${p.permission.substringAfterLast('.')}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (p.granted) Color(0xFF047857) else Color(0xFFDC2626)
                        )
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Maintenance Session & Managed Overrides", fontWeight = FontWeight.Bold)
                Text("Temporary overrides automatically reset to false when returning to kiosk mode.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF4B5563))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val pkg = sunboPkg ?: return@Button
                            app.policyManager.enterMaintenanceMode(
                                sunboPackage = pkg,
                                allowModelDownloads = true,
                                allowDestructiveActions = false,
                                allowExternalIntents = false
                            ).onSuccess {
                                app.diagnosticsManager.recordSafeEvent("MAINTENANCE_ENTER", "model_mgmt")
                                notice = "Maintenance active. Model downloads enabled temporarily."
                                refreshTick++
                            }.onFailure { notice = it.message }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Enter Maint.") }
                    OutlinedButton(
                        onClick = onExitToKiosk,
                        modifier = Modifier.weight(1f)
                    ) { Text("Restore Kiosk") }
                }

                ToggleRow("Allow Model Downloads (Temp)", activeCfg.allowModelDownloads) { enabled ->
                    val pkg = sunboPkg ?: return@ToggleRow
                    app.policyManager.enterMaintenanceMode(
                        sunboPackage = pkg,
                        allowModelDownloads = enabled,
                        allowDestructiveActions = activeCfg.allowDestructiveActions,
                        allowExternalIntents = activeCfg.allowExternalIntents
                    )
                    app.diagnosticsManager.recordSafeEvent("TOGGLE_MODEL_DL", "enabled=$enabled")
                    refreshTick++
                }
                ToggleRow("Allow Destructive Actions (Temp)", activeCfg.allowDestructiveActions) { enabled ->
                    val pkg = sunboPkg ?: return@ToggleRow
                    app.policyManager.enterMaintenanceMode(
                        sunboPackage = pkg,
                        allowModelDownloads = activeCfg.allowModelDownloads,
                        allowDestructiveActions = enabled,
                        allowExternalIntents = activeCfg.allowExternalIntents
                    )
                    app.diagnosticsManager.recordSafeEvent("TOGGLE_DESTRUCTIVE", "enabled=$enabled")
                    refreshTick++
                }
                ToggleRow("Allow External Intents (Temp)", activeCfg.allowExternalIntents) { enabled ->
                    val pkg = sunboPkg ?: return@ToggleRow
                    app.policyManager.enterMaintenanceMode(
                        sunboPackage = pkg,
                        allowModelDownloads = activeCfg.allowModelDownloads,
                        allowDestructiveActions = activeCfg.allowDestructiveActions,
                        allowExternalIntents = enabled
                    )
                    app.diagnosticsManager.recordSafeEvent("TOGGLE_EXT_INTENTS", "enabled=$enabled")
                    refreshTick++
                }

                HorizontalDivider()
                Text("Base Kiosk Policy (Persists)", fontWeight = FontWeight.SemiBold)
                ToggleRow("Auto-Start BLE Host", baseCfg.autoStartBleHost) { v ->
                    app.managedConfigManager.saveDesiredBaseConfig(baseCfg.copy(autoStartBleHost = v))
                    refreshTick++
                }
                ToggleRow("Auto-Arm Standby Mic (Foreground)", baseCfg.autoArmStandbyMic) { v ->
                    app.managedConfigManager.saveDesiredBaseConfig(baseCfg.copy(autoArmStandbyMic = v))
                    refreshTick++
                }
                ToggleRow("FLAG_SECURE Screenshot Block", baseCfg.secureScreen) { v ->
                    app.managedConfigManager.saveDesiredBaseConfig(baseCfg.copy(secureScreen = v))
                    refreshTick++
                }
                ToggleRow("Stay On While Charging", app.policyManager.isStayOnWhilePluggedIn()) { v ->
                    app.policyManager.setStayOnWhilePluggedIn(v)
                    refreshTick++
                }
            }
        }

        SunboDirectInstallCard(
            app = app,
            isAlreadyInstalled = sunboPkg != null,
            onRefresh = { refreshTick++ },
            onNotice = { notice = it }
        )

        Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Vault Actions", fontWeight = FontWeight.Bold)
                Button(
                    onClick = {
                        val pkg = sunboPkg ?: return@Button
                        app.policyManager.enterMaintenanceMode(
                            sunboPackage = pkg,
                            allowModelDownloads = activeCfg.allowModelDownloads,
                            allowDestructiveActions = activeCfg.allowDestructiveActions,
                            allowExternalIntents = activeCfg.allowExternalIntents
                        )
                        app.diagnosticsManager.recordSafeEvent("OPEN_SUNBO_MAINT", "pairing_or_models")
                        app.appLauncher.launchSunbo(lockTaskEnabled = true, openMaintenanceHint = true)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Open Sunbo (Authorized BLE Pairing / Models)") }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            app.recoveryManager.resetAfterAdminIntervention()
                            app.appLauncher.launchSunbo(lockTaskEnabled = !maintenance)
                            app.diagnosticsManager.recordSafeEvent("RESTART_SUNBO", "admin_triggered")
                            notice = "Recovery counter reset & Vault relaunched."
                            refreshTick++
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Restart Vault") }
                    OutlinedButton(
                        onClick = onOpenSystemNetworkSettings,
                        modifier = Modifier.weight(1f)
                    ) { Text("Wi-Fi Settings") }
                }
                OutlinedButton(
                    onClick = {
                        val pkg = sunboPkg ?: return@OutlinedButton
                        val res = app.policyManager.provisionRuntimePermissions(pkg)
                        val ok = res.count { it.granted }
                        notice = "Permissions verified: $ok/${res.size} granted."
                        refreshTick++
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Re-Provision & Verify Permissions") }
            }
        }

        Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Security & Reboot Policy", fontWeight = FontWeight.Bold)
                Text("Current Profile: ${app.policyManager.getPolicyProfile().label}", style = MaterialTheme.typography.bodySmall)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showProfileConfirm = KioskPolicyProfile.STAGING_SAFE },
                        modifier = Modifier.weight(1f)
                    ) { Text("Staging Safe") }
                    OutlinedButton(
                        onClick = { showProfileConfirm = KioskPolicyProfile.PRODUCTION_HARDENED },
                        modifier = Modifier.weight(1f)
                    ) { Text("Prod Hardened") }
                }
                Text("Reboot Mode: ${app.policyManager.getRebootSecurityMode().label}", style = MaterialTheme.typography.bodySmall)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            app.policyManager.setRebootSecurityMode(RebootSecurityMode.SECURE_REBOOT)
                            app.diagnosticsManager.recordSafeEvent("REBOOT_POLICY", "SECURE_REBOOT")
                            refreshTick++
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Secure Reboot") }
                    OutlinedButton(
                        onClick = { showUnattendedConfirm = true },
                        modifier = Modifier.weight(1f)
                    ) { Text("Unattended") }
                }
            }
        }

        Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Diagnostics & Provisioning", fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showDiagnostics = true }, modifier = Modifier.weight(1f)) { Text("View Diagnostics") }
                    OutlinedButton(onClick = { showQrPayload = true }, modifier = Modifier.weight(1f)) { Text("QR Payload") }
                }
                Text("Recent Audit (${auditEntries.size}):", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                auditEntries.take(8).forEach { line ->
                    Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        Button(onClick = onExitToKiosk, modifier = Modifier.fillMaxWidth()) { Text("Finish Maintenance & Restore Kiosk") }
        OutlinedButton(onClick = onLockConsole, modifier = Modifier.fillMaxWidth()) { Text("Lock Admin Console") }
    }

    showProfileConfirm?.let { target ->
        AlertDialog(
            onDismissRequest = { showProfileConfirm = null },
            title = { Text("Switch to ${target.name}?") },
            text = {
                Text(
                    if (target == KioskPolicyProfile.PRODUCTION_HARDENED) {
                        "Disables USB file transfer, ADB debugging, safe boot, and factory reset outside maintenance. Confirm your admin PIN and recovery code are stored safely first. Bluetooth stays enabled."
                    } else {
                        "Clears hard restrictions to allow staging ADB/USB recovery."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val pkg = sunboPkg
                    if (pkg != null) {
                        app.policyManager.setPolicyProfile(target, app.adminManager.isPinConfigured(), pkg)
                            .onSuccess {
                                app.diagnosticsManager.recordSafeEvent("POLICY_PROFILE", target.name)
                                notice = "Policy profile set to ${target.name}."
                            }
                            .onFailure { notice = it.message }
                    }
                    showProfileConfirm = null
                    refreshTick++
                }) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { showProfileConfirm = null }) { Text("Cancel") } }
        )
    }

    if (showUnattendedConfirm) {
        AlertDialog(
            onDismissRequest = { showUnattendedConfirm = false },
            title = { Text("Enable Unattended Kiosk Mode?") },
            text = {
                Text("This calls setKeyguardDisabled(true). Only use on physically secured devices without sensitive unlocked screen access. Database encryption keys and pairing secrets remain in credential-encrypted storage.")
            },
            confirmButton = {
                TextButton(onClick = {
                    app.policyManager.setRebootSecurityMode(RebootSecurityMode.UNATTENDED_KIOSK)
                        .onSuccess {
                            app.diagnosticsManager.recordSafeEvent("REBOOT_POLICY", "UNATTENDED_KIOSK")
                            notice = "Unattended keyguard policy enabled."
                        }
                        .onFailure { notice = it.message }
                    showUnattendedConfirm = false
                    refreshTick++
                }) { Text("Enable") }
            },
            dismissButton = { TextButton(onClick = { showUnattendedConfirm = false }) { Text("Cancel") } }
        )
    }

    if (showDiagnostics) {
        val report = remember { app.diagnosticsManager.buildReport() }
        AlertDialog(
            onDismissRequest = { showDiagnostics = false },
            title = { Text("Sanitized Diagnostics") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(report.sanitizedJson, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onCopyText("sunbo_kiosk_diagnostics", report.sanitizedJson)
                    notice = "Diagnostics JSON copied to clipboard."
                    showDiagnostics = false
                }) { Text("Copy JSON") }
            },
            dismissButton = { TextButton(onClick = { showDiagnostics = false }) { Text("Close") } }
        )
    }

    if (showQrPayload) {
        val payload = remember { app.provisioningManager.buildQrProvisioningJson() }
        AlertDialog(
            onDismissRequest = { showQrPayload = false },
            title = { Text("Android Enterprise QR Template") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(payload, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onCopyText("sunbo_qr_provisioning", payload)
                    notice = "QR provisioning JSON copied to clipboard."
                    showQrPayload = false
                }) { Text("Copy") }
            },
            dismissButton = { TextButton(onClick = { showQrPayload = false }) { Text("Close") } }
        )
    }
}

@Composable
private fun SunboDirectInstallCard(
    app: KioskDpcApp,
    isAlreadyInstalled: Boolean,
    onRefresh: () -> Unit,
    onNotice: (String) -> Unit
) {
    val installState by app.apkInstaller.state.collectAsState()
    var urlInput by remember { mutableStateOf(app.apkInstaller.getConfiguredUrl()) }
    var shaInput by remember { mutableStateOf(app.apkInstaller.getConfiguredSha256()) }
    val isBusy = installState is ApkInstallState.Downloading ||
        installState is ApkInstallState.Verifying ||
        installState is ApkInstallState.Installing

    Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sunbo Vault Direct Install & Update", fontWeight = FontWeight.Bold)
            Text(
                "Use the same direct HTTPS APK link (e.g. GitHub Release asset) for initial install and future in-place updates. Encrypted DB, Keystore keys, audio, and BLE pairing are preserved on update.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF4B5563)
            )
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                label = { Text("HTTPS APK Link") },
                singleLine = true,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = shaInput,
                onValueChange = { shaInput = it },
                label = { Text("Optional SHA-256 (64 hex chars)") },
                singleLine = true,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth()
            )

            when (val st = installState) {
                is ApkInstallState.Downloading -> {
                    val mbRead = st.bytesRead / (1024.0 * 1024.0)
                    if (st.totalBytes > 0L) {
                        val frac = (st.bytesRead.toFloat() / st.totalBytes.toFloat()).coerceIn(0f, 1f)
                        val mbTotal = st.totalBytes / (1024.0 * 1024.0)
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        Text("Downloading: ${"%.1f".format(mbRead)} / ${"%.1f".format(mbTotal)} MB", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("Downloading: ${"%.1f".format(mbRead)} MB", style = MaterialTheme.typography.bodySmall)
                    }
                }
                ApkInstallState.Verifying -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Verifying APK integrity & package allowlist…", style = MaterialTheme.typography.bodySmall)
                }
                ApkInstallState.Installing -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Installing silently via Device Owner PackageInstaller…", style = MaterialTheme.typography.bodySmall)
                }
                is ApkInstallState.Succeeded -> {
                    Text(
                        "Installed ${st.packageName} (SHA-256: ${st.sha256.take(12)}…).",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF047857),
                        fontWeight = FontWeight.SemiBold
                    )
                }
                is ApkInstallState.Failed -> {
                    Text(st.message, style = MaterialTheme.typography.bodySmall, color = Color(0xFFDC2626))
                }
                ApkInstallState.Idle -> Unit
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = !isBusy,
                    onClick = {
                        app.apkInstaller.saveConfig(urlInput, shaInput)
                            .onSuccess {
                                app.diagnosticsManager.recordSafeEvent("APK_URL_SAVED", "updated")
                                onNotice("Saved Sunbo APK link.")
                            }
                            .onFailure { onNotice(it.message ?: "Invalid APK URL or SHA-256.") }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Save Link") }
                Button(
                    enabled = !isBusy,
                    onClick = {
                        app.apkInstaller.startDownloadAndInstall(urlInput, shaInput)
                        onRefresh()
                    },
                    modifier = Modifier.weight(1.4f)
                ) {
                    Text(if (isAlreadyInstalled) "Update Vault" else "Install Vault")
                }
            }
            if (installState is ApkInstallState.Succeeded) {
                OutlinedButton(
                    onClick = onRefresh,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Refresh Installed Status") }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
