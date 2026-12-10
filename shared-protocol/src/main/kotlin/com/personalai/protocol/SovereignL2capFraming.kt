package com.personalai.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Authenticated, GZIP-compressed, AES-256-GCM encrypted L2CAP CoC bulk transfer framing for
 * Sovereign Vault delta sync bundles and on-demand single-clip audio playback fetches.
 */
object SovereignL2capFraming {
    const val REQ_END: Byte = 0
    const val REQ_VAULT_DELTA: Byte = 1
    const val REQ_AUDIO_CLIP: Byte = 2
    const val REQ_VAULT_DELTA_AUTH: Byte = 11
    const val REQ_AUDIO_CLIP_AUTH: Byte = 12
    const val REQ_PUSH_AUDIO_AUTH: Byte = 13

    const val STATUS_OK: Byte = 0
    const val STATUS_NOT_FOUND: Byte = 1
    const val STATUS_ERROR: Byte = 2
    const val STATUS_UNAUTHORIZED: Byte = 3
    const val STATUS_ALREADY_COMMITTED: Byte = 4
    const val STATUS_CHECKSUM_MISMATCH: Byte = 5

    private const val CHUNK_SIZE = 16_384
    private const val IV_SIZE = 12
    private const val MAC_SIZE = 32
    private const val SHA256_HEX_SIZE = 64
    private const val GCM_TAG_BITS = 128
    private const val ALGORITHM = "AES/GCM/NoPadding"
    private const val MAX_DECOMPRESSED_BYTES = 16 * 1024 * 1024 // 16 MiB zip-bomb safety ceiling
    private val secureRandom = SecureRandom()

    sealed interface Request {
        data class VaultDelta(
            val sinceRevision: Long,
            val sinceTimestampMs: Long,
            val resumeOffsetBytes: Long = 0L,
            val authenticated: Boolean = false
        ) : Request
        data class AudioClip(
            val segmentId: String,
            val resumeOffsetBytes: Long,
            val authenticated: Boolean = false
        ) : Request
        data class PushAudioSegment(
            val sessionId: String,
            val segmentId: String,
            val resumeOffsetBytes: Long,
            val totalBytes: Long,
            val sha256Hex: String,
            val authenticated: Boolean = true
        ) : Request
    }

    fun computeDeltaRequestMac(
        sinceRevision: Long,
        sinceTimestampMs: Long,
        resumeOffsetBytes: Long,
        sessionHmacKey: ByteArray,
        sessionContext: ByteArray
    ): ByteArray {
        val prefix = "L2CAP-DELTA-V2|".toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream(prefix.size + 24 + sessionContext.size)
        val dos = DataOutputStream(out)
        dos.write(prefix)
        dos.writeLong(sinceRevision.coerceAtLeast(0L))
        dos.writeLong(sinceTimestampMs.coerceAtLeast(0L))
        dos.writeLong(resumeOffsetBytes.coerceAtLeast(0L))
        dos.write(sessionContext)
        dos.flush()
        return ProtocolCrypto.hmacSha256(sessionHmacKey, out.toByteArray())
    }

    fun computeAudioRequestMac(
        segmentId: String,
        resumeOffsetBytes: Long,
        sessionHmacKey: ByteArray,
        sessionContext: ByteArray
    ): ByteArray {
        val prefix = "L2CAP-AUDIO-V2|".toByteArray(Charsets.UTF_8)
        val idBytes = segmentId.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream(prefix.size + 2 + idBytes.size + 8 + sessionContext.size)
        val dos = DataOutputStream(out)
        dos.write(prefix)
        dos.writeShort(idBytes.size)
        dos.write(idBytes)
        dos.writeLong(resumeOffsetBytes.coerceAtLeast(0L))
        dos.write(sessionContext)
        dos.flush()
        return ProtocolCrypto.hmacSha256(sessionHmacKey, out.toByteArray())
    }

