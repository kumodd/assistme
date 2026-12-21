package com.personalai.primary.ai.contracts

import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.executive.ExecutiveExtractionBundle
import com.personalai.primary.memory.AskConversationTurn
import com.personalai.primary.memory.ExtractedMemoryDraft
import com.personalai.primary.memory.GeneratedSummaryDraft
import com.personalai.primary.memory.GroundedSourceSnippet
import kotlinx.coroutines.flow.Flow
import java.io.File

data class LlmThinkingConfig(
    val enableThinking: Boolean = false,
    val thinkingTokenBudget: Int = 0
)

data class LlmGenerationMetrics(
    val coldStartLoadMs: Long = 0L,
    val ttftMs: Long = 0L,
    val prefillTokensPerSec: Float = 0f,
    val decodeTokensPerSec: Float = 0f,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val thoughtTokens: Int = 0,
    val totalMs: Long = 0L
)

data class LlmStreamChunk(
    val deltaText: String = "",
    val thoughtDelta: String = "",
    val isDone: Boolean = false,
    val metrics: LlmGenerationMetrics? = null
)

data class StructuredExtractionBenchmarkResult(
    val rawText: String,
    val validJson: Boolean,
    val schemaComplete: Boolean,
    val topics: List<String>,
    val people: List<String>,
    val decisions: List<String>,
    val actionItems: List<String>,
    val metrics: LlmGenerationMetrics
)

enum class LlmBackendKind {
    GPU_MTP,
    CPU
}

data class AskPromptContext(
    val clockBanner: String = "",
    val activeScopeBanner: String = "",
    val vaultCatalogBanner: String = "",
    val customInstructions: String = "",
    val generalChatMode: Boolean = false
)

data class LlmToolDefinition(
    val openApiSchemaJson: String,
    val execute: suspend (paramsJson: String) -> String
)

interface LlmEngine {
    fun isLoaded(): Boolean
    fun activeModelId(): String?
    fun activeBackendKind(): LlmBackendKind?
    fun lastLoadDurationMs(): Long

    suspend fun loadModel(
        modelId: String,
        modelFile: File,
        preferGpu: Boolean = true,
        enableMtp: Boolean = true,
        maxTokens: Int = 4_096,
        enableAudioEncoder: Boolean = false
    ): Result<Long>

    suspend fun unload()
    fun cancelActiveGeneration()

    suspend fun extractMemories(
        transcriptText: String,
        language: String,
        timestampMs: Long
    ): Result<List<ExtractedMemoryDraft>>

    suspend fun extractExecutiveIntelligence(
        transcriptText: String,
        language: String,
        captureMode: CaptureMode,
        speakerLabel: String?,
        timestampMs: Long
    ): Result<ExecutiveExtractionBundle>

    suspend fun extractStructuredBenchmark(
        transcriptText: String
    ): Result<StructuredExtractionBenchmarkResult>

    suspend fun generateRollingSummary(
        chunkTexts: List<String>,
        periodLabel: String
    ): Result<GeneratedSummaryDraft>

    suspend fun generateSummary(
        summaryType: SummaryType,
        periodLabel: String,
        sources: List<GroundedSourceSnippet>,
        thinkingConfig: LlmThinkingConfig = LlmThinkingConfig(enableThinking = false, thinkingTokenBudget = 0),
        templateKey: String = "EXECUTIVE_BRIEF",
        clockBanner: String = ""
    ): Result<GeneratedSummaryDraft>

    suspend fun generateProductivityBrief(
        statsContext: String,
        sources: List<GroundedSourceSnippet>,
        thinkingConfig: LlmThinkingConfig = LlmThinkingConfig(enableThinking = true, thinkingTokenBudget = 1_024)
    ): Result<String>

    fun streamGroundedQuestion(
        question: String,
        sources: List<GroundedSourceSnippet>,
        priorTurns: List<AskConversationTurn> = emptyList(),
        thinkingConfig: LlmThinkingConfig = LlmThinkingConfig(enableThinking = false, thinkingTokenBudget = 0),
        promptContext: AskPromptContext = AskPromptContext(),
        tools: List<LlmToolDefinition> = emptyList(),
        onToolExecuting: ((String) -> Unit)? = null
    ): Flow<LlmStreamChunk>

    suspend fun extractActionItemsToolCall(transcriptText: String): Result<String>

    suspend fun transcribeAudio(
        wavBytes: ByteArray,
        languageMode: AsrLanguageMode,
        scriptMode: AsrScriptMode
    ): Result<String>
}
