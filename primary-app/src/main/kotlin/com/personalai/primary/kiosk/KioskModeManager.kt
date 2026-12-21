package com.personalai.primary.kiosk

import com.personalai.primary.data.prefs.AppDeviceRole
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure policy evaluator used by [KioskModeManager] and unit tests.
 */
object KioskPolicyRules {
    fun effectiveRole(storedRole: AppDeviceRole, restrictions: KioskRestrictions): AppDeviceRole =
        if (restrictions.kioskModeEnabled) AppDeviceRole.SOVEREIGN_VAULT else storedRole

    fun canSwitchRole(restrictions: KioskRestrictions): Boolean =
        !restrictions.kioskModeEnabled || (restrictions.adminMaintenanceEnabled && restrictions.allowRoleSwitch)

    fun canLaunchExternalIntent(restrictions: KioskRestrictions): Boolean =
        !restrictions.kioskModeEnabled || restrictions.allowExternalIntents

    fun canDownloadModels(restrictions: KioskRestrictions): Boolean =
        !restrictions.kioskModeEnabled || restrictions.allowModelDownloads

    fun canPerformDestructiveAction(restrictions: KioskRestrictions): Boolean =
        !restrictions.kioskModeEnabled || restrictions.allowDestructiveActions

    fun canOpenPairingWindow(restrictions: KioskRestrictions): Boolean =
        !restrictions.kioskModeEnabled || restrictions.adminMaintenanceEnabled

    fun shouldSecureScreen(restrictions: KioskRestrictions): Boolean =
        restrictions.kioskModeEnabled && restrictions.secureScreen
}

@Singleton
class KioskModeManager @Inject constructor(
    private val policyRepository: KioskPolicyRepository
) {
    val restrictions: StateFlow<KioskRestrictions> = policyRepository.restrictions

    fun refresh(): KioskRestrictions = policyRepository.refresh()

    fun isKioskMode(): Boolean = restrictions.value.kioskModeEnabled

    fun effectiveRole(storedRole: AppDeviceRole): AppDeviceRole =
        KioskPolicyRules.effectiveRole(storedRole, restrictions.value)

    fun canSwitchRole(): Boolean = KioskPolicyRules.canSwitchRole(restrictions.value)

    fun canLaunchExternalIntent(): Boolean = KioskPolicyRules.canLaunchExternalIntent(restrictions.value)

    fun canDownloadModels(): Boolean = KioskPolicyRules.canDownloadModels(restrictions.value)

    fun canPerformDestructiveAction(): Boolean = KioskPolicyRules.canPerformDestructiveAction(restrictions.value)

    fun canOpenPairingWindow(): Boolean = KioskPolicyRules.canOpenPairingWindow(restrictions.value)

    fun shouldSecureScreen(): Boolean = KioskPolicyRules.shouldSecureScreen(restrictions.value)

    fun shouldAutoStartBleHost(): Boolean =
        restrictions.value.kioskModeEnabled && restrictions.value.autoStartBleHost

    fun shouldAutoArmStandbyMic(): Boolean =
        restrictions.value.kioskModeEnabled && restrictions.value.autoArmStandbyMic

    fun isMaintenanceAuthorized(): Boolean =
        restrictions.value.adminMaintenanceEnabled
}
