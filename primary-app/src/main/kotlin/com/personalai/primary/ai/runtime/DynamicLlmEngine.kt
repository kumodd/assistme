package com.personalai.primary.ai.runtime

import com.personalai.primary.ai.contracts.AskPromptContext
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.ai.contracts.LlmBackendKind
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.contracts.LlmStreamChunk
import com.personalai.primary.ai.contracts.LlmThinkingConfig
import com.personalai.primary.ai.contracts.LlmToolDefinition
import com.personalai.primary.ai.contracts.StructuredExtractionBenchmarkResult
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.executive.ExecutiveExtractionBundle
import com.personalai.primary.memory.AskConversationTurn
import com.personalai.primary.memory.ExtractedMemoryDraft
import com.personalai.primary.memory.GeneratedSummaryDraft
import com.personalai.primary.memory.GroundedSourceSnippet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DynamicLlmEngine @Inject constructor(
    private val bridge: DynamicAiRuntimeBridge
) : LlmEngine {

    private fun delegateOrNull(): LlmEngine? = bridge.getProviderOrNull()?.llmEngine

    override fun isLoaded(): Boolean = delegateOrNull()?.isLoaded() == true

    override fun activeModelId(): String? = delegateOrNull()?.activeModelId()

    override fun activeBackendKind(): LlmBackendKind? = delegateOrNull()?.activeBackendKind()

    override fun lastLoadDurationMs(): Long = delegateOrNull()?.lastLoadDurationMs() ?: 0L

    override suspend fun loadModel(
        modelId: String,
        modelFile: File,
        preferGpu: Boolean,
        enableMtp: Boolean,
        maxTokens: Int,
        enableAudioEncoder: Boolean
    ): Result<Long> = delegateOrNull()?.loadModel(
        modelId = modelId,
        modelFile = modelFile,
        preferGpu = preferGpu,
        enableMtp = enableMtp,
        maxTokens = maxTokens,
        enableAudioEncoder = enableAudioEncoder
    ) ?: Result.failure(bridge.requireInstallError("Local LLM"))

    override suspend fun unload() {
        delegateOrNull()?.unload()
    }

    override fun cancelActiveGeneration() {
        delegateOrNull()?.cancelActiveGeneration()
    }

    override suspend fun extractMemories(
        transcriptText: String,
        language: String,
        timestampMs: Long
    ): Result<List<ExtractedMemoryDraft>> = delegateOrNull()?.extractMemories(
        transcriptText = transcriptText,
        language = language,
        timestampMs = timestampMs
    ) ?: Result.failure(bridge.requireInstallError("memory extraction"))

    override suspend fun extractExecutiveIntelligence(
        transcriptText: String,
        language: String,
        captureMode: CaptureMode,
        speakerLabel: String?,
        timestampMs: Long
    ): Result<ExecutiveExtractionBundle> = delegateOrNull()?.extractExecutiveIntelligence(
        transcriptText = transcriptText,
        language = language,
        captureMode = captureMode,
        speakerLabel = speakerLabel,
        timestampMs = timestampMs
    ) ?: Result.failure(bridge.requireInstallError("executive intelligence extraction"))

    override suspend fun extractStructuredBenchmark(
        transcriptText: String
    ): Result<StructuredExtractionBenchmarkResult> = delegateOrNull()?.extractStructuredBenchmark(
        transcriptText = transcriptText
    ) ?: Result.failure(bridge.requireInstallError("LLM benchmark"))

    override suspend fun generateRollingSummary(
        chunkTexts: List<String>,
        periodLabel: String
    ): Result<GeneratedSummaryDraft> = delegateOrNull()?.generateRollingSummary(
        chunkTexts = chunkTexts,
        periodLabel = periodLabel
    ) ?: Result.failure(bridge.requireInstallError("rolling summary generation"))

    override suspend fun generateSummary(
        summaryType: SummaryType,
        periodLabel: String,
        sources: List<GroundedSourceSnippet>,
        thinkingConfig: LlmThinkingConfig,
        templateKey: String,
        clockBanner: String
    ): Result<GeneratedSummaryDraft> = delegateOrNull()?.generateSummary(
        summaryType = summaryType,
        periodLabel = periodLabel,
        sources = sources,
        thinkingConfig = thinkingConfig,
        templateKey = templateKey,
        clockBanner = clockBanner
    ) ?: Result.failure(bridge.requireInstallError("summary generation"))

    override suspend fun generateProductivityBrief(
        statsContext: String,
        sources: List<GroundedSourceSnippet>,
        thinkingConfig: LlmThinkingConfig
    ): Result<String> = delegateOrNull()?.generateProductivityBrief(
        statsContext = statsContext,
        sources = sources,
        thinkingConfig = thinkingConfig
    ) ?: Result.failure(bridge.requireInstallError("productivity brief generation"))

    override fun streamGroundedQuestion(
        question: String,
        sources: List<GroundedSourceSnippet>,
        priorTurns: List<AskConversationTurn>,
        thinkingConfig: LlmThinkingConfig,
        promptContext: AskPromptContext,
        tools: List<LlmToolDefinition>,
        onToolExecuting: ((String) -> Unit)?
    ): Flow<LlmStreamChunk> {
        val delegate = delegateOrNull()
        return if (delegate != null) {
            delegate.streamGroundedQuestion(
                question = question,
                sources = sources,
                priorTurns = priorTurns,
                thinkingConfig = thinkingConfig,
                promptContext = promptContext,
                tools = tools,
                onToolExecuting = onToolExecuting
            )
        } else {
            flow { throw bridge.requireInstallError("Ask AI local LLM inference") }
        }
    }

    override suspend fun extractActionItemsToolCall(transcriptText: String): Result<String> =
        delegateOrNull()?.extractActionItemsToolCall(transcriptText)
            ?: Result.failure(bridge.requireInstallError("action-item extraction"))

    override suspend fun transcribeAudio(
        wavBytes: ByteArray,
        languageMode: AsrLanguageMode,
        scriptMode: AsrScriptMode
    ): Result<String> = delegateOrNull()?.transcribeAudio(
        wavBytes = wavBytes,
        languageMode = languageMode,
        scriptMode = scriptMode
    ) ?: Result.failure(bridge.requireInstallError("Gemma 4 audio transcription"))
}
