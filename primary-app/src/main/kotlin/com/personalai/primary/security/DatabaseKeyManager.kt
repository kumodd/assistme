package com.personalai.primary.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Generates and protects a 256-bit random database passphrase wrapped with an
 * Android Keystore hardware/OS-backed AES-256-GCM Key Encryption Key.
 */
@Singleton
class DatabaseKeyManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "personal_ai_db_kek_v1"
        private const val KEY_FILE = "primary_db_key_v1.enc"
        private const val ALGORITHM = "AES/GCM/NoPadding"
    }

    private val lock = Any()
    private val keyFile: File get() = File(context.filesDir, KEY_FILE)

    @Volatile
    private var cachedPassphraseHex: String? = null

    fun getOrCreateDbPassphraseHex(): String = synchronized(lock) {
        cachedPassphraseHex?.let { return it }

        val existingBytes = loadRawKeyBytes()
        val rawKey = if (existingBytes != null && existingBytes.size == 32) {
            existingBytes
        } else {
            ByteArray(32).also { SecureRandom().nextBytes(it) }.also { generated ->
                saveRawKeyBytes(generated)
            }
        }
        val hex = rawKey.joinToString("") { "%02x".format(it) }
        rawKey.fill(0)
        cachedPassphraseHex = hex
        hex
    }

    fun getOrCreateDbPassphraseBytes(): ByteArray {
        return getOrCreateDbPassphraseHex().toByteArray(Charsets.UTF_8)
    }

    private fun getOrCreateKek(): SecretKey {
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
            .setRandomizedEncryptionRequired(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun saveRawKeyBytes(rawKey: ByteArray) {
        val cipher = Cipher.getInstance(ALGORITHM).apply {
            init(Cipher.ENCRYPT_MODE, getOrCreateKek())
        }
        val iv = cipher.iv
        val ct = cipher.doFinal(rawKey)
        val tmp = File(context.filesDir, "$KEY_FILE.tmp")
        FileOutputStream(tmp).use { fos ->
            val dos = DataOutputStream(fos)
            dos.writeInt(iv.size)
            dos.write(iv)
            dos.writeInt(ct.size)
            dos.write(ct)
            dos.flush()
            runCatching { fos.fd.sync() }
        }
        if (keyFile.exists()) keyFile.delete()
        check(tmp.renameTo(keyFile)) { "Failed persisting Keystore-wrapped DB key" }
    }

    private fun loadRawKeyBytes(): ByteArray? {
        if (!keyFile.exists()) return null
        return runCatching {
            DataInputStream(FileInputStream(keyFile)).use { dis ->
                val iv = ByteArray(dis.readInt()).also(dis::readFully)
                val ct = ByteArray(dis.readInt()).also(dis::readFully)
                val cipher = Cipher.getInstance(ALGORITHM).apply {
                    init(Cipher.DECRYPT_MODE, getOrCreateKek(), GCMParameterSpec(128, iv))
                }
                cipher.doFinal(ct)
            }
        }.getOrNull()
    }
}
