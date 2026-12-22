package com.personalai.kiosk.dpc.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/**
 * Pure JVM PBKDF2-HMAC-SHA256 hasher with per-credential random salt and constant-time verify.
 */
object PinHasher {
    const val ITERATIONS = 120_000
    const val KEY_LENGTH_BITS = 256
    const val SALT_BYTES = 16
    const val MIN_PIN_LENGTH = 6
    const val MAX_PIN_LENGTH = 16

    private val random = SecureRandom()

    data class HashRecord(
        val saltBase64: String,
        val hashBase64: String,
        val iterations: Int = ITERATIONS
    )

    fun validatePinFormat(pin: String): Result<Unit> {
        if (pin.length !in MIN_PIN_LENGTH..MAX_PIN_LENGTH) {
            return Result.failure(IllegalArgumentException("PIN must be $MIN_PIN_LENGTH–$MAX_PIN_LENGTH characters."))
        }
        if (pin.any { it.isWhitespace() }) {
            return Result.failure(IllegalArgumentException("PIN cannot contain whitespace."))
        }
        return Result.success(Unit)
    }

    fun generateSalt(): ByteArray = ByteArray(SALT_BYTES).also(random::nextBytes)

    fun hashSecret(secret: String, salt: ByteArray = generateSalt(), iterations: Int = ITERATIONS): HashRecord {
        val spec = PBEKeySpec(secret.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val derived = factory.generateSecret(spec).encoded
            HashRecord(
                saltBase64 = Base64.getEncoder().encodeToString(salt),
                hashBase64 = Base64.getEncoder().encodeToString(derived),
                iterations = iterations
            )
        } finally {
            spec.clearPassword()
        }
    }

    fun verifySecret(secret: String, record: HashRecord): Boolean {
        val salt = runCatching { Base64.getDecoder().decode(record.saltBase64) }.getOrNull() ?: return false
        val expected = runCatching { Base64.getDecoder().decode(record.hashBase64) }.getOrNull() ?: return false
        val actualRecord = hashSecret(secret, salt, record.iterations)
        val actual = Base64.getDecoder().decode(actualRecord.hashBase64)
        return MessageDigest.isEqual(expected, actual)
    }

    fun generateRecoveryCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val chars = CharArray(16) { alphabet[random.nextInt(alphabet.length)] }
        return String(chars).chunked(4).joinToString("-")
    }
}

/**
 * Pure JVM rate limiter with exponential lockout after repeated failed admin PIN attempts.
 */
class PinRateLimiter(
    private val maxFreeAttempts: Int = 3,
    private val lockoutScheduleMs: List<Long> = listOf(30_000L, 120_000L, 300_000L, 900_000L)
) {
    data class State(
        val failedAttempts: Int = 0,
        val lockedUntilElapsedMs: Long = 0L
    )

    fun remainingLockoutMs(state: State, nowMs: Long): Long =
        (state.lockedUntilElapsedMs - nowMs).coerceAtLeast(0L)

    fun onFailure(state: State, nowMs: Long): State {
        val nextFailures = state.failedAttempts + 1
        return if (nextFailures >= maxFreeAttempts) {
            val tierIndex = (nextFailures - maxFreeAttempts).coerceAtMost(lockoutScheduleMs.lastIndex)
            State(
                failedAttempts = nextFailures,
                lockedUntilElapsedMs = nowMs + lockoutScheduleMs[tierIndex]
            )
        } else {
            State(failedAttempts = nextFailures, lockedUntilElapsedMs = 0L)
        }
    }

    fun onSuccess(): State = State(failedAttempts = 0, lockedUntilElapsedMs = 0L)
}

/**
 * Pure JVM multi-tap gate (e.g., 7 taps within 4 seconds) for hidden admin/super-admin entries.
 */
class TapSequenceGate(
    private val requiredTaps: Int = 7,
    private val windowMs: Long = 4_000L
) {
    private var tapCount = 0
    private var windowStartMs = 0L

    fun registerTap(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (tapCount == 0 || nowMs - windowStartMs > windowMs) {
            windowStartMs = nowMs
            tapCount = 1
        } else {
            tapCount++
        }
        if (tapCount >= requiredTaps) {
            tapCount = 0
            windowStartMs = 0L
            return true
        }
        return false
    }
}

sealed interface AdminAuthResult {
    data object Success : AdminAuthResult
    data class LockedOut(val remainingSeconds: Long) : AdminAuthResult
    data class Invalid(val failedAttempts: Int, val lockoutSeconds: Long) : AdminAuthResult
    data object NotConfigured : AdminAuthResult
    data object StorageLocked : AdminAuthResult
}

/**
 * Manages administrator PIN credentials wrapped with an Android Keystore AES-256-GCM key.
 * - Zero hardcoded default PIN.
 * - Zero plaintext PIN storage.
 * - Never writes PINs or secrets to logs or diagnostics.
 */
class KioskAdminManager(private val context: Context) {

