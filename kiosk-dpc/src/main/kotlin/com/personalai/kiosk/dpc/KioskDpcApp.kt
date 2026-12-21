package com.personalai.kiosk.dpc

import android.app.Application
import android.os.UserManager
import com.personalai.kiosk.dpc.device.KioskDeviceCapabilities
import com.personalai.kiosk.dpc.diagnostics.KioskDiagnosticsManager
import com.personalai.kiosk.dpc.launcher.KioskAppLauncher
import com.personalai.kiosk.dpc.maintenance.KioskApkInstaller
import com.personalai.kiosk.dpc.policy.KioskManagedConfigManager
import com.personalai.kiosk.dpc.policy.KioskPolicyManager
import com.personalai.kiosk.dpc.provisioning.KioskProvisioningManager
import com.personalai.kiosk.dpc.recovery.KioskRecoveryManager
import com.personalai.kiosk.dpc.security.KioskAdminManager

/**
 * Direct-Boot-safe application container for the separate Sunbo Kiosk DPC APK.
 * All CE-backed managers (e.g., [adminManager]) are initialized lazily and only touched when
 * [UserManager.isUserUnlocked] is true.
 */
class KioskDpcApp : Application() {

    lateinit var capabilities: KioskDeviceCapabilities
        private set
    lateinit var managedConfigManager: KioskManagedConfigManager
        private set
    lateinit var policyManager: KioskPolicyManager
        private set
    lateinit var appLauncher: KioskAppLauncher
        private set
    lateinit var recoveryManager: KioskRecoveryManager
        private set
    lateinit var adminManager: KioskAdminManager
        private set
    lateinit var provisioningManager: KioskProvisioningManager
        private set
    lateinit var diagnosticsManager: KioskDiagnosticsManager
        private set
    lateinit var apkInstaller: KioskApkInstaller
        private set

    override fun onCreate() {
        super.onCreate()
        capabilities = KioskDeviceCapabilities(this)
        managedConfigManager = KioskManagedConfigManager(this)
        policyManager = KioskPolicyManager(this, managedConfigManager)
        appLauncher = KioskAppLauncher(this)
        recoveryManager = KioskRecoveryManager(this)
        adminManager = KioskAdminManager(this)
        provisioningManager = KioskProvisioningManager(
            context = this,
            policyManager = policyManager,
            appLauncher = appLauncher,
            adminManager = adminManager,
            recoveryManager = recoveryManager
        )
        diagnosticsManager = KioskDiagnosticsManager(
            context = this,
            capabilities = capabilities,
            policyManager = policyManager,
            managedConfigManager = managedConfigManager,
            appLauncher = appLauncher,
            recoveryManager = recoveryManager,
            adminManager = adminManager,
            provisioningManager = provisioningManager
        )
        apkInstaller = KioskApkInstaller(this)
    }

    fun isUserUnlocked(): Boolean =
        (getSystemService(USER_SERVICE) as? UserManager)?.isUserUnlocked == true

    fun onDeviceAdminEnabled() {
        if (policyManager.isDeviceOwner() && isUserUnlocked()) {
            diagnosticsManager.recordSafeEvent("DEVICE_OWNER_ENABLED", "dpc_active")
        }
    }
}
