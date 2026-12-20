package com.personalai.primary.sovereign.ble

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class PairedCompanionRecord(
    val clientDeviceId: String,
    val clientName: String,
    val clientAddress: String? = null,
    val masterKeyBase64: String,
    val pairedAtMs: Long
)

@Serializable
data class SovereignBleKeyBundle(
    val serverDeviceId: String,
    val serverDeviceName: String,
    val pairedClientDeviceId: String? = null,
    val pairedClientName: String? = null,
    val pairedClientAddress: String? = null,
    val masterKeyBase64: String? = null,
    val pairedAtMs: Long? = null,
    val pairedClients: List<PairedCompanionRecord> = emptyList()
)

data class PendingSovereignPairing(
    val clientDeviceId: String,
    val clientDeviceName: String,
    val clientAddress: String?,
    val sasCode: String,
    val derivedMasterKey: ByteArray
)

data class SovereignBlePairingUiState(
    val serverDeviceId: String = "",
    val serverDeviceName: String = "",
    val pairingWindowOpen: Boolean = false,
    val pairedClientDeviceId: String? = null,
    val pairedClientName: String? = null,
    val pairedClientAddress: String? = null,
    val pairedClients: List<PairedCompanionRecord> = emptyList(),
    val pendingPairing: PendingSovereignPairing? = null
) {
    val isPaired: Boolean get() = pairedClients.isNotEmpty() || !pairedClientDeviceId.isNullOrBlank()
}

/**
 * Isolated Android Keystore AES-256-GCM credentials store for Sovereign Vault's BLE Host.
 * Completely independent of Secondary Recorder's `PairingCredentialsStore` and Primary's client store.
 */