    fun computePushAudioRequestMac(
        sessionId: String,
        segmentId: String,
        resumeOffsetBytes: Long,
        totalBytes: Long,
        sha256Hex: String,
        sessionHmacKey: ByteArray,
        sessionContext: ByteArray
    ): ByteArray {
        val prefix = "L2CAP-PUSH-AUDIO-V2|".toByteArray(Charsets.UTF_8)
        val sessBytes = sessionId.toByteArray(Charsets.UTF_8)
        val segBytes = segmentId.toByteArray(Charsets.UTF_8)
        val cleanSha = sha256Hex.trim().lowercase()
        require(cleanSha.length == SHA256_HEX_SIZE) { "Invalid sha256Hex length: ${cleanSha.length}" }
        val shaBytes = cleanSha.toByteArray(Charsets.US_ASCII)
        val out = ByteArrayOutputStream(prefix.size + 4 + sessBytes.size + segBytes.size + 16 + SHA256_HEX_SIZE + sessionContext.size)
        val dos = DataOutputStream(out)
        dos.write(prefix)
        dos.writeShort(sessBytes.size)
        dos.write(sessBytes)
        dos.writeShort(segBytes.size)
        dos.write(segBytes)
        dos.writeLong(resumeOffsetBytes.coerceAtLeast(0L))
        dos.writeLong(totalBytes.coerceAtLeast(0L))
        dos.write(shaBytes)
        dos.write(sessionContext)
        dos.flush()
        return ProtocolCrypto.hmacSha256(sessionHmacKey, out.toByteArray())
    }

    fun writeAuthenticatedPushAudioRequest(
        out: OutputStream,
        sessionId: String,
        segmentId: String,
        resumeOffsetBytes: Long,
        totalBytes: Long,
        sha256Hex: String,
        sessionHmacKey: ByteArray,
        sessionContext: ByteArray
    ) {
        val sessBytes = sessionId.toByteArray(Charsets.UTF_8)
        val segBytes = segmentId.toByteArray(Charsets.UTF_8)
        require(sessBytes.size in 1..256) { "Invalid sessionId length: ${sessBytes.size}" }
        require(segBytes.size in 1..256) { "Invalid segmentId length: ${segBytes.size}" }
        val cleanSha = sha256Hex.trim().lowercase()
        require(cleanSha.length == SHA256_HEX_SIZE) { "Invalid sha256Hex length" }
        val safeResume = resumeOffsetBytes.coerceAtLeast(0L)
        val safeTotal = totalBytes.coerceIn(0L, MAX_DECOMPRESSED_BYTES.toLong())
        val mac = computePushAudioRequestMac(sessionId, segmentId, safeResume, safeTotal, cleanSha, sessionHmacKey, sessionContext)
        val dos = DataOutputStream(out)
        dos.writeByte(REQ_PUSH_AUDIO_AUTH.toInt())
        dos.writeShort(sessBytes.size)
        dos.write(sessBytes)
        dos.writeShort(segBytes.size)
        dos.write(segBytes)
        dos.writeLong(safeResume)
        dos.writeLong(safeTotal)
        dos.write(cleanSha.toByteArray(Charsets.US_ASCII))
        dos.write(mac)
        dos.flush()
    }

    fun writeStatusLong(out: OutputStream, status: Byte, value: Long) {
        val dos = DataOutputStream(out)
        dos.writeByte(status.toInt())
        dos.writeLong(value)
        dos.flush()
    }

    fun readStatusLong(input: InputStream): Pair<Byte, Long> {
        val dis = DataInputStream(input)
        return dis.readByte() to dis.readLong()
    }

    fun writeVaultDeltaRequest(out: OutputStream, sinceRevision: Long, sinceTimestampMs: Long) {
        val dos = DataOutputStream(out)
        dos.writeByte(REQ_VAULT_DELTA.toInt())
        dos.writeLong(sinceRevision.coerceAtLeast(0L))
        dos.writeLong(sinceTimestampMs.coerceAtLeast(0L))
        dos.flush()
    }

