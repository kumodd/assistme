package com.personalai.kiosk.dpc.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.UserManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.lifecycleScope
import com.personalai.kiosk.dpc.KioskDpcApp
import com.personalai.kiosk.dpc.device.KioskCapabilitiesSnapshot
import com.personalai.kiosk.dpc.maintenance.KioskAdminActivity
import com.personalai.kiosk.dpc.provisioning.EnrollmentStatus
import com.personalai.kiosk.dpc.recovery.RecoverySnapshot
import com.personalai.kiosk.dpc.security.TapSequenceGate
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Persistent HOME launcher and crash-loop recovery gate for Sunbo Android Vault.
 * - Direct-Boot aware: displays a safe waiting screen before first unlock (never reads CE storage).
 * - Validates Device Owner state before modifying any device policy.
 * - Enforces initial Admin PIN setup (no hardcoded default PIN) before locking down the device.
 */
class KioskHomeActivity : ComponentActivity() {

    private val app: KioskDpcApp get() = application as KioskDpcApp
    private var launchJob: Job? = null
    private var unlockReceiverRegistered = false

    private val uiRefreshTrigger = mutableStateOf(0)
    private val statusMessage = mutableStateOf("Starting Sunbo Vault…")

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_USER_UNLOCKED) {
                uiRefreshTrigger.value++
                evaluateAndLaunchIfReady()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!unlockReceiverRegistered) {
            runCatching {
                registerReceiver(unlockReceiver, IntentFilter(Intent.ACTION_USER_UNLOCKED))
                unlockReceiverRegistered = true
            }
        }
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF5F6F8)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .systemBarsPadding()
                    ) {
                        val tick = uiRefreshTrigger.value
                        val unlocked = remember(tick) { isUserUnlocked() }
                        val caps = remember(tick) { app.capabilities.inspect() }
                        if (!unlocked) {
                            LockedBootWaitingScreen()
                        } else {
                            val enrollment = remember(tick) { app.provisioningManager.getEnrollmentStatus() }
                            val recovery = remember(tick) { app.recoveryManager.snapshot() }
                            when (enrollment) {
                                EnrollmentStatus.NOT_DEVICE_OWNER -> NotDeviceOwnerScreen(
                                    adbCommand = app.provisioningManager.buildAdbStagingCommand(),
                                    capabilities = caps,
                                    onRefresh = {
                                        uiRefreshTrigger.value++
                                        evaluateAndLaunchIfReady()
                                    }
                                )
                                EnrollmentStatus.NEEDS_ADMIN_PIN -> InitialPinSetupScreen(
                                    onSetupPin = { pin -> app.adminManager.setupInitialPin(pin) },
                                    onFinished = {
                                        app.diagnosticsManager.recordSafeEvent("ADMIN_PIN_CREATED", "initial_setup")
                                        uiRefreshTrigger.value++
                                        evaluateAndLaunchIfReady()
                                    }
                                )
                                EnrollmentStatus.NEEDS_SUNBO_APK -> MissingSunboScreen(
                                    capabilities = caps,
                                    onOpenAdmin = ::openAdminMaintenance,
                                    onRetry = {
                                        uiRefreshTrigger.value++
                                        evaluateAndLaunchIfReady()
                                    }
                                )
                                EnrollmentStatus.CRASH_LOOP_HALTED -> CrashLoopRecoveryScreen(
                                    recovery = recovery,
                                    onOpenAdmin = ::openAdminMaintenance
                                )
                                EnrollmentStatus.MAINTENANCE_ACTIVE -> MaintenanceActiveScreen(
                                    onOpenAdmin = ::openAdminMaintenance,
                                    onReturnToKiosk = {
                                        val pkg = app.appLauncher.resolveInstalledSunboPackage() ?: return@MaintenanceActiveScreen
                                        app.policyManager.exitMaintenanceModeAndRestoreKiosk(
                                            sunboPackage = pkg,
                                            pinConfigured = app.adminManager.isPinConfigured()
                                        )
                                        app.diagnosticsManager.recordSafeEvent("MAINTENANCE_EXIT", "from_home")
                                        uiRefreshTrigger.value++
                                        evaluateAndLaunchIfReady()
                                    }
                                )
                                EnrollmentStatus.KIOSK_ACTIVE -> LaunchingVaultScreen(
                                    message = statusMessage.value,
                                    onOpenAdmin = ::openAdminMaintenance
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        app.policyManager.enforceStatusBarLockdownIfOwner()
        uiRefreshTrigger.value++
        evaluateAndLaunchIfReady()
    }

    override fun onDestroy() {
        launchJob?.cancel()
        if (unlockReceiverRegistered) {
            runCatching { unregisterReceiver(unlockReceiver) }
            unlockReceiverRegistered = false
        }
        super.onDestroy()
    }

    private fun isUserUnlocked(): Boolean =
        (getSystemService(Context.USER_SERVICE) as? UserManager)?.isUserUnlocked == true

    private fun evaluateAndLaunchIfReady() {
        launchJob?.cancel()
        if (!isUserUnlocked()) return
        val status = app.provisioningManager.getEnrollmentStatus()
        if (status != EnrollmentStatus.KIOSK_ACTIVE) return

        val sunboPkg = app.appLauncher.resolveInstalledSunboPackage() ?: return
        val decision = app.recoveryManager.evaluateBeforeLaunch()
        if (!decision.allowLaunch || decision.haltedCrashLoop) {
            app.diagnosticsManager.recordSafeEvent("CRASH_LOOP_HALT", "recent=${decision.recentCount}")
            uiRefreshTrigger.value++
            return
        }

        launchJob = lifecycleScope.launch {
            if (decision.delayMs > 0L) {
                statusMessage.value = "Recovering in ${decision.delayMs / 1_000L}s (attempt ${decision.recentCount})…"
                delay(decision.delayMs)
            } else {
                statusMessage.value = "Launching Sunbo Vault…"
            }

            val policyRes = app.policyManager.applyProductionKioskPolicies(
                sunboPackage = sunboPkg,
                pinConfigured = app.adminManager.isPinConfigured()
            )
            if (policyRes.isFailure) {
                app.recoveryManager.recordLaunchError(policyRes.exceptionOrNull()?.message)
            }

            val launchRes = app.appLauncher.launchSunbo(lockTaskEnabled = true)
            if (!launchRes.launched) {
                app.recoveryManager.recordLaunchError(launchRes.error)
                statusMessage.value = launchRes.error ?: "Unable to start Sunbo Vault."
                uiRefreshTrigger.value++
            } else if (launchRes.error != null) {
                app.diagnosticsManager.recordSafeEvent("LAUNCH_WARN", launchRes.error)
            } else {
                app.diagnosticsManager.recordSafeEvent("SUNBO_LAUNCH", "pkg=${launchRes.targetPackage} lockTask=${launchRes.usedLockTaskOption}")
            }
        }
    }

    private fun openAdminMaintenance() {
        startActivity(Intent(this, KioskAdminActivity::class.java))
    }
}

@Composable
private fun LockedBootWaitingScreen() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1F2937)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = Color.White)
            }
            Text("Waiting for Unlock", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Unlock the device once after reboot to start Sunbo Vault.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = Color(0xFF6B7280)
            )
        }
    }
}

