package com.personalai.kiosk.dpc.maintenance

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.personalai.kiosk.dpc.BuildConfig
import com.personalai.kiosk.dpc.KioskDpcApp
import com.personalai.kiosk.dpc.policy.KioskPolicyProfile
import com.personalai.kiosk.dpc.policy.RebootSecurityMode
import com.personalai.kiosk.dpc.security.AdminAuthResult
import com.personalai.kiosk.dpc.security.TapSequenceGate

private val SurfaceBg = Color(0xFFF5F6F8)
private val CardBg = Color.White
private val InkPrimary = Color(0xFF111827)
private val InkSecondary = Color(0xFF6B7280)
private val OkGreen = Color(0xFF047857)
private val OkGreenBg = Color(0xFFD1FAE5)
private val WarnAmber = Color(0xFFB45309)
private val WarnAmberBg = Color(0xFFFEF3C7)
private val AlertRed = Color(0xFFDC2626)

private enum class AdminTab(val label: String) {
    HOME("Home"),
    UPDATES("Updates"),
    SETTINGS("Settings")
}

/**
 * PIN-authenticated administrator console organized into 3 calm tabs:
 * - Home: compact status, quick Vault/Wi-Fi actions, and Maintenance Mode toggle
 * - Updates: direct HTTPS Sunbo Vault install & in-place update
 * - Settings: kiosk behavior, security/reboot policies, and on-demand diagnostics tools
 */
class KioskAdminActivity : ComponentActivity() {