    fun writeAuthenticatedVaultDeltaRequest(
        out: OutputStream,
        sinceRevision: Long,
        sinceTimestampMs: Long,
        resumeOffsetBytes: Long = 0L,
        sessionHmacKey: ByteArray,
        sessionContext: ByteArray
    ) {
        val safeRev = sinceRevision.coerceAtLeast(0L)
        val safeTs = sinceTimestampMs.coerceAtLeast(0L)
        val safeOffset = resumeOffsetBytes.coerceAtLeast(0L)
        val mac = computeDeltaRequestMac(safeRev, safeTs, safeOffset, sessionHmacKey, sessionContext)
        val dos = DataOutputStream(out)
        dos.writeByte(REQ_VAULT_DELTA_AUTH.toInt())
        dos.writeLong(safeRev)
        dos.writeLong(safeTs)
        dos.writeLong(safeOffset)
        dos.write(mac)
        dos.flush()
    }

    fun writeAudioClipRequest(out: OutputStream, segmentId: String, resumeOffsetBytes: Long = 0L) {
        val dos = DataOutputStream(out)
        val idBytes = segmentId.toByteArray(Charsets.UTF_8)
        dos.writeByte(REQ_AUDIO_CLIP.toInt())
        dos.writeShort(idBytes.size)
        dos.write(idBytes)
        dos.writeLong(resumeOffsetBytes.coerceAtLeast(0L))
        dos.flush()
    }

    fun writeAuthenticatedAudioClipRequest(
        out: OutputStream,
        segmentId: String,
        resumeOffsetBytes: Long = 0L,
        sessionHmacKey: ByteArray,
        sessionContext: ByteArray
    ) {
        val idBytes = segmentId.toByteArray(Charsets.UTF_8)
        require(idBytes.size in 1..256) { "Invalid segmentId length: ${idBytes.size}" }
        val safeOffset = resumeOffsetBytes.coerceAtLeast(0L)
        val mac = computeAudioRequestMac(segmentId, safeOffset, sessionHmacKey, sessionContext)
        val dos = DataOutputStream(out)
        dos.writeByte(REQ_AUDIO_CLIP_AUTH.toInt())
        dos.writeShort(idBytes.size)
        dos.write(idBytes)
        dos.writeLong(safeOffset)
        dos.write(mac)
        dos.flush()
    }

    fun writeEndOfSession(out: OutputStream) {
        val dos = DataOutputStream(out)
        dos.writeByte(REQ_END.toInt())
        dos.flush()
    }

