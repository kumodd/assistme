package com.personalai.primary.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.audio.AudioRetentionPolicy
import com.personalai.primary.memory.LlmProviderType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.primaryDataStore: DataStore<Preferences> by preferencesDataStore(name = "primary_prefs")

enum class DeviceTierOverride(val displayName: String) {
    AUTO("Auto Detect (MemoryInfo)"),
    MODE_B_12GB("Force Mode B (12GB Validation)"),
    MODE_A_16GB("Force Mode A (16GB Flagship)"),
    MODE_A_24GB("Force Mode A (24GB Flagship)")
}

enum class AppDeviceRole(val title: String, val subtitle: String) {
    UNSELECTED("Not Selected", "Choose Primary, Secondary, or Sovereign Vault mode"),
    PRIMARY("Primary (Sunbo — Your 2nd Mind)", "Offline transcription, AI memory vault, insights & Ask Sunbo"),
    SECONDARY("Secondary (Recorder Companion)", "Dedicated encrypted Silero VAD voice recorder & BLE sync"),
    SOVEREIGN_VAULT("Sovereign Vault", "Single-phone live listening & standalone in-app AI");

    companion object {
        fun parseOrDefault(raw: String?): AppDeviceRole {
            if (raw.isNullOrBlank()) return UNSELECTED
            return runCatching { valueOf(raw.trim().uppercase()) }.getOrDefault(UNSELECTED)
        }
    }
}

data class PrimaryAppSettings(
    val asrBackendId: AsrBackendId = AsrBackendId.MAYA_TRANSCRIBE,
    val asrLanguageMode: AsrLanguageMode = AsrLanguageMode.HINGLISH,
    val asrScriptMode: AsrScriptMode = AsrScriptMode.CANONICAL,
    val llmProviderType: LlmProviderType = LlmProviderType.LOCAL_LITERT_LM,
    val preferredLlmModelId: String = "auto",
    val embeddingBackendId: EmbeddingBackendId = EmbeddingBackendId.EMBEDDING_GEMMA_2,
    val deviceTierOverride: DeviceTierOverride = DeviceTierOverride.AUTO,
    val enableMtp: Boolean = true,
    val eodThinkingBudget: Int = 1_024,
    val rollingBatchIntervalMinutes: Int = 20,
    val audioRetentionPolicy: AudioRetentionPolicy = AudioRetentionPolicy.SHRED_60_SECONDS,
    val keepBackgroundLinkAlive: Boolean = true,
    val autoSyncOnReconnect: Boolean = true,
    val autoTranscribeSynced: Boolean = true,
    val autoExtractMemory: Boolean = true,
    val lastSyncedSequence: Long = 0L,
    val cachedProductivityBrief: String? = null,
    val cachedProductivityBriefAtMs: Long = 0L
)

