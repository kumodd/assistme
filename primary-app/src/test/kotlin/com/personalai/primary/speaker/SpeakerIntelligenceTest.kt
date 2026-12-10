package com.personalai.primary.speaker

import com.personalai.primary.ai.models.LocalModelScanner
import com.personalai.primary.ai.models.ModelCategory
import com.personalai.primary.audio.AudioRetentionManager
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.SpeakerMatchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

class SpeakerIntelligenceTest {

    @Test
    fun `single speaker vector above threshold with margin resolves to IDENTIFIED`() {
        val rahul = EnrolledSpeakerVector(
            profileId = "vp_rahul",
            personId = "p_rahul",
            displayName = "Rahul Sharma",
            isPrincipal = false,
            embedding = floatArrayOf(1f, 0f, 0f, 0f)
        )
        val priya = EnrolledSpeakerVector(
            profileId = "vp_priya",
            personId = "p_priya",
            displayName = "Priya Nair",
            isPrincipal = true,
            embedding = floatArrayOf(0f, 1f, 0f, 0f)
        )
        val probe = floatArrayOf(0.96f, 0.2f, 0f, 0f)
        val decision = SpeakerMatcher.matchEmbedding(
            embedding = probe,
            enrolled = listOf(rahul, priya),
            config = SpeakerMatchConfig(identifiedThreshold = 0.72f, suggestedThreshold = 0.58f, ambiguityMargin = 0.08f)
        )

        assertEquals(SpeakerMatchState.IDENTIFIED, decision.state)
        assertEquals("vp_rahul", decision.profileId)
        assertEquals("Rahul Sharma", decision.displayName)
        assertTrue(decision.confidence > 0.90f)
    }

    @Test
    fun `similar sounding voices within ambiguity margin force NEEDS_CONFIRMATION instead of false match`() {
        val voiceA = EnrolledSpeakerVector(
            profileId = "vp_a",
            personId = "p_a",
            displayName = "Brother A",
            isPrincipal = false,
            embedding = floatArrayOf(0.85f, 0.526f, 0f)
        )
        val voiceB = EnrolledSpeakerVector(
            profileId = "vp_b",
            personId = "p_b",
            displayName = "Brother B",
            isPrincipal = false,
            embedding = floatArrayOf(0.82f, 0.572f, 0f)
        )
        val probe = floatArrayOf(0.84f, 0.542f, 0f)
        val decision = SpeakerMatcher.matchEmbedding(
            embedding = probe,
            enrolled = listOf(voiceA, voiceB),
            config = SpeakerMatchConfig(identifiedThreshold = 0.72f, suggestedThreshold = 0.58f, ambiguityMargin = 0.08f)
        )

        assertEquals(SpeakerMatchState.NEEDS_CONFIRMATION, decision.state)
        assertTrue(decision.confidence >= 0.95f)
    }

    @Test
    fun `unknown speaker below suggested threshold never forces a profile identity`() {
        val principal = EnrolledSpeakerVector(
            profileId = "vp_me",
            personId = "p_me",
            displayName = "Principal",
            isPrincipal = true,
            embedding = floatArrayOf(1f, 0f, 0f, 0f)
        )
        val unknownProbe = floatArrayOf(0.1f, 0.95f, 0.2f, 0.1f)
        val decision = SpeakerMatcher.matchEmbedding(
            embedding = unknownProbe,
            enrolled = listOf(principal),
            config = SpeakerMatchConfig(identifiedThreshold = 0.72f, suggestedThreshold = 0.58f)
        )

        assertEquals(SpeakerMatchState.UNKNOWN, decision.state)
        assertNull(decision.profileId)
        assertNull(decision.displayName)
    }