    fun readRequest(
        input: InputStream,
        sessionHmacKey: ByteArray? = null,
        sessionContext: ByteArray = ByteArray(0),
        requireAuth: Boolean = false
    ): Request? {
        val dis = DataInputStream(input)
        return when (val opcode = dis.readByte()) {
            REQ_END -> null
            REQ_VAULT_DELTA -> {
                if (requireAuth) throw GeneralSecurityException("Unauthenticated L2CAP delta request rejected")
                val sinceRev = dis.readLong().coerceAtLeast(0L)
                val sinceTs = dis.readLong().coerceAtLeast(0L)
                Request.VaultDelta(sinceRev, sinceTs, resumeOffsetBytes = 0L, authenticated = false)
            }
            REQ_AUDIO_CLIP -> {
                if (requireAuth) throw GeneralSecurityException("Unauthenticated L2CAP audio request rejected")
                val len = dis.readUnsignedShort()
                require(len in 1..256) { "Invalid segmentId length: $len" }
                val idBytes = ByteArray(len)
                dis.readFully(idBytes)
                val offset = dis.readLong().coerceAtLeast(0L)
                Request.AudioClip(String(idBytes, Charsets.UTF_8), offset, authenticated = false)
            }
            REQ_VAULT_DELTA_AUTH -> {
                val sinceRev = dis.readLong().coerceAtLeast(0L)
                val sinceTs = dis.readLong().coerceAtLeast(0L)
                val resumeOffset = dis.readLong().coerceAtLeast(0L)
                val providedMac = ByteArray(MAC_SIZE)
                dis.readFully(providedMac)
                val key = sessionHmacKey ?: throw GeneralSecurityException("Missing L2CAP session HMAC key")
                val expectedMac = computeDeltaRequestMac(sinceRev, sinceTs, resumeOffset, key, sessionContext)
                if (!ProtocolCrypto.constantTimeEquals(expectedMac, providedMac)) {
                    throw GeneralSecurityException("L2CAP delta request HMAC verification failed")
                }
                Request.VaultDelta(sinceRev, sinceTs, resumeOffsetBytes = resumeOffset, authenticated = true)
            }
            REQ_AUDIO_CLIP_AUTH -> {
                val len = dis.readUnsignedShort()
                require(len in 1..256) { "Invalid segmentId length: $len" }
                val idBytes = ByteArray(len)
                dis.readFully(idBytes)
                val segId = String(idBytes, Charsets.UTF_8)
                val offset = dis.readLong().coerceAtLeast(0L)
                val providedMac = ByteArray(MAC_SIZE)
                dis.readFully(providedMac)
                val key = sessionHmacKey ?: throw GeneralSecurityException("Missing L2CAP session HMAC key")
                val expectedMac = computeAudioRequestMac(segId, offset, key, sessionContext)
                if (!ProtocolCrypto.constantTimeEquals(expectedMac, providedMac)) {
                    throw GeneralSecurityException("L2CAP audio request HMAC verification failed")
                }
                Request.AudioClip(segId, offset, authenticated = true)
            }
            REQ_PUSH_AUDIO_AUTH -> {
                val sessLen = dis.readUnsignedShort()
                require(sessLen in 1..256) { "Invalid sessionId length: $sessLen" }
                val sessBytes = ByteArray(sessLen)
                dis.readFully(sessBytes)
                val segLen = dis.readUnsignedShort()
                require(segLen in 1..256) { "Invalid segmentId length: $segLen" }
                val segBytes = ByteArray(segLen)
                dis.readFully(segBytes)
                val resumeOffset = dis.readLong().coerceAtLeast(0L)
                val totalBytes = dis.readLong()
                if (totalBytes < 0 || totalBytes > MAX_DECOMPRESSED_BYTES) {
                    throw GeneralSecurityException("Invalid push audio totalBytes=$totalBytes")
                }
                val shaBytes = ByteArray(SHA256_HEX_SIZE)
                dis.readFully(shaBytes)
                val providedMac = ByteArray(MAC_SIZE)
                dis.readFully(providedMac)
                val key = sessionHmacKey ?: throw GeneralSecurityException("Missing L2CAP session HMAC key")
                val sessId = String(sessBytes, Charsets.UTF_8)
                val segId = String(segBytes, Charsets.UTF_8)
                val shaHex = String(shaBytes, Charsets.US_ASCII).lowercase()
                val expectedMac = computePushAudioRequestMac(
                    sessionId = sessId,
                    segmentId = segId,
                    resumeOffsetBytes = resumeOffset,
                    totalBytes = totalBytes,
                    sha256Hex = shaHex,
                    sessionHmacKey = key,
                    sessionContext = sessionContext
                )
                if (!ProtocolCrypto.constantTimeEquals(expectedMac, providedMac)) {
                    throw GeneralSecurityException("L2CAP push audio request HMAC verification failed")
                }
                Request.PushAudioSegment(
                    sessionId = sessId,
                    segmentId = segId,
                    resumeOffsetBytes = resumeOffset,
                    totalBytes = totalBytes,
                    sha256Hex = shaHex,
                    authenticated = true
                )
            }
            else -> throw IllegalArgumentException("Unknown Sovereign L2CAP request opcode: $opcode")
        }
    }

    fun verifyDeltaBundleSha256(plainJsonBytes: ByteArray, expectedSha256Hex: String): Boolean {
        val cleanExpected = expectedSha256Hex.trim().lowercase()
        if (cleanExpected.length != 64) return false
        val actual = ProtocolCrypto.sha256Hex(plainJsonBytes)
        return ProtocolCrypto.constantTimeEquals(
            actual.toByteArray(Charsets.UTF_8),
            cleanExpected.toByteArray(Charsets.UTF_8)
        )
    }

    fun writeErrorStatus(out: OutputStream, status: Byte) {
        val dos = DataOutputStream(out)
        dos.writeByte(status.toInt())
        dos.writeLong(0L)
        dos.flush()
    }

