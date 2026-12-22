package com.personalai.primary.ai

import com.personalai.primary.ai.models.LocalModelScanner
import com.personalai.primary.ai.models.ModelCategory
import com.personalai.primary.ai.models.ModelDownloadUtils
import com.personalai.primary.ai.models.RecommendedPackResolver
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

class ModelDownloadManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `validateHttpsUrl accepts public HTTPS URLs and rejects HTTP or loopback hosts`() {
        assertTrue(ModelDownloadUtils.validateHttpsUrl("https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm").isSuccess)
        assertTrue(ModelDownloadUtils.validateHttpsUrl("http://127.0.0.1:8765/model.bin").isFailure)
        assertTrue(ModelDownloadUtils.validateHttpsUrl("https://127.0.0.1/model.bin").isFailure)
        assertTrue(ModelDownloadUtils.validateHttpsUrl("https://localhost/model.bin").isFailure)
        assertTrue(ModelDownloadUtils.validateHttpsUrl("http://example.com/model.bin").isFailure)
        assertTrue(ModelDownloadUtils.validateHttpsUrl("").isFailure)
    }

    @Test
    fun `shouldAttachHfAuth attaches Bearer token strictly on huggingface domains`() {
        assertTrue(ModelDownloadUtils.shouldAttachHfAuth("huggingface.co"))
        assertTrue(ModelDownloadUtils.shouldAttachHfAuth("cdn-lfs.huggingface.co"))
        assertFalse(ModelDownloadUtils.shouldAttachHfAuth("cas-bridge.xethub.hf.co"))
        assertFalse(ModelDownloadUtils.shouldAttachHfAuth("github.com"))
        assertFalse(ModelDownloadUtils.shouldAttachHfAuth(null))
    }

    @Test
    fun `all non-virtual catalog slots configure verified HTTPS download URLs`() {
        val nonVirtual = LocalModelScanner.CATALOG.filterNot { it.isVirtualSharedLlm }
        assertTrue(nonVirtual.isNotEmpty())
        for (spec in nonVirtual) {
            assertTrue("Missing downloadFiles for ${spec.id}", spec.downloadFiles.isNotEmpty())
            for (df in spec.downloadFiles) {
                assertTrue("Invalid URL for ${spec.id}: ${df.url}", ModelDownloadUtils.validateHttpsUrl(df.url).isSuccess)
            }
        }
    }

    @Test
    fun `extractTarBz2Safely unwraps top-level archive folder cleanly`() {
        val archive = tempFolder.newFile("qwen3-asr-test.tar.bz2")
        val destDir = tempFolder.newFolder("extracted_maya")

        val encBytes = "fake-encoder-onnx".toByteArray()
        val decBytes = "fake-decoder-onnx".toByteArray()

        FileOutputStream(archive).use { fos ->
            BZip2CompressorOutputStream(fos).use { bzOut ->
                TarArchiveOutputStream(bzOut).use { tarOut ->
                    fun addFile(name: String, data: ByteArray) {
                        val entry = TarArchiveEntry(name)
                        entry.size = data.size.toLong()
                        tarOut.putArchiveEntry(entry)
                        tarOut.write(data)
                        tarOut.closeArchiveEntry()
                    }
                    addFile("sherpa-onnx-qwen3-asr-0.6B/encoder.int8.onnx", encBytes)
                    addFile("sherpa-onnx-qwen3-asr-0.6B/decoder.int8.onnx", decBytes)
                }
            }
        }

        ModelDownloadUtils.extractTarBz2Safely(archive, destDir)

        val encoderOut = File(destDir, "encoder.int8.onnx")
        val decoderOut = File(destDir, "decoder.int8.onnx")
        assertTrue(encoderOut.exists())
        assertTrue(decoderOut.exists())
        assertEquals("fake-encoder-onnx", encoderOut.readText())
        assertEquals("fake-decoder-onnx", decoderOut.readText())
    }

    @Test
    fun `extractTarBz2Safely skips path-traversal dotdot entries cleanly`() {
        val archive = tempFolder.newFile("slip-test.tar.bz2")
        val root = tempFolder.newFolder("slip_root")
        val destDir = File(root, "dest").apply { mkdirs() }

        FileOutputStream(archive).use { fos ->
            BZip2CompressorOutputStream(fos).use { bzOut ->
                TarArchiveOutputStream(bzOut).use { tarOut ->
                    val badData = ByteArrayOutputStream().apply { write("pwn".toByteArray()) }.toByteArray()
                    val badEntry = TarArchiveEntry("../../escape.txt").apply { size = badData.size.toLong() }
                    tarOut.putArchiveEntry(badEntry)
                    tarOut.write(badData)
                    tarOut.closeArchiveEntry()

                    val goodData = "ok".toByteArray()
                    val goodEntry = TarArchiveEntry("tokens.txt").apply { size = goodData.size.toLong() }
                    tarOut.putArchiveEntry(goodEntry)
                    tarOut.write(goodData)
                    tarOut.closeArchiveEntry()
                }
            }
        }

        ModelDownloadUtils.extractTarBz2Safely(archive, destDir)

        assertFalse(File(root, "escape.txt").exists())
        assertFalse(File(destDir.parentFile, "escape.txt").exists())
        assertTrue(File(destDir, "tokens.txt").exists())
    }

    @Test
    fun `RecommendedPackResolver picks one valid model per category based on device capability`() {
        val catalogById = LocalModelScanner.CATALOG.associateBy { it.id }

        val compact = RecommendedPackResolver.resolve(isModeA = false, detectedRamGb = 7.6f)
        val balanced = RecommendedPackResolver.resolve(isModeA = false, detectedRamGb = 12.0f)
        val flagship = RecommendedPackResolver.resolve(isModeA = true, detectedRamGb = 16.0f)

        listOf(compact, balanced, flagship).forEach { plan ->
            assertEquals(3, plan.items.size)
            assertEquals(
                listOf(ModelCategory.LLM, ModelCategory.ASR, ModelCategory.EMBEDDINGS),
                plan.items.map { it.category }
            )
            plan.items.forEach { item ->
                val spec = catalogById[item.modelId]
                assertTrue("Unknown model ${item.modelId}", spec != null)
                assertEquals(item.category, spec!!.category)
            }
        }

        assertEquals(listOf("qwen3-1.7b", "whisper_small", "multilingual-e5-small"), compact.items.map { it.modelId })
        assertEquals(listOf("gemma-4-e2b", "maya_transcribe", "embeddinggemma-2-740m"), balanced.items.map { it.modelId })
        assertEquals(listOf("gemma-4-e4b", "maya_transcribe", "embeddinggemma-2-740m"), flagship.items.map { it.modelId })

        val low4 = RecommendedPackResolver.resolve(isModeA = false, detectedRamGb = 3.8f)
        assertEquals(listOf("qwen3-0.6b-int4", "whisper_base", "multilingual-e5-small"), low4.items.map { it.modelId })
        low4.items.forEach { item ->
            val spec = catalogById[item.modelId]
            assertTrue("Unknown model ${item.modelId}", spec != null)
            assertEquals(item.category, spec!!.category)
        }
    }
}
