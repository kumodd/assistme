package com.personalai.primary.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personalai.primary.data.prefs.AppDeviceRole
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.kiosk.KioskModeManager
import com.personalai.primary.kiosk.KioskPolicyRules
import com.personalai.primary.kiosk.KioskRestrictions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AppRoleViewModel @Inject constructor(
    private val settingsRepository: PrimarySettingsRepository,
    private val kioskModeManager: KioskModeManager
) : ViewModel() {

    val kioskRestrictions: StateFlow<KioskRestrictions> = kioskModeManager.restrictions

    /**
     * Emits null briefly while DataStore initializes so there is zero UI flash on app launch,
     * then emits the effective role. When kiosk mode is active, forces SOVEREIGN_VAULT.
     */
    val selectedRole: StateFlow<AppDeviceRole?> = combine(
        settingsRepository.deviceRoleFlow,
        kioskModeManager.restrictions
    ) { stored, restrictions ->
        KioskPolicyRules.effectiveRole(stored, restrictions)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = null
    )

    val appLockConfig: StateFlow<Pair<Boolean, Int>?> = settingsRepository.settingsFlow
        .map<com.personalai.primary.data.prefs.PrimaryAppSettings, Pair<Boolean, Int>?> {
            it.appLockEnabled to it.appLockTimeoutSeconds
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = null
        )

    fun selectRole(role: AppDeviceRole) {
        if (!kioskModeManager.canSwitchRole()) return
        viewModelScope.launch {
            settingsRepository.setDeviceRole(role)
        }
    }
}