    fun streamEncryptedPayload(
        out: OutputStream,
        aadContext: String,
        payloadBytes: ByteArray,
        resumeOffsetBytes: Long = 0L,
        sessionEncryptionKey: ByteArray
    ) {
        val dos = DataOutputStream(out)
        val keySpec = SecretKeySpec(sessionEncryptionKey, "AES")
        val totalLen = payloadBytes.size.toLong()
        dos.writeByte(STATUS_OK.toInt())
        dos.writeLong(totalLen)

        var offset = resumeOffsetBytes.toInt().coerceIn(0, payloadBytes.size)
        while (offset < payloadBytes.size) {
            val plainLen = minOf(CHUNK_SIZE, payloadBytes.size - offset)
            val iv = ByteArray(IV_SIZE).also(secureRandom::nextBytes)
            val cipher = Cipher.getInstance(ALGORITHM).apply {
                init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_BITS, iv))
                updateAAD("$aadContext|$offset".toByteArray(Charsets.UTF_8))
            }
            val encrypted = cipher.doFinal(payloadBytes, offset, plainLen)
            dos.writeInt(plainLen)
            dos.write(iv)
            dos.writeInt(encrypted.size)
            dos.write(encrypted)
            offset += plainLen
        }
        dos.writeInt(0) // EOF marker
        dos.flush()
    }

    fun receiveEncryptedPayload(
        input: InputStream,
        aadContext: String,
        resumeOffsetBytes: Long = 0L,
        sessionEncryptionKey: ByteArray,
        onChunk: ((ByteArray) -> Unit)? = null,
        onProgress: ((receivedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): ByteArray {
        val dis = DataInputStream(input)
        val status = dis.readByte()
        val totalLen = dis.readLong()
        if (status != STATUS_OK) {
            throw IllegalStateException("Sovereign peer returned L2CAP error status=$status")
        }
        if (totalLen < 0 || totalLen > MAX_DECOMPRESSED_BYTES) {
            throw GeneralSecurityException("Invalid Sovereign L2CAP payload length=$totalLen")
        }
        val keySpec = SecretKeySpec(sessionEncryptionKey, "AES")
        val out = ByteArrayOutputStream(if (onChunk == null) totalLen.toInt().coerceAtMost(262_144) else 0)
        var currentOffset = resumeOffsetBytes
        while (true) {
            val plainLen = dis.readInt()
            if (plainLen == 0) break
            if (plainLen < 0 || plainLen > CHUNK_SIZE * 2) {
                throw GeneralSecurityException("Invalid Sovereign L2CAP chunk plainLen=$plainLen")
            }
            val iv = ByteArray(IV_SIZE)
            dis.readFully(iv)
            val cipherLen = dis.readInt()
            if (cipherLen <= 0 || cipherLen > plainLen + 64) {
                throw GeneralSecurityException("Invalid Sovereign L2CAP chunk cipherLen=$cipherLen")
            }
            val encrypted = ByteArray(cipherLen)
            dis.readFully(encrypted)

            val cipher = Cipher.getInstance(ALGORITHM).apply {
                init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_BITS, iv))
                updateAAD("$aadContext|$currentOffset".toByteArray(Charsets.UTF_8))
            }
            val plain = cipher.doFinal(encrypted)
            if (onChunk != null) {
                onChunk(plain)
            } else {
                out.write(plain)
            }
            currentOffset += plain.size
            onProgress?.invoke(currentOffset, totalLen)
        }
        return out.toByteArray()
    }

    fun gzipCompress(plain: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(plain) }
        return baos.toByteArray()
    }

    fun gzipDecompress(compressed: ByteArray, maxBytes: Int = MAX_DECOMPRESSED_BYTES): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(compressed)).use { gis ->
            val buf = ByteArray(8_192)
            var total = 0
            while (true) {
                val read = gis.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw GeneralSecurityException("Decompressed payload exceeds safety ceiling ($maxBytes bytes)")
                }
                out.write(buf, 0, read)
            }
        }
        return out.toByteArray()
    }
}