@Singleton
class PrimarySettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private object Keys {
        val APP_DEVICE_ROLE = stringPreferencesKey("app_device_role")
        val ASR_BACKEND_ID = stringPreferencesKey("asr_backend_id")
        val ASR_LANGUAGE = stringPreferencesKey("asr_language")
        val ASR_SCRIPT_MODE = stringPreferencesKey("asr_script_mode")
        val LLM_PROVIDER = stringPreferencesKey("llm_provider")
        val PREFERRED_LLM_MODEL_ID = stringPreferencesKey("preferred_llm_model_id")
        val EMBEDDING_BACKEND_ID = stringPreferencesKey("embedding_backend_id")
        val DEVICE_TIER_OVERRIDE = stringPreferencesKey("device_tier_override")
        val ENABLE_MTP = booleanPreferencesKey("enable_litert_mtp")
        val EOD_THINKING_BUDGET = intPreferencesKey("eod_thinking_budget")
        val ROLLING_BATCH_MIN = intPreferencesKey("rolling_batch_minutes")
        val AUDIO_RETENTION = stringPreferencesKey("audio_retention_policy")
        val KEEP_BACKGROUND_LINK = booleanPreferencesKey("keep_background_link_alive")
        val AUTO_SYNC = booleanPreferencesKey("auto_sync_on_reconnect")
        val AUTO_TRANSCRIBE = booleanPreferencesKey("auto_transcribe_synced")
        val AUTO_EXTRACT_MEMORY = booleanPreferencesKey("auto_extract_memory")
        val LAST_SYNCED_SEQ = longPreferencesKey("last_synced_seq")
        val CACHED_BRIEF_TEXT = stringPreferencesKey("cached_productivity_brief_text")
        val CACHED_BRIEF_AT_MS = longPreferencesKey("cached_productivity_brief_at_ms")
    }

    val settingsFlow: Flow<PrimaryAppSettings> = context.primaryDataStore.data.map { prefs ->
        val asrBackend = prefs[Keys.ASR_BACKEND_ID]?.let { AsrBackendId.fromWireId(it) }
            ?: AsrBackendId.MAYA_TRANSCRIBE
        val lang = prefs[Keys.ASR_LANGUAGE]?.let {
            runCatching { AsrLanguageMode.valueOf(it) }.getOrNull()
        } ?: AsrLanguageMode.HINGLISH
        val scriptMode = prefs[Keys.ASR_SCRIPT_MODE]?.let { AsrScriptMode.fromWire(it) }
            ?: AsrScriptMode.CANONICAL
        val llmProvider = prefs[Keys.LLM_PROVIDER]?.let {
            runCatching { LlmProviderType.valueOf(it) }.getOrNull()
        } ?: LlmProviderType.LOCAL_LITERT_LM
        val embBackend = prefs[Keys.EMBEDDING_BACKEND_ID]?.let { EmbeddingBackendId.fromWireId(it) }
            ?: EmbeddingBackendId.EMBEDDING_GEMMA_2
        val tierOverride = prefs[Keys.DEVICE_TIER_OVERRIDE]?.let {
            runCatching { DeviceTierOverride.valueOf(it) }.getOrNull()
        } ?: DeviceTierOverride.AUTO
        val retention = prefs[Keys.AUDIO_RETENTION]?.let {
            runCatching { AudioRetentionPolicy.valueOf(it) }.getOrNull()
        } ?: AudioRetentionPolicy.SHRED_60_SECONDS

        PrimaryAppSettings(
            asrBackendId = asrBackend,
            asrLanguageMode = lang,
            asrScriptMode = scriptMode,
            llmProviderType = llmProvider,
            preferredLlmModelId = prefs[Keys.PREFERRED_LLM_MODEL_ID]?.takeIf { it.isNotBlank() } ?: "auto",
            embeddingBackendId = embBackend,
            deviceTierOverride = tierOverride,
            enableMtp = prefs[Keys.ENABLE_MTP] ?: true,
            eodThinkingBudget = (prefs[Keys.EOD_THINKING_BUDGET] ?: 1_024).coerceIn(0, 4_096),
            rollingBatchIntervalMinutes = (prefs[Keys.ROLLING_BATCH_MIN] ?: 20).coerceIn(15, 30),
            audioRetentionPolicy = retention,
            keepBackgroundLinkAlive = prefs[Keys.KEEP_BACKGROUND_LINK] ?: true,
            autoSyncOnReconnect = prefs[Keys.AUTO_SYNC] ?: true,
            autoTranscribeSynced = prefs[Keys.AUTO_TRANSCRIBE] ?: true,
            autoExtractMemory = prefs[Keys.AUTO_EXTRACT_MEMORY] ?: true,
            lastSyncedSequence = prefs[Keys.LAST_SYNCED_SEQ] ?: 0L,
            cachedProductivityBrief = prefs[Keys.CACHED_BRIEF_TEXT]?.takeIf { it.isNotBlank() },
            cachedProductivityBriefAtMs = prefs[Keys.CACHED_BRIEF_AT_MS] ?: 0L
        )
    }

    val deviceRoleFlow: Flow<AppDeviceRole> = context.primaryDataStore.data.map { prefs ->
        AppDeviceRole.parseOrDefault(prefs[Keys.APP_DEVICE_ROLE])
    }

    suspend fun getDeviceRole(): AppDeviceRole = deviceRoleFlow.first()

    suspend fun setDeviceRole(role: AppDeviceRole) {
        context.primaryDataStore.edit { it[Keys.APP_DEVICE_ROLE] = role.name }
    }

    suspend fun getSettings(): PrimaryAppSettings = settingsFlow.first()

    suspend fun setAsrBackendId(backendId: AsrBackendId) {
        context.primaryDataStore.edit { it[Keys.ASR_BACKEND_ID] = backendId.wireId }
    }

    suspend fun setAsrLanguage(mode: AsrLanguageMode) {
        context.primaryDataStore.edit { it[Keys.ASR_LANGUAGE] = mode.name }
    }

    suspend fun setAsrScriptMode(mode: AsrScriptMode) {
        context.primaryDataStore.edit { it[Keys.ASR_SCRIPT_MODE] = mode.name }
    }

    suspend fun setLlmProvider(type: LlmProviderType) {
        context.primaryDataStore.edit { it[Keys.LLM_PROVIDER] = type.name }
    }

    suspend fun setPreferredLlmModelId(modelId: String) {
        context.primaryDataStore.edit { it[Keys.PREFERRED_LLM_MODEL_ID] = modelId.trim().ifEmpty { "auto" } }
    }

    suspend fun setEmbeddingBackendId(backendId: EmbeddingBackendId) {
        context.primaryDataStore.edit { it[Keys.EMBEDDING_BACKEND_ID] = backendId.wireId }
    }

    suspend fun setDeviceTierOverride(override: DeviceTierOverride) {
        context.primaryDataStore.edit { it[Keys.DEVICE_TIER_OVERRIDE] = override.name }
    }

    suspend fun setEnableMtp(enabled: Boolean) {
        context.primaryDataStore.edit { it[Keys.ENABLE_MTP] = enabled }
    }

    suspend fun setEodThinkingBudget(budget: Int) {
        context.primaryDataStore.edit { it[Keys.EOD_THINKING_BUDGET] = budget.coerceIn(0, 4_096) }
    }

    suspend fun setAudioRetentionPolicy(policy: AudioRetentionPolicy) {
        context.primaryDataStore.edit { it[Keys.AUDIO_RETENTION] = policy.name }
    }

    suspend fun setKeepBackgroundLinkAlive(enabled: Boolean) {
        context.primaryDataStore.edit { it[Keys.KEEP_BACKGROUND_LINK] = enabled }
    }

    suspend fun setAutoSyncOnReconnect(enabled: Boolean) {
        context.primaryDataStore.edit { it[Keys.AUTO_SYNC] = enabled }
    }

    suspend fun setAutoTranscribeSynced(enabled: Boolean) {
        context.primaryDataStore.edit { it[Keys.AUTO_TRANSCRIBE] = enabled }
    }

    suspend fun setAutoExtractMemory(enabled: Boolean) {
        context.primaryDataStore.edit { it[Keys.AUTO_EXTRACT_MEMORY] = enabled }
    }

    suspend fun updateLastSyncedSequence(seq: Long) {
        context.primaryDataStore.edit { prefs ->
            val prev = prefs[Keys.LAST_SYNCED_SEQ] ?: 0L
            if (seq > prev) {
                prefs[Keys.LAST_SYNCED_SEQ] = seq
            }
        }
    }

    suspend fun resetSyncCursor() {
        context.primaryDataStore.edit { it[Keys.LAST_SYNCED_SEQ] = 0L }
    }

    suspend fun setCachedProductivityBrief(brief: String?) {
        context.primaryDataStore.edit { prefs ->
            if (brief.isNullOrBlank()) {
                prefs.remove(Keys.CACHED_BRIEF_TEXT)
                prefs.remove(Keys.CACHED_BRIEF_AT_MS)
            } else {
                prefs[Keys.CACHED_BRIEF_TEXT] = brief.trim()
                prefs[Keys.CACHED_BRIEF_AT_MS] = System.currentTimeMillis()
            }
        }
    }
}