@Composable
private fun NotDeviceOwnerScreen(
    adbCommand: String,
    capabilities: KioskCapabilitiesSnapshot,
    onRefresh: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(Icons.Default.Security, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(36.dp))
        Text("Enrollment Required", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "Provision this app as Device Owner on a fresh device before enabling kiosk mode.",
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFF4B5563)
        )
        Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("ADB Staging", fontWeight = FontWeight.SemiBold)
                Text(adbCommand, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
        Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Device Check", fontWeight = FontWeight.SemiBold)
                Text("${capabilities.manufacturer} ${capabilities.model} • API ${capabilities.apiLevel}", style = MaterialTheme.typography.bodySmall)
                Text("${"%.1f".format(capabilities.totalRamGb)} GB RAM • ${capabilities.ramTier.displayName}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "arm64: ${if (capabilities.hasArm64V8a) "OK" else "NO"} • BLE: ${if (capabilities.hasBlePeripheralAdvertising) "OK" else "NO"}",
                    style = MaterialTheme.typography.bodySmall
                )
                if (capabilities.blockingIssues.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    capabilities.blockingIssues.forEach {
                        Text("• $it", color = Color(0xFFDC2626), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Button(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) {
            Text("Re-check Status")
        }
    }
}

@Composable
private fun InitialPinSetupScreen(
    onSetupPin: (String) -> Result<String>,
    onFinished: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var issuedRecoveryCode by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = Color(0xFF111827), modifier = Modifier.size(36.dp))
                Text("Create Admin PIN", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (issuedRecoveryCode == null) {
                    Text(
                        "Choose a 6–16 character PIN to protect kiosk controls.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF6B7280),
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
                    OutlinedTextField(
                        value = confirmPin,
                        onValueChange = { confirmPin = it },
                        label = { Text("Confirm PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    error?.let { Text(it, color = Color(0xFFDC2626), style = MaterialTheme.typography.bodySmall) }
                    Button(
                        onClick = {
                            if (pin != confirmPin) {
                                error = "PIN entries do not match."
                                return@Button
                            }
                            onSetupPin(pin)
                                .onSuccess { code ->
                                    issuedRecoveryCode = code
                                    pin = ""
                                    confirmPin = ""
                                    error = null
                                }
                                .onFailure { err -> error = err.message }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Save PIN") }
                } else {
                    Surface(
                        color = Color(0xFFFEF3C7),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Save Recovery Code", fontWeight = FontWeight.Bold, color = Color(0xFF92400E))
                            Text(
                                issuedRecoveryCode!!,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF111827)
                            )
                            Text("Shown once. Store offline.", style = MaterialTheme.typography.labelSmall, color = Color(0xFF78350F))
                        }
                    }
                    Button(onClick = onFinished, modifier = Modifier.fillMaxWidth()) {
                        Text("Continue")
                    }
                }
            }
        }
    }
}

@Composable
private fun MissingSunboScreen(
    capabilities: KioskCapabilitiesSnapshot,
    onOpenAdmin: () -> Unit,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFD97706), modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(12.dp))
        Text("Sunbo Vault Not Installed", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            capabilities.ramTier.displayName,
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF6B7280),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onOpenAdmin, modifier = Modifier.fillMaxWidth()) { Text("Install Sunbo Vault") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("Check Again") }
    }
}

