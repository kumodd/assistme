package com.personalai.primary.ai.llm

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.ToolProvider
import com.google.ai.edge.litertlm.tool
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.ai.contracts.AskPromptContext
import com.personalai.primary.ai.contracts.LlmBackendKind
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.contracts.LlmGenerationMetrics
import com.personalai.primary.ai.contracts.LlmStreamChunk
import com.personalai.primary.ai.contracts.LlmThinkingConfig
import com.personalai.primary.ai.contracts.LlmToolDefinition
import com.personalai.primary.ai.contracts.StructuredExtractionBenchmarkResult
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CertaintyLevel
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.executive.ExecutiveExtractionBundle
import com.personalai.primary.memory.AskConversationTurn
import com.personalai.primary.memory.ExtractedMemoryDraft
import com.personalai.primary.memory.GeneratedSummaryDraft
import com.personalai.primary.memory.GroundedSourceSnippet
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Standalone in-process Text & Multimodal LLM Engine backed by `litertlm-android:0.19.1`.
 *
 * Threading & AutoCloseable invariants:
 * - A dedicated single-thread executor (`sunbo-litertlm`) owns ALL [Engine] and [Conversation]
 *   creation, initialization, streaming, cancellation, and `close()` operations.
 * - `Engine.initialize()` never executes on the main thread.
 * - `close()` is guarded by [AtomicBoolean] + state checks so it is never called twice, never called
 *   on an uninitialized or failed engine, and always calls `conversation.cancelProcess()` before
 *   closing an active conversation. Cancelled conversations are never reused.
 */
