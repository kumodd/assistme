package com.personalai.primary.ai.benchmark

import kotlinx.serialization.Serializable

@Serializable
data class BenchmarkRunConfig(
    val audioFilePath: String? = null,
    val audioDisplayName: String = "Built-in Synthetic Hinglish Sample (Fallback)",
    val asrBackendId: String = "maya_transcribe",
    val llmModelId: String = "gemma-4-e2b",
    val embeddingBackendId: String = "embeddinggemma-2-740m",
    val enableMtp: Boolean = true,
    val thinkingTokenBudget: Int = 0,
    val sampleHinglishQueries: List<String> = DEFAULT_HINGLISH_QUERIES
) {
    companion object {
        val DEFAULT_HINGLISH_QUERIES = listOf(
            "Aaj meeting mein kya decisions hue?",
            "Kaunse action items aur deadlines hain?",
            "Budget ya timeline ke baare mein kya discuss hua?"
        )
    }
}

@Serializable
data class AsrBenchmarkMetrics(
    val backendId: String,
    val rtf: Float,
    val inferenceMs: Long,
    val audioDurationMs: Long,
    val detectedLanguage: String,
    val scriptMetadata: String,
    val chunkLatenciesMs: List<Long>,
    val rawTranscript: String,
    val error: String? = null
)

@Serializable
data class LlmBenchmarkMetrics(
    val modelId: String,
    val coldStartLoadMs: Long,
    val ttftMs: Long,
    val prefillTokensPerSec: Float,
    val decodeTokensPerSec: Float,
    val outputTokens: Int,
    val validJson: Boolean,
    val schemaComplete: Boolean,
    val schemaValidityRate: Float,
    val extractedTopics: List<String>,
    val extractedPeople: List<String>,
    val extractedDecisions: List<String>,
    val extractedActionItems: List<String>,
    val toolCallSample: String? = null,
    val rawJsonSample: String,
    val error: String? = null
)

@Serializable
data class RagQueryBenchmarkResult(
    val query: String,
    val top3ChunkSnippets: List<String>,
    val top3Scores: List<Float>
)

@Serializable
data class RagBenchmarkMetrics(
    val embeddingBackendId: String,
    val embeddingLoadMs: Long,
    val chunkCount: Int,
    val avgEmbedLatencyMs: Float,
    val queries: List<RagQueryBenchmarkResult>,
    val error: String? = null
)

@Serializable
data class SystemBenchmarkMetrics(
    val deviceRamGb: Float,
    val activeProfileLabel: String,
    val baselinePssMb: Int,
    val peakTotalPssMb: Int,
    val batteryStartPct: Int,
    val batteryEndPct: Int,
    val batteryDeltaPct: Int,
    val thermalBefore: Int,
    val thermalBeforeLabel: String,
    val thermalAfter: Int,
    val thermalAfterLabel: String
)

@Serializable
data class AiBenchmarkReport(
    val runId: String,
    val timestampMs: Long,
    val config: BenchmarkRunConfig,
    val asr: AsrBenchmarkMetrics,
    val llm: LlmBenchmarkMetrics,
    val rag: RagBenchmarkMetrics,
    val system: SystemBenchmarkMetrics,
    val totalDurationMs: Long,
    val jsonReportPath: String? = null,
    val csvReportPath: String? = null
)
