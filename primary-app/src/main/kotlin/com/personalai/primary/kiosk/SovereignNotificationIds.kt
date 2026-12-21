package com.personalai.primary.kiosk

/**
 * Central registry of notification IDs for Sovereign Vault to prevent foreground service
 * notification collisions (previously BLE host and tap-to-arm both used 3002).
 */
object SovereignNotificationIds {
    const val VAULT_CAPTURE = 3001
    const val BLE_HOST = 3002
    const val TAP_TO_ARM_MIC = 3003
    const val MODEL_DOWNLOAD = 3004

    val ALL_IDS: List<Int> = listOf(VAULT_CAPTURE, BLE_HOST, TAP_TO_ARM_MIC, MODEL_DOWNLOAD)
}
