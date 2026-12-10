package com.personalai.primary.speaker

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

interface VoiceprintCipher {
    fun encrypt(plaintext: ByteArray, aad: ByteArray): String
    fun decrypt(encoded: String, aad: ByteArray): ByteArray
}

object VoiceprintCodec {
    fun floatsToBytes(vector: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vector) buf.putFloat(v)
        return buf.array()
    }

    fun bytesToFloats(bytes: ByteArray): FloatArray {
        require(bytes.size % 4 == 0) { "Corrupt float embedding byte length: ${bytes.size}" }
        val count = bytes.size / 4
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(count) { buf.float }
    }

    fun l2Normalize(vector: FloatArray): FloatArray {
        if (vector.isEmpty()) return vector
        var sumSq = 0.0
        for (v in vector) {
            sumSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(sumSq)
        if (norm <= 1e-12) return vector.copyOf()
        return FloatArray(vector.size) { i -> (vector[i] / norm).toFloat() }
    }

    fun averageAndNormalize(vectors: List<FloatArray>): FloatArray {
        require(vectors.isNotEmpty()) { "Cannot average empty speaker embedding list." }
        val dim = vectors.first().size
        require(dim > 0) { "Speaker embedding dimension must be > 0." }
        val acc = DoubleArray(dim)
        var valid = 0
        for (vec in vectors) {
            if (vec.size != dim) continue
            val norm = l2Normalize(vec)
            for (i in 0 until dim) {
                acc[i] += norm[i].toDouble()
            }
            valid++
        }
        require(valid > 0) { "No consistent speaker embedding vectors of dimension $dim." }
        val mean = FloatArray(dim) { i -> (acc[i] / valid).toFloat() }
        return l2Normalize(mean)
    }
}

class AndroidKeystoreVoiceprintCipher @Inject constructor() : VoiceprintCipher {

    override fun encrypt(plaintext: ByteArray, aad: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            updateAAD(aad)
        }
        val iv = cipher.iv
        val ct = cipher.doFinal(plaintext)
        val wire = ByteBuffer.allocate(4 + iv.size + ct.size).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(iv.size)
            put(iv)
            put(ct)
        }.array()
        return Base64.encodeToString(wire, Base64.NO_WRAP)
    }

    override fun decrypt(encoded: String, aad: ByteArray): ByteArray {
        val wire = Base64.decode(encoded, Base64.NO_WRAP)
        val buf = ByteBuffer.wrap(wire).order(ByteOrder.BIG_ENDIAN)
        val ivLen = buf.int
        require(ivLen in 8..32) { "Invalid biometric IV length: $ivLen" }
        val iv = ByteArray(ivLen).also(buf::get)
        val ct = ByteArray(buf.remaining()).also(buf::get)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            updateAAD(aad)
        }
        return cipher.doFinal(ct)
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
            .setRandomizedEncryptionRequired(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "personal_ai_voiceprint_kek_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

@Singleton
class VoiceprintCryptoVault(
    private val cipher: VoiceprintCipher
) {
    @Inject
    constructor() : this(AndroidKeystoreVoiceprintCipher())

    fun encryptEmbedding(profileId: String, personId: String, embedding: FloatArray): String {
        val normalized = VoiceprintCodec.l2Normalize(embedding)
        val raw = VoiceprintCodec.floatsToBytes(normalized)
        return try {
            cipher.encrypt(raw, buildAad(profileId, personId))
        } finally {
            raw.fill(0)
        }
    }

    fun decryptEmbedding(profileId: String, personId: String, encoded: String): FloatArray {
        val raw = cipher.decrypt(encoded, buildAad(profileId, personId))
        return try {
            VoiceprintCodec.bytesToFloats(raw)
        } finally {
            raw.fill(0)
        }
    }

    private fun buildAad(profileId: String, personId: String): ByteArray =
        "sunbo_voiceprint_v1|$profileId|$personId".toByteArray(Charsets.UTF_8)
}
