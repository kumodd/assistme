package com.personalai.primary.ui.screens

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.SpeakerMeetingDao
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.kiosk.KioskModeManager
import com.personalai.primary.memory.MemoryCoordinator
import com.personalai.primary.security.BiometricAppLockManager
import com.personalai.primary.security.DatabaseEncryptionStatus
import com.personalai.primary.security.PrimaryEncryptedAudioStorage
import com.personalai.primary.security.SqlCipherMigrationManager
import com.personalai.primary.security.VaultBackupManager
import com.personalai.primary.sovereign.SovereignPipelineCoordinator
import com.personalai.primary.sovereign.SovereignVaultService
import com.personalai.primary.sovereign.ble.SovereignBleCredentialsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PrivacySecurityUiState(
    val dbStatus: DatabaseEncryptionStatus = DatabaseEncryptionStatus(),
    val appLockEnabled: Boolean = false,
    val appLockTimeoutSeconds: Int = 60,
    val biometricsAvailable: Boolean = false,
    val voiceProfileCount: Int = 0,
    val pairedRemoteLabel: String? = null,
    val isBusy: Boolean = false,
    val notice: String? = null
)

@HiltViewModel
class PrivacySecurityViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepo: PrimarySettingsRepository,
    private val backupManager: VaultBackupManager,
    private val speakerMeetingDao: SpeakerMeetingDao,
    private val bleCredentialsStore: SovereignBleCredentialsStore,
    private val pipelineCoordinator: SovereignPipelineCoordinator,
    private val memoryCoordinator: MemoryCoordinator,
    private val executiveGraphDao: ExecutiveGraphDao,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val memoryDao: MemoryDao,
    private val transcriptDao: TranscriptDao,
    private val syncedContentDao: SyncedContentDao,
    private val audioStorage: PrimaryEncryptedAudioStorage,
    private val kioskModeManager: KioskModeManager
) : ViewModel() {

    private val _dbStatus = MutableStateFlow(SqlCipherMigrationManager.inspectDatabaseStatus(context, "primary_db"))
    private val _pairedRemote = MutableStateFlow(readPairedRemoteLabel())
    private val _isBusy = MutableStateFlow(false)
    private val _notice = MutableStateFlow<String?>(null)

    @Suppress("UNCHECKED_CAST")
    val uiState: StateFlow<PrivacySecurityUiState> = combine(
        listOf(
            _dbStatus,
            settingsRepo.settingsFlow,
            speakerMeetingDao.observeVoiceProfiles(),
            _pairedRemote,
            _isBusy,
            _notice
        )
    ) { vals ->
        val settings = vals[1] as com.personalai.primary.data.prefs.PrimaryAppSettings
        val profiles = vals[2] as List<*>
        PrivacySecurityUiState(
            dbStatus = vals[0] as DatabaseEncryptionStatus,
            appLockEnabled = settings.appLockEnabled,
            appLockTimeoutSeconds = settings.appLockTimeoutSeconds,
            biometricsAvailable = BiometricAppLockManager.canAuthenticate(context),
            voiceProfileCount = profiles.size,
            pairedRemoteLabel = vals[3] as String?,
            isBusy = vals[4] as Boolean,
            notice = vals[5] as String?
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), PrivacySecurityUiState())

    private fun readPairedRemoteLabel(): String? {
        val creds = bleCredentialsStore.uiState.value
        return creds.pairedClientDeviceId?.let { id ->
            creds.pairedClientName?.takeIf { it.isNotBlank() } ?: id.take(12)
        }
    }

    fun refreshStatus() {
        _dbStatus.value = SqlCipherMigrationManager.inspectDatabaseStatus(context, "primary_db")
        _pairedRemote.value = readPairedRemoteLabel()
    }

    fun clearNotice() {
        _notice.value = null
    }

    fun setAppLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && !BiometricAppLockManager.canAuthenticate(context)) {
                _notice.value = "Set a device PIN, pattern, or biometric in Android Settings first."
                return@launch
            }
            settingsRepo.setAppLockEnabled(enabled)
            _notice.value = if (enabled) "Biometric / PIN Vault Lock enabled." else "Vault App Lock disabled."
        }
    }

    fun setAppLockTimeoutSeconds(seconds: Int) {
        viewModelScope.launch {
            settingsRepo.setAppLockTimeoutSeconds(seconds)
            _notice.value = "Lock timeout updated."
        }
    }

    fun exportBackup(uri: Uri, passphrase: String) {
        if (!kioskModeManager.canLaunchExternalIntent()) {
            _notice.value = "Backup export is restricted outside admin maintenance mode."
            return
        }
        if (_isBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isBusy.value = true
            try {
                val out = context.contentResolver.openOutputStream(uri)
                if (out == null) {
                    _notice.value = "Unable to open destination file."
                    return@launch
                }
                backupManager.exportEncryptedBackup(out, passphrase).onSuccess { sum ->
                    _notice.value = "Exported ${sum.backupBytes / 1024} KB encrypted backup (${sum.transcriptCount} transcripts, ${sum.memoryCount} memories, ${sum.commitmentCount} commitments, ${sum.decisionCount} decisions)."
                }.onFailure { err ->
                    _notice.value = "Backup export failed: ${err.message}"
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun importBackup(uri: Uri, passphrase: String) {
        if (!kioskModeManager.canLaunchExternalIntent()) {
            _notice.value = "Backup restore is restricted outside admin maintenance mode."
            return
        }
        if (_isBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isBusy.value = true
            try {
                val input = context.contentResolver.openInputStream(uri)
                if (input == null) {
                    _notice.value = "Unable to read selected backup file."
                    return@launch
                }
                backupManager.importEncryptedBackup(input, passphrase).onSuccess { sum ->
                    _notice.value = "Restored ${sum.transcriptCount} transcripts, ${sum.memoryCount} memories, ${sum.commitmentCount} commitments, ${sum.decisionCount} decisions."
                }.onFailure { err ->
                    _notice.value = "Backup restore failed: ${err.message}"
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun clearAllVoiceprints() {
        if (!kioskModeManager.canPerformDestructiveAction()) {
            _notice.value = "Deleting voiceprints is disabled in kiosk mode."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            speakerMeetingDao.deleteAllVoiceProfiles()
            _notice.value = "Deleted all enrolled biometric voiceprints."
        }
    }

    fun revokePairedCompanion() {
        if (!kioskModeManager.canPerformDestructiveAction()) {
            _notice.value = "Revoking paired device is disabled in kiosk mode."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            bleCredentialsStore.unpair()
            _pairedRemote.value = null
            _notice.value = "Revoked paired companion device credentials."
        }
    }

    fun secureWipeAllLocalData() {
        if (!kioskModeManager.canPerformDestructiveAction()) {
            _notice.value = "Secure wipe is disabled in kiosk mode."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            SovereignVaultService.stop(context)
            pipelineCoordinator.cancelActiveProcessing()
            memoryCoordinator.clearSearchCache()
            executiveGraphDao.deleteAllGraphData()
            speakerMeetingDao.deleteAllSpeakerAndMeetingData()
            executiveDao.deleteAllExecutiveData()
            memoryDao.deleteAllAskAiHistory()
            memoryDao.deleteAllEmbeddings()
            memoryDao.deleteAllSummaries()
            memoryDao.deleteAllTasks()
            memoryDao.deleteAllMemories()
            memoryDao.deleteAllEntities()
            transcriptDao.deleteAll()
            syncedContentDao.deleteAllSegments()
            syncedContentDao.deleteAllSessions()
            audioStorage.wipeAllSyncedAudio()
            settingsRepo.setCachedProductivityBrief(null)
            _dbStatus.value = SqlCipherMigrationManager.inspectDatabaseStatus(context, "primary_db")
            _notice.value = "Securely wiped all local audio, transcripts, memories, and biometric voiceprints."
        }
    }
}
