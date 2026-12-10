package com.personalai.primary.security

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure JVM password-based authenticated encryption (PBKDF2-HMAC-SHA256 + GZIP + AES-256-GCM)
 * for portable offline Sunbo encrypted vault backups (`.sunbo.enc`).
 */
object VaultBackupCrypto {

    private val MAGIC = "SUNBO_BKP_V1".toByteArray(Charsets.US_ASCII) // 12 bytes
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val DEFAULT_ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val MIN_PASSPHRASE_LENGTH = 6

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun encrypt(plainUtf8: ByteArray, passphrase: String): ByteArray {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "Backup passphrase must be at least $MIN_PASSPHRASE_LENGTH characters."
        }
        val compressed = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { gz -> gz.write(plainUtf8) }
            bos.toByteArray()
        }

        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(rng::nextBytes)
        val iv = ByteArray(IV_BYTES).also(rng::nextBytes)
        val iterations = DEFAULT_ITERATIONS
        val key = deriveAesKey(passphrase, salt, iterations)

        val aad = buildHeaderAad(salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            updateAAD(aad)
        }
        val ciphertext = cipher.doFinal(compressed)

        return ByteArrayOutputStream().use { bos ->
            DataOutputStream(bos).use { dos ->
                dos.write(MAGIC)
                dos.write(salt)
                dos.writeInt(iterations)
                dos.write(iv)
                dos.writeInt(ciphertext.size)
                dos.write(ciphertext)
            }
            bos.toByteArray()
        }
    }

    fun decrypt(encryptedBytes: ByteArray, passphrase: String): ByteArray {
        require(passphrase.isNotEmpty()) { "Backup passphrase is required." }
        DataInputStream(ByteArrayInputStream(encryptedBytes)).use { dis ->
            val magic = ByteArray(MAGIC.size)
            dis.readFully(magic)
            require(magic.contentEquals(MAGIC)) { "Unsupported or corrupted backup file header." }

            val salt = ByteArray(SALT_BYTES).also(dis::readFully)
            val iterations = dis.readInt()
            require(iterations in 10_000..2_000_000) { "Invalid key derivation parameters." }
            val iv = ByteArray(IV_BYTES).also(dis::readFully)
            val ctLen = dis.readInt()
            require(ctLen in 16..64_000_000) { "Corrupted backup payload length." }
            val ciphertext = ByteArray(ctLen).also(dis::readFully)

            val key = deriveAesKey(passphrase, salt, iterations)
            val aad = buildHeaderAad(salt, iterations)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                updateAAD(aad)
            }
            val compressed = try {
                cipher.doFinal(ciphertext)
            } catch (t: Throwable) {
                throw IllegalArgumentException("Incorrect backup passphrase or tampered backup file.", t)
            }

            return GZIPInputStream(ByteArrayInputStream(compressed)).use { gz ->
                gz.readBytes()
            }
        }
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        val raw = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return SecretKeySpec(raw, "AES")
    }

    private fun buildHeaderAad(salt: ByteArray, iterations: Int): ByteArray {
        return ByteArrayOutputStream().use { bos ->
            DataOutputStream(bos).use { dos ->
                dos.write(MAGIC)
                dos.write(salt)
                dos.writeInt(iterations)
            }
            bos.toByteArray()
        }
    }
}
