package com.personalai.primary.sovereign

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.personalai.protocol.AudioSourcePreset
import com.personalai.protocol.RecorderConfigPayload
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.sovereignDataStore: DataStore<Preferences> by preferencesDataStore(name = "sovereign_prefs")

data class SovereignVaultSettings(
    val vadThreshold: Float = 0.50f,
    val silenceTimeoutMs: Int = 1_600,
    val maxSegmentDurationMs: Int = 45_000,
    val preRollMs: Int = 600,
    val audioSource: AudioSourcePreset = AudioSourcePreset.VOICE_RECOGNITION,
    val useStreamingAsr: Boolean = true,
    val privacyKillSwitch: Boolean = false,
    val remoteBleHostEnabled: Boolean = false,
    val vaultTabEnabled: Boolean = true,
    val minFreeStorageMb: Long = 250L,
    val minBatteryPct: Int = 5
) {
    fun toRecorderConfig(): RecorderConfigPayload = RecorderConfigPayload(
        vadThreshold = vadThreshold.coerceIn(0.20f, 0.85f),
        silenceTimeoutMs = silenceTimeoutMs.coerceIn(800, 3_500),
        maxSegmentDurationMs = maxSegmentDurationMs.coerceIn(15_000, 60_000),
        preRollMs = preRollMs.coerceIn(200, 1_500),
        minSpeechDurationMs = 500,
        sampleRateHz = 16_000,
        channels = 1,
        audioSource = audioSource,
        minBatteryPctToRecord = minBatteryPct,
        minFreeStorageMb = minFreeStorageMb,
        localOnlyPauseSync = false
    )
}

@Singleton
class SovereignSettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private object Keys {
        val VAD_THRESHOLD = floatPreferencesKey("sv_vad_threshold")
        val SILENCE_TIMEOUT_MS = intPreferencesKey("sv_silence_timeout_ms")
        val MAX_SEGMENT_MS = intPreferencesKey("sv_max_segment_ms")
        val PRE_ROLL_MS = intPreferencesKey("sv_pre_roll_ms")
        val AUDIO_SOURCE = stringPreferencesKey("sv_audio_source")
        val USE_STREAMING_ASR = booleanPreferencesKey("sv_use_streaming_asr")
        val PRIVACY_KILL_SWITCH = booleanPreferencesKey("sv_privacy_kill_switch")
        val REMOTE_BLE_HOST_ENABLED = booleanPreferencesKey("sv_remote_ble_host_enabled")
        val VAULT_TAB_ENABLED = booleanPreferencesKey("sv_vault_tab_enabled")
        val SEQUENCE_COUNTER = longPreferencesKey("sv_sequence_counter")
        val VAULT_REVISION = longPreferencesKey("sv_vault_revision")
    }

    val settingsFlow: Flow<SovereignVaultSettings> = context.sovereignDataStore.data.map { prefs ->
        val source = prefs[Keys.AUDIO_SOURCE]?.let { raw ->
            runCatching { AudioSourcePreset.valueOf(raw) }.getOrNull()
        } ?: AudioSourcePreset.VOICE_RECOGNITION

        SovereignVaultSettings(
            vadThreshold = (prefs[Keys.VAD_THRESHOLD] ?: 0.50f).coerceIn(0.20f, 0.85f),
            silenceTimeoutMs = (prefs[Keys.SILENCE_TIMEOUT_MS] ?: 1_600).coerceIn(800, 3_500),
            maxSegmentDurationMs = (prefs[Keys.MAX_SEGMENT_MS] ?: 45_000).coerceIn(15_000, 60_000),
            preRollMs = (prefs[Keys.PRE_ROLL_MS] ?: 600).coerceIn(200, 1_500),
            audioSource = source,
            useStreamingAsr = prefs[Keys.USE_STREAMING_ASR] ?: true,
            privacyKillSwitch = prefs[Keys.PRIVACY_KILL_SWITCH] ?: false,
            remoteBleHostEnabled = prefs[Keys.REMOTE_BLE_HOST_ENABLED] ?: false,
            vaultTabEnabled = prefs[Keys.VAULT_TAB_ENABLED] ?: true
        )
    }

    val vaultRevisionFlow: Flow<Long> = context.sovereignDataStore.data.map { prefs ->
        prefs[Keys.VAULT_REVISION] ?: 1L
    }

    suspend fun getVaultRevision(): Long = vaultRevisionFlow.first()

    suspend fun bumpVaultRevision(): Long {
        var nextRev = 2L
        context.sovereignDataStore.edit { prefs ->
            val current = prefs[Keys.VAULT_REVISION] ?: 1L
            nextRev = current + 1L
            prefs[Keys.VAULT_REVISION] = nextRev
        }
        return nextRev
    }

    suspend fun setRemoteBleHostEnabled(enabled: Boolean) {
        context.sovereignDataStore.edit { it[Keys.REMOTE_BLE_HOST_ENABLED] = enabled }
    }

    suspend fun getSettings(): SovereignVaultSettings = settingsFlow.first()

    suspend fun setVadThreshold(value: Float) {
        context.sovereignDataStore.edit { it[Keys.VAD_THRESHOLD] = value.coerceIn(0.20f, 0.85f) }
    }

    suspend fun setSilenceTimeoutMs(ms: Int) {
        context.sovereignDataStore.edit { it[Keys.SILENCE_TIMEOUT_MS] = ms.coerceIn(800, 3_500) }
    }

    suspend fun setMaxSegmentDurationMs(ms: Int) {
        context.sovereignDataStore.edit { it[Keys.MAX_SEGMENT_MS] = ms.coerceIn(15_000, 60_000) }
    }

    suspend fun setAudioSource(preset: AudioSourcePreset) {
        context.sovereignDataStore.edit { it[Keys.AUDIO_SOURCE] = preset.name }
    }

    suspend fun setUseStreamingAsr(enabled: Boolean) {
        context.sovereignDataStore.edit { it[Keys.USE_STREAMING_ASR] = enabled }
    }

    suspend fun setPrivacyKillSwitch(enabled: Boolean) {
        context.sovereignDataStore.edit { it[Keys.PRIVACY_KILL_SWITCH] = enabled }
    }

    suspend fun setVaultTabEnabled(enabled: Boolean) {
        context.sovereignDataStore.edit { it[Keys.VAULT_TAB_ENABLED] = enabled }
    }

    suspend fun nextSequenceNumber(): Long {
        var assigned = 1L
        context.sovereignDataStore.edit { prefs ->
            val current = prefs[Keys.SEQUENCE_COUNTER] ?: 0L
            assigned = current + 1L
            prefs[Keys.SEQUENCE_COUNTER] = assigned
        }
        return assigned
    }
}
