package com.personalai.kiosk.dpc.admin

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import com.personalai.kiosk.dpc.KioskDpcApp

/**
 * Genuine Android Enterprise Device Owner receiver.
 * Never confuse ordinary Device Administrator activation with Device Owner provisioning:
 * policy activation strictly verifies [android.app.admin.DevicePolicyManager.isDeviceOwnerApp].
 */
class KioskDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.i(TAG, "Device admin enabled")
        val app = context.applicationContext as? KioskDpcApp ?: return
        app.onDeviceAdminEnabled()
    }

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        super.onProfileProvisioningComplete(context, intent)
        Log.i(TAG, "Profile/Device Owner provisioning complete")
        val app = context.applicationContext as? KioskDpcApp ?: return
        val extras = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            intent.getParcelableExtra<android.os.PersistableBundle>(
                android.app.admin.DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE
            )
        } else null
        app.apkInstaller.applyProvisioningExtras(extras)
        app.provisioningManager.onProvisioningComplete()
    }

    override fun onLockTaskModeEntering(context: Context, intent: Intent, pkg: String) {
        super.onLockTaskModeEntering(context, intent, pkg)
        Log.i(TAG, "Lock Task Mode entering for $pkg")
        val app = context.applicationContext as? KioskDpcApp ?: return
        app.diagnosticsManager.recordSafeEvent("LOCK_TASK_ENTER", "pkg=$pkg")
    }

    override fun onLockTaskModeExiting(context: Context, intent: Intent) {
        super.onLockTaskModeExiting(context, intent)
        Log.i(TAG, "Lock Task Mode exiting")
        val app = context.applicationContext as? KioskDpcApp ?: return
        app.diagnosticsManager.recordSafeEvent("LOCK_TASK_EXIT", "exited")
    }

    companion object {
        private const val TAG = "KioskAdminReceiver"

        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, KioskDeviceAdminReceiver::class.java)
    }
}