@Singleton
class SovereignBleCredentialsStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "personal_ai_sovereign_ble_kek_v1"
        private const val FILE_NAME = "sovereign_ble_creds_v1.enc"
        const val PAIRING_WINDOW_TTL_MS = 180_000L
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val credsFile: File get() = File(context.filesDir, FILE_NAME)
    private var cached: SovereignBleKeyBundle? = null
    private var pairingWindowOpen: Boolean = false
    private var pairingWindowExpiresAtMs: Long = 0L
    private var pendingPairing: PendingSovereignPairing? = null

    private val _uiState = MutableStateFlow(SovereignBlePairingUiState())
    val uiState: StateFlow<SovereignBlePairingUiState> = _uiState.asStateFlow()

    init {
        refreshUiState()
    }

    fun getOrCreateIdentity(): SovereignBleKeyBundle = synchronized(lock) {
        val existing = cached ?: loadFromDisk()
        if (existing != null) {
            cached = existing
            return existing
        }
        val model = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Sovereign Vault" }
        val created = SovereignBleKeyBundle(
            serverDeviceId = UUID.randomUUID().toString(),
            serverDeviceName = "Sunbo Vault ($model)".take(28)
        )
        saveToDisk(created)
        cached = created
        created
    }

    fun isPairingWindowOpen(): Boolean {
        val expired = synchronized(lock) {
            if (pairingWindowOpen && pairingWindowExpiresAtMs > 0L && System.currentTimeMillis() > pairingWindowExpiresAtMs) {
                pairingWindowOpen = false
                pairingWindowExpiresAtMs = 0L
                pendingPairing = null
                true
            } else {
                false
            }
        }
        if (expired) refreshUiState()
        return synchronized(lock) { pairingWindowOpen }
    }

    fun setPairingWindowOpen(open: Boolean) {
        synchronized(lock) {
            pairingWindowOpen = open
            pairingWindowExpiresAtMs = if (open) System.currentTimeMillis() + PAIRING_WINDOW_TTL_MS else 0L
            if (!open) pendingPairing = null
        }
        refreshUiState()
    }

    fun stagePendingPairing(pending: PendingSovereignPairing) {
        synchronized(lock) {
            pendingPairing = pending
        }
        refreshUiState()
    }

    fun approvePendingPairing(clientAddressOverride: String? = null): SovereignBleKeyBundle? {
        val approved = synchronized(lock) {
            val pending = pendingPairing ?: return null
            val current = getOrCreateIdentity()
            val nowMs = System.currentTimeMillis()
            val encodedKey = Base64.encodeToString(pending.derivedMasterKey, Base64.NO_WRAP)
            val updatedClients = upsertPairedClient(
                bundle = current,
                record = PairedCompanionRecord(
                    clientDeviceId = pending.clientDeviceId,
                    clientName = pending.clientDeviceName,
                    clientAddress = clientAddressOverride ?: pending.clientAddress,
                    masterKeyBase64 = encodedKey,
                    pairedAtMs = nowMs
                )
            )
            val updated = current.copy(
                pairedClientDeviceId = pending.clientDeviceId,
                pairedClientName = pending.clientDeviceName,
                pairedClientAddress = clientAddressOverride ?: pending.clientAddress,
                masterKeyBase64 = encodedKey,
                pairedAtMs = nowMs,
                pairedClients = updatedClients
            )
            saveToDisk(updated)
            cached = updated
            pendingPairing = null
            pairingWindowOpen = false
            updated
        }
        refreshUiState()
        return approved
    }

    fun rejectPendingPairing() {
        synchronized(lock) {
            pendingPairing = null
        }
        refreshUiState()
    }

    fun getPairedClientId(): String? = synchronized(lock) {
        getOrCreateIdentity().pairedClientDeviceId
    }

    fun getMasterKey(clientDeviceId: String): ByteArray? = synchronized(lock) {
        val current = getOrCreateIdentity()
        val encoded = resolveMasterKeyBase64(current, clientDeviceId) ?: return null
        Base64.decode(encoded, Base64.NO_WRAP)
    }

    fun getClientName(clientDeviceId: String): String? = synchronized(lock) {
        val current = getOrCreateIdentity()
        current.pairedClients.firstOrNull { it.clientDeviceId == clientDeviceId }?.clientName
            ?: if (current.pairedClientDeviceId == clientDeviceId) current.pairedClientName else null
    }

    fun unpair() {
        synchronized(lock) {
            val current = getOrCreateIdentity()
            val updated = current.copy(
                pairedClientDeviceId = null,
                pairedClientName = null,
                pairedClientAddress = null,
                masterKeyBase64 = null,
                pairedAtMs = null,
                pairedClients = emptyList()
            )
            saveToDisk(updated)
            cached = updated
            pendingPairing = null
        }
        refreshUiState()
    }

    fun unpairClient(clientDeviceId: String) {
        synchronized(lock) {
            val current = getOrCreateIdentity()
            val remaining = current.pairedClients.filterNot { it.clientDeviceId == clientDeviceId }
            val stillLegacyMatch = current.pairedClientDeviceId == clientDeviceId
            val nextPrimary = if (stillLegacyMatch) remaining.lastOrNull() else null
            val updated = current.copy(
                pairedClientDeviceId = if (stillLegacyMatch) nextPrimary?.clientDeviceId else current.pairedClientDeviceId,
                pairedClientName = if (stillLegacyMatch) nextPrimary?.clientName else current.pairedClientName,
                pairedClientAddress = if (stillLegacyMatch) nextPrimary?.clientAddress else current.pairedClientAddress,
                masterKeyBase64 = if (stillLegacyMatch) nextPrimary?.masterKeyBase64 else current.masterKeyBase64,
                pairedAtMs = if (stillLegacyMatch) nextPrimary?.pairedAtMs else current.pairedAtMs,
                pairedClients = remaining
            )
            saveToDisk(updated)
            cached = updated
        }
        refreshUiState()
    }

    private fun refreshUiState() {
        val bundle = getOrCreateIdentity()
        synchronized(lock) {
            val effectiveClients = effectivePairedClients(bundle)
            _uiState.value = SovereignBlePairingUiState(
                serverDeviceId = bundle.serverDeviceId,
                serverDeviceName = bundle.serverDeviceName,
                pairingWindowOpen = pairingWindowOpen,
                pairedClientDeviceId = bundle.pairedClientDeviceId,
                pairedClientName = bundle.pairedClientName,
                pairedClientAddress = bundle.pairedClientAddress,
                pairedClients = effectiveClients,
                pendingPairing = pendingPairing
            )
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun saveToDisk(bundle: SovereignBleKeyBundle) {
        val plain = json.encodeToString(bundle).toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        }
        val iv = cipher.iv
        val ct = cipher.doFinal(plain)
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        FileOutputStream(tmp).use { fos ->
            val dos = DataOutputStream(fos)
            dos.writeInt(iv.size)
            dos.write(iv)
            dos.writeInt(ct.size)
            dos.write(ct)
            dos.flush()
            runCatching { fos.fd.sync() }
        }
        if (credsFile.exists()) credsFile.delete()
        tmp.renameTo(credsFile)
    }

    private fun loadFromDisk(): SovereignBleKeyBundle? {
        if (!credsFile.exists()) return null
        return runCatching {
            DataInputStream(FileInputStream(credsFile)).use { dis ->
                val iv = ByteArray(dis.readInt()).also(dis::readFully)
                val ct = ByteArray(dis.readInt()).also(dis::readFully)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
                }
                val plain = cipher.doFinal(ct)
                json.decodeFromString<SovereignBleKeyBundle>(plain.toString(Charsets.UTF_8))
            }
        }.getOrNull()
    }
}

internal fun effectivePairedClients(bundle: SovereignBleKeyBundle): List<PairedCompanionRecord> {
    if (bundle.pairedClients.isNotEmpty()) {
        return bundle.pairedClients
    }
    val legacyId = bundle.pairedClientDeviceId?.takeIf { it.isNotBlank() } ?: return emptyList()
    val legacyKey = bundle.masterKeyBase64?.takeIf { it.isNotBlank() } ?: return emptyList()
    return listOf(
        PairedCompanionRecord(
            clientDeviceId = legacyId,
            clientName = bundle.pairedClientName?.takeIf { it.isNotBlank() } ?: "Primary Phone",
            clientAddress = bundle.pairedClientAddress,
            masterKeyBase64 = legacyKey,
            pairedAtMs = bundle.pairedAtMs ?: 0L
        )
    )
}

internal fun upsertPairedClient(
    bundle: SovereignBleKeyBundle,
    record: PairedCompanionRecord
): List<PairedCompanionRecord> {
    val existing = effectivePairedClients(bundle).filterNot { it.clientDeviceId == record.clientDeviceId }
    return existing + record
}

internal fun resolveMasterKeyBase64(bundle: SovereignBleKeyBundle, clientDeviceId: String): String? {
    bundle.pairedClients.firstOrNull { it.clientDeviceId == clientDeviceId }?.let { return it.masterKeyBase64 }
    return if (bundle.pairedClientDeviceId == clientDeviceId) bundle.masterKeyBase64 else null
}
