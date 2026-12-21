package com.personalai.kiosk.dpc.diagnostics

import android.content.Context
import android.os.UserManager
import com.personalai.kiosk.dpc.device.KioskDeviceCapabilities
import com.personalai.kiosk.dpc.launcher.KioskAppLauncher
import com.personalai.kiosk.dpc.policy.KioskManagedConfigManager
import com.personalai.kiosk.dpc.policy.KioskPolicyManager
import com.personalai.kiosk.dpc.provisioning.KioskProvisioningManager
import com.personalai.kiosk.dpc.recovery.KioskRecoveryManager
import com.personalai.kiosk.dpc.security.KioskAdminManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class KioskDiagnosticsReport(
    val generatedAtIso: String,
    val sanitizedJson: String
)

/**
 * Produces sanitized diagnostics and an admin audit log.
 * Explicitly redacts and never stores PINs, hashes, recovery codes, keys, or user transcripts.
 */
class KioskDiagnosticsManager(
    private val context: Context,
    private val capabilities: KioskDeviceCapabilities,
    private val policyManager: KioskPolicyManager,
    private val managedConfigManager: KioskManagedConfigManager,
    private val appLauncher: KioskAppLauncher,
    private val recoveryManager: KioskRecoveryManager,
    private val adminManager: KioskAdminManager,
    private val provisioningManager: KioskProvisioningManager
) {
    private val prefs by lazy {
        val deCtx = context.createDeviceProtectedStorageContext()
        deCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun recordSafeEvent(action: String, detail: String = "") {
        val safeDetail = redactPotentialSecrets(detail).take(160)
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val line = "$ts | ${action.take(40)} | $safeDetail"
        val existing = getAuditEntries().toMutableList()
        existing.add(0, line)
        val trimmed = existing.take(MAX_AUDIT_ENTRIES)
        prefs.edit().putString(KEY_AUDIT_LOG, trimmed.joinToString("\n")).apply()
    }

    fun getAuditEntries(): List<String> {
        val raw = prefs.getString(KEY_AUDIT_LOG, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").filter { it.isNotBlank() }
    }

    fun buildReport(): KioskDiagnosticsReport {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date())
        val cap = capabilities.inspect()
        val sunboPkg = appLauncher.resolveInstalledSunboPackage()
        val sunboVer = appLauncher.getInstalledSunboVersion(sunboPkg)
        val userUnlocked = (context.getSystemService(Context.USER_SERVICE) as? UserManager)?.isUserUnlocked == true
        val perms = if (sunboPkg != null) policyManager.verifyRuntimePermissions(sunboPkg) else emptyList()
        val rec = recoveryManager.snapshot()
        val cfg = managedConfigManager.getActiveConfig().toMap()

        val json = JSONObject().apply {
            put("generatedAt", iso)
            put("userUnlocked", userUnlocked)
            put("enrollmentStatus", provisioningManager.getEnrollmentStatus().name)
            put("isDeviceOwner", policyManager.isDeviceOwner())
            put("isMaintenanceMode", policyManager.isMaintenanceMode())
            put("adminPinConfigured", if (userUnlocked) adminManager.isPinConfigured() else "locked_ce")
            put("policyProfile", policyManager.getPolicyProfile().name)
            put("rebootSecurityMode", policyManager.getRebootSecurityMode().name)
            put("sunboPackage", sunboPkg ?: JSONObject.NULL)
            put("sunboVersion", sunboVer ?: JSONObject.NULL)
            put("capabilities", JSONObject().apply {
                put("manufacturer", cap.manufacturer)
                put("model", cap.model)
                put("apiLevel", cap.apiLevel)
                put("totalRamGb", String.format(Locale.US, "%.1f", cap.totalRamGb))
                put("availableRamMb", cap.availableRamMb)
                put("ramTier", cap.ramTier.name)
                put("hasArm64V8a", cap.hasArm64V8a)
                put("hasBle", cap.hasBle)
                put("hasBlePeripheralAdvertising", cap.hasBlePeripheralAdvertising)
                put("hasMicrophone", cap.hasMicrophone)
                put("thermalStatus", cap.thermalStatus)
                put("thermalLabel", cap.thermalLabel)
                put("availableStorageMb", cap.availableStorageMb)
                put("batteryOptimizationIgnored", cap.isBatteryOptimizationIgnored)
                put("isKioskEligible", cap.isKioskEligible)
                put("blockingIssues", JSONArray(cap.blockingIssues))
                put("oemAdvisories", JSONArray(cap.oemAdvisories))
            })
            put("permissions", JSONArray().apply {
                perms.forEach { p ->
                    put(JSONObject().apply {
                        put("permission", p.permission)
                        put("granted", p.granted)
                    })
                }
            })
            put("managedConfig", JSONObject(cfg))
            put("recovery", JSONObject().apply {
                put("recentLaunchesInWindow", rec.recentLaunchesInWindow)
                put("haltedCrashLoop", rec.haltedCrashLoop)
                put("nextBackoffMs", rec.nextBackoffMs)
                put("lastError", rec.lastError ?: JSONObject.NULL)
            })
            put("recentAudit", JSONArray(getAuditEntries().take(20)))
        }

        return KioskDiagnosticsReport(
            generatedAtIso = iso,
            sanitizedJson = json.toString(2)
        )
    }

    companion object {
        private const val PREFS_NAME = "kiosk_diagnostics_de"
        private const val KEY_AUDIT_LOG = "audit_log_lines"
        private const val MAX_AUDIT_ENTRIES = 80

        internal fun redactPotentialSecrets(input: String): String {
            return input
                .replace(Regex("(?i)(pin|password|passcode|secret|token|key|recovery)\\s*[:=]\\s*\\S+"), "$1=[REDACTED]")
        }
    }
}
