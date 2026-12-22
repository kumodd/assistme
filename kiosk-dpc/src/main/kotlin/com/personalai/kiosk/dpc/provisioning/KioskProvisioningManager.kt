package com.personalai.kiosk.dpc.provisioning

import android.content.Context
import com.personalai.kiosk.dpc.admin.KioskDeviceAdminReceiver
import com.personalai.kiosk.dpc.launcher.KioskAppLauncher
import com.personalai.kiosk.dpc.maintenance.KioskApkInstaller
import com.personalai.kiosk.dpc.policy.KioskPolicyManager
import com.personalai.kiosk.dpc.recovery.KioskRecoveryManager
import com.personalai.kiosk.dpc.security.KioskAdminManager
import org.json.JSONObject

enum class EnrollmentStatus {
    NOT_DEVICE_OWNER,
    NEEDS_ADMIN_PIN,
    NEEDS_SUNBO_APK,
    CRASH_LOOP_HALTED,
    MAINTENANCE_ACTIVE,
    KIOSK_ACTIVE
}

class KioskProvisioningManager(
    private val context: Context,
    private val policyManager: KioskPolicyManager,
    private val appLauncher: KioskAppLauncher,
    private val adminManager: KioskAdminManager,
    private val recoveryManager: KioskRecoveryManager
) {
    fun getEnrollmentStatus(): EnrollmentStatus = when {
        !policyManager.isDeviceOwner() -> EnrollmentStatus.NOT_DEVICE_OWNER
        !adminManager.isPinConfigured() -> EnrollmentStatus.NEEDS_ADMIN_PIN
        appLauncher.resolveInstalledSunboPackage() == null -> EnrollmentStatus.NEEDS_SUNBO_APK
        recoveryManager.isHalted() -> EnrollmentStatus.CRASH_LOOP_HALTED
        policyManager.isMaintenanceMode() -> EnrollmentStatus.MAINTENANCE_ACTIVE
        else -> EnrollmentStatus.KIOSK_ACTIVE
    }

    fun onProvisioningComplete(): Result<Unit> {
        if (!policyManager.isDeviceOwner()) {
            return Result.failure(IllegalStateException("Provisioning callback fired but DPC is not Device Owner."))
        }
        val baseRes = policyManager.applyBaseDeviceLockdown()
        if (baseRes.isFailure) return baseRes
        val sunboPkg = appLauncher.resolveInstalledSunboPackage() ?: return Result.success(Unit)
        return policyManager.applyProductionKioskPolicies(
            sunboPackage = sunboPkg,
            pinConfigured = adminManager.isPinConfigured()
        )
    }

    fun buildAdbStagingCommand(): String {
        val component = KioskDeviceAdminReceiver.componentName(context).flattenToShortString()
        return "adb shell dpm set-device-owner $component"
    }

    /**
     * Generates a standards-compliant Android Enterprise QR provisioning payload template.
     * Replace `downloadUrl` and `signatureChecksumBase64Url` with your hosted signed DPC APK metadata.
     */
    fun buildQrProvisioningJson(
        downloadUrl: String = KioskApkInstaller.DEFAULT_DPC_APK_URL,
        signatureChecksumBase64Url: String = "REPLACE_WITH_URL_SAFE_SHA256_SIGNATURE_CHECKSUM",
        sunboApkUrl: String = KioskApkInstaller.DEFAULT_SUNBO_APK_URL,
        leaveAllSystemAppsEnabled: Boolean = true
    ): String {
        val component = KioskDeviceAdminReceiver.componentName(context).flattenToShortString()
        val adminExtras = JSONObject().apply {
            put("sunbo_apk_url", sunboApkUrl)
        }
        return JSONObject().apply {
            put("android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME", component)
            put("android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION", downloadUrl)
            put("android.app.extra.PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM", signatureChecksumBase64Url)
            put("android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED", leaveAllSystemAppsEnabled)
            put("android.app.extra.PROVISIONING_SKIP_ENCRYPTION", false)
            put("android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE", adminExtras)
        }.toString(2)
    }
}
