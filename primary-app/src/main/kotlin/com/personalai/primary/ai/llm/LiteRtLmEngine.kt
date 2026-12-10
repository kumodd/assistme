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
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.google.ai.edge.litertlm.ThinkingConfig
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.ai.contracts.LlmBackendKind
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.contracts.LlmGenerationMetrics
import com.personalai.primary.ai.contracts.LlmStreamChunk
import com.personalai.primary.ai.contracts.LlmThinkingConfig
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
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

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
@Singleton
class LiteRtLmEngine @Inject constructor(
    @ApplicationContext private val context: Context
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
            ExperimentalFlags.enableSpeculativeDecoding = enableMtp && preferGpu

            val chosenBackend: Backend
            val chosenKind: LlmBackendKind
            var loadedEngine: Engine? = null
            var loadError: Throwable? = null

            val candidateOrder = if (preferGpu) {
                listOf(Backend.GPU() to LlmBackendKind.GPU_MTP, Backend.CPU(threadCount = 4) to LlmBackendKind.CPU)
            } else {
                listOf(Backend.CPU(threadCount = 4) to LlmBackendKind.CPU)
            }

            var resolvedKind = LlmBackendKind.CPU
            for ((backend, kind) in candidateOrder) {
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
        thinkingConfig: LlmThinkingConfig
    ): Result<GeneratedSummaryDraft> = runCatching {
        val contextText = buildBoundedSourceContext(sources, computeMaxSourceChars())
        val systemPrompt = """
            Generate a grounded ${summaryType.name} summary for "$periodLabel" strictly from the provided transcripts and memories.
            Do NOT invent events, tasks, or decisions not present in sources. Cite sources inline like [S1].
            Respond ONLY with valid JSON:
            {"title":"...","markdownBody":"...","keyDecisions":["..."],"pendingTasks":["..."],"followUps":["..."]}
        """.trimIndent()

        val (rawText, _) = generateSingleTurn(
            systemPrompt = systemPrompt,
            userContent = Contents.of(contextText),
            temperature = 0.15f,
            maxOutputTokens = 1_536,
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
        thinkingConfig: LlmThinkingConfig
    ): Flow<LlmStreamChunk> = callbackFlow {
        val systemPrompt = """
            You are Sunbo, an executive Chief-of-Staff and 100% offline Personal AI Executive Intelligence Assistant.
            Answer the user's question concisely, directly, and accurately ONLY using the numbered structured executive records, entity profiles, summaries, and transcript sources below (plus prior turns in this conversation if resolving follow-up references).
            Rules:
            1. Lead with the direct factual answer or structured bulleted takeaways — skip filler introductions.
            2. NEVER fabricate people, companies, speaker identities, numbers, valuations, deadlines, decisions, or commitments not present in the sources.
            3. STRICT ATTRIBUTION: NEVER turn [Tentative], [Claimed], [IDEA], [SUGGESTION], or [UNCERTAIN] items into confirmed decisions or confirmed investments. Always preserve tentative wording (e.g. "tentatively mentioned", "claimed", "suggested", "deferred").
            4. Cite source tags like [S1], [S2] inline, and include source context (meeting/source, date, speaker, timestamp) when provided.
            5. If the sources do not answer the question, state clearly in one sentence that no evidence was found in your records.
            6. Respond naturally in the user's language (English, Hindi, or Hinglish).
        """.trimIndent()

        val initialMessages = buildList {
            for (turn in priorTurns.takeLast(3)) {
                add(Message.user(turn.question))
                add(Message.model(turn.answer.take(900)))
            }
        }
        val context = buildBoundedSourceContext(sources, computeMaxSourceChars())
        val userPrompt = "Question: $question\n\nGrounded Sources:\n$context"

        val job = launch(litertDispatcher) {
            val activeEngine = engine
            if (!isLoaded() || activeEngine == null) {
                close(IllegalStateException("Local LiteRT-LM engine is not loaded."))
                return@launch
            }

            val doneDeferred = CompletableDeferred<Unit>()
            activeStreamDoneDeferred = doneDeferred
            state.set(EngineState.STREAMING)

            val conv = try {
                activeEngine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(systemPrompt),
                        initialMessages = initialMessages,
                        samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.15, seed = 0),
                        maxOutputToken = minOf(1_536, (currentMaxTokens / 2).coerceAtLeast(512)),
                        thinkingConfig = ThinkingConfig(
                            enableThinking = thinkingConfig.enableThinking,
                            thinkingTokenBudget = thinkingConfig.thinkingTokenBudget
                        )
                    )
                )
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

            val sdkThinking = ThinkingConfig(
                enableThinking = thinkingConfig.enableThinking,
                thinkingTokenBudget = thinkingConfig.thinkingTokenBudget
            )

            try {
                conv.sendMessageAsync(
                    Contents.of(userPrompt),
                    object : MessageCallback {
                        override fun onMessage(message: Message) {
                            val delta = extractAnswerText(message)
                            val thought = message.channels["thought"].orEmpty()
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
                            val metrics = buildMetrics(
                                conv = conv,
                                startNs = startNs,
                                firstTokenNs = firstTokenNs,
                                approxOutputChars = approxOutputChars,
                                approxThoughtChars = approxThoughtChars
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
        val startNs = SystemClock.elapsedRealtimeNanos()
        var firstTokenNs = 0L

        try {
            conv.sendMessageAsync(
                userContent,
                object : MessageCallback {
                    override fun onMessage(message: Message) {
                        val delta = extractAnswerText(message)
                        val thought = message.channels["thought"].orEmpty()
                        if (firstTokenNs == 0L && (delta.isNotEmpty() || thought.isNotEmpty())) {
                            firstTokenNs = SystemClock.elapsedRealtimeNanos()
                        }
                        if (delta.isNotEmpty()) answerBuf.append(delta)
                        if (thought.isNotEmpty()) thoughtBuf.append(thought)
                    }

                    override fun onDone() {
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
        val availableTokens = (currentMaxTokens - 1_536).coerceAtLeast(768)
        return (availableTokens * 3).coerceAtMost(24_000)
    }

    private fun buildBoundedSourceContext(
        sources: List<GroundedSourceSnippet>,
        maxChars: Int
    ): String {
        val sb = StringBuilder()
        for (s in sources) {
            val provenanceParts = buildList {
                s.sourceLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
                add(s.formattedTime)
                s.speakerLabel?.takeIf { it.isNotBlank() }?.let { add("Speaker: $it") }
                s.relativeTimestampLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString(" | ")
            val typeTag = s.recordType?.takeIf { it.isNotBlank() }?.let { "[$it]" }
                ?: s.category?.let { "(${it.name})" }.orEmpty()
            val verifTag = s.verificationLabel?.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
            val certNote = if (s.certaintyLevel == CertaintyLevel.UNCERTAIN) " [UNCERTAIN]" else ""
            val line = "[${s.citationTag} | $provenanceParts] $typeTag$verifTag$certNote ${s.text}\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
        }
        return sb.toString().trim()
    }

    companion object {
        private const val TAG = "LiteRtLmEngine"
    }
}