    @Test
    fun `multi-speaker alignment preserves stable cluster IDs and detects overlapping speech`() {
        val raw = listOf(
            DiarizedSegment(startSec = 0.0f, endSec = 2.4f, speakerIndex = 7),
            DiarizedSegment(startSec = 2.0f, endSec = 4.5f, speakerIndex = 3),
            DiarizedSegment(startSec = 5.0f, endSec = 7.2f, speakerIndex = 7)
        )
        val slices = listOf(
            SegmentTimelineSlice(
                segmentId = "seg_1",
                transcriptId = "tr_1",
                transcriptText = "We should close the term sheet today agreed on Tuesday",
                concatStartSec = 0.0f,
                concatEndSec = 4.6f,
                epochStartMs = 1_000_000L,
                epochEndMs = 1_004_600L
            ),
            SegmentTimelineSlice(
                segmentId = "seg_2",
                transcriptId = "tr_2",
                transcriptText = "Let us send the signed memo tonight",
                concatStartSec = 4.6f,
                concatEndSec = 7.5f,
                epochStartMs = 1_005_000L,
                epochEndMs = 1_007_900L
            )
        )
        val matches = mapOf(
            7 to SpeakerMatchDecision(SpeakerMatchState.IDENTIFIED, "vp_me", "Principal", 0.91f),
            3 to SpeakerMatchDecision(SpeakerMatchState.UNKNOWN, null, null, 0.35f)
        )

        val turns = SpeakerTurnAligner.alignToTranscripts(
            sessionId = "sess_1",
            sessionStartMs = 1_000_000L,
            slices = slices,
            diarized = raw,
            clusterMatches = matches,
            nowMs = 1_008_000L
        )

        assertEquals(3, turns.size)
        assertEquals("Speaker 1", turns[0].clusterSpeakerId)
        assertEquals("Principal", turns[0].matchedDisplayName)
        assertTrue(turns[0].isOverlappingSpeech)

        assertEquals("Speaker 2", turns[1].clusterSpeakerId)
        assertNull(turns[1].matchedDisplayName)
        assertTrue(turns[1].isOverlappingSpeech)

        assertEquals("Speaker 1", turns[2].clusterSpeakerId)
        assertEquals("Principal", turns[2].matchedDisplayName)
        assertFalse(turns[2].isOverlappingSpeech)
    }

    @Test
    fun `voiceprint vault encrypts normalizes averages and enforces AAD`() {
        val vault = VoiceprintCryptoVault(InMemoryTestAesGcmCipher())
        val centroid = VoiceprintCodec.averageAndNormalize(
            listOf(
                floatArrayOf(2f, 0f, 0f),
                floatArrayOf(0f, 2f, 0f)
            )
        )
        val expectedCos = 1f
        assertEquals(expectedCos, SpeakerMatcher.cosineSimilarity(centroid, floatArrayOf(1f, 1f, 0f)), 0.001f)

        val enc = vault.encryptEmbedding("vp_1", "person_1", centroid)
        val dec = vault.decryptEmbedding("vp_1", "person_1", enc)
        assertEquals(centroid.size, dec.size)
        assertEquals(centroid[0], dec[0], 0.0001f)
        assertEquals(centroid[1], dec[1], 0.0001f)

        assertThrows(Exception::class.java) {
            vault.decryptEmbedding("vp_1", "person_tampered", enc)
        }
    }

    @Test
    fun `meeting audio preservation blocks auto shred even after transcription completion`() {
        assertFalse(
            AudioRetentionManager.shouldAllowAutoShred(
                asrStatus = AsrProcessingStatus.COMPLETED,
                audioDeleted = false,
                sessionPreserveAudio = true
            )
        )
        assertTrue(
            AudioRetentionManager.shouldAllowAutoShred(
                asrStatus = AsrProcessingStatus.COMPLETED,
                audioDeleted = false,
                sessionPreserveAudio = false
            )
        )
    }

    @Test
    fun `speaker diarization and voiceprint models are registered with HTTPS URLs`() {
        val speakerSpecs = LocalModelScanner.CATALOG.filter { it.category == ModelCategory.SPEAKER }
        val ids = speakerSpecs.map { it.id }.toSet()
        assertTrue("pyannote-segmentation-3-0" in ids)
        assertTrue("speaker-embed-campplus-en" in ids)
        speakerSpecs.forEach { spec ->
            assertTrue(spec.downloadFiles.isNotEmpty())
            assertTrue(spec.downloadFiles.all { it.url.startsWith("https://") })
        }
    }

    private class InMemoryTestAesGcmCipher : VoiceprintCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        private val rng = SecureRandom()

        override fun encrypt(plaintext: ByteArray, aad: ByteArray): String {
            val iv = ByteArray(12).also(rng::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
                updateAAD(aad)
            }
            val ct = cipher.doFinal(plaintext)
            val wire = ByteBuffer.allocate(4 + iv.size + ct.size).apply {
                putInt(iv.size)
                put(iv)
                put(ct)
            }.array()
            return Base64.getEncoder().encodeToString(wire)
        }

        override fun decrypt(encoded: String, aad: ByteArray): ByteArray {
            val wire = Base64.getDecoder().decode(encoded)
            val buf = ByteBuffer.wrap(wire)
            val iv = ByteArray(buf.int).also(buf::get)
            val ct = ByteArray(buf.remaining()).also(buf::get)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                updateAAD(aad)
            }
            return cipher.doFinal(ct)
        }
    }
}
