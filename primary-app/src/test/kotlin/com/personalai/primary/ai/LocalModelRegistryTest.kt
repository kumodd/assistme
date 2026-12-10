package com.personalai.primary.ai

import com.personalai.primary.ai.models.LocalModelScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalModelRegistryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `scan discovers sideloaded single-file and directory models across primary and sideload roots`() {
        val primaryRoot = tempFolder.newFolder("internal_models")
        val sideloadRoot = tempFolder.newFolder("external_models")

        val llmDir = File(primaryRoot, "llm").apply { mkdirs() }
        val gemmaE2b = File(llmDir, "gemma-4-E2B-it.litertlm").apply {
            writeBytes(ByteArray(128) { 7 })
        }

        val asrMayaDir = File(File(sideloadRoot, "asr"), "maya-transcribe-qwen3-asr-0.6b").apply {
            mkdirs()
        }
        File(asrMayaDir, "model.int8.onnx").writeBytes(ByteArray(256) { 3 })

        val statuses = LocalModelScanner.scan(
            primaryModelsRoot = primaryRoot,
            sideloadModelsRoot = sideloadRoot
        )

        val e2bStatus = statuses.first { it.spec.id == "gemma-4-e2b" }
        assertTrue(e2bStatus.isPresent)
        assertEquals(128L, e2bStatus.sizeBytes)
        assertEquals(gemmaE2b.absolutePath, e2bStatus.resolvedFile?.absolutePath)

        val mayaStatus = statuses.first { it.spec.id == "maya_transcribe" }
        assertTrue(mayaStatus.isPresent)
        assertEquals(256L, mayaStatus.sizeBytes)

        // Shared Gemma 4 Native Audio virtual slot automatically turns ready when E2B/E4B exists
        val gemmaAudioStatus = statuses.first { it.spec.id == "gemma4_native_audio" }
        assertTrue(gemmaAudioStatus.isPresent)

        val missingQ8 = statuses.first { it.spec.id == "qwen3-1.7b" }
        assertFalse(missingQ8.isPresent)
        assertNull(missingQ8.resolvedFile)
    }

    @Test
    fun `computeSha256 verifies matching and mismatching checksums accurately`() {
        val primaryRoot = tempFolder.newFolder("sha_models")
        val embDir = File(primaryRoot, "embeddings").apply { mkdirs() }
        val target = File(embDir, "embeddinggemma-2-740m.litertlm").apply {
            writeText("sunbo-offline-embedding-test-payload", Charsets.UTF_8)
        }

        val actualSha = LocalModelScanner.computeSha256(target)
        assertEquals(64, actualSha.length)

        val verified = LocalModelScanner.scan(
            primaryModelsRoot = primaryRoot,
            sideloadModelsRoot = null,
            cachedSha256ById = mapOf("embeddinggemma-2-740m" to actualSha),
            expectedSha256ById = mapOf("embeddinggemma-2-740m" to actualSha)
        ).first { it.spec.id == "embeddinggemma-2-740m" }
        assertNotNull(verified.computedSha256)
        assertEquals(true, verified.sha256Verified)

        val mismatched = LocalModelScanner.scan(
            primaryModelsRoot = primaryRoot,
            sideloadModelsRoot = null,
            cachedSha256ById = mapOf("embeddinggemma-2-740m" to actualSha),
            expectedSha256ById = mapOf("embeddinggemma-2-740m" to "0".repeat(64))
        ).first { it.spec.id == "embeddinggemma-2-740m" }
        assertEquals(false, mismatched.sha256Verified)
    }

    @Test
    fun `scan ignores partial part files inside directory model slots`() {
        val primaryRoot = tempFolder.newFolder("part_models")
        val mayaDir = File(File(primaryRoot, "asr"), "maya-transcribe-qwen3-asr-0.6b").apply { mkdirs() }
        File(mayaDir, "archive.tar.bz2.part").writeBytes(ByteArray(1024) { 1 })

        val statuses = LocalModelScanner.scan(
            primaryModelsRoot = primaryRoot,
            sideloadModelsRoot = null
        )
        val mayaStatus = statuses.first { it.spec.id == "maya_transcribe" }
        assertFalse(mayaStatus.isPresent)
    }
}
