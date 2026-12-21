package com.personalai.primary.kiosk

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Per-process cryptographic nonce validating internal [com.personalai.primary.MainActivity.EXTRA_ARM_SOVEREIGN_MIC]
 * intents so untrusted external callers cannot trigger microphone capture on the exported Activity.
 */
object InternalArmMicToken {
    private val token: String by lazy {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun currentToken(): String = token

    fun verify(candidate: String?): Boolean {
        if (candidate.isNullOrBlank()) return false
        return MessageDigest.isEqual(
            token.toByteArray(Charsets.UTF_8),
            candidate.toByteArray(Charsets.UTF_8)
        )
    }
}