    private val rateLimiter = PinRateLimiter()
    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private data class CredentialSlot(
        val pinBlobKey: String,
        val recoveryBlobKey: String,
        val failedAttemptsKey: String,
        val lockedUntilMsKey: String
    )

    private val adminSlot = CredentialSlot(
        pinBlobKey = KEY_PIN_BLOB,
        recoveryBlobKey = KEY_RECOVERY_BLOB,
        failedAttemptsKey = KEY_FAILED_ATTEMPTS,
        lockedUntilMsKey = KEY_LOCKED_UNTIL_MS
    )

    private val superAdminSlot = CredentialSlot(
        pinBlobKey = KEY_SUPER_PIN_BLOB,
        recoveryBlobKey = KEY_SUPER_RECOVERY_BLOB,
        failedAttemptsKey = KEY_SUPER_FAILED_ATTEMPTS,
        lockedUntilMsKey = KEY_SUPER_LOCKED_UNTIL_MS
    )

    fun isPinConfigured(): Boolean = isSlotConfigured(adminSlot)

    fun isSuperAdminPinConfigured(): Boolean = isSlotConfigured(superAdminSlot)

    private fun isSlotConfigured(slot: CredentialSlot): Boolean = runCatching {
        prefs.getString(slot.pinBlobKey, null) != null
    }.getOrDefault(false)

    /**
     * Configures the initial admin PIN and returns a one-time recovery code (displayed once to the admin).
     * Stored recovery code is PBKDF2-hashed and Keystore-wrapped, never stored in plaintext.
     */
    fun setupInitialPin(pin: String): Result<String> {
        if (isSlotConfigured(adminSlot)) {
            return Result.failure(IllegalStateException("Admin PIN is already configured. Use change or recovery flow."))
        }
        return writeCredentialsForSlot(adminSlot, pin)
    }

    fun setupSuperAdminPin(pin: String): Result<String> {
        if (isSlotConfigured(superAdminSlot)) {
            return Result.failure(IllegalStateException("Super Admin PIN is already configured. Use recovery flow to reset."))
        }
        return writeCredentialsForSlot(superAdminSlot, pin)
    }

    fun verifyPin(pin: String, nowMs: Long = System.currentTimeMillis()): AdminAuthResult =
        verifyPinForSlot(adminSlot, pin, nowMs)

    fun verifySuperAdminPin(pin: String, nowMs: Long = System.currentTimeMillis()): AdminAuthResult =
        verifyPinForSlot(superAdminSlot, pin, nowMs)

    private fun verifyPinForSlot(slot: CredentialSlot, pin: String, nowMs: Long): AdminAuthResult {
        val encryptedBlob = runCatching { prefs.getString(slot.pinBlobKey, null) }
            .getOrElse { return AdminAuthResult.StorageLocked }
            ?: return AdminAuthResult.NotConfigured

        val limiterState = readLimiterState(slot)
        val remainingMs = rateLimiter.remainingLockoutMs(limiterState, nowMs)
        if (remainingMs > 0L) {
            return AdminAuthResult.LockedOut(remainingSeconds = (remainingMs + 999L) / 1_000L)
        }

        val record = decryptRecord(encryptedBlob) ?: return AdminAuthResult.Invalid(
            failedAttempts = limiterState.failedAttempts + 1,
            lockoutSeconds = 0L
        )
        return if (PinHasher.verifySecret(pin, record)) {
            writeLimiterState(slot, rateLimiter.onSuccess())
            AdminAuthResult.Success
        } else {
            val updated = rateLimiter.onFailure(limiterState, nowMs)
            writeLimiterState(slot, updated)
            val lockSec = (rateLimiter.remainingLockoutMs(updated, nowMs) + 999L) / 1_000L
            AdminAuthResult.Invalid(failedAttempts = updated.failedAttempts, lockoutSeconds = lockSec)
        }
    }

    fun changePin(currentPin: String, newPin: String): Result<String> {
        when (val auth = verifyPin(currentPin)) {
            AdminAuthResult.Success -> Unit
            is AdminAuthResult.LockedOut -> return Result.failure(IllegalStateException("Locked out for ${auth.remainingSeconds}s."))
            else -> return Result.failure(IllegalArgumentException("Current PIN is incorrect."))
        }
        return writeCredentialsForSlot(adminSlot, newPin)
    }

    fun resetPinWithRecoveryCode(recoveryCode: String, newPin: String): Result<String> =
        resetSlotWithRecoveryCode(adminSlot, recoveryCode, newPin)

    fun resetSuperAdminPinWithRecoveryCode(recoveryCode: String, newPin: String): Result<String> =
        resetSlotWithRecoveryCode(superAdminSlot, recoveryCode, newPin)

