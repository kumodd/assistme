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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
    private val statusMessage = mutableStateOf("Starting Sunbo Android Vault…")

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
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF6F7F9)) {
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

    override fun onResume() {
        super.onResume()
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
                statusMessage.value = "Recovering Vault in ${decision.delayMs / 1_000L}s (attempt ${decision.recentCount})…"
                delay(decision.delayMs)
            } else {
                statusMessage.value = "Launching Sunbo Android Vault…"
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
                statusMessage.value = launchRes.error ?: "Unable to start Sunbo Android Vault."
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
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1F2937)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = Color.White)
            }
            Text("Sunbo Vault Waiting for Unlock", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "Encrypted Vault storage and keys remain sealed until the device is unlocked for the first time after reboot.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = Color(0xFF4B5563)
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
        Icon(Icons.Default.Security, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(40.dp))
        Text("Enrollment Required (Not Device Owner)", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "This DPC refuses to activate lockdown policies until it is provisioned as Android Enterprise Device Owner on a fresh eligible device. No device settings were modified.",
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFF374151)
        )
        Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("ADB Staging Command (Fresh Device Only)", fontWeight = FontWeight.SemiBold)
                Text(adbCommand, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
        Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Hardware Readiness", fontWeight = FontWeight.SemiBold)
                Text("Device: ${capabilities.manufacturer} ${capabilities.model} (API ${capabilities.apiLevel})")
                Text("RAM: ${"%.1f".format(capabilities.totalRamGb)} GB — ${capabilities.ramTier.displayName}")
                Text("arm64-v8a: ${capabilities.hasArm64V8a} | BLE: ${capabilities.hasBle} | Peripheral Adv: ${capabilities.hasBlePeripheralAdvertising}")
                if (capabilities.blockingIssues.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("Blocking issues:", color = Color(0xFFDC2626), fontWeight = FontWeight.SemiBold)
                    capabilities.blockingIssues.forEach { Text("• $it", color = Color(0xFFDC2626), style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        Button(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) {
            Text("Re-check Device Owner Status")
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = Color(0xFF111827), modifier = Modifier.size(40.dp))
        Text("Create Administrator PIN", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (issuedRecoveryCode == null) {
            Text(
                "No default PIN exists. Choose a 6–16 character administrator passcode before Sunbo enters single-app kiosk lockdown.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF4B5563)
            )
            OutlinedTextField(
                value = pin,
                onValueChange = { pin = it },
                label = { Text("Admin PIN (6–16 chars)") },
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
            ) {
                Text("Save PIN & Generate Recovery Code")
            }
        } else {
            Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF3C7))) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Save This One-Time Recovery Code Now", fontWeight = FontWeight.Bold, color = Color(0xFF92400E))
                    Text(
                        issuedRecoveryCode!!,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF111827)
                    )
                    Text(
                        "It is stored only as a salted PBKDF2 hash and will not be shown again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF78350F)
                    )
                }
            }
            Button(onClick = onFinished, modifier = Modifier.fillMaxWidth()) {
                Text("I Saved It — Activate Kiosk")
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
        Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFD97706), modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text("Sunbo Vault APK Not Installed", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Install com.personalai.primary (or staging debug build) to launch kiosk mode. Device tier: ${capabilities.ramTier.displayName}.",
            textAlign = TextAlign.Center,
            color = Color(0xFF4B5563)
        )
        Spacer(Modifier.height(18.dp))
        Button(onClick = onOpenAdmin, modifier = Modifier.fillMaxWidth()) { Text("Install Sunbo Vault (Admin PIN)") }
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
        Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text("Vault Recovery Required", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Sunbo stopped repeatedly (${recovery.recentLaunchesInWindow} rapid restarts). Automatic relaunch is paused to prevent a crash loop. All encrypted Vault data is preserved.",
            textAlign = TextAlign.Center,
            color = Color(0xFF374151)
        )
        recovery.lastError?.let {
            Spacer(Modifier.height(8.dp))
            Text("Last error: $it", style = MaterialTheme.typography.bodySmall, color = Color(0xFFDC2626), textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(20.dp))
        Button(onClick = onOpenAdmin, modifier = Modifier.fillMaxWidth()) {
            Text("Enter Admin Maintenance (PIN Required)")
        }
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
        Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = Color(0xFF1D4ED8), modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text("Maintenance Mode Active", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("Kiosk lockdown is temporarily relaxed for authenticated maintenance.", textAlign = TextAlign.Center, color = Color(0xFF4B5563))
        Spacer(Modifier.height(18.dp))
        Button(onClick = onReturnToKiosk, modifier = Modifier.fillMaxWidth()) { Text("Restore Kiosk & Launch Sunbo") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onOpenAdmin, modifier = Modifier.fillMaxWidth()) { Text("Open Admin Console (PIN Required)") }
    }
}

@Composable
private fun LaunchingVaultScreen(
    message: String,
    onOpenAdmin: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF374151), textAlign = TextAlign.Center)
        Spacer(Modifier.height(28.dp))
        OutlinedButton(onClick = onOpenAdmin) {
            Text("Admin")
        }
    }
}