    private val app: KioskDpcApp get() = application as KioskDpcApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = SurfaceBg) {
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
                                val pkg = app.appLauncher.resolveInstalledSunboPackage()
                                app.policyManager.enterMaintenanceMode(sunboPackage = pkg)
                                runCatching { stopLockTask() }
                                runCatching { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
                            },
                            onOpenSystemSettings = {
                                val pkg = app.appLauncher.resolveInstalledSunboPackage()
                                app.policyManager.enterMaintenanceMode(sunboPackage = pkg)
                                runCatching { stopLockTask() }
                                runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                            },
                            onStopLockTask = {
                                runCatching { stopLockTask() }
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = CardBg),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(InkPrimary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = Color.White)
                }

                Text(
                    text = if (!pinConfigured && newRecoveryCode == null) "Set Admin PIN" else "Kiosk Admin",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = InkPrimary
                )

                if (!pinConfigured && newRecoveryCode == null) {
                    Text(
                        "Create a 6–16 character passcode to manage this kiosk.",
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                        textAlign = TextAlign.Center
                    )
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it },
                        label = { Text("New PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirmPin,
                        onValueChange = { confirmPin = it },
                        label = { Text("Confirm PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    statusError?.let { Text(it, color = AlertRed, style = MaterialTheme.typography.bodySmall) }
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
                    ) { Text("Save PIN") }
                } else if (newRecoveryCode != null) {
                    Surface(
                        color = WarnAmberBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Save Recovery Code", fontWeight = FontWeight.SemiBold, color = WarnAmber)
                            Text(
                                newRecoveryCode!!,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = InkPrimary
                            )
                            Text("Shown once. Keep offline.", style = MaterialTheme.typography.labelSmall, color = WarnAmber)
                        }
                    }
                    Button(onClick = onAuthenticated, modifier = Modifier.fillMaxWidth()) { Text("Continue") }
                } else {
                    Text(
                        "Enter PIN to access maintenance controls.",
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                        textAlign = TextAlign.Center
                    )
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it },
                        label = { Text("Admin PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    statusError?.let {
                        Text(it, color = AlertRed, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                    }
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
                                        "Wrong PIN. Locked for ${res.lockoutSeconds}s."
                                    } else {
                                        "Wrong PIN (attempt ${res.failedAttempts})."
                                    }
                                }
                                is AdminAuthResult.LockedOut -> {
                                    pin = ""
                                    statusError = "Locked out. Wait ${res.remainingSeconds}s."
                                }
                                AdminAuthResult.NotConfigured -> statusError = "PIN not configured."
                                AdminAuthResult.StorageLocked -> statusError = "Device storage locked."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Unlock") }
                    TextButton(onClick = { showRecoveryDialog = true }) { Text("Use Recovery Code") }
                }

                TextButton(onClick = onClose) { Text("Cancel", color = InkSecondary) }
            }
        }
    }

    if (showRecoveryDialog) {
        var code by remember { mutableStateOf("") }
        var replacementPin by remember { mutableStateOf("") }
        var recErr by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showRecoveryDialog = false },
            title = { Text("Reset PIN") },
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
                    recErr?.let { Text(it, color = AlertRed, style = MaterialTheme.typography.bodySmall) }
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
                }) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { showRecoveryDialog = false }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminMaintenanceConsole(
    app: KioskDpcApp,
    onCopyText: (String, String) -> Unit,
    onOpenSystemNetworkSettings: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onStopLockTask: () -> Unit,
    onExitToKiosk: () -> Unit,
    onLockConsole: () -> Unit
) {
    var selectedTab by remember { mutableStateOf(AdminTab.HOME) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }

    var showDiagnostics by remember { mutableStateOf(false) }
    var showQrPayload by remember { mutableStateOf(false) }
    var showAuditLog by remember { mutableStateOf(false) }
    var showProfileConfirm by remember { mutableStateOf<KioskPolicyProfile?>(null) }
    var showUnattendedConfirm by remember { mutableStateOf(false) }
    var showSuperAdminSettingsDialog by remember { mutableStateOf(false) }
    val superAdminGate = remember { TapSequenceGate(requiredTaps = 7, windowMs = 4_000L) }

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
    val grantedCount = perms.count { it.granted }
    val auditEntries = remember(refreshTick) { app.diagnosticsManager.getAuditEntries() }

    Scaffold(
        containerColor = SurfaceBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceBg),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Sunbo Kiosk", fontWeight = FontWeight.Bold, color = InkPrimary)
                        StatusBadge(
                            text = if (maintenance) "Maintenance" else "Kiosk",
                            fg = if (maintenance) WarnAmber else OkGreen,
                            bg = if (maintenance) WarnAmberBg else OkGreenBg
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onLockConsole) {
                        Icon(Icons.Default.Lock, contentDescription = "Lock console", tint = InkPrimary)
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = CardBg) {
                NavigationBarItem(
                    selected = selectedTab == AdminTab.HOME,
                    onClick = { selectedTab = AdminTab.HOME },
                    icon = { Icon(Icons.Default.Home, contentDescription = null) },
                    label = { Text("Home") }
                )
                NavigationBarItem(
                    selected = selectedTab == AdminTab.UPDATES,
                    onClick = { selectedTab = AdminTab.UPDATES },
                    icon = { Icon(Icons.Default.Download, contentDescription = null) },
                    label = { Text("Updates") }
                )
                NavigationBarItem(
                    selected = selectedTab == AdminTab.SETTINGS,
                    onClick = { selectedTab = AdminTab.SETTINGS },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("Settings") }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            notice?.let { msg ->
                Surface(
                    color = Color(0xFFDBEAFE),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(msg, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Color(0xFF1E3A8A))
                        TextButton(onClick = { notice = null }) { Text("OK") }
                    }
                }
            }

            when (selectedTab) {
                AdminTab.HOME -> {
                    // Compact status card
                    SectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Sunbo Vault", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = InkPrimary)
                                Text(
                                    sunboVer ?: "Not installed",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (sunboPkg != null) OkGreen else AlertRed
                                )
                            }
                            StatusBadge(
                                text = if (isDeviceOwner) "Owner" else "Unenrolled",
                                fg = if (isDeviceOwner) OkGreen else AlertRed,
                                bg = if (isDeviceOwner) OkGreenBg else Color(0xFFFEE2E2)
                            )
                        }
                        HorizontalDivider(color = Color(0xFFF0F2F5))
                        Text(
                            "${"%.1f".format(caps.totalRamGb)} GB RAM • ${caps.thermalLabel} • ${caps.availableStorageMb / 1024} GB free",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary
                        )
                        if (perms.isNotEmpty()) {
                            Text(
                                "Permissions: $grantedCount/${perms.size} granted" +
                                    if (recovery.haltedCrashLoop) " • Crash loop halted" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (grantedCount == perms.size && !recovery.haltedCrashLoop) InkSecondary else AlertRed
                            )
                        }
                    }

                    // Primary CTA
                    if (sunboPkg != null) {
                        Button(
                            onClick = onExitToKiosk,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Return to Sunbo Kiosk", fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Button(
                            onClick = { selectedTab = AdminTab.UPDATES },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Install Sunbo Vault", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    // Quick actions
                    SectionCard {
                        Text("Quick Actions", style = MaterialTheme.typography.labelLarge, color = InkSecondary)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = sunboPkg != null,
                                onClick = {
                                    val pkg = sunboPkg ?: return@OutlinedButton
                                    app.policyManager.enterMaintenanceMode(
                                        sunboPackage = pkg,
                                        allowModelDownloads = activeCfg.allowModelDownloads,
                                        allowDestructiveActions = activeCfg.allowDestructiveActions,
                                        allowExternalIntents = activeCfg.allowExternalIntents
                                    )
                                    app.diagnosticsManager.recordSafeEvent("OPEN_SUNBO_MAINT", "pairing_or_models")
                                    app.appLauncher.launchSunbo(lockTaskEnabled = true, openMaintenanceHint = true)
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("BLE Pairing") }
                            OutlinedButton(
                                enabled = sunboPkg != null,
                                onClick = {
                                    app.recoveryManager.resetAfterAdminIntervention()
                                    app.appLauncher.launchSunbo(lockTaskEnabled = !maintenance)
                                    app.diagnosticsManager.recordSafeEvent("RESTART_SUNBO", "admin_triggered")
                                    notice = "Vault restarted."
                                    refreshTick++
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Restart")
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onOpenSystemNetworkSettings,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Wi-Fi")
                            }
                            OutlinedButton(
                                enabled = sunboPkg != null,
                                onClick = {
                                    val pkg = sunboPkg ?: return@OutlinedButton
                                    val res = app.policyManager.provisionRuntimePermissions(pkg)
                                    notice = "Permissions: ${res.count { it.granted }}/${res.size} granted."
                                    refreshTick++
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Permissions") }
                        }
                    }

                    // Single Maintenance Mode switch; temporary overrides appear only when enabled
                    SectionCard {
                        ToggleRow(
                            label = "Maintenance Mode",
                            checked = maintenance,
                            onCheckedChange = { enable ->
                                if (enable) {
                                    app.policyManager.enterMaintenanceMode(
                                        sunboPackage = sunboPkg,
                                        allowModelDownloads = false,
                                        allowDestructiveActions = false,
                                        allowExternalIntents = false
                                    ).onSuccess {
                                        onStopLockTask()
                                        app.diagnosticsManager.recordSafeEvent("MAINTENANCE_ENTER", "admin_toggle")
                                        notice = "Maintenance enabled. Lock Task released."
                                    }.onFailure { notice = it.message }
                                } else {
                                    val pkg = sunboPkg
                                    if (pkg != null) {
                                        app.policyManager.exitMaintenanceModeAndRestoreKiosk(
                                            sunboPackage = pkg,
                                            pinConfigured = app.adminManager.isPinConfigured()
                                        )
                                        app.diagnosticsManager.recordSafeEvent("MAINTENANCE_EXIT", "admin_toggle")
                                        notice = "Kiosk policies restored."
                                    } else {
                                        notice = "Install Sunbo Vault before restoring kiosk."
                                    }
                                }
                                refreshTick++
                            }
                        )
                        if (maintenance && sunboPkg != null) {
                            HorizontalDivider(color = Color(0xFFF0F2F5))
                            Text(
                                "Temporary overrides reset automatically when returning to kiosk.",
                                style = MaterialTheme.typography.labelSmall,
                                color = InkSecondary
                            )
                            ToggleRow("Model Downloads", activeCfg.allowModelDownloads) { enabled ->
                                app.policyManager.enterMaintenanceMode(
                                    sunboPackage = sunboPkg,
                                    allowModelDownloads = enabled,
                                    allowDestructiveActions = activeCfg.allowDestructiveActions,
                                    allowExternalIntents = activeCfg.allowExternalIntents
                                )
                                app.diagnosticsManager.recordSafeEvent("TOGGLE_MODEL_DL", "enabled=$enabled")
                                refreshTick++
                            }
                            ToggleRow("Destructive Actions", activeCfg.allowDestructiveActions) { enabled ->
                                app.policyManager.enterMaintenanceMode(
                                    sunboPackage = sunboPkg,
                                    allowModelDownloads = activeCfg.allowModelDownloads,
                                    allowDestructiveActions = enabled,
                                    allowExternalIntents = activeCfg.allowExternalIntents
                                )
                                app.diagnosticsManager.recordSafeEvent("TOGGLE_DESTRUCTIVE", "enabled=$enabled")
                                refreshTick++
                            }
                            ToggleRow("External Intents", activeCfg.allowExternalIntents) { enabled ->
                                app.policyManager.enterMaintenanceMode(
                                    sunboPackage = sunboPkg,
                                    allowModelDownloads = activeCfg.allowModelDownloads,
                                    allowDestructiveActions = activeCfg.allowDestructiveActions,
                                    allowExternalIntents = enabled
                                )
                                app.diagnosticsManager.recordSafeEvent("TOGGLE_EXT_INTENTS", "enabled=$enabled")
                                refreshTick++
                            }
                        }
                    }
                }

                AdminTab.UPDATES -> {
                    ApkUpdateCard(
                        app = app,
                        target = ApkInstallTarget.SUNBO_VAULT,
                        title = "Sunbo Vault APK",
                        installedVersion = sunboVer,
                        actionLabel = if (sunboVer != null) "Update Vault" else "Install Vault",
                        onRefresh = { refreshTick++ },
                        onNotice = { notice = it }
                    )
                    ApkUpdateCard(
                        app = app,
                        target = ApkInstallTarget.KIOSK_DPC,
                        title = "Sunbo Kiosk DPC",
                        installedVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        actionLabel = "Update Kiosk DPC",
                        onRefresh = { refreshTick++ },
                        onNotice = { notice = it }
                    )
                }

                AdminTab.SETTINGS -> {
                    SectionCard {
                        Text("Kiosk Behavior", style = MaterialTheme.typography.labelLarge, color = InkSecondary)
                        ToggleRow("Auto-Start BLE Host", baseCfg.autoStartBleHost) { v ->
                            app.managedConfigManager.saveDesiredBaseConfig(baseCfg.copy(autoStartBleHost = v))
                            refreshTick++
                        }
                        ToggleRow("Auto-Arm Standby Mic", baseCfg.autoArmStandbyMic) { v ->
                            app.managedConfigManager.saveDesiredBaseConfig(baseCfg.copy(autoArmStandbyMic = v))
                            refreshTick++
                        }
                        ToggleRow("Block Screenshots", baseCfg.secureScreen) { v ->
                            app.managedConfigManager.saveDesiredBaseConfig(baseCfg.copy(secureScreen = v))
                            refreshTick++
                        }
                        ToggleRow("Stay On While Charging", app.policyManager.isStayOnWhilePluggedIn()) { v ->
                            app.policyManager.setStayOnWhilePluggedIn(v)
                            refreshTick++
                        }
                    }

                    SectionCard {
                        Text("Security Profile", style = MaterialTheme.typography.labelLarge, color = InkSecondary)
                        val curProfile = app.policyManager.getPolicyProfile()
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = curProfile == KioskPolicyProfile.STAGING_SAFE,
                                onClick = { showProfileConfirm = KioskPolicyProfile.STAGING_SAFE },
                                label = { Text("Staging Safe") }
                            )
                            FilterChip(
                                selected = curProfile == KioskPolicyProfile.PRODUCTION_HARDENED,
                                onClick = { showProfileConfirm = KioskPolicyProfile.PRODUCTION_HARDENED },
                                label = { Text("Prod Hardened") }
                            )
                        }

                        HorizontalDivider(color = Color(0xFFF0F2F5))
                        Text("Reboot Mode", style = MaterialTheme.typography.labelLarge, color = InkSecondary)
                        val curReboot = app.policyManager.getRebootSecurityMode()
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = curReboot == RebootSecurityMode.SECURE_REBOOT,
                                onClick = {
                                    app.policyManager.setRebootSecurityMode(RebootSecurityMode.SECURE_REBOOT)
                                    app.diagnosticsManager.recordSafeEvent("REBOOT_POLICY", "SECURE_REBOOT")
                                    refreshTick++
                                },
                                label = { Text("Secure Reboot") }
                            )
                            FilterChip(
                                selected = curReboot == RebootSecurityMode.UNATTENDED_KIOSK,
                                onClick = { showUnattendedConfirm = true },
                                label = { Text("Unattended") }
                            )
                        }
                    }

                    SectionCard {
                        Text("Tools", style = MaterialTheme.typography.labelLarge, color = InkSecondary)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showDiagnostics = true }, modifier = Modifier.weight(1f)) {
                                Text("Diagnostics")
                            }
                            OutlinedButton(onClick = { showQrPayload = true }, modifier = Modifier.weight(1f)) {
                                Text("QR Setup")
                            }
                        }
                        OutlinedButton(onClick = { showAuditLog = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Audit Log (${auditEntries.size})")
                        }
                    }

                    // Hidden 7-tap entry (within 4 seconds) requiring separate Super Admin PIN to open Android Settings.
                    Text(
                        text = "Sunbo Kiosk DPC v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (superAdminGate.registerTap()) {
                                    showSuperAdminSettingsDialog = true
                                }
                            }
                            .padding(vertical = 12.dp)
                    )
                }
            }
        }
    }

    if (showSuperAdminSettingsDialog) {
        SuperAdminSettingsDialog(
            app = app,
            onDismiss = { showSuperAdminSettingsDialog = false },
            onAuthorizedOpenSettings = {
                showSuperAdminSettingsDialog = false
                refreshTick++
                onOpenSystemSettings()
            }
        )
    }

    showProfileConfirm?.let { target ->
        AlertDialog(
            onDismissRequest = { showProfileConfirm = null },
            title = { Text("Switch to ${target.name}?") },
            text = {
                Text(
                    if (target == KioskPolicyProfile.PRODUCTION_HARDENED) {
                        "Disables USB transfer, ADB, safe boot, and factory reset outside maintenance. Bluetooth stays enabled. Confirm your PIN and recovery code are saved."
                    } else {
                        "Clears hard restrictions so ADB and USB recovery are available."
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
                                notice = "Profile set to ${target.name}."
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
            title = { Text("Enable Unattended Mode?") },
            text = {
                Text("Disables the lock screen keyguard. Only use on physically secured hardware. Vault DB keys remain in credential-encrypted storage.")
            },
            confirmButton = {
                TextButton(onClick = {
                    app.policyManager.setRebootSecurityMode(RebootSecurityMode.UNATTENDED_KIOSK)
                        .onSuccess {
                            app.diagnosticsManager.recordSafeEvent("REBOOT_POLICY", "UNATTENDED_KIOSK")
                            notice = "Unattended mode enabled."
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
            title = { Text("Diagnostics") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(report.sanitizedJson, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onCopyText("sunbo_kiosk_diagnostics", report.sanitizedJson)
                    notice = "Diagnostics copied."
                    showDiagnostics = false
                }) { Text("Copy") }
            },
            dismissButton = { TextButton(onClick = { showDiagnostics = false }) { Text("Close") } }
        )
    }

    if (showQrPayload) {
        val payload = remember { app.provisioningManager.buildQrProvisioningJson() }
        AlertDialog(
            onDismissRequest = { showQrPayload = false },
            title = { Text("QR Provisioning JSON") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(payload, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onCopyText("sunbo_qr_provisioning", payload)
                    notice = "QR JSON copied."
                    showQrPayload = false
                }) { Text("Copy") }
            },
            dismissButton = { TextButton(onClick = { showQrPayload = false }) { Text("Close") } }
        )
    }

    if (showAuditLog) {
        AlertDialog(
            onDismissRequest = { showAuditLog = false },
            title = { Text("Audit Log") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (auditEntries.isEmpty()) {
                        Text("No events recorded yet.", style = MaterialTheme.typography.bodySmall, color = InkSecondary)
                    } else {
                        auditEntries.take(25).forEach { line ->
                            Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAuditLog = false }) { Text("Close") } }
        )
    }
}

@Composable
private fun SuperAdminSettingsDialog(
    app: KioskDpcApp,
    onDismiss: () -> Unit,
    onAuthorizedOpenSettings: () -> Unit
) {
    val isConfigured = remember { app.adminManager.isSuperAdminPinConfigured() }
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var recoveryMode by remember { mutableStateOf(false) }
    var recoveryInput by remember { mutableStateOf("") }
    var issuedRecoveryCode by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    issuedRecoveryCode != null -> "Super Admin Recovery Code"
                    !isConfigured -> "Set Super Admin PIN"
                    recoveryMode -> "Reset Super Admin PIN"
                    else -> "Super Admin Verification"
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    issuedRecoveryCode != null -> {
                        Text(
                            "Save this one-time recovery code offline. It is required to reset the Super Admin PIN.",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary
                        )
                        Surface(
                            color = WarnAmberBg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = issuedRecoveryCode!!,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = InkPrimary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    !isConfigured -> {
                        Text(
                            "Create a separate 6–16 character Super Admin PIN to protect Android System Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary
                        )
                        OutlinedTextField(
                            value = pin,
                            onValueChange = { pin = it },
                            label = { Text("New Super Admin PIN (6–16 chars)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = confirmPin,
                            onValueChange = { confirmPin = it },
                            label = { Text("Confirm PIN") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    recoveryMode -> {
                        OutlinedTextField(
                            value = recoveryInput,
                            onValueChange = { recoveryInput = it },
                            label = { Text("Super Admin Recovery Code") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = pin,
                            onValueChange = { pin = it },
                            label = { Text("New Super Admin PIN (6–16 chars)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    else -> {
                        Text(
                            "Enter Super Admin PIN to unlock Android System Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary
                        )
                        OutlinedTextField(
                            value = pin,
                            onValueChange = { pin = it },
                            label = { Text("Super Admin PIN") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(onClick = {
                            recoveryMode = true
                            errorMsg = null
                            pin = ""
                        }) { Text("Forgot PIN") }
                    }
                }
                errorMsg?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = AlertRed)
                }
            }
        },
        confirmButton = {
            when {
                issuedRecoveryCode != null -> {
                    TextButton(onClick = {
                        app.diagnosticsManager.recordSafeEvent("SUPER_ADMIN_SETTINGS_OPENED", "initial_setup")
                        onAuthorizedOpenSettings()
                    }) { Text("Open Android Settings") }
                }
                !isConfigured -> {
                    TextButton(onClick = {
                        if (pin != confirmPin) {
                            errorMsg = "PIN entries do not match."
                            return@TextButton
                        }
                        app.adminManager.setupSuperAdminPin(pin)
                            .onSuccess { code ->
                                app.diagnosticsManager.recordSafeEvent("SUPER_ADMIN_PIN_CREATED", "settings_gate")
                                issuedRecoveryCode = code
                                pin = ""
                                confirmPin = ""
                                errorMsg = null
                            }
                            .onFailure { errorMsg = it.message }
                    }) { Text("Save PIN") }
                }
                recoveryMode -> {
                    TextButton(onClick = {
                        app.adminManager.resetSuperAdminPinWithRecoveryCode(recoveryInput, pin)
                            .onSuccess { code ->
                                app.diagnosticsManager.recordSafeEvent("SUPER_ADMIN_PIN_RESET", "recovery_code")
                                issuedRecoveryCode = code
                                recoveryMode = false
                                recoveryInput = ""
                                pin = ""
                                errorMsg = null
                            }
                            .onFailure { errorMsg = it.message }
                    }) { Text("Reset PIN") }
                }
                else -> {
                    TextButton(onClick = {
                        when (val auth = app.adminManager.verifySuperAdminPin(pin)) {
                            AdminAuthResult.Success -> {
                                app.diagnosticsManager.recordSafeEvent("SUPER_ADMIN_SETTINGS_OPENED", "verified")
                                onAuthorizedOpenSettings()
                            }
                            is AdminAuthResult.LockedOut -> {
                                errorMsg = "Locked out for ${auth.remainingSeconds}s."
                            }
                            is AdminAuthResult.Invalid -> {
                                errorMsg = if (auth.lockoutSeconds > 0L) {
                                    "Invalid PIN. Locked out for ${auth.lockoutSeconds}s."
                                } else {
                                    "Invalid Super Admin PIN (attempt ${auth.failedAttempts})."
                                }
                            }
                            AdminAuthResult.NotConfigured -> errorMsg = "Super Admin PIN is not configured."
                            AdminAuthResult.StorageLocked -> errorMsg = "Secure storage is locked."
                        }
                    }) { Text("Unlock Settings") }
                }
            }
        },
        dismissButton = {
            if (issuedRecoveryCode == null) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun ApkUpdateCard(
    app: KioskDpcApp,
    target: ApkInstallTarget,
    title: String,
    installedVersion: String?,
    actionLabel: String,
    onRefresh: () -> Unit,
    onNotice: (String) -> Unit
) {
    val installState by app.apkInstaller.state.collectAsState()
    var urlInput by remember(target) { mutableStateOf(app.apkInstaller.getConfiguredUrl(target)) }
    var shaInput by remember(target) { mutableStateOf(app.apkInstaller.getConfiguredSha256(target)) }
    var showShaField by remember(target) { mutableStateOf(shaInput.isNotBlank()) }
    val isBusy = installState is ApkInstallState.Downloading ||
        installState is ApkInstallState.Verifying ||
        installState is ApkInstallState.Installing
    val matchesTarget = when (val st = installState) {
        is ApkInstallState.Downloading -> st.target == target
        is ApkInstallState.Verifying -> st.target == target
        is ApkInstallState.Installing -> st.target == target
        is ApkInstallState.Succeeded -> st.target == target
        is ApkInstallState.Failed -> st.target == target
        ApkInstallState.Idle -> false
    }

    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = InkPrimary)
            StatusBadge(
                text = if (installedVersion != null) "Installed" else "Missing",
                fg = if (installedVersion != null) OkGreen else WarnAmber,
                bg = if (installedVersion != null) OkGreenBg else WarnAmberBg
            )
        }
        installedVersion?.let {
            Text("Version: $it", style = MaterialTheme.typography.bodySmall, color = InkSecondary)
        }
        OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            label = { Text("Direct HTTPS APK URL") },
            singleLine = true,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        )
        TextButton(onClick = { showShaField = !showShaField }) {
            Text(if (showShaField) "Hide SHA-256" else "Verify SHA-256 (optional)")
        }
        if (showShaField) {
            OutlinedTextField(
                value = shaInput,
                onValueChange = { shaInput = it },
                label = { Text("SHA-256 (64 hex chars)") },
                singleLine = true,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (matchesTarget) {
            when (val st = installState) {
                is ApkInstallState.Downloading -> {
                    val mbRead = st.bytesRead / (1024.0 * 1024.0)
                    if (st.totalBytes > 0L) {
                        val frac = (st.bytesRead.toFloat() / st.totalBytes.toFloat()).coerceIn(0f, 1f)
                        val mbTotal = st.totalBytes / (1024.0 * 1024.0)
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        Text("${"%.1f".format(mbRead)} / ${"%.1f".format(mbTotal)} MB", style = MaterialTheme.typography.bodySmall, color = InkSecondary)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("${"%.1f".format(mbRead)} MB", style = MaterialTheme.typography.bodySmall, color = InkSecondary)
                    }
                }
                is ApkInstallState.Verifying -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Verifying APK…", style = MaterialTheme.typography.bodySmall, color = InkSecondary)
                }
                is ApkInstallState.Installing -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Installing silently…", style = MaterialTheme.typography.bodySmall, color = InkSecondary)
                }
                is ApkInstallState.Succeeded -> {
                    Text(
                        "Installed ${st.packageName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = OkGreen,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                is ApkInstallState.Failed -> {
                    Text(st.message, style = MaterialTheme.typography.bodySmall, color = AlertRed)
                }
                ApkInstallState.Idle -> Unit
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = !isBusy,
                onClick = {
                    app.apkInstaller.saveConfig(urlInput, shaInput, target)
                        .onSuccess {
                            app.diagnosticsManager.recordSafeEvent("APK_URL_SAVED", "target=${target.name}")
                            onNotice("Link saved.")
                        }
                        .onFailure { onNotice(it.message ?: "Invalid URL or SHA-256.") }
                },
                modifier = Modifier.weight(1f)
            ) { Text("Save") }
            Button(
                enabled = !isBusy,
                onClick = {
                    app.apkInstaller.startDownloadAndInstall(urlInput, shaInput, target)
                    onRefresh()
                },
                modifier = Modifier.weight(1.6f)
            ) {
                Text(actionLabel)
            }
        }
        if (matchesTarget && installState is ApkInstallState.Succeeded) {
            OutlinedButton(
                onClick = onRefresh,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = OkGreen),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Refresh Status") }
        }
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CardBg),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun StatusBadge(text: String, fg: Color, bg: Color) {
    Surface(color = bg, shape = RoundedCornerShape(50)) {
        Text(
            text = text,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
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
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = InkPrimary)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
