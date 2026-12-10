package com.personalai.primary.ai.benchmark

import android.os.SystemClock
import com.personalai.primary.ai.asr.WavAudioUtils
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.AsrEngineRequest
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.contracts.TranscriptScriptMetadata
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.ai.runtime.DeviceTierManager
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.memory.LocalSemanticEmbedder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.sin

@Singleton
class AiBenchmarkRunner @Inject constructor(
    private val modelRegistry: LocalModelRegistry,
    private val deviceTierManager: DeviceTierManager,
    private val asrEngine: AsrEngine,
    private val llmEngine: LlmEngine,
    private val embeddingEngine: EmbeddingEngine
) {
    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    suspend fun runBenchmark(
        config: BenchmarkRunConfig,
        onStage: (String) -> Unit
    ): Result<AiBenchmarkReport> = withContext(Dispatchers.IO) {
        val runId = UUID.randomUUID().toString().take(8)
        val benchStartElapsed = SystemClock.elapsedRealtime()
        val timestampMs = System.currentTimeMillis()

        val initialSnapshot = deviceTierManager.refreshTelemetry()
        val baselinePssMb = deviceTierManager.readTotalPssMb()
        val peakPssMb = AtomicInteger(baselinePssMb)
        val (batteryStart, _) = deviceTierManager.readBatteryState()
        val thermalBefore = deviceTierManager.readThermalStatus()
        val thermalBeforeLabel = DeviceTierManager.formatThermalStatus(thermalBefore)

        val samplerScope = CoroutineScope(Dispatchers.Default)
        val pssSamplerJob: Job = samplerScope.launch {
            while (isActive) {
                val pss = deviceTierManager.readTotalPssMb()
                while (true) {
                    val prev = peakPssMb.get()
                    if (pss <= prev || peakPssMb.compareAndSet(prev, pss)) break
                }
                delay(250L)
            }
        }

        try {
            // Stage 1: ASR Benchmark
            onStage("Stage 1/3: Running ${config.asrBackendId} ASR benchmark...")
            val asrMetrics = runAsrStage(config)

            // Unload ASR on 12GB Mode B before loading LLM so peak PSS stays under 3.8 GB cap
            val profile = initialSnapshot.activeProfile
            if (!profile.allowsTrueSimultaneousGpuLlmAndCpuAsr) {
                asrEngine.unloadStandbyBackends(except = null)
            }

            // Stage 2: LLM Cold-Start & Structured JSON Extraction Benchmark
            onStage("Stage 2/3: Benchmarking ${config.llmModelId} (cold-start + JSON extraction)...")
            val transcriptForLlm = asrMetrics.rawTranscript.takeIf { it.isNotBlank() }
                ?: FALLBACK_HINGLISH_CONVERSATION
            val llmMetrics = runLlmStage(config, transcriptForLlm)

            // Release LLM before standalone Embedding pass on 12GB devices
            if (!profile.keepLlmResident) {
                llmEngine.unload()
            }

            // Stage 3: Full-Day RAG Embedding & Retrieval Relevance Benchmark
            onStage("Stage 3/3: Benchmarking ${config.embeddingBackendId} RAG latency & top-3 retrieval...")
            val ragMetrics = runRagStage(config, transcriptForLlm)

            val totalDurationMs = (SystemClock.elapsedRealtime() - benchStartElapsed).coerceAtLeast(1L)
            val (batteryEnd, _) = deviceTierManager.readBatteryState()
            val batteryDelta = if (batteryStart >= 0 && batteryEnd >= 0) batteryEnd - batteryStart else 0
            val thermalAfter = deviceTierManager.readThermalStatus()
            val thermalAfterLabel = DeviceTierManager.formatThermalStatus(thermalAfter)

            val systemMetrics = SystemBenchmarkMetrics(
                deviceRamGb = initialSnapshot.detectedRamGb,
                activeProfileLabel = initialSnapshot.activeProfile.label,
                baselinePssMb = baselinePssMb,
                peakTotalPssMb = maxOf(peakPssMb.get(), deviceTierManager.readTotalPssMb()),
                batteryStartPct = batteryStart,
                batteryEndPct = batteryEnd,
                batteryDeltaPct = batteryDelta,
                thermalBefore = thermalBefore,
                thermalBeforeLabel = thermalBeforeLabel,
                thermalAfter = thermalAfter,
                thermalAfterLabel = thermalAfterLabel
            )

            modelRegistry.ensureDirectories()
            val jsonFile = File(modelRegistry.benchmarksDir, "benchmark_$runId.json")
            val csvFile = File(modelRegistry.benchmarksDir, "benchmark_results.csv")

            val reportWithoutPaths = AiBenchmarkReport(
                runId = runId,
                timestampMs = timestampMs,
                config = config,
                asr = asrMetrics,
                llm = llmMetrics,
                rag = ragMetrics,
                system = systemMetrics,
                totalDurationMs = totalDurationMs
            )
            val finalReport = reportWithoutPaths.copy(
                jsonReportPath = jsonFile.absolutePath,
                csvReportPath = csvFile.absolutePath
            )

            jsonFile.writeText(prettyJson.encodeToString(finalReport), Charsets.UTF_8)
            appendCsvRow(csvFile, finalReport)
            deviceTierManager.refreshTelemetry()
            onStage("Benchmark completed ($runId)")
            Result.success(finalReport)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            pssSamplerJob.cancel()
        }
    }

    private suspend fun runAsrStage(config: BenchmarkRunConfig): AsrBenchmarkMetrics {
        val backend = AsrBackendId.fromWireId(config.asrBackendId)
        val audioBytes = config.audioFilePath
            ?.let { path -> File(path).takeIf { it.exists() && it.isFile }?.readBytes() }
            ?: generateSyntheticSpeechLikeWav(durationSec = 4)

        val decoded = WavAudioUtils.decodeWavToMono16k(audioBytes)
        val chunkSampleCap = 16_000 * 30 // 30-second chunks so chunk latency metrics are explicit
        val totalSamples = decoded.samples.size
        val chunkLatencies = mutableListOf<Long>()
        val transcriptParts = mutableListOf<String>()
        var detectedLanguage = "hi-en"
        var lastScriptMeta = TranscriptScriptMetadata.UNKNOWN
        var totalInferenceMs = 0L
        var asrError: String? = null

        var offset = 0
        var chunkIdx = 0
        while (offset < totalSamples || chunkIdx == 0) {
            val end = (offset + chunkSampleCap).coerceAtMost(totalSamples)
            val chunkWav = if (totalSamples == 0) {
                audioBytes
            } else if (offset == 0 && end == totalSamples && audioBytes.size >= 44) {
                audioBytes
            } else {
                WavAudioUtils.encodeFloatMono16kToWav(decoded.samples.copyOfRange(offset, end), 16_000)
            }

            val res = asrEngine.transcribe(
                AsrEngineRequest(
                    segmentId = "bench_chunk_$chunkIdx",
                    wavBytes = chunkWav,
                    sampleRateHz = 16_000,
                    languageMode = AsrLanguageMode.HINGLISH,
                    scriptMode = AsrScriptMode.BOTH,
                    backendOverride = backend
                )
            )
            res.onSuccess { out ->
                chunkLatencies.add(out.inferenceMs)
                totalInferenceMs += out.inferenceMs
                if (out.text.isNotBlank()) transcriptParts.add(out.text.trim())
                detectedLanguage = out.detectedLanguage
                lastScriptMeta = out.scriptMetadata
            }.onFailure { err ->
                asrError = err.message ?: "ASR backend failed"
            }

            chunkIdx++
            if (end >= totalSamples) break
            offset = end
        }

        val rtf = if (decoded.durationMs > 0L) {
            totalInferenceMs.toFloat() / decoded.durationMs.toFloat()
        } else {
            0f
        }
        return AsrBenchmarkMetrics(
            backendId = backend.wireId,
            rtf = rtf,
            inferenceMs = totalInferenceMs,
            audioDurationMs = decoded.durationMs,
            detectedLanguage = detectedLanguage,
            scriptMetadata = lastScriptMeta.name,
            chunkLatenciesMs = chunkLatencies,
            rawTranscript = transcriptParts.joinToString(" ").trim(),
            error = asrError
        )
    }

    private suspend fun runLlmStage(
        config: BenchmarkRunConfig,
        transcriptText: String
    ): LlmBenchmarkMetrics {
        llmEngine.unload()
        val modelStatus = modelRegistry.getStatus(config.llmModelId)
        val modelFile = modelStatus?.resolvedFile
            ?: return LlmBenchmarkMetrics(
                modelId = config.llmModelId,
                coldStartLoadMs = 0L,
                ttftMs = 0L,
                prefillTokensPerSec = 0f,
                decodeTokensPerSec = 0f,
                outputTokens = 0,
                validJson = false,
                schemaComplete = false,
                schemaValidityRate = 0f,
                extractedTopics = emptyList(),
                extractedPeople = emptyList(),
                extractedDecisions = emptyList(),
                extractedActionItems = emptyList(),
                rawJsonSample = "",
                error = "Model '${config.llmModelId}' not sideloaded in models/llm/"
            )

        val loadRes = llmEngine.loadModel(
            modelId = modelStatus.spec.id,
            modelFile = modelFile,
            preferGpu = true,
            enableMtp = config.enableMtp,
            maxTokens = modelStatus.spec.defaultContextTokens,
            enableAudioEncoder = modelStatus.spec.supportsAudioEncoder
        )
        if (loadRes.isFailure) {
            return LlmBenchmarkMetrics(
                modelId = config.llmModelId,
                coldStartLoadMs = 0L,
                ttftMs = 0L,
                prefillTokensPerSec = 0f,
                decodeTokensPerSec = 0f,
                outputTokens = 0,
                validJson = false,
                schemaComplete = false,
                schemaValidityRate = 0f,
                extractedTopics = emptyList(),
                extractedPeople = emptyList(),
                extractedDecisions = emptyList(),
                extractedActionItems = emptyList(),
                rawJsonSample = "",
                error = loadRes.exceptionOrNull()?.message ?: "LLM cold-start load failed"
            )
        }
        val coldStartMs = loadRes.getOrDefault(llmEngine.lastLoadDurationMs())

        val extractRes = llmEngine.extractStructuredBenchmark(transcriptText)
        val toolCallSample = if (modelStatus.spec.id == "functiongemma-270m") {
            llmEngine.extractActionItemsToolCall(transcriptText).getOrNull()
        } else {
            null
        }

        return extractRes.fold(
            onSuccess = { out ->
                val populatedFields = listOf(
                    out.topics.isNotEmpty(),
                    out.people.isNotEmpty(),
                    out.decisions.isNotEmpty(),
                    out.actionItems.isNotEmpty()
                ).count { it }
                val rate = if (out.validJson) populatedFields / 4.0f else 0f
                LlmBenchmarkMetrics(
                    modelId = modelStatus.spec.id,
                    coldStartLoadMs = coldStartMs,
                    ttftMs = out.metrics.ttftMs,
                    prefillTokensPerSec = out.metrics.prefillTokensPerSec,
                    decodeTokensPerSec = out.metrics.decodeTokensPerSec,
                    outputTokens = out.metrics.outputTokens,
                    validJson = out.validJson,
                    schemaComplete = out.schemaComplete,
                    schemaValidityRate = rate,
                    extractedTopics = out.topics,
                    extractedPeople = out.people,
                    extractedDecisions = out.decisions,
                    extractedActionItems = out.actionItems,
                    toolCallSample = toolCallSample,
                    rawJsonSample = out.rawText.take(1_200)
                )
            },
            onFailure = { err ->
                LlmBenchmarkMetrics(
                    modelId = modelStatus.spec.id,
                    coldStartLoadMs = coldStartMs,
                    ttftMs = 0L,
                    prefillTokensPerSec = 0f,
                    decodeTokensPerSec = 0f,
                    outputTokens = 0,
                    validJson = false,
                    schemaComplete = false,
                    schemaValidityRate = 0f,
                    extractedTopics = emptyList(),
                    extractedPeople = emptyList(),
                    extractedDecisions = emptyList(),
                    extractedActionItems = emptyList(),
                    toolCallSample = toolCallSample,
                    rawJsonSample = "",
                    error = err.message ?: "Structured JSON extraction failed"
                )
            }
        )
    }

    private suspend fun runRagStage(
        config: BenchmarkRunConfig,
        transcriptText: String
    ): RagBenchmarkMetrics {
        val embBackend = EmbeddingBackendId.fromWireId(config.embeddingBackendId)
        val embFile = if (embBackend == EmbeddingBackendId.LOCAL_HASH_FALLBACK) {
            null
        } else {
            modelRegistry.resolveModelFile(embBackend.wireId)
        }
        if (embBackend != EmbeddingBackendId.LOCAL_HASH_FALLBACK && embFile == null) {
            return RagBenchmarkMetrics(
                embeddingBackendId = embBackend.wireId,
                embeddingLoadMs = 0L,
                chunkCount = 0,
                avgEmbedLatencyMs = 0f,
                queries = emptyList(),
                error = "Embedding model '${embBackend.wireId}' not sideloaded in models/embeddings/"
            )
        }

        val loadRes = embeddingEngine.load(embBackend, embFile)
        val loadMs = loadRes.getOrElse { err ->
            return RagBenchmarkMetrics(
                embeddingBackendId = embBackend.wireId,
                embeddingLoadMs = 0L,
                chunkCount = 0,
                avgEmbedLatencyMs = 0f,
                queries = emptyList(),
                error = err.message ?: "Embedding engine load failed"
            )
        }

        val rawChunks = splitIntoRagChunks(transcriptText)
        val chunkPool = if (rawChunks.size >= 3) {
            rawChunks
        } else {
            (rawChunks + FALLBACK_RAG_CHUNKS).distinct().take(6)
        }

        val chunkVectors = mutableListOf<Pair<String, FloatArray>>()
        var totalEmbedElapsedMs = 0L
        for (chunk in chunkPool) {
            val t0 = SystemClock.elapsedRealtime()
            val vec = embeddingEngine.embedDocument(chunk).getOrElse {
                LocalSemanticEmbedder.embed(chunk)
            }
            totalEmbedElapsedMs += (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
            chunkVectors.add(chunk to vec)
        }

        val queryResults = config.sampleHinglishQueries.map { q ->
            val qVec = embeddingEngine.embedQuery(q).getOrElse {
                LocalSemanticEmbedder.embed(q)
            }
            val top3 = chunkVectors.map { (snippet, vec) ->
                snippet.take(160) to LocalSemanticEmbedder.cosineSimilarity(qVec, vec)
            }.sortedByDescending { it.second }.take(3)
            RagQueryBenchmarkResult(
                query = q,
                top3ChunkSnippets = top3.map { it.first },
                top3Scores = top3.map { it.second }
            )
        }

        val avgLatency = if (chunkPool.isNotEmpty()) {
            totalEmbedElapsedMs.toFloat() / chunkPool.size.toFloat()
        } else 0f

        return RagBenchmarkMetrics(
            embeddingBackendId = embBackend.wireId,
            embeddingLoadMs = loadMs,
            chunkCount = chunkPool.size,
            avgEmbedLatencyMs = avgLatency,
            queries = queryResults
        )
    }

    private fun splitIntoRagChunks(text: String, chunkChars: Int = 550): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        val chunks = mutableListOf<String>()
        var idx = 0
        while (idx < clean.length) {
            val end = (idx + chunkChars).coerceAtMost(clean.length)
            chunks.add(clean.substring(idx, end).trim())
            idx = end
        }
        return chunks
    }

    private fun generateSyntheticSpeechLikeWav(durationSec: Int): ByteArray {
        val total = 16_000 * durationSec
        val samples = FloatArray(total)
        for (i in 0 until total) {
            val t = i / 16_000f
            samples[i] = (0.12f * sin(2.0 * PI * 220.0 * t)).toFloat()
        }
        return WavAudioUtils.encodeFloatMono16kToWav(samples, 16_000)
    }

    private fun appendCsvRow(csvFile: File, report: AiBenchmarkReport) {
        val header = listOf(
            "run_id", "timestamp_ms", "asr_backend", "llm_model", "emb_backend", "mtp",
            "thinking_budget", "asr_rtf", "asr_ms", "audio_ms", "llm_cold_ms", "llm_ttft_ms",
            "llm_prefill_tok_s", "llm_decode_tok_s", "json_valid", "schema_rate",
            "emb_avg_ms", "peak_pss_mb", "battery_delta_pct", "thermal_before", "thermal_after", "total_ms"
        ).joinToString(",")
        val needsHeader = !csvFile.exists() || csvFile.length() == 0L
        val row = listOf(
            report.runId,
            report.timestampMs,
            report.asr.backendId,
            report.llm.modelId,
            report.rag.embeddingBackendId,
            report.config.enableMtp,
            report.config.thinkingTokenBudget,
            "%.3f".format(report.asr.rtf),
            report.asr.inferenceMs,
            report.asr.audioDurationMs,
            report.llm.coldStartLoadMs,
            report.llm.ttftMs,
            "%.2f".format(report.llm.prefillTokensPerSec),
            "%.2f".format(report.llm.decodeTokensPerSec),
            report.llm.validJson,
            "%.2f".format(report.llm.schemaValidityRate),
            "%.2f".format(report.rag.avgEmbedLatencyMs),
            report.system.peakTotalPssMb,
            report.system.batteryDeltaPct,
            report.system.thermalBefore,
            report.system.thermalAfter,
            report.totalDurationMs
        ).joinToString(",") { value ->
            val str = value.toString()
            if (str.contains(',') || str.contains('"') || str.contains('\n')) {
                "\"${str.replace("\"", "\"\"")}\""
            } else {
                str
            }
        }
        val content = buildString {
            if (needsHeader) appendLine(header)
            appendLine(row)
        }
        csvFile.appendText(content, Charsets.UTF_8)
    }

    companion object {
        private const val FALLBACK_HINGLISH_CONVERSATION =
            "Aarav: Aaj sprint review mein humne decide kiya ki Sunbo v2 offline release Friday tak lock karenge. " +
                "Priya: Haan, budget 1.5 lakh INR approve ho gaya hai aur Rohan ko Silero VAD latency test Friday 5 PM tak bhejni hai."

        private val FALLBACK_RAG_CHUNKS = listOf(
            "Decision log: Team decided to ship Sunbo offline Gemma 4 E2B build by Friday afternoon after 12GB memory stability sign-off.",
            "Action items: Rohan will finish Silero VAD and Maya Transcribe RTF benchmarks before 5 PM; Priya is coordinating QA audio test clips.",
            "Budget & vendor sync: Total hardware test budget of 1.5 lakh INR approved for Snapdragon 8 Elite validation devices and cables."
        )
    }
}
