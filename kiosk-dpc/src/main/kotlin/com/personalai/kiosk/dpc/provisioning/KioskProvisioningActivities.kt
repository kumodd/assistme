package com.personalai.kiosk.dpc.provisioning

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.personalai.kiosk.dpc.KioskDpcApp

/**
 * Mandatory on Android 12–16 (API 31–36) QR/Enterprise provisioning:
 * Tells Android Managed Provisioning that this DPC requests a fully managed Device Owner setup.
 */
class GetProvisioningModeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val result = Intent()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            result.putExtra(
                DevicePolicyManager.EXTRA_PROVISIONING_MODE,
                DevicePolicyManager.PROVISIONING_MODE_FULLY_MANAGED_DEVICE
            )
        }
        setResult(RESULT_OK, result)
        finish()
    }
}

/**
 * Mandatory on Android 12–16 (API 31–36) QR/Enterprise provisioning:
 * Confirms initial policy compliance before setup wizard hands control to KioskHomeActivity.
 */
class PolicyComplianceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as? KioskDpcApp
        val extras = intent?.getParcelableExtra<android.os.PersistableBundle>(
            DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE
        )
        app?.apkInstaller?.applyProvisioningExtras(extras)
        app?.provisioningManager?.onProvisioningComplete()
        setResult(RESULT_OK)
        finish()
    }
}