class LiteRtLmEngine(
    private val context: Context
) : LlmEngine {

    private enum class EngineState {
        UNLOADED,
        LOADING,
        READY,
        STREAMING,
        CANCELLING,
        CLOSING
    }

    private val litertExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sunbo-litertlm").apply { isDaemon = true }
    }
    private val litertDispatcher = litertExecutor.asCoroutineDispatcher()
    private val cacheDir: File = File(context.cacheDir, "litertlm_cache").apply { mkdirs() }

    private val state = AtomicReference(EngineState.UNLOADED)

    private var engine: Engine? = null
    private var engineInitialized = false
    private val engineClosed = AtomicBoolean(true)

    @Volatile
    private var currentModelId: String? = null
    @Volatile
    private var currentModelPath: String? = null
    @Volatile
    private var currentBackendKind: LlmBackendKind? = null
    @Volatile
    private var currentMaxTokens: Int = 4_096
    @Volatile
    private var currentAudioEnabled: Boolean = false
    @Volatile
    private var lastColdStartMs: Long = 0L

    @Volatile
    private var activeConversation: Conversation? = null
    @Volatile
    private var activeStreamDoneDeferred: CompletableDeferred<Unit>? = null

    override fun isLoaded(): Boolean {
        val st = state.get()
        return (st == EngineState.READY || st == EngineState.STREAMING) &&
            engineInitialized &&
            !engineClosed.get() &&
            engine?.isInitialized() == true
    }

    override fun activeModelId(): String? = if (isLoaded()) currentModelId else null
    override fun activeBackendKind(): LlmBackendKind? = if (isLoaded()) currentBackendKind else null
    override fun lastLoadDurationMs(): Long = lastColdStartMs

    @OptIn(ExperimentalApi::class)
    override suspend fun loadModel(
        modelId: String,
        modelFile: File,
        preferGpu: Boolean,
        enableMtp: Boolean,
        maxTokens: Int,
        enableAudioEncoder: Boolean
    ): Result<Long> = withContext(litertDispatcher) {
        runCatching {
            require(modelFile.exists() && modelFile.isFile && modelFile.length() > 0L) {
                "Model file missing: ${modelFile.absolutePath}"
            }
            if (isLoaded() &&
                currentModelId == modelId &&
                currentModelPath == modelFile.absolutePath &&
                (!enableAudioEncoder || currentAudioEnabled)
            ) {
                return@runCatching 0L
            }

            closeInternalOnDispatcher()
            state.set(EngineState.LOADING)

            val t0 = SystemClock.elapsedRealtime()
            ExperimentalFlags.enableBenchmark = true

            val chosenBackend: Backend
            val chosenKind: LlmBackendKind
            var loadedEngine: Engine? = null
            var loadError: Throwable? = null

            val backendPrefs = context.getSharedPreferences(BACKEND_CACHE_PREFS, Context.MODE_PRIVATE)
            val gpuCacheKey = "gpu_unsupported_${modelId}_${android.os.Build.FINGERPRINT}"
            val skipGpu = preferGpu && backendPrefs.getBoolean(gpuCacheKey, false)
            if (skipGpu) {
                Log.i(TAG, "Skipping GPU_MTP for $modelId (cached unsupported on ${android.os.Build.MODEL}); loading CPU directly")
            }

            ExperimentalFlags.enableSpeculativeDecoding = enableMtp && preferGpu && !skipGpu

            // Pin to 4 threads to stay on the performance cluster on 4+4 big.LITTLE SoCs (e.g. SM7635)
            // and avoid barrier spin-wait contention on efficiency cores.
            val cpuThreads = 4
            val candidateOrder = if (preferGpu && !skipGpu) {
                listOf(Backend.GPU() to LlmBackendKind.GPU_MTP, Backend.CPU(threadCount = cpuThreads) to LlmBackendKind.CPU)
            } else {
                listOf(Backend.CPU(threadCount = cpuThreads) to LlmBackendKind.CPU)
            }

            var resolvedKind = LlmBackendKind.CPU
            for ((backend, kind) in candidateOrder) {
                if (kind == LlmBackendKind.CPU) {
                    ExperimentalFlags.enableSpeculativeDecoding = false
                }
                val cfg = EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = backend,
                    audioBackend = if (enableAudioEncoder) Backend.CPU(threadCount = 4) else null,
                    maxNumTokens = maxTokens.coerceIn(1_024, 16_384),
                    cacheDir = cacheDir.absolutePath,
                    speculativeDecodingConfig = SpeculativeDecodingConfig(
                        if (enableMtp && kind == LlmBackendKind.GPU_MTP) {
                            SpeculativeDecodingMode.ON
                        } else {
                            SpeculativeDecodingMode.OFF
                        }
                    )
                )
                val candidate = Engine(cfg)
                try {
                    candidate.initialize()
                    loadedEngine = candidate
                    resolvedKind = kind
                    break
                } catch (t: Throwable) {
                    loadError = t
                    Log.w(TAG, "LiteRT-LM init failed on $kind for $modelId: ${t.message}")
                    if (kind == LlmBackendKind.GPU_MTP) {
                        backendPrefs.edit().putBoolean(gpuCacheKey, true).apply()
                        Log.i(TAG, "Cached gpu_unsupported for $modelId so next cold load jumps straight to CPU")
                    }
                    if (candidate.isInitialized()) {
                        runCatching { candidate.close() }
                    }
                }
            }

            val readyEngine = loadedEngine
                ?: throw IllegalStateException(
                    "Failed initializing LiteRT-LM for ${modelFile.name}: ${loadError?.message ?: "unknown error"}",
                    loadError
                )

            val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
            engine = readyEngine
            engineInitialized = true
            engineClosed.set(false)
            currentModelId = modelId
            currentModelPath = modelFile.absolutePath
            currentBackendKind = resolvedKind
            currentMaxTokens = maxTokens
            currentAudioEnabled = enableAudioEncoder
            lastColdStartMs = elapsedMs
            state.set(EngineState.READY)
            Log.i(TAG, "Loaded $modelId on $resolvedKind in ${elapsedMs}ms (mtp=$enableMtp audio=$enableAudioEncoder)")
            elapsedMs
        }.onFailure {
            state.set(EngineState.UNLOADED)
            engine = null
            engineInitialized = false
            engineClosed.set(true)
        }
    }

    override suspend fun unload() = withContext(litertDispatcher) {
        closeInternalOnDispatcher()
    }

    override fun cancelActiveGeneration() {
        val conv = activeConversation ?: return
        if (state.compareAndSet(EngineState.STREAMING, EngineState.CANCELLING)) {
            runCatching {
                if (conv.isAlive) {
                    conv.cancelProcess()
                }
            }
        }
    }

    private suspend fun closeInternalOnDispatcher() {
        val prevState = state.getAndSet(EngineState.CLOSING)
        val conv = activeConversation
        if (conv != null) {
            if (prevState == EngineState.STREAMING || prevState == EngineState.CANCELLING) {
                runCatching {
                    if (conv.isAlive) conv.cancelProcess()
                }
                runCatching { activeStreamDoneDeferred?.await() }
            }
            safeCloseConversation(conv)
            activeConversation = null
            activeStreamDoneDeferred = null
        }

        val eng = engine
        if (eng != null && engineInitialized && engineClosed.compareAndSet(false, true)) {
            runCatching { eng.close() }
                .onFailure { Log.w(TAG, "Ignoring LiteRT-LM Engine.close error: ${it.message}") }
        }
        engine = null
        engineInitialized = false
        currentModelId = null
        currentModelPath = null
        currentBackendKind = null
        currentAudioEnabled = false
        state.set(EngineState.UNLOADED)
    }

    private fun safeCloseConversation(conversation: Conversation?) {
        if (conversation == null) return
        if (conversation.isAlive) {
            runCatching { conversation.close() }
                .onFailure { Log.w(TAG, "Ignoring Conversation.close error: ${it.message}") }
        }
    }

    override suspend fun extractMemories(
        transcriptText: String,
        language: String,
        timestampMs: Long
    ): Result<List<ExtractedMemoryDraft>> = runCatching {
        val systemPrompt = """
            You are an offline personal AI memory extractor for spoken transcripts (English, Hindi, or Hinglish).
            Extract only information explicitly or plausibly stated in the transcript. NEVER invent facts.
            Respond ONLY with valid JSON (no markdown commentary):
            {"memories":[{"category":"FACT|PREFERENCE|DECISION|COMMITMENT|TASK|DEADLINE|EVENT|IDEA|QUESTION|ENTITY|PROJECT|MEETING_NOTE|FOLLOW_UP","title":"short executive headline","content":"concise memory","confidence":0.0,"certainty":"EXPLICIT|INFERRED_MEDIUM|UNCERTAIN","entities":[{"name":"Name","type":"PERSON|PROJECT|ORGANIZATION|PLACE|TOPIC"}],"dueLabel":"Tomorrow 5 PM or null"}]}
            If nothing meaningful exists, return {"memories":[]}.
        """.trimIndent()

        val (rawText, _) = generateSingleTurn(
            systemPrompt = systemPrompt,
            userContent = Contents.of("Language=$language\nTranscript:\n$transcriptText"),
            temperature = 0.1f,
            maxOutputTokens = 1_024,
            thinkingConfig = LlmThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)
        )
        LlmJsonHelper.parseExtractedMemories(rawText, timestampMs)
    }

    override suspend fun extractExecutiveIntelligence(
        transcriptText: String,
        language: String,
        captureMode: CaptureMode,
        speakerLabel: String?,
        timestampMs: Long
    ): Result<ExecutiveExtractionBundle> = runCatching {
        val speakerHint = speakerLabel ?: "Unknown"
        val systemPrompt = """
            You are a private offline AI Executive Chief of Staff analyzing a spoken transcript (English, Hindi, or Hinglish).
            Extract ONLY explicitly supported facts cleanly, preserving exact quotes. NEVER invent people, amounts, deadlines, decisions, or commitments.
            Distinguish tentative ideas/possibilities ("might invest ₹5 crore", "thinking of") from confirmed decisions or commitments.
            Respond ONLY with valid JSON:
            {"decisions":[{"title":"...","description":"...","owner":null,"participants":[],"context":"","attributionType":"IDEA|SUGGESTION|DECISION","status":"PROPOSED|DECIDED|DEFERRED","quote":"verbatim snippet","confidence":0.8}],"commitments":[{"ownerRole":"PRINCIPAL|OTHER|UNKNOWN","owner":"Principal or name","recipient":"name or null","action":"...","dueLabel":"Tomorrow 5 PM or null","quote":"verbatim snippet","confidence":0.8}],"opportunities":[{"title":"...","description":"...","type":"INVESTMENT|BUSINESS|PARTNERSHIP|OTHER","relatedEntity":"Company or person or null","potentialValue":"raw amount or null","nextStep":"... or null","stage":"MENTIONED|EXPLORING|DUE_DILIGENCE","quote":"verbatim snippet","confidence":0.75}],"risks":[{"description":"...","relatedEntity":null,"severity":"LOW|MEDIUM|HIGH|CRITICAL","quote":"verbatim snippet","confidence":0.75}],"financials":[{"metricType":"REVENUE|VALUATION|FUNDING_ASK|INVESTMENT_AMOUNT|COST|OWNERSHIP_PCT|OTHER","amountValue":null,"currency":"INR|USD|EUR|PCT|","rawAmount":"exact figure from text","period":"FY26 or Annual or null","relatedEntity":null,"statementKind":"TENTATIVE|CLAIMED|CONFIRMED|HISTORICAL","quote":"verbatim snippet","confidence":0.75}],"questions":[{"question":"...","responsiblePerson":null,"quote":"verbatim snippet","confidence":0.75}],"people":[{"name":"Exact Name","organization":"","designation":"","role":"","relationship":"","contact":"","quote":"verbatim snippet","confidence":0.8}],"companies":[{"name":"Exact Company","industry":"","businessModel":"","products":"","revenue":"","valuation":"","quote":"verbatim snippet","confidence":0.8}],"relationships":[{"from":"Name","fromType":"PERSON|COMPANY","to":"Target Name","toType":"COMPANY|PERSON","type":"FOUNDER_OF|WORKS_AT|INVESTOR_IN|ADVISOR_TO|CLIENT_OF|PARTNER_OF|CO_FOUNDER|INTRODUCED_BY|DISCUSSED_WITH|OTHER","description":"","quote":"verbatim snippet","confidence":0.75}]}
            Return empty arrays [] for categories with nothing in the transcript.
        """.trimIndent()

        val (rawText, _) = generateSingleTurn(
            systemPrompt = systemPrompt,
            userContent = Contents.of("CaptureMode=${captureMode.name}, Speaker=$speakerHint, Language=$language\nTranscript:\n${transcriptText.take(5_500)}"),
            temperature = 0.1f,
            maxOutputTokens = 1_280,
            thinkingConfig = LlmThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)
        )
        LlmJsonHelper.parseExecutiveExtraction(
            rawText = rawText,
            transcriptText = transcriptText,
            timestampMs = timestampMs,
            captureMode = captureMode,
            speakerLabel = speakerLabel
        )
    }

    override suspend fun extractStructuredBenchmark(
        transcriptText: String
    ): Result<StructuredExtractionBenchmarkResult> = runCatching {
        val systemPrompt = """
            Analyze the spoken English/Hindi/Hinglish transcript and respond ONLY with valid JSON using these exact keys:
            {"topics":["..."],"people":["..."],"decisions":["..."],"actionItems":["..."]}
            Do not add markdown prose outside the JSON object. Use [] for empty categories.
        """.trimIndent()

        val (rawText, metrics) = generateSingleTurn(
            systemPrompt = systemPrompt,
            userContent = Contents.of(transcriptText.take(6_000)),
            temperature = 0.1f,
            maxOutputTokens = 768,
            thinkingConfig = LlmThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)
        )
        val parsed = LlmJsonHelper.parseStructuredBenchmarkSchema(rawText)
        StructuredExtractionBenchmarkResult(
            rawText = rawText,
            validJson = parsed.validJson,
            schemaComplete = parsed.schemaComplete,
            topics = parsed.topics,
            people = parsed.people,
            decisions = parsed.decisions,
            actionItems = parsed.actionItems,
            metrics = metrics
        )
    }

    override suspend fun generateRollingSummary(
        chunkTexts: List<String>,
        periodLabel: String
    ): Result<GeneratedSummaryDraft> = runCatching {
        val merged = chunkTexts.joinToString("\n---\n").take(computeMaxSourceChars())
        val systemPrompt = """
            Summarize these 5–10 minute conversation chunks for "$periodLabel" strictly from the text.
            Respond ONLY with valid JSON:
            {"title":"...","markdownBody":"...","keyDecisions":["..."],"pendingTasks":["..."],"followUps":["..."]}
        """.trimIndent()
        val (rawText, _) = generateSingleTurn(
            systemPrompt = systemPrompt,
            userContent = Contents.of(merged),
            temperature = 0.15f,
            maxOutputTokens = 768,
            thinkingConfig = LlmThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)
        )
        LlmJsonHelper.parseSummaryDraft(rawText, SummaryType.CONVERSATION, periodLabel)
    }

    override suspend fun generateSummary(
        summaryType: SummaryType,
        periodLabel: String,
        sources: List<GroundedSourceSnippet>,
        thinkingConfig: LlmThinkingConfig,
        templateKey: String,
        clockBanner: String
    ): Result<GeneratedSummaryDraft> = runCatching {
        val contextText = buildBoundedSourceContext(sources, computeMaxSourceChars())
        val templateGuidance = when (templateKey.uppercase()) {
            "FOLLOW_UP_EMAIL" -> """
                Write markdownBody as a crisp, ready-to-send executive follow-up email (Subject line, brief recap, Confirmed Decisions, Action Items with owners/due dates, Open Follow-Ups, closing) strictly from the sources.
            """.trimIndent()
            "BOARD_MINUTES" -> """
                Write markdownBody as formal board minutes with sections: Resolutions & Confirmed Decisions, Assigned Action Register (owner + deadline), Risks & Open Questions, and Chronological Discussion Record.
            """.trimIndent()
            else -> """
                Write markdownBody starting with a crisp 2-3 sentence Executive TL;DR covering the full session arc from start to end, followed by Key Decisions, Open Risks, Action Items (owner + due date), and Topic Breakdown.
            """.trimIndent()
        }
        val clockSection = if (clockBanner.isNotBlank()) "\n$clockBanner\n" else ""
        val systemPrompt = """
            Generate a grounded ${summaryType.name} summary for "$periodLabel" strictly from the provided recordings, chunks, structured items, and notes.
            $clockSection
            Instructions:
            - $templateGuidance
            - Distinguish sources accurately by Capture Mode ([Meeting], [Voice Journal], [Quick Capture], [Ambient], [Manual Note]), Speaker names, and Agenda/Context when provided.
            - NEVER invent events, numbers, people, tasks, or decisions not present in sources. Cite sources inline like [S1].
            - Respond ONLY with valid JSON:
              {"title":"...","markdownBody":"...","keyDecisions":["..."],"pendingTasks":["..."],"followUps":["..."]}
        """.trimIndent()

        val (rawText, _) = generateSingleTurn(
            systemPrompt = systemPrompt,
            userContent = Contents.of(contextText),
            temperature = 0.15f,
            maxOutputTokens = 2_048,
            thinkingConfig = thinkingConfig
        )
        LlmJsonHelper.parseSummaryDraft(rawText, summaryType, periodLabel)
    }

    override suspend fun generateProductivityBrief(
        statsContext: String,
        sources: List<GroundedSourceSnippet>,
        thinkingConfig: LlmThinkingConfig
    ): Result<String> = runCatching {
        val bounded = buildBoundedSourceContext(sources, computeMaxSourceChars() / 2)
        val systemPrompt = """
            You are Sunbo, a personal 2nd Mind productivity coach running 100% offline on-device.
            Given the user's recent memories, tasks, and metrics below, write a crisp, actionable Productivity Brief with 3 short bullet sections:
            1. **Focus Themes** (what occupied the user's mind recently)
            2. **Priority Next Actions** (unfinished tasks/commitments strictly from the notes)
            3. **Quick 2nd-Mind Nudge** (1 concise suggestion)
            Rules: NEVER invent events, names, or tasks not listed. Cite [S#] where relevant. Keep it under 180 words.
        """.trimIndent()
        val (rawText, _) = generateSingleTurn(
            systemPrompt = systemPrompt,
            userContent = Contents.of("$statsContext\n\nRecent Memories & Tasks:\n$bounded"),
            temperature = 0.2f,
            maxOutputTokens = 640,
            thinkingConfig = thinkingConfig
        )
        rawText.trim()
    }

    override suspend fun extractActionItemsToolCall(transcriptText: String): Result<String> = runCatching {
        val systemPrompt = """
            Extract concrete mobile action items (reminders, calls, messages, calendar events) as JSON:
            {"actions":[{"tool":"create_reminder|schedule_event|send_followup","title":"...","due":"...","assignee":"..."}]}
        """.trimIndent()
        val (rawText, _) = generateSingleTurn(
            systemPrompt = systemPrompt,
            userContent = Contents.of(transcriptText.take(2_500)),
            temperature = 0.05f,
            maxOutputTokens = 512,
            thinkingConfig = LlmThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)
        )
        LlmJsonHelper.extractJsonObject(rawText)
    }

    override suspend fun transcribeAudio(
        wavBytes: ByteArray,
        languageMode: AsrLanguageMode,
        scriptMode: AsrScriptMode
    ): Result<String> = runCatching {
        val langHint = when (languageMode) {
            AsrLanguageMode.AUTO -> "Detect spoken language (English, Hindi, or Hinglish)."
            AsrLanguageMode.HINGLISH -> "Speech is Hinglish (mixed Hindi and English)."
            AsrLanguageMode.ENGLISH -> "Speech is English."
            AsrLanguageMode.HINDI -> "Speech is Hindi."
        }
        val scriptHint = when (scriptMode) {
            AsrScriptMode.CANONICAL -> "Use natural canonical script."
            AsrScriptMode.ROMAN -> "Transliterate Hindi words into Roman/Latin script."
            AsrScriptMode.DEVANAGARI -> "Write Hindi speech in Devanagari script."
            AsrScriptMode.BOTH -> "Preserve mixed Devanagari + Latin script naturally."
        }
        val prompt = "Transcribe the speech in this audio accurately and verbatim. $langHint $scriptHint Output only the transcript text."
        val (rawText, _) = generateSingleTurn(
            systemPrompt = "You are a precise offline speech transcriber.",
            userContent = Contents.of(
                Content.AudioBytes(wavBytes),
                Content.Text(prompt)
            ),
            temperature = 0.0f,
            maxOutputTokens = 768,
            thinkingConfig = LlmThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)
        )
        rawText.trim()
    }

    override fun streamGroundedQuestion(
        question: String,
        sources: List<GroundedSourceSnippet>,
        priorTurns: List<AskConversationTurn>,
        thinkingConfig: LlmThinkingConfig,
        promptContext: AskPromptContext,
        tools: List<LlmToolDefinition>,
        onToolExecuting: ((String) -> Unit)?
    ): Flow<LlmStreamChunk> = callbackFlow {
        val contextHeaders = listOf(
            promptContext.clockBanner,
            promptContext.activeScopeBanner,
            promptContext.vaultCatalogBanner
        ).filter { it.isNotBlank() }.joinToString("\n\n")

        val customBlock = promptContext.customInstructions.trim()
            .takeIf { it.isNotEmpty() }
            ?.take(1_200)
            ?.let { "\n\n[USER CUSTOM INSTRUCTIONS]\n$it\n(Follow these formatting/style instructions strictly WITHOUT breaking factual grounding.)" }
            .orEmpty()

        val systemPrompt = if (promptContext.generalChatMode) {
            buildString {
                appendLine("You are Sunbo, a helpful, concise, 100% offline AI assistant running locally on the user's Sovereign Vault device.")
                appendLine("This is a separate General & Documents chat — do NOT assume or mix in meeting recordings, calendar notes, or prior tasks unless the user explicitly attached them below.")
                appendLine("When attached document excerpts are provided as [S1], [S2], answer accurately based on them and cite [S1], [S2] inline. For general questions with no documents attached, answer directly and helpfully. Respond in the user's language.")
                if (customBlock.isNotBlank()) {
                    append(customBlock)
                }
            }.trim()
        } else if (tools.isEmpty()) {
            buildString {
                appendLine("You are Sunbo, an offline AI Chief of Staff. Answer concisely and accurately using ONLY the provided sources and prior turns. Never invent facts. Cite [S1], [S2] when quoting evidence. Respond in the user's language.")
                if (contextHeaders.isNotBlank()) {
                    appendLine()
                    appendLine(contextHeaders)
                }
                if (customBlock.isNotBlank()) {
                    append(customBlock)
                }
            }.trim()
        } else {
            buildString {
                appendLine("You are Sunbo, an executive Chief-of-Staff and 100% offline Personal AI Executive Intelligence Assistant.")
                if (contextHeaders.isNotBlank()) {
                    appendLine()
                    appendLine(contextHeaders)
                }
                if (customBlock.isNotBlank()) {
                    append(customBlock)
                    appendLine()
                }
                appendLine()
                appendLine("Answer the user's question concisely, directly, and accurately using the numbered sources below, prior conversation turns, and your Vault tools when helpful.")
                appendLine("Rules:")
                appendLine("1. Lead with the direct factual answer or structured bulleted takeaways — skip filler introductions.")
                appendLine("2. TEMPORAL & SOURCE DISTINCTION: Use [CLOCK & CALENDAR] to resolve relative dates (today, this week, last week, Monday..Sunday).")
                appendLine("3. TOOLS: Only state tool results that actually returned.")
                appendLine("4. STRICT GROUNDING: NEVER fabricate people, companies, numbers, or decisions. Cite [S1], [S2] inline. Respond in the user's language.")
            }.trim()
        }

        val initialMessages = buildList {
            for (turn in priorTurns.takeLast(3)) {
                add(Message.user(turn.question))
                val carryMeta = buildList {
                    if (turn.temporalLabel?.isNotBlank() == true) add("Window: ${turn.temporalLabel}")
                    if (turn.citedSessionIds.isNotEmpty()) add("Sessions: ${turn.citedSessionIds.joinToString(",")}")
                }.takeIf { it.isNotEmpty() }?.joinToString(" | ")
                val answerBody = if (carryMeta != null) {
                    "${turn.answer.take(360)}\n[$carryMeta]"
                } else {
                    turn.answer.take(400)
                }
                add(Message.model(answerBody))
            }
        }
        val context = buildBoundedSourceContext(sources, computeMaxSourceChars())
        val baseUserPrompt = if (context.isNotBlank()) {
            "Question: $question\n\nGrounded Sources:\n$context"
        } else {
            "Question: $question\n\n(No pre-matched transcript snippets; use [CLOCK & CALENDAR]${if (tools.isNotEmpty()) ", [VAULT DIRECTORY], or Vault tools" else ""} if needed.)"
        }
        val userPrompt = if (!thinkingConfig.enableThinking && currentModelId?.contains("qwen3", ignoreCase = true) == true) {
            "$baseUserPrompt\n/no_think"
        } else {
            baseUserPrompt
        }

        val toolNameRegex = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"")
        val toolProviders: List<ToolProvider> = tools.map { def ->
            val toolName = toolNameRegex.find(def.openApiSchemaJson)?.groupValues?.getOrNull(1) ?: "vault_tool"
            tool(object : OpenApiTool {
                override fun getToolDescriptionJsonString(): String = def.openApiSchemaJson
                override fun execute(paramsJsonString: String): String = try {
                    runBlocking(Dispatchers.IO) {
                        runCatching { onToolExecuting?.invoke(toolName) }
                        withTimeoutOrNull(8_000L) {
                            try {
                                def.execute(paramsJsonString)
                            } catch (err: Throwable) {
                                "{\"error\":\"${err.message?.replace("\"", "'") ?: "Tool failed"}\"}"
                            }
                        } ?: "{\"error\":\"Tool execution timed out\"}"
                    }
                } catch (err: Throwable) {
                    Log.e(TAG, "Native tool callback failed for $toolName: ${err.message}", err)
                    "{\"error\":\"${err.message?.replace("\"", "'") ?: "Tool execution error"}\"}"
                }
            })
        }

        val job = launch(litertDispatcher) {
            val activeEngine = engine
            if (!isLoaded() || activeEngine == null) {
                close(IllegalStateException("Local LiteRT-LM engine is not loaded."))
                return@launch
            }

            val doneDeferred = CompletableDeferred<Unit>()
            activeStreamDoneDeferred = doneDeferred
            state.set(EngineState.STREAMING)

            val maxOutTokens = if (currentBackendKind == LlmBackendKind.CPU) {
                320
            } else {
                minOf(1_536, (currentMaxTokens / 2).coerceAtLeast(512))
            }
            val conv = try {
                if (toolProviders.isNotEmpty()) {
                    try {
                        activeEngine.createConversation(
                            ConversationConfig(
                                systemInstruction = Contents.of(systemPrompt),
                                initialMessages = initialMessages,
                                tools = toolProviders,
                                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.15, seed = 0),
                                automaticToolCalling = true,
                                maxOutputToken = maxOutTokens,
                                thinkingConfig = ThinkingConfig(
                                    enableThinking = thinkingConfig.enableThinking,
                                    thinkingTokenBudget = thinkingConfig.thinkingTokenBudget
                                )
                            )
                        )
                    } catch (toolErr: Throwable) {
                        Log.w(TAG, "Model/config rejected native tool providers, retrying without tools: ${toolErr.message}")
                        activeEngine.createConversation(
                            ConversationConfig(
                                systemInstruction = Contents.of(systemPrompt),
                                initialMessages = initialMessages,
                                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.15, seed = 0),
                                maxOutputToken = maxOutTokens,
                                thinkingConfig = ThinkingConfig(
                                    enableThinking = thinkingConfig.enableThinking,
                                    thinkingTokenBudget = thinkingConfig.thinkingTokenBudget
                                )
                            )
                        )
                    }
                } else {
                    activeEngine.createConversation(
                        ConversationConfig(
                            systemInstruction = Contents.of(systemPrompt),
                            initialMessages = initialMessages,
                            samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.15, seed = 0),
                            maxOutputToken = maxOutTokens,
                            thinkingConfig = ThinkingConfig(
                                enableThinking = thinkingConfig.enableThinking,
                                thinkingTokenBudget = thinkingConfig.thinkingTokenBudget
                            )
                        )
                    )
                }
            } catch (t: Throwable) {
                activeStreamDoneDeferred = null
                state.set(EngineState.READY)
                close(t)
                return@launch
            }
            activeConversation = conv

            val startNs = SystemClock.elapsedRealtimeNanos()
            var firstTokenNs = 0L
            var approxOutputChars = 0
            var approxThoughtChars = 0
            val thinkSplitter = ThinkTagStreamSplitter()

            val sdkThinking = ThinkingConfig(
                enableThinking = thinkingConfig.enableThinking,
                thinkingTokenBudget = thinkingConfig.thinkingTokenBudget
            )

            try {
                conv.sendMessageAsync(
                    Contents.of(userPrompt),
                    object : MessageCallback {
                        override fun onMessage(message: Message) {
                            val rawDelta = extractAnswerText(message)
                            val split = thinkSplitter.push(rawDelta)
                            val channelThought = message.channels["thought"].orEmpty()
                            val delta = split.answerDelta
                            val thought = channelThought + split.thoughtDelta
                            if (firstTokenNs == 0L && (delta.isNotEmpty() || thought.isNotEmpty())) {
                                firstTokenNs = SystemClock.elapsedRealtimeNanos()
                            }
                            approxOutputChars += delta.length
                            approxThoughtChars += thought.length
                            if (delta.isNotEmpty() || thought.isNotEmpty()) {
                                trySend(LlmStreamChunk(deltaText = delta, thoughtDelta = thought))
                            }
                        }

                        override fun onDone() {
                            val tail = thinkSplitter.flush()
                            approxOutputChars += tail.answerDelta.length
                            approxThoughtChars += tail.thoughtDelta.length
                            if (tail.answerDelta.isNotEmpty() || tail.thoughtDelta.isNotEmpty()) {
                                trySend(LlmStreamChunk(deltaText = tail.answerDelta, thoughtDelta = tail.thoughtDelta))
                            }
                            val metrics = buildMetrics(
                                conv = conv,
                                startNs = startNs,
                                firstTokenNs = firstTokenNs,
                                approxOutputChars = approxOutputChars,
                                approxThoughtChars = approxThoughtChars
                            )
                            Log.i(
                                TAG,
                                "Completed $currentModelId ($currentBackendKind): total=${metrics.totalMs}ms ttft=${metrics.ttftMs}ms in=${metrics.inputTokens}tok (${"%.1f".format(metrics.prefillTokensPerSec)}/s) out=${metrics.outputTokens}tok (${"%.1f".format(metrics.decodeTokensPerSec)}/s) thoughtTok=${metrics.thoughtTokens}"
                            )
                            trySend(LlmStreamChunk(isDone = true, metrics = metrics))
                            doneDeferred.complete(Unit)
                        }

                        override fun onError(throwable: Throwable) {
                            doneDeferred.completeExceptionally(throwable)
                        }
                    },
                    thinkingConfig = sdkThinking
                )
                doneDeferred.await()
                close()
            } catch (ce: CancellationException) {
                runCatching { if (conv.isAlive) conv.cancelProcess() }
                close(ce)
            } catch (t: Throwable) {
                close(t)
            } finally {
                safeCloseConversation(conv)
                if (activeConversation === conv) activeConversation = null
                if (activeStreamDoneDeferred === doneDeferred) activeStreamDoneDeferred = null
                if (state.get() == EngineState.STREAMING || state.get() == EngineState.CANCELLING) {
                    state.set(EngineState.READY)
                }
            }
        }

        awaitClose {
            if (job.isActive) {
                cancelActiveGeneration()
                job.cancel()
            }
        }
    }

    private suspend fun generateSingleTurn(
        systemPrompt: String,
        userContent: Contents,
        temperature: Float,
        maxOutputTokens: Int,
        thinkingConfig: LlmThinkingConfig
    ): Pair<String, LlmGenerationMetrics> = withContext(litertDispatcher) {
        val activeEngine = engine
        if (!isLoaded() || activeEngine == null) {
            throw IllegalStateException("Local LiteRT-LM model is not loaded. Load a .litertlm model in Model Manager.")
        }

        val doneDeferred = CompletableDeferred<Unit>()
        activeStreamDoneDeferred = doneDeferred
        state.set(EngineState.STREAMING)

        val sdkThinking = ThinkingConfig(
            enableThinking = thinkingConfig.enableThinking,
            thinkingTokenBudget = thinkingConfig.thinkingTokenBudget
        )

        val conv = activeEngine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(systemPrompt),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = temperature.toDouble(), seed = 0),
                maxOutputToken = minOf(maxOutputTokens, (currentMaxTokens / 2).coerceAtLeast(512)),
                thinkingConfig = sdkThinking
            )
        )
        activeConversation = conv

        val answerBuf = StringBuilder()
        val thoughtBuf = StringBuilder()
        val thinkSplitter = ThinkTagStreamSplitter()
        val startNs = SystemClock.elapsedRealtimeNanos()
        var firstTokenNs = 0L

        val isQwen3NoThink = !thinkingConfig.enableThinking && currentModelId?.contains("qwen3", ignoreCase = true) == true
        val effectiveUserContent = if (isQwen3NoThink) {
            val parts = userContent.contents
            if (parts.isNotEmpty() && parts.all { it is Content.Text }) {
                val merged = parts.joinToString("\n") { (it as Content.Text).text }
                Contents.of("$merged\n/no_think")
            } else {
                userContent
            }
        } else {
            userContent
        }

        try {
            conv.sendMessageAsync(
                effectiveUserContent,
                object : MessageCallback {
                    override fun onMessage(message: Message) {
                        val rawDelta = extractAnswerText(message)
                        val split = thinkSplitter.push(rawDelta)
                        val channelThought = message.channels["thought"].orEmpty()
                        val delta = split.answerDelta
                        val thought = channelThought + split.thoughtDelta
                        if (firstTokenNs == 0L && (delta.isNotEmpty() || thought.isNotEmpty())) {
                            firstTokenNs = SystemClock.elapsedRealtimeNanos()
                        }
                        if (delta.isNotEmpty()) answerBuf.append(delta)
                        if (thought.isNotEmpty()) thoughtBuf.append(thought)
                    }

                    override fun onDone() {
                        val tail = thinkSplitter.flush()
                        if (tail.answerDelta.isNotEmpty()) answerBuf.append(tail.answerDelta)
                        if (tail.thoughtDelta.isNotEmpty()) thoughtBuf.append(tail.thoughtDelta)
                        doneDeferred.complete(Unit)
                    }

                    override fun onError(throwable: Throwable) {
                        doneDeferred.completeExceptionally(throwable)
                    }
                },
                thinkingConfig = sdkThinking
            )
            doneDeferred.await()
            val metrics = buildMetrics(
                conv = conv,
                startNs = startNs,
                firstTokenNs = firstTokenNs,
                approxOutputChars = answerBuf.length,
                approxThoughtChars = thoughtBuf.length
            )
            answerBuf.toString() to metrics
        } catch (ce: CancellationException) {
            runCatching { if (conv.isAlive) conv.cancelProcess() }
            throw ce
        } finally {
            safeCloseConversation(conv)
            if (activeConversation === conv) activeConversation = null
            if (activeStreamDoneDeferred === doneDeferred) activeStreamDoneDeferred = null
            if (state.get() == EngineState.STREAMING || state.get() == EngineState.CANCELLING) {
                state.set(EngineState.READY)
            }
        }
    }

    @OptIn(ExperimentalApi::class)
    private fun buildMetrics(
        conv: Conversation,
        startNs: Long,
        firstTokenNs: Long,
        approxOutputChars: Int,
        approxThoughtChars: Int
    ): LlmGenerationMetrics {
        val totalMs = ((SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L).coerceAtLeast(1L)
        val bench = runCatching { conv.getBenchmarkInfo() }.getOrNull()
        val ttftMs = bench?.timeToFirstTokenInSecond?.takeIf { it > 0.0 }?.let { (it * 1000.0).toLong() }
            ?: if (firstTokenNs > startNs) ((firstTokenNs - startNs) / 1_000_000L) else totalMs
        val outTokens = bench?.lastDecodeTokenCount?.takeIf { it > 0 } ?: (approxOutputChars / 4).coerceAtLeast(1)
        val inTokens = bench?.lastPrefillTokenCount ?: 0
        val prefillRate = bench?.lastPrefillTokensPerSecond?.toFloat()?.takeIf { it > 0f } ?: 0f
        val decodeRate = bench?.lastDecodeTokensPerSecond?.toFloat()?.takeIf { it > 0f }
            ?: run {
                val decodeSec = ((totalMs - ttftMs).coerceAtLeast(1L)) / 1000f
                outTokens / decodeSec
            }
        return LlmGenerationMetrics(
            coldStartLoadMs = lastColdStartMs,
            ttftMs = ttftMs,
            prefillTokensPerSec = prefillRate,
            decodeTokensPerSec = decodeRate,
            inputTokens = inTokens,
            outputTokens = outTokens,
            thoughtTokens = (approxThoughtChars / 4),
            totalMs = totalMs
        )
    }

    private fun extractAnswerText(message: Message): String {
        val parts = message.contents.contents.filterIsInstance<Content.Text>()
        if (parts.isNotEmpty()) {
            return parts.joinToString("") { it.text }
        }
        return ""
    }

    private fun computeMaxSourceChars(): Int {
        if (currentBackendKind == LlmBackendKind.CPU) {
            return 1_200
        }
        if (currentMaxTokens <= 4_096) {
            return 4_200
        }
        val availableTokens = (currentMaxTokens - 1_536).coerceAtLeast(768)
        return (availableTokens * 3).coerceAtMost(18_000)
    }

    private fun buildBoundedSourceContext(
        sources: List<GroundedSourceSnippet>,
        maxChars: Int
    ): String {
        if (sources.isEmpty()) return ""
        val sb = StringBuilder()
        val perItemCap = if (sources.size > 6) {
            (maxChars / sources.size).coerceIn(520, 1_800)
        } else {
            maxChars
        }
        for (s in sources) {
            val modeLabel = when (s.sourceCaptureMode?.uppercase()) {
                "MEETING" -> "Meeting"
                "VOICE_JOURNAL" -> "Voice Journal"
                "QUICK_CAPTURE" -> "Quick Capture"
                "AMBIENT" -> "Ambient"
                "MANUAL_NOTE" -> "Manual Note"
                else -> null
            }
            val provenanceParts = buildList {
                modeLabel?.let { add(it) }
                s.sourceLabel?.takeIf { it.isNotBlank() && !it.equals(modeLabel, ignoreCase = true) }?.let { add(it) }
                add(s.formattedTime)
                s.speakerLabel?.takeIf { it.isNotBlank() }?.let { add("Speaker: $it") }
                s.relativeTimestampLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString(" | ")
            val typeTag = s.recordType?.takeIf { it.isNotBlank() }?.let { "[$it]" }
                ?: s.category?.let { "(${it.name})" }.orEmpty()
            val verifTag = s.verificationLabel?.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
            val certNote = if (s.certaintyLevel == CertaintyLevel.UNCERTAIN) " [UNCERTAIN]" else ""
            val clippedText = if (s.text.length > perItemCap) s.text.take(perItemCap) + "…" else s.text
            val line = "[${s.citationTag} | $provenanceParts] $typeTag$verifTag$certNote $clippedText\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
        }
        return sb.toString().trim()
    }

    companion object {
        private const val TAG = "LiteRtLmEngine"
        private const val BACKEND_CACHE_PREFS = "sunbo_litert_backend_cache"
    }
}