    private fun resetSlotWithRecoveryCode(slot: CredentialSlot, recoveryCode: String, newPin: String): Result<String> {
        val normalized = recoveryCode.trim().uppercase()
        val encryptedRecovery = runCatching { prefs.getString(slot.recoveryBlobKey, null) }.getOrNull()
            ?: return Result.failure(IllegalStateException("No recovery code is stored."))

        val limiterState = readLimiterState(slot)
        val nowMs = System.currentTimeMillis()
        val remainingMs = rateLimiter.remainingLockoutMs(limiterState, nowMs)
        if (remainingMs > 0L) {
            return Result.failure(IllegalStateException("Locked out for ${(remainingMs + 999L) / 1_000L}s."))
        }

        val recoveryRecord = decryptRecord(encryptedRecovery)
            ?: return Result.failure(IllegalStateException("Recovery credential unreadable."))
        if (!PinHasher.verifySecret(normalized, recoveryRecord)) {
            writeLimiterState(slot, rateLimiter.onFailure(limiterState, nowMs))
            return Result.failure(IllegalArgumentException("Invalid recovery code."))
        }
        return writeCredentialsForSlot(slot, newPin)
    }

    fun getLockoutRemainingSeconds(nowMs: Long = System.currentTimeMillis()): Long =
        getSlotLockoutRemainingSeconds(adminSlot, nowMs)

    fun getSuperAdminLockoutRemainingSeconds(nowMs: Long = System.currentTimeMillis()): Long =
        getSlotLockoutRemainingSeconds(superAdminSlot, nowMs)

    private fun getSlotLockoutRemainingSeconds(slot: CredentialSlot, nowMs: Long): Long {
        val ms = runCatching {
            rateLimiter.remainingLockoutMs(readLimiterState(slot), nowMs)
        }.getOrDefault(0L)
        return (ms + 999L) / 1_000L
    }

    private fun writeCredentialsForSlot(slot: CredentialSlot, pin: String): Result<String> {
        PinHasher.validatePinFormat(pin).onFailure { return Result.failure(it) }
        return runCatching {
            val pinRecord = PinHasher.hashSecret(pin)
            val recoveryCode = PinHasher.generateRecoveryCode()
            val recoveryRecord = PinHasher.hashSecret(recoveryCode)

            val encPin = encryptRecord(pinRecord)
            val encRecovery = encryptRecord(recoveryRecord)

            prefs.edit()
                .putString(slot.pinBlobKey, encPin)
                .putString(slot.recoveryBlobKey, encRecovery)
                .putInt(slot.failedAttemptsKey, 0)
                .putLong(slot.lockedUntilMsKey, 0L)
                .apply()
            recoveryCode
        }
    }

    private fun readLimiterState(slot: CredentialSlot): PinRateLimiter.State = PinRateLimiter.State(
        failedAttempts = prefs.getInt(slot.failedAttemptsKey, 0),
        lockedUntilElapsedMs = prefs.getLong(slot.lockedUntilMsKey, 0L)
    )

    private fun writeLimiterState(slot: CredentialSlot, state: PinRateLimiter.State) {
        prefs.edit()
            .putInt(slot.failedAttemptsKey, state.failedAttempts)
            .putLong(slot.lockedUntilMsKey, state.lockedUntilElapsedMs)
            .apply()
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encryptRecord(record: PinHasher.HashRecord): String {
        val plain = "${record.iterations}:${record.saltBase64}:${record.hashBase64}".toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain)
        val ivB64 = android.util.Base64.encodeToString(iv, android.util.Base64.NO_WRAP)
        val ctB64 = android.util.Base64.encodeToString(ciphertext, android.util.Base64.NO_WRAP)
        return "$ivB64:$ctB64"
    }

    private fun decryptRecord(blob: String): PinHasher.HashRecord? = runCatching {
        val parts = blob.split(":", limit = 2)
        if (parts.size != 2) return@runCatching null
        val iv = android.util.Base64.decode(parts[0], android.util.Base64.NO_WRAP)
        val ct = android.util.Base64.decode(parts[1], android.util.Base64.NO_WRAP)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
        val plain = String(cipher.doFinal(ct), Charsets.UTF_8)
        val fields = plain.split(":", limit = 3)
        if (fields.size != 3) return@runCatching null
        PinHasher.HashRecord(
            iterations = fields[0].toInt(),
            saltBase64 = fields[1],
            hashBase64 = fields[2]
        )
    }.getOrNull()

    companion object {
        private const val PREFS_NAME = "kiosk_admin_auth_ce"
        private const val KEY_PIN_BLOB = "pin_record_enc"
        private const val KEY_RECOVERY_BLOB = "recovery_record_enc"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_LOCKED_UNTIL_MS = "locked_until_ms"
        private const val KEY_SUPER_PIN_BLOB = "super_pin_record_enc"
        private const val KEY_SUPER_RECOVERY_BLOB = "super_recovery_record_enc"
        private const val KEY_SUPER_FAILED_ATTEMPTS = "super_failed_attempts"
        private const val KEY_SUPER_LOCKED_UNTIL_MS = "super_locked_until_ms"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "sunbo_kiosk_admin_master_key"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