@Composable
private fun CrashLoopRecoveryScreen(
    recovery: RecoverySnapshot,
    onOpenAdmin: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(12.dp))
        Text("Recovery Required", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Sunbo restarted ${recovery.recentLaunchesInWindow} times rapidly. Auto-launch is paused; Vault data is intact.",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFF4B5563)
        )
        recovery.lastError?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFFDC2626), textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(20.dp))
        Button(onClick = onOpenAdmin, modifier = Modifier.fillMaxWidth()) { Text("Open Admin Console") }
    }
}

@Composable
private fun MaintenanceActiveScreen(
    onOpenAdmin: () -> Unit,
    onReturnToKiosk: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = Color(0xFF1D4ED8), modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(12.dp))
        Text("Maintenance Active", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(20.dp))
        Button(onClick = onReturnToKiosk, modifier = Modifier.fillMaxWidth()) { Text("Restore Kiosk") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onOpenAdmin, modifier = Modifier.fillMaxWidth()) { Text("Admin Console") }
    }
}

@Composable
private fun LaunchingVaultScreen(
    message: String,
    onOpenAdmin: () -> Unit
) {
    val emergencyGate = remember { TapSequenceGate(requiredTaps = 7, windowMs = 4_000L) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFF4B5563),
            textAlign = TextAlign.Center,
            modifier = Modifier.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (emergencyGate.registerTap()) {
                    onOpenAdmin()
                }
            }
        )
    }
}
