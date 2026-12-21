package com.personalai.primary.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stores the cached AI productivity brief in an Android Keystore AES-256-GCM encrypted file
 * instead of unencrypted Preferences DataStore.
 */
@Singleton
class EncryptedBriefStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val briefFile: File
        get() = File(context.filesDir, FILE_NAME)

    fun write(brief: String?) {
        val file = briefFile
        if (brief.isNullOrBlank()) {
            if (file.exists()) {
                PrimaryEncryptedAudioStorage.secureShredFile(file)
            }
            return
        }
        runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(brief.trim().toByteArray(Charsets.UTF_8))
            val out = ByteArrayOutputStream(1 + iv.size + ciphertext.size)
            out.write(iv.size)
            out.write(iv)
            out.write(ciphertext)
            file.writeBytes(out.toByteArray())
        }
    }

    fun read(): String? {
        val file = briefFile
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val raw = file.readBytes()
            if (raw.size < 2) return@runCatching null
            val ivLen = raw[0].toInt() and 0xFF
            if (ivLen <= 0 || raw.size <= 1 + ivLen) return@runCatching null
            val iv = raw.copyOfRange(1, 1 + ivLen)
            val ct = raw.copyOfRange(1 + ivLen, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8).takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun getOrCreateKey(): SecretKey {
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

    companion object {
        private const val FILE_NAME = "secure_productivity_brief.enc"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "sunbo_cached_brief_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
