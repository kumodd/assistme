package com.personalai.primary.memory

import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.contracts.LlmThinkingConfig
import com.personalai.primary.ai.llm.LlmJsonHelper
import com.personalai.primary.ai.runtime.DeviceTierManager
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.AskAiAuditEntity
import com.personalai.primary.data.db.CertaintyLevel
import com.personalai.primary.data.db.EntityNodeEntity
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.MemoryEntityCrossRef
import com.personalai.primary.data.db.MemoryExtractionStatus
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.SpeakerMeetingDao
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.db.TranscriptChunkDao
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.executive.ExecutiveExtractionEngine
import com.personalai.primary.executive.ExecutiveHybridRetriever
import com.personalai.primary.executive.ExecutiveQueryIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class MemoryEngineStatusSnapshot(
    val isExtracting: Boolean = false,
    val isSummarizing: Boolean = false,
    val isAnswering: Boolean = false,
    val lastProviderUsed: String? = null,
    val lastError: String? = null
)

@Singleton
class MemoryCoordinator @Inject constructor(
    private val syncedContentDao: SyncedContentDao,
    private val transcriptDao: TranscriptDao,
    private val transcriptChunkDao: TranscriptChunkDao,
    private val memoryDao: MemoryDao,
    private val searchEngine: MemorySearchEngine,
    private val settingsRepo: PrimarySettingsRepository,
    private val llmEngine: LlmEngine,
    private val deviceTierManager: DeviceTierManager,
    private val offlineLlm: LocalHeuristicLlmProvider,
    private val reminderScheduler: ReminderScheduler,
    private val executiveExtractionEngine: ExecutiveExtractionEngine,
    private val hybridRetriever: ExecutiveHybridRetriever,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val speakerMeetingDao: SpeakerMeetingDao,
    private val chiefOfStaffTools: ChiefOfStaffTools
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val extractMutex = Mutex()

    private val _status = MutableStateFlow(MemoryEngineStatusSnapshot())
    val status: StateFlow<MemoryEngineStatusSnapshot> = _status.asStateFlow()

    init {
        scope.launch {
            runCatching {
                memoryDao.deleteEntitiesByNormalizedNames(EntityHygiene.JUNK_NORMALIZED_NAMES.toList())
            }
        }
    }

    fun enqueuePendingExtraction() {
        scope.launch {
            extractPendingTranscripts()
        }
    }

    fun retryFailedExtractions() {
        scope.launch {
            transcriptDao.resetFailedExtractionToPending()
            extractPendingTranscripts()
        }
    }

    suspend fun extractPendingTranscripts() = extractMutex.withLock {
        val pending = transcriptDao.getPendingMemoryExtraction()
        if (pending.isEmpty()) return@withLock

        _status.value = _status.value.copy(isExtracting = true, lastError = null)
        val settings = settingsRepo.getSettings()
        val useLiteRt = settings.llmProviderType == LlmProviderType.LOCAL_LITERT_LM &&
            deviceTierManager.ensureLlmReady(isNightDeepBrief = false).isSuccess
        if (useLiteRt && !deviceTierManager.snapshot.value.activeProfile.isLowRamCompact) {
            deviceTierManager.ensureEmbeddingReady()
        }

        for (transcript in pending) {
            extractForSingleTranscript(transcript, useLiteRt)
        }
        _status.value = _status.value.copy(isExtracting = false)
        deviceTierManager.onUserInteractionFinished()
    }

    private suspend fun extractForSingleTranscript(
        transcript: TranscriptEntity,
        useLiteRt: Boolean
    ) {
        runCatching { searchEngine.indexTranscript(transcript) }

        var usedProviderName = if (useLiteRt) {
            "LiteRT-LM (${llmEngine.activeModelId() ?: "local"})"
        } else {
            offlineLlm.providerName
        }

        val res = if (useLiteRt) {
            llmEngine.extractMemories(
                transcriptText = transcript.text,
                language = transcript.language,
                timestampMs = transcript.startTimeMs
            ).recoverCatching { err ->
                usedProviderName = "${offlineLlm.providerName} (fallback)"
                _status.value = _status.value.copy(lastError = "LLM fallback to offline extractor: ${err.message}")
                offlineLlm.extractMemories(transcript.text, transcript.language, transcript.startTimeMs).getOrThrow()
            }
        } else {
            offlineLlm.extractMemories(transcript.text, transcript.language, transcript.startTimeMs)
        }

        res.onSuccess { drafts ->
            val now = System.currentTimeMillis()
            memoryDao.deleteBySourceTranscript(transcript.transcriptId)

            val memoryEntities = mutableListOf<MemoryItemEntity>()
            val taskEntities = mutableListOf<TaskReminderEntity>()
            val crossRefs = mutableListOf<MemoryEntityCrossRef>()

            for (draft in drafts) {
                val memId = UUID.randomUUID().toString()
                val entityNames = draft.entities.map { it.name }.distinct()
                val mem = MemoryItemEntity(
                    memoryId = memId,
                    category = draft.category,
                    title = draft.title,
                    content = draft.content,
                    sourceTranscriptId = transcript.transcriptId,
                    sourceSegmentId = transcript.segmentId,
                    sessionId = transcript.sessionId,
                    sourceTimestampMs = transcript.startTimeMs,
                    confidence = draft.confidence,
                    certaintyLevel = draft.certaintyLevel,
                    entitiesCsv = entityNames.joinToString(", "),
                    extractedAtMs = now
                )
                memoryEntities.add(mem)

                for (ent in draft.entities) {
                    if (!EntityHygiene.isValidEntityName(ent.name)) continue
                    val normalized = ent.name.trim().lowercase()
                    val existing = memoryDao.findEntityByNormalizedName(normalized)
                    val nodeId = existing?.entityId ?: UUID.randomUUID().toString()
                    memoryDao.upsertEntityNode(
                        EntityNodeEntity(
                            entityId = nodeId,
                            name = existing?.name ?: ent.name.trim(),
                            normalizedName = normalized,
                            entityType = existing?.entityType ?: ent.type,
                            mentionCount = (existing?.mentionCount ?: 0) + 1,
                            lastMentionedMs = maxOf(existing?.lastMentionedMs ?: 0L, transcript.startTimeMs)
                        )
                    )
                    crossRefs.add(MemoryEntityCrossRef(memoryId = memId, entityId = nodeId))
                }

                if (draft.category == MemoryCategory.TASK ||
                    draft.category == MemoryCategory.COMMITMENT ||
                    draft.category == MemoryCategory.DEADLINE ||
                    draft.category == MemoryCategory.FOLLOW_UP
                ) {
                    taskEntities.add(
                        TaskReminderEntity(
                            taskId = UUID.randomUUID().toString(),
                            memoryId = memId,
                            sourceTranscriptId = transcript.transcriptId,
                            title = draft.title,
                            notes = draft.content,
                            dueAtMs = draft.dueAtMs,
                            dueLabel = draft.dueLabel,
                            status = TaskReminderStatus.OPEN,
                            notificationScheduled = false,
                            createdAtMs = now
                        )
                    )
                }
            }

            if (memoryEntities.isNotEmpty()) {
                memoryDao.insertMemories(memoryEntities)
                for (m in memoryEntities) {
                    runCatching { searchEngine.indexMemory(m) }
                }
            }
            if (crossRefs.isNotEmpty()) {
                memoryDao.insertMemoryEntityRefs(crossRefs)
            }
            if (taskEntities.isNotEmpty()) {
                memoryDao.insertTasks(taskEntities)
                for (task in taskEntities) {
                    if (reminderScheduler.scheduleTaskReminder(task)) {
                        memoryDao.markTaskNotificationScheduled(task.taskId)
                    }
                }
            }

            runCatching {
                executiveExtractionEngine.extractAndPersist(transcript = transcript, useLiteRt = useLiteRt)
            }

            transcriptDao.updateMemoryExtractionStatus(transcript.transcriptId, MemoryExtractionStatus.COMPLETED)
            _status.value = _status.value.copy(lastProviderUsed = usedProviderName)
        }.onFailure { err ->
            transcriptDao.updateMemoryExtractionStatus(transcript.transcriptId, MemoryExtractionStatus.FAILED)
            _status.value = _status.value.copy(lastError = "Memory extraction failed: ${err.message}")
        }
    }

    suspend fun summarizeUnsummarizedChunks(maxChunks: Int = 3): Int = extractMutex.withLock {
        val pending = transcriptChunkDao.getUnsummarizedChunks(limit = maxChunks)
            .filter { it.mergedText.length >= 120 }
        if (pending.isEmpty()) return@withLock 0

        val settings = settingsRepo.getSettings()
        if (settings.llmProviderType != LlmProviderType.LOCAL_LITERT_LM) return@withLock 0
        if (deviceTierManager.ensureLlmReady(isNightDeepBrief = false).isFailure) return@withLock 0

        var summarized = 0
        for (chunk in pending) {
            val label = searchEngine.formatTimestamp(chunk.startTimeMs)
            llmEngine.generateRollingSummary(
                chunkTexts = listOf(chunk.mergedText),
                periodLabel = label
            ).onSuccess { draft ->
                val summaryText = "${draft.title}: ${draft.markdownBody}".trim()
                if (summaryText.isNotBlank()) {
                    transcriptChunkDao.updateRollingSummary(
                        chunkId = chunk.chunkId,
                        summary = summaryText,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    summarized++
                }
            }
        }
        summarized
    }

    suspend fun generateEndOfDayDeepBrief(nowMs: Long = System.currentTimeMillis()): Result<SummaryEntity> {
        val settings = settingsRepo.getSettings()
        return generateSummaryInternal(
            summaryType = SummaryType.DAILY,
            sessionId = null,
            nowMs = nowMs,
            thinkingConfig = LlmThinkingConfig(
                enableThinking = settings.eodThinkingBudget > 0,
                thinkingTokenBudget = settings.eodThinkingBudget
            ),
            isNightDeepBrief = true
        )
    }

    suspend fun generateSummary(
        summaryType: SummaryType,
        sessionId: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        templateKey: String = "EXECUTIVE_BRIEF"
    ): Result<SummaryEntity> {
        val settings = settingsRepo.getSettings()
        val useThinking = summaryType == SummaryType.DAILY && settings.eodThinkingBudget > 0
        return generateSummaryInternal(
            summaryType = summaryType,
            sessionId = sessionId,
            nowMs = nowMs,
            thinkingConfig = if (useThinking) {
                LlmThinkingConfig(enableThinking = true, thinkingTokenBudget = settings.eodThinkingBudget)
            } else {
                LlmThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)
            },
            isNightDeepBrief = false,
            templateKey = templateKey.uppercase(Locale.US).ifBlank { "EXECUTIVE_BRIEF" }
        )
    }

    private suspend fun generateSummaryInternal(
        summaryType: SummaryType,
        sessionId: String?,
        nowMs: Long,
        thinkingConfig: LlmThinkingConfig,
        isNightDeepBrief: Boolean,
        templateKey: String = "EXECUTIVE_BRIEF"
    ): Result<SummaryEntity> {
        _status.value = _status.value.copy(isSummarizing = true, lastError = null)
        return try {
            val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
            val dayFmt = SimpleDateFormat("EEE, MMM dd yyyy", Locale.US)

            val (startMs, endMs, periodLabel, transcripts, memories) = when (summaryType) {
                SummaryType.DAILY -> {
                    val s = (cal.clone() as Calendar).apply {
                        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                    }.timeInMillis
                    val e = nowMs
                    SummaryScope(
                        s, e, dayFmt.format(Date(nowMs)),
                        transcriptDao.getByDateRange(s, e),
                        memoryDao.getByDateRange(s, e)
                    )
                }
                SummaryType.WEEKLY -> {
                    val s = (cal.clone() as Calendar).apply {
                        add(Calendar.DAY_OF_YEAR, -6)
                        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                    }.timeInMillis
                    val e = nowMs
                    SummaryScope(
                        s, e, "${dayFmt.format(Date(s))} – ${dayFmt.format(Date(e))}",
                        transcriptDao.getByDateRange(s, e),
                        memoryDao.getByDateRange(s, e)
                    )
                }
                SummaryType.CONVERSATION, SummaryType.MEETING -> {
                    val trs = if (sessionId != null) {
                        transcriptDao.getBySession(sessionId)
                    } else {
                        transcriptDao.getRecentTranscripts(48).reversed()
                    }
                    val conv = sessionId?.let { runCatching { executiveDao.getConversationSession(it) }.getOrNull() }
                    val s = trs.minOfOrNull { it.startTimeMs } ?: nowMs
                    val e = trs.maxOfOrNull { it.endTimeMs } ?: nowMs
                    val mems = if (sessionId != null) memoryDao.getBySession(sessionId) else memoryDao.getByDateRange(s, e)
                    val label = conv?.title?.takeIf { it.isNotBlank() }
                        ?: conv?.userContext?.takeIf { it.isNotBlank() }
                        ?: conv?.captureMode?.displayName
                        ?: sessionId?.take(8)
                        ?: "Latest Conversations"
                    SummaryScope(s, e, label, trs, mems)
                }
            }

            val spokenTranscripts = transcripts.filterNot { it.text.startsWith("[Inaudible") || it.text.isBlank() }
            if (spokenTranscripts.isEmpty()) {
                val err = IllegalStateException("No spoken transcripts recorded for $periodLabel yet.")
                _status.value = _status.value.copy(isSummarizing = false, lastError = err.message)
                return Result.failure(err)
            }

            val settings = settingsRepo.getSettings()
            val canUseLiteRt = settings.llmProviderType == LlmProviderType.LOCAL_LITERT_LM &&
                (isNightDeepBrief || deviceTierManager.ensureLlmReady(isNightDeepBrief = false).isSuccess)

            var chunks = if (!sessionId.isNullOrBlank()) {
                runCatching { transcriptChunkDao.getBySession(sessionId) }.getOrDefault(emptyList())
            } else {
                runCatching { transcriptChunkDao.getByDateRange(startMs, endMs) }.getOrDefault(emptyList())
            }

            // Map step: summarize multi-chunk sessions incrementally so full timeline fits 6K-8K context
            if (canUseLiteRt && (chunks.size > 1 || spokenTranscripts.size > 24)) {
                val unsummarized = chunks.filter { it.rollingSummary.isNullOrBlank() && it.mergedText.length >= 160 }.take(6)
                if (unsummarized.isNotEmpty()) {
                    for (ch in unsummarized) {
                        val label = searchEngine.formatTimestamp(ch.startTimeMs)
                        llmEngine.generateRollingSummary(
                            chunkTexts = listOf(ch.mergedText),
                            periodLabel = label
                        ).onSuccess { rollDraft ->
                            val summaryText = "${rollDraft.title}: ${rollDraft.markdownBody}".trim()
                            if (summaryText.isNotBlank()) {
                                transcriptChunkDao.updateRollingSummary(
                                    chunkId = ch.chunkId,
                                    summary = summaryText,
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            }
                        }
                    }
                    chunks = if (!sessionId.isNullOrBlank()) {
                        runCatching { transcriptChunkDao.getBySession(sessionId) }.getOrDefault(chunks)
                    } else {
                        runCatching { transcriptChunkDao.getByDateRange(startMs, endMs) }.getOrDefault(chunks)
                    }
                }
            }

            val allSessionIds = (
                listOfNotNull(sessionId) +
                    spokenTranscripts.map { it.sessionId } +
                    chunks.map { it.sessionId }
                ).filter { it.isNotBlank() }.distinct()
            val sessionsById = if (allSessionIds.isNotEmpty()) {
                runCatching { executiveDao.getConversationsByIds(allSessionIds) }
                    .getOrDefault(emptyList())
                    .associateBy { it.sessionId }
            } else emptyMap()

            val focusConv = sessionId?.let { sessionsById[it] ?: runCatching { executiveDao.getConversationSession(it) }.getOrNull() }
            val sessionParticipants = if (!sessionId.isNullOrBlank()) {
                runCatching { speakerMeetingDao.getParticipantsForSession(sessionId) }.getOrDefault(emptyList())
            } else emptyList()
            val turnsByTranscript = buildMap<String, List<com.personalai.primary.data.db.SpeakerTurnEntity>> {
                val sids = if (!sessionId.isNullOrBlank()) listOf(sessionId) else allSessionIds.take(10)
                for (sid in sids) {
                    runCatching { speakerMeetingDao.getTurnsForSession(sid) }
                        .getOrDefault(emptyList())
                        .filter { it.transcriptId != null }
                        .groupBy { it.transcriptId!! }
                        .forEach { (trId, turns) -> put(trId, turns) }
                }
            }

            val sampledTranscripts = if (spokenTranscripts.size <= 32) {
                spokenTranscripts
            } else {
                // Span the entire meeting/period evenly so late conclusions & actions are never cut off
                val targetCap = 32
                val step = maxOf(1, spokenTranscripts.size / targetCap)
                val even = spokenTranscripts.filterIndexed { i, _ -> i % step == 0 || i >= spokenTranscripts.size - 4 }
                even.distinctBy { it.transcriptId }.take(targetCap)
            }

            val normalizedTemplate = templateKey.uppercase(Locale.US).ifBlank { "EXECUTIVE_BRIEF" }

            val sources = buildList {
                var idx = 1
                if (focusConv != null) {
                    val participantLine = sessionParticipants.joinToString(", ") {
                        if (it.organization.isNotBlank()) "${it.displayName} (${it.organization})" else it.displayName
                    }.ifBlank { focusConv.participantsCsv }
                    val meta = buildString {
                        append("Mode: ${focusConv.captureMode.displayName}. ")
                        if (focusConv.title.isNotBlank()) append("Title: ${focusConv.title}. ")
                        if (focusConv.userContext.isNotBlank()) append("Agenda/Context: ${focusConv.userContext}. ")
                        if (focusConv.category.isNotBlank()) append("Category: ${focusConv.category}. ")
                        if (participantLine.isNotBlank()) append("Participants: $participantLine.")
                    }.trim()
                    if (meta.isNotEmpty()) {
                        add(
                            GroundedSourceSnippet(
                                citationTag = "S${idx++}",
                                transcriptId = spokenTranscripts.first().transcriptId,
                                timestampMs = startMs,
                                formattedTime = searchEngine.formatTimestamp(startMs),
                                text = meta,
                                sessionId = focusConv.sessionId,
                                sourceLabel = focusConv.title.ifBlank { focusConv.captureMode.displayName },
                                sourceCaptureMode = focusConv.captureMode.name,
                                recordType = "${focusConv.captureMode.displayName} Overview"
                            )
                        )
                    }
                }
                for ((cIdx, ch) in chunks.take(20).withIndex()) {
                    val sess = sessionsById[ch.sessionId]
                    val modeName = sess?.captureMode?.name
                    val modeDisplay = sess?.captureMode?.displayName ?: "Session"
                    add(
                        GroundedSourceSnippet(
                            citationTag = "S${idx++}",
                            transcriptId = ch.chunkId,
                            timestampMs = ch.startTimeMs,
                            formattedTime = searchEngine.formatTimestamp(ch.startTimeMs),
                            text = "[Part ${cIdx + 1}/${chunks.size}] ${ch.rollingSummary ?: ch.mergedText.take(650)}",
                            sessionId = ch.sessionId,
                            sourceLabel = sess?.title?.ifBlank { modeDisplay } ?: modeDisplay,
                            sourceCaptureMode = modeName,
                            recordType = "$modeDisplay Section"
                        )
                    )
                }
                for (tr in sampledTranscripts) {
                    val sess = sessionsById[tr.sessionId]
                    val modeDisplay = if (tr.sessionId == "manual_notes") "Manual Note" else (sess?.captureMode?.displayName ?: "Audio")
                    val modeName = if (tr.sessionId == "manual_notes") "MANUAL_NOTE" else sess?.captureMode?.name
                    val turns = turnsByTranscript[tr.transcriptId].orEmpty()
                    val attributedText = if (turns.isNotEmpty()) {
                        turns.joinToString(" | ") { turn ->
                            val who = turn.matchedDisplayName?.takeIf { it.isNotBlank() } ?: turn.clusterSpeakerId
                            "[$who]: ${turn.text}"
                        }
                    } else if (!tr.speakerLabel.isNullOrBlank()) {
                        "[${tr.speakerLabel}]: ${tr.text}"
                    } else {
                        tr.text
                    }
                    val spLabel = turns.mapNotNull { it.matchedDisplayName?.takeIf { n -> n.isNotBlank() } ?: it.clusterSpeakerId.takeIf { c -> c.isNotBlank() } }
                        .distinct()
                        .takeIf { it.isNotEmpty() }
                        ?.joinToString(", ")
                        ?: tr.speakerLabel
                    add(
                        GroundedSourceSnippet(
                            citationTag = "S${idx++}",
                            transcriptId = tr.transcriptId,
                            timestampMs = tr.startTimeMs,
                            formattedTime = searchEngine.formatTimestamp(tr.startTimeMs),
                            text = attributedText,
                            sessionId = tr.sessionId,
                            sourceLabel = sess?.title?.takeIf { it.isNotBlank() } ?: modeDisplay,
                            sourceCaptureMode = modeName,
                            speakerLabel = spLabel,
                            recordType = "$modeDisplay Transcript"
                        )
                    )
                }
                for (m in memories.take(32)) {
                    val sess = sessionsById[m.sessionId]
                    val modeName = if (m.sessionId == "manual_notes") "MANUAL_NOTE" else sess?.captureMode?.name
                    val modeDisplay = if (m.sessionId == "manual_notes") "Manual Note" else (sess?.captureMode?.displayName ?: "Vault Memory")
                    add(
                        GroundedSourceSnippet(
                            citationTag = "M${idx++}",
                            transcriptId = m.sourceTranscriptId,
                            memoryId = m.memoryId,
                            timestampMs = m.sourceTimestampMs,
                            formattedTime = searchEngine.formatTimestamp(m.sourceTimestampMs),
                            category = m.category,
                            certaintyLevel = m.certaintyLevel,
                            text = m.content,
                            sessionId = m.sessionId,
                            sourceLabel = sess?.title?.takeIf { it.isNotBlank() } ?: modeDisplay,
                            sourceCaptureMode = modeName,
                            recordType = "$modeDisplay Memory"
                        )
                    )
                }
            }

            var usedProviderName = if (canUseLiteRt) {
                "LiteRT-LM (${llmEngine.activeModelId() ?: "local"})"
            } else {
                offlineLlm.providerName
            }

            val clockBanner = chiefOfStaffTools.buildClockBanner(nowMs)
            var usedOfflineFallback = !canUseLiteRt
            val draftRes = if (canUseLiteRt) {
                llmEngine.generateSummary(
                    summaryType = summaryType,
                    periodLabel = periodLabel,
                    sources = sources,
                    thinkingConfig = thinkingConfig,
                    templateKey = normalizedTemplate,
                    clockBanner = clockBanner
                )
                    .recoverCatching { err ->
                        usedOfflineFallback = true
                        usedProviderName = "${offlineLlm.providerName} (fallback)"
                        _status.value = _status.value.copy(lastError = "Summary fallback to offline engine: ${err.message}")
                        offlineLlm.generateSummary(summaryType, periodLabel, sources).getOrThrow()
                    }
            } else {
                offlineLlm.generateSummary(summaryType, periodLabel, sources)
            }

            val draft = draftRes.getOrThrow()
            val existingSamePeriod = when {
                summaryType == SummaryType.DAILY -> memoryDao.findRecentSummaryByType(SummaryType.DAILY, startMs)
                sessionId != null -> memoryDao.getSummariesForSession(sessionId).firstOrNull {
                    it.templateKey.equals(normalizedTemplate, ignoreCase = true)
                }
                else -> null
            }
            val formattedBody = if (usedOfflineFallback || (normalizedTemplate == "FOLLOW_UP_EMAIL" && !draft.markdownBody.contains("Subject:", ignoreCase = true))) {
                formatSummaryBodyForTemplate(draft.markdownBody, draft, normalizedTemplate)
            } else {
                draft.markdownBody
            }
            val tldrText = extractTldrSummary(draft.markdownBody, draft.keyDecisions, periodLabel)
            val viewTitle = when (normalizedTemplate) {
                "FOLLOW_UP_EMAIL" -> "${draft.title} · Follow-Up Email"
                "BOARD_MINUTES" -> "${draft.title} · Board Minutes"
                else -> draft.title
            }
            val entity = SummaryEntity(
                summaryId = existingSamePeriod?.summaryId ?: UUID.randomUUID().toString(),
                summaryType = summaryType,
                title = viewTitle,
                periodStartMs = startMs,
                periodEndMs = endMs,
                sessionId = sessionId,
                markdownBody = formattedBody,
                keyDecisionsJson = json.encodeToString(draft.keyDecisions),
                pendingTasksJson = json.encodeToString(draft.pendingTasks),
                followUpsJson = json.encodeToString(draft.followUps),
                sourceTranscriptIdsJson = json.encodeToString(transcripts.map { it.transcriptId }),
                createdAtMs = System.currentTimeMillis(),
                tldr = tldrText,
                templateKey = normalizedTemplate
            )
            memoryDao.upsertSummary(entity)
            runCatching { searchEngine.indexSummary(entity) }
            _status.value = _status.value.copy(isSummarizing = false, lastProviderUsed = usedProviderName)
            if (!isNightDeepBrief) {
                deviceTierManager.onUserInteractionFinished()
            }
            Result.success(entity)
        } catch (t: Throwable) {
            _status.value = _status.value.copy(isSummarizing = false, lastError = t.message)
            Result.failure(t)
        }
    }

    fun cancelActiveGeneration() {
        llmEngine.cancelActiveGeneration()
        _status.value = _status.value.copy(isAnswering = false)
    }

    suspend fun askQuestion(
        question: String,
        nowMs: Long = System.currentTimeMillis(),
        priorTurns: List<AskConversationTurn> = emptyList(),
        sessionId: String? = null,
        customInstructions: String? = null,
        toolPolicyMode: String? = null,
        thinkingBudget: Int? = null,
        preferredModelId: String? = null,
        generalChatMode: Boolean = false,
        attachedDocumentsContext: String? = null,
        onStageChanged: ((String) -> Unit)? = null,
        onActivityEvent: ((AskActivityEvent) -> Unit)? = null,
        onStreamToken: (String) -> Unit = {}
    ): AskAiAnswer {
        val cleaned = question.trim()
        val askStartMs = android.os.SystemClock.elapsedRealtime()
        fun emitActivity(
            stageCode: String,
            label: String,
            activeModelId: String? = llmEngine.activeModelId(),
            activeToolName: String? = null,
            thinkingTokens: Int = 0,
            thinkingDurationMs: Long = 0L
        ) {
            onStageChanged?.invoke(label)
            onActivityEvent?.invoke(
                AskActivityEvent(
                    stageCode = stageCode,
                    label = label,
                    activeModelId = activeModelId,
                    activeToolName = activeToolName,
                    thinkingTokens = thinkingTokens,
                    thinkingDurationMs = thinkingDurationMs,
                    elapsedMs = (android.os.SystemClock.elapsedRealtime() - askStartMs).coerceAtLeast(0L)
                )
            )
        }

        _status.value = _status.value.copy(isAnswering = true, lastError = null)
        return try {
            val settings = settingsRepo.getSettings()
            val queryId = UUID.randomUUID().toString()

            if (generalChatMode) {
                emitActivity("CHECKING_MODEL", "Checking Vault Text model availability…")
                if (settings.llmProviderType == LlmProviderType.LOCAL_LITERT_LM) {
                    val cleanPref = preferredModelId?.trim()?.takeIf { it.isNotEmpty() && !it.equals("auto", ignoreCase = true) }
                    if (cleanPref != null && !cleanPref.equals(settings.preferredLlmModelId, ignoreCase = true)) {
                        settingsRepo.setPreferredLlmModelId(cleanPref)
                    }
                    val needsLoad = !llmEngine.isLoaded() || (cleanPref != null && !llmEngine.activeModelId().equals(cleanPref, ignoreCase = true))
                    if (needsLoad) {
                        val labelId = cleanPref ?: settings.preferredLlmModelId.takeIf { it != "auto" } ?: "local Text model"
                        emitActivity("LOADING_MODEL", "Auto-loading $labelId into Vault RAM…", activeModelId = labelId)
                    }
                }
                val llmLoadResult = if (settings.llmProviderType == LlmProviderType.LOCAL_LITERT_LM) {
                    deviceTierManager.ensureLlmReady(isNightDeepBrief = false)
                } else {
                    null
                }
                val llmReady = llmLoadResult?.isSuccess == true
                if (!llmReady) {
                    val failureDetail = llmLoadResult?.exceptionOrNull()?.message
                    val errReply = if (!failureDetail.isNullOrBlank()) {
                        "Unable to load a local Text AI model: $failureDetail"
                    } else {
                        "No local Text AI model is currently loaded or downloaded on your Sovereign Vault. Open Models to load or download a Text model matching your device RAM."
                    }
                    emitActivity("COMPLETED", "Text model required")
                    _status.value = _status.value.copy(isAnswering = false)
                    return AskAiAnswer(
                        queryId = queryId,
                        question = cleaned,
                        answer = errReply,
                        citedSources = emptyList(),
                        providerUsed = "Local AI (Unavailable)",
                        grounded = false,
                        detectedIntentLabel = "General Chat",
                        retrievalChannelsUsed = emptyList()
                    )
                }

                val docText = attachedDocumentsContext?.trim()?.take(14_000).orEmpty()
                val docSources = if (docText.isEmpty()) {
                    emptyList()
                } else {
                    docText.chunked(2_400).take(6).mapIndexed { idx, chunk ->
                        GroundedSourceSnippet(
                            citationTag = "S${idx + 1}",
                            transcriptId = "doc-${idx + 1}",
                            memoryId = null,
                            timestampMs = nowMs,
                            formattedTime = "Attached Doc",
                            text = chunk,
                            sourceLabel = "Attached Document",
                            recordType = "DOCUMENT"
                        )
                    }
                }

                val activeModelId = llmEngine.activeModelId()
                val activeModelSpec = activeModelId?.let { id ->
                    com.personalai.primary.ai.models.LocalModelScanner.CATALOG.firstOrNull { it.id.equals(id, ignoreCase = true) }
                }
                val resolvedThinkingBudget = when {
                    activeModelSpec?.supportsThinking != true -> 0
                    thinkingBudget == 0 -> 0
                    thinkingBudget != null && thinkingBudget > 0 -> thinkingBudget.coerceAtMost(2_048)
                    else -> 0
                }
                val thinkingCfg = LlmThinkingConfig(
                    enableThinking = resolvedThinkingBudget > 0,
                    thinkingTokenBudget = resolvedThinkingBudget
                )
                val effectiveCustomInstructions = customInstructions?.trim()?.takeIf { it.isNotEmpty() }
                    ?: settings.customAskInstructions

                emitActivity(
                    if (resolvedThinkingBudget > 0) "THINKING" else "GENERATING",
                    if (docSources.isEmpty()) "Answering with ${activeModelId ?: "local AI"}…" else "Reading attached docs with ${activeModelId ?: "local AI"}…",
                    activeModelId = activeModelId
                )

                val streamed = StringBuilder()
                llmEngine.streamGroundedQuestion(
                    question = cleaned,
                    sources = docSources,
                    priorTurns = priorTurns,
                    thinkingConfig = thinkingCfg,
                    promptContext = com.personalai.primary.ai.contracts.AskPromptContext(
                        customInstructions = effectiveCustomInstructions,
                        generalChatMode = true
                    ),
                    tools = emptyList()
                ).collect { chunk ->
                    if (chunk.deltaText.isNotEmpty()) {
                        streamed.append(chunk.deltaText)
                        onStreamToken(streamed.toString())
                    }
                }
                val finalGeneralText = streamed.toString().trim()
                    .ifEmpty { "I couldn't generate a response from the local Text model. Please try rephrasing." }
                emitActivity("COMPLETED", "Done", activeModelId = activeModelId)
                _status.value = _status.value.copy(isAnswering = false, lastProviderUsed = "Local AI (General Chat)")
                return AskAiAnswer(
                    queryId = queryId,
                    question = cleaned,
                    answer = finalGeneralText,
                    citedSources = emptyList(),
                    providerUsed = "Local AI (General Chat)",
                    grounded = docSources.isNotEmpty(),
                    detectedIntentLabel = if (docSources.isEmpty()) "General Chat" else "Document Q&A",
                    retrievalChannelsUsed = if (docSources.isEmpty()) listOf("General LLM") else listOf("Attached Docs"),
                    activeModelId = activeModelId
                )
            }

            emitActivity("SEARCHING_VAULT", "Searching Vault transcripts, memories & commitments…")
            val retrievalResult = hybridRetriever.retrieve(
                question = cleaned,
                nowMs = nowMs,
                maxSources = if (!sessionId.isNullOrBlank()) 12 else 6,
                priorTurns = priorTurns,
                sessionId = sessionId
            )
            val sources = retrievalResult.sources
            val detectedIntentLabel = retrievalResult.classified.primaryIntent.displayLabel
            val channelsUsed = retrievalResult.channelsWithHits.map { it.displayLabel }

            // Deterministic Fast-Path: answer greetings, status/help, clock/date, session catalog,
            // and pure open-task queries instantly (<50ms) instead of cold-loading a 1.7B LLM.
            val qLower = cleaned.lowercase(Locale.US)
            val isMutatingAction = listOf("remind me", "create task", "add task", "add a task", "make a task", "mark ", "complete task", "check off", "save note", "save a note", "add note", "rename speaker").any { qLower.contains(it) }
            val isGreetingOrStatus = chiefOfStaffTools.isCasualGreetingOrStatus(cleaned)
            val isFastPathCandidate = !isMutatingAction && !retrievalResult.classified.isFollowUpTurn && (
                retrievalResult.classified.isCalendarOrCatalogMetaQuery ||
                    isGreetingOrStatus ||
                    chiefOfStaffTools.isPureOpenTasksQuery(cleaned)
                )
            if (isFastPathCandidate) {
                val fastReply = chiefOfStaffTools.tryDeterministicMetaReply(cleaned, nowMs, sessionId)
                if (fastReply != null) {
                    memoryDao.insertAskAiAudit(
                        AskAiAuditEntity(
                            queryId = queryId,
                            question = cleaned,
                            answer = fastReply,
                            citedTranscriptIdsJson = "[]",
                            citedMemoryIdsJson = "[]",
                            providerUsed = "Vault Instant Reply",
                            createdAtMs = System.currentTimeMillis()
                        )
                    )
                    emitActivity("COMPLETED", "Answered instantly from Vault")
                    _status.value = _status.value.copy(isAnswering = false, lastProviderUsed = "Vault Instant Reply")
                    return AskAiAnswer(
                        queryId = queryId,
                        question = cleaned,
                        answer = fastReply,
                        citedSources = emptyList(),
                        providerUsed = "Vault Instant Reply",
                        grounded = true,
                        followUpSuggestions = listOf(
                            "What am I supposed to do today?",
                            "Summarize my latest meeting",
                            "What decisions did we make this week?"
                        ),
                        detectedIntentLabel = detectedIntentLabel,
                        retrievalChannelsUsed = listOf("Vault Instant Reply")
                    )
                }
            }

            emitActivity("CHECKING_MODEL", "Checking Vault model availability…")
            if (settings.llmProviderType == LlmProviderType.LOCAL_LITERT_LM) {
                val cleanPref = preferredModelId?.trim()?.takeIf { it.isNotEmpty() && !it.equals("auto", ignoreCase = true) }
                if (cleanPref != null && !cleanPref.equals(settings.preferredLlmModelId, ignoreCase = true)) {
                    settingsRepo.setPreferredLlmModelId(cleanPref)
                }
                val needsLoad = !llmEngine.isLoaded() || (cleanPref != null && !llmEngine.activeModelId().equals(cleanPref, ignoreCase = true))
                if (needsLoad) {
                    val labelId = cleanPref ?: settings.preferredLlmModelId.takeIf { it != "auto" } ?: "local LLM"
                    emitActivity("LOADING_MODEL", "Loading $labelId into Vault RAM…", activeModelId = labelId)
                }
            }

            val llmReady = settings.llmProviderType == LlmProviderType.LOCAL_LITERT_LM &&
                deviceTierManager.ensureLlmReady(isNightDeepBrief = false).isSuccess
            val canRunToolOrMetaWithLlm = llmReady && (
                retrievalResult.classified.isCalendarOrCatalogMetaQuery ||
                    chiefOfStaffTools.looksLikeToolAction(cleaned) ||
                    retrievalResult.classified.isFollowUpTurn
                )

            if (sources.isEmpty() && !canRunToolOrMetaWithLlm) {
                val deterministicReply = chiefOfStaffTools.tryDeterministicMetaReply(cleaned, nowMs, sessionId)
                val finalEmptyReply = deterministicReply
                    ?: "I couldn't find any recorded conversations, structured memories, or evidence matching \"$cleaned\". No facts were invented."
                val emptyProvider = if (deterministicReply != null) "Vault Clock & Catalog" else "Grounding Guard"
                memoryDao.insertAskAiAudit(
                    AskAiAuditEntity(
                        queryId = queryId,
                        question = cleaned,
                        answer = finalEmptyReply,
                        citedTranscriptIdsJson = "[]",
                        citedMemoryIdsJson = "[]",
                        providerUsed = emptyProvider,
                        createdAtMs = nowMs
                    )
                )
                emitActivity("COMPLETED", "No matching records found")
                _status.value = _status.value.copy(isAnswering = false)
                return AskAiAnswer(
                    queryId = queryId,
                    question = cleaned,
                    answer = finalEmptyReply,
                    citedSources = emptyList(),
                    providerUsed = emptyProvider,
                    grounded = true,
                    followUpSuggestions = listOf(
                        "What am I supposed to do today?",
                        "List my meetings this week",
                        "What happened in my previous meeting?"
                    ),
                    detectedIntentLabel = detectedIntentLabel,
                    retrievalChannelsUsed = emptyList()
                )
            }

            val effectiveCustomInstructions = customInstructions?.trim()?.takeIf { it.isNotEmpty() }
                ?: settings.customAskInstructions
            val effectiveToolPolicy = (toolPolicyMode?.trim()?.takeIf { it.isNotEmpty() }
                ?: settings.askToolPolicyMode).uppercase(Locale.US)

            val activeModelId = if (llmReady) llmEngine.activeModelId() else null
            val activeModelSpec = activeModelId?.let { id ->
                com.personalai.primary.ai.models.LocalModelScanner.CATALOG.firstOrNull { it.id.equals(id, ignoreCase = true) }
            }
            val modelSupportsThinking = activeModelSpec?.supportsThinking == true
            val ramGb = deviceTierManager.snapshot.value.detectedRamGb
            val isAnalyticalQuery = retrievalResult.classified.primaryIntent in setOf(
                com.personalai.primary.executive.ExecutiveQueryIntent.STRATEGIC_DECISIONS,
                com.personalai.primary.executive.ExecutiveQueryIntent.INVESTMENT_PIPELINE,
                com.personalai.primary.executive.ExecutiveQueryIntent.FINANCIAL_NUMERIC
            )
            val resolvedThinkingBudget = when {
                !modelSupportsThinking -> 0
                thinkingBudget == 0 -> 0
                thinkingBudget != null && thinkingBudget > 0 -> thinkingBudget.coerceAtMost(2_048)
                isAnalyticalQuery -> if (ramGb >= 10f) 512 else 256
                else -> 0
            }
            val thinkingCfg = LlmThinkingConfig(
                enableThinking = resolvedThinkingBudget > 0,
                thinkingTokenBudget = resolvedThinkingBudget
            )

            emitActivity(
                if (resolvedThinkingBudget > 0) "THINKING" else "GENERATING",
                if (resolvedThinkingBudget > 0) "Reasoning with ${activeModelId ?: "local AI"}…" else "Generating response with ${activeModelId ?: "local AI"}…",
                activeModelId = activeModelId
            )

            var vaultMutatedByTool = false
            val needsMetaDirectory = retrievalResult.classified.isCalendarOrCatalogMetaQuery ||
                chiefOfStaffTools.looksLikeToolAction(cleaned)
            val promptContext = chiefOfStaffTools.buildPromptContext(
                nowMs = nowMs,
                sessionId = sessionId,
                classified = retrievalResult.classified,
                customInstructions = effectiveCustomInstructions,
                includeVaultDirectory = needsMetaDirectory
            )
            // Attach OpenAPI tools only when the query actually warrants tool calling;
            // omitting 8 unused schemas saves ~1,200-1,800 prefill tokens per simple question.
            val shouldAttachTools = effectiveToolPolicy != "NO_TOOLS" && (
                needsMetaDirectory || (sources.isEmpty() && !isGreetingOrStatus)
                )
            val vaultTools = when {
                !shouldAttachTools -> emptyList()
                effectiveToolPolicy == "READ_ONLY" -> chiefOfStaffTools.buildToolsForQuery(
                    question = cleaned,
                    nowMs = nowMs,
                    activeSessionId = sessionId,
                    readOnly = true,
                    onVaultMutated = { vaultMutatedByTool = true }
                )
                else -> chiefOfStaffTools.buildToolsForQuery(
                    question = cleaned,
                    nowMs = nowMs,
                    activeSessionId = sessionId,
                    readOnly = false,
                    onVaultMutated = { vaultMutatedByTool = true }
                )
            }

            var usedProviderName = if (llmReady) {
                "LiteRT-LM (${activeModelId ?: "local"})"
            } else {
                offlineLlm.providerName
            }

            var totalThoughtChars = 0
            var thinkingStartMs = 0L
            var thinkingDurationMs = 0L
            var lastThinkingEmitMs = 0L
            var hasEmittedGenerating = false

            val answerText = if (llmReady) {
                val streamed = StringBuilder()
                try {
                    llmEngine.streamGroundedQuestion(
                        question = cleaned,
                        sources = sources,
                        priorTurns = priorTurns,
                        thinkingConfig = thinkingCfg,
                        promptContext = promptContext,
                        tools = vaultTools,
                        onToolExecuting = { toolName ->
                            emitActivity(
                                "EXECUTING_TOOL",
                                "Running Vault tool: ${toolName.replace('_', ' ')}…",
                                activeModelId = activeModelId,
                                activeToolName = toolName
                            )
                        }
                    ).collect { chunk ->
                        if (chunk.thoughtDelta.isNotEmpty()) {
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (thinkingStartMs == 0L) thinkingStartMs = now
                            totalThoughtChars += chunk.thoughtDelta.length
                            thinkingDurationMs = (now - thinkingStartMs).coerceAtLeast(1L)
                            if (now - lastThinkingEmitMs >= 500L) {
                                lastThinkingEmitMs = now
                                emitActivity(
                                    "THINKING",
                                    "Reasoning with ${activeModelId ?: "local AI"}…",
                                    activeModelId = activeModelId,
                                    thinkingTokens = (totalThoughtChars / 4).coerceAtLeast(1),
                                    thinkingDurationMs = thinkingDurationMs
                                )
                            }
                        }
                        if (chunk.deltaText.isNotEmpty()) {
                            if (!hasEmittedGenerating) {
                                hasEmittedGenerating = true
                                if (thinkingStartMs > 0L) {
                                    thinkingDurationMs = (android.os.SystemClock.elapsedRealtime() - thinkingStartMs).coerceAtLeast(1L)
                                }
                                emitActivity(
                                    "GENERATING",
                                    "Generating response with ${activeModelId ?: "local AI"}…",
                                    activeModelId = activeModelId,
                                    thinkingTokens = if (totalThoughtChars > 0) (totalThoughtChars / 4).coerceAtLeast(1) else 0,
                                    thinkingDurationMs = thinkingDurationMs
                                )
                            }
                            streamed.append(chunk.deltaText)
                            onStreamToken(streamed.toString())
                        }
                    }
                    streamed.toString().trim().ifBlank {
                        chiefOfStaffTools.tryDeterministicMetaReply(cleaned, nowMs, sessionId)
                            ?: offlineLlm.answerGroundedQuestion(cleaned, sources, priorTurns).getOrThrow()
                    }
                } catch (ce: CancellationException) {
                    llmEngine.cancelActiveGeneration()
                    throw ce
                } catch (err: Throwable) {
                    usedProviderName = "${offlineLlm.providerName} (fallback)"
                    _status.value = _status.value.copy(lastError = "LiteRT-LM fallback: ${err.message}")
                    chiefOfStaffTools.tryDeterministicMetaReply(cleaned, nowMs, sessionId)
                        ?: offlineLlm.answerGroundedQuestion(cleaned, sources, priorTurns).getOrElse {
                            "Unable to generate answer right now: ${it.message}"
                        }
                }
            } else {
                chiefOfStaffTools.tryDeterministicMetaReply(cleaned, nowMs, sessionId)
                    ?: offlineLlm.answerGroundedQuestion(cleaned, sources, priorTurns)
                        .getOrElse { "Unable to generate answer right now: ${it.message}" }
            }

            val finalThoughtTokens = if (totalThoughtChars > 0) (totalThoughtChars / 4).coerceAtLeast(1) else 0
            emitActivity(
                "COMPLETED",
                "Completed",
                activeModelId = activeModelId,
                thinkingTokens = finalThoughtTokens,
                thinkingDurationMs = thinkingDurationMs
            )

            val precisionSources = filterPrecisionCitedSources(answerText, sources)
            val followUps = buildContextualFollowUps(
                question = cleaned,
                answerText = answerText,
                cited = precisionSources,
                primaryIntent = retrievalResult.classified.primaryIntent,
                resolvedEntities = retrievalResult.resolvedEntityNames
            )
            val citedTranscriptIds = precisionSources.map { it.transcriptId }.distinct()
            val citedMemoryIds = precisionSources.mapNotNull { it.memoryId }.distinct()
            memoryDao.insertAskAiAudit(
                AskAiAuditEntity(
                    queryId = queryId,
                    question = cleaned,
                    answer = answerText,
                    citedTranscriptIdsJson = json.encodeToString(citedTranscriptIds),
                    citedMemoryIdsJson = json.encodeToString(citedMemoryIds),
                    providerUsed = usedProviderName,
                    createdAtMs = System.currentTimeMillis()
                )
            )
            _status.value = _status.value.copy(isAnswering = false, lastProviderUsed = usedProviderName)
            deviceTierManager.onUserInteractionFinished()
            AskAiAnswer(
                queryId = queryId,
                question = cleaned,
                answer = answerText,
                citedSources = precisionSources,
                providerUsed = usedProviderName,
                grounded = true,
                followUpSuggestions = followUps,
                detectedIntentLabel = detectedIntentLabel,
                retrievalChannelsUsed = channelsUsed,
                vaultMutated = vaultMutatedByTool,
                thinkingTokens = finalThoughtTokens,
                thinkingDurationMs = thinkingDurationMs,
                activeModelId = activeModelId
            )
        } finally {
            _status.value = _status.value.copy(isAnswering = false)
        }
    }

    private fun filterPrecisionCitedSources(
        answerText: String,
        candidates: List<GroundedSourceSnippet>
    ): List<GroundedSourceSnippet> {
        val lower = answerText.lowercase()
        val isNoMatch = listOf(
            "no matching memory",
            "couldn't find any recorded",
            "could not find any recorded",
            "do not answer the question",
            "does not contain information",
            "no relevant memories",
            "no evidence available",
            "not supported by stored evidence"
        ).any { lower.contains(it) } && !Regex("""\[S\d+]""").containsMatchIn(answerText)
        if (isNoMatch) return emptyList()

        val citedTags = Regex("""\[?(S\d+)]?""")
            .findAll(answerText)
            .map { it.groupValues[1].uppercase() }
            .toSet()
        if (citedTags.isNotEmpty()) {
            val matched = candidates.filter { it.citationTag.uppercase() in citedTags }
            if (matched.isNotEmpty()) return matched
        }
        return candidates.take(4)
    }

    private fun buildContextualFollowUps(
        question: String,
        answerText: String,
        cited: List<GroundedSourceSnippet>,
        primaryIntent: ExecutiveQueryIntent = ExecutiveQueryIntent.GENERAL_MEMORY,
        resolvedEntities: List<String> = emptyList()
    ): List<String> {
        val suggestions = mutableListOf<String>()
        val qLower = question.lowercase()
        val entityRegex = Regex("""\(Entities:\s*([^)]+)\)""")
        val firstEntity = resolvedEntities.firstOrNull()
            ?: cited.firstNotNullOfOrNull { src ->
                entityRegex.find(src.text)?.groupValues?.getOrNull(1)
                    ?.split(",")
                    ?.map { it.trim() }
                    ?.firstOrNull { it.isNotEmpty() }
            }
        if (firstEntity != null && !qLower.contains("commitment") && !qLower.contains("promise")) {
            suggestions.add("What did I promise $firstEntity?")
        }
        when (primaryIntent) {
            ExecutiveQueryIntent.FINANCIAL_NUMERIC, ExecutiveQueryIntent.INVESTMENT_PIPELINE -> {
                if (!qLower.contains("risk")) suggestions.add("What risks or due diligence items were discussed?")
                if (!qLower.contains("valuation")) suggestions.add("What valuations were mentioned?")
            }
            ExecutiveQueryIntent.EXECUTION_COMMITMENTS -> {
                if (!qLower.contains("overdue")) suggestions.add("Which commitments or tasks are overdue?")
                if (!qLower.contains("waiting")) suggestions.add("Who is waiting for my response?")
            }
            ExecutiveQueryIntent.STRATEGIC_DECISIONS -> {
                if (!qLower.contains("postponed")) suggestions.add("What decisions have I postponed?")
                if (!qLower.contains("recurring")) suggestions.add("What problems keep recurring?")
            }
            else -> Unit
        }
        if (!qLower.contains("action item") && !qLower.contains("next step")) {
            suggestions.add("What am I supposed to do today?")
        }
        if (suggestions.size < 3 && !qLower.contains("decision")) {
            suggestions.add("What key decisions or risks were mentioned?")
        }
        if (suggestions.size < 3 && !qLower.contains("draft")) {
            suggestions.add("Draft a concise follow-up message based on this")
        }
        return suggestions.distinct().take(3)
    }

    suspend fun updateTaskStatus(taskId: String, status: TaskReminderStatus) {
        memoryDao.updateTaskStatus(taskId, status)
        if (status != TaskReminderStatus.OPEN) {
            reminderScheduler.cancelTaskReminder(taskId)
        } else {
            memoryDao.getTaskById(taskId)?.let { task ->
                if (reminderScheduler.scheduleTaskReminder(task)) {
                    memoryDao.markTaskNotificationScheduled(task.taskId)
                }
            }
        }
    }

    suspend fun updateTaskPriority(taskId: String, priority: Int) {
        memoryDao.updateTaskPriority(taskId, priority.coerceIn(0, 2))
    }

    suspend fun createManualTask(
        title: String,
        notes: String = "",
        dueLabel: String? = null,
        priority: Int = 1
    ): Result<TaskReminderEntity> = runCatching {
        val cleanTitle = title.trim()
        require(cleanTitle.isNotEmpty()) { "Task title cannot be empty." }
        val cleanNotes = notes.trim()
        val now = System.currentTimeMillis()
        val parsedDue = DueTimeParser.parseDueTime(
            dueLabel = dueLabel,
            fallbackText = "$cleanTitle $cleanNotes",
            referenceMs = now
        )
        val rawTask = TaskReminderEntity(
            taskId = UUID.randomUUID().toString(),
            memoryId = null,
            sourceTranscriptId = "manual_task_$now",
            title = cleanTitle,
            notes = cleanNotes,
            dueAtMs = parsedDue?.dueAtMs,
            dueLabel = dueLabel?.trim()?.takeIf { it.isNotEmpty() } ?: parsedDue?.formattedLabel,
            status = TaskReminderStatus.OPEN,
            notificationScheduled = false,
            createdAtMs = now,
            priority = priority.coerceIn(0, 2)
        )
        val scheduled = reminderScheduler.scheduleTaskReminder(rawTask)
        val task = if (scheduled) rawTask.copy(notificationScheduled = true) else rawTask
        memoryDao.insertTasks(listOf(task))
        task
    }

    suspend fun editTask(
        existing: TaskReminderEntity,
        title: String,
        notes: String,
        dueLabel: String?,
        priority: Int
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return
        val cleanNotes = notes.trim()
        val cleanDueLabel = dueLabel?.trim()?.takeIf { it.isNotEmpty() }
        val now = System.currentTimeMillis()
        val parsedDue = if (cleanDueLabel != null) {
            DueTimeParser.parseDueTime(cleanDueLabel, fallbackText = "$cleanTitle $cleanNotes", referenceMs = now)
        } else {
            null
        }
        reminderScheduler.cancelTaskReminder(existing.taskId)
        val draft = existing.copy(
            title = cleanTitle,
            notes = cleanNotes,
            dueAtMs = parsedDue?.dueAtMs,
            dueLabel = cleanDueLabel ?: parsedDue?.formattedLabel,
            notificationScheduled = false,
            priority = priority.coerceIn(0, 2)
        )
        val scheduled = draft.status == TaskReminderStatus.OPEN && reminderScheduler.scheduleTaskReminder(draft)
        memoryDao.insertTasks(listOf(if (scheduled) draft.copy(notificationScheduled = true) else draft))
    }

    suspend fun archiveMemory(memoryId: String) {
        memoryDao.archiveMemory(memoryId, System.currentTimeMillis())
    }

    suspend fun restoreArchivedMemory(memoryId: String) {
        memoryDao.restoreMemory(memoryId, System.currentTimeMillis())
    }

    suspend fun togglePinMemory(memoryId: String, pinned: Boolean) {
        memoryDao.setMemoryPinned(memoryId, pinned, System.currentTimeMillis())
    }

    suspend fun editMemory(
        memoryId: String,
        title: String,
        content: String,
        category: MemoryCategory
    ) {
        val cleanTitle = title.trim().ifBlank { content.trim().take(60) }
        val cleanContent = content.trim()
        if (cleanContent.isBlank()) return
        val now = System.currentTimeMillis()
        memoryDao.updateMemoryContent(memoryId, cleanTitle, cleanContent, category, now)
        memoryDao.getById(memoryId)?.let { updated ->
            runCatching { searchEngine.indexMemory(updated) }
        }
    }

    suspend fun deleteMemoryPermanently(memoryId: String) {
        memoryDao.deleteMemoryById(memoryId)
        searchEngine.evictMemoryVector(memoryId)
    }

    suspend fun promoteMemoryToTask(memory: MemoryItemEntity, priority: Int = 2) {
        val now = System.currentTimeMillis()
        val parsedDue = DueTimeParser.parseDueTime(
            dueLabel = null,
            fallbackText = "${memory.title} ${memory.content}",
            referenceMs = now
        )
        val rawTask = TaskReminderEntity(
            taskId = UUID.randomUUID().toString(),
            memoryId = memory.memoryId,
            sourceTranscriptId = memory.sourceTranscriptId,
            title = memory.title.ifBlank { memory.content.take(64) },
            notes = memory.content,
            dueAtMs = parsedDue?.dueAtMs,
            dueLabel = parsedDue?.formattedLabel,
            status = TaskReminderStatus.OPEN,
            notificationScheduled = false,
            createdAtMs = now,
            priority = priority.coerceIn(0, 2)
        )
        val scheduled = reminderScheduler.scheduleTaskReminder(rawTask)
        memoryDao.insertTasks(listOf(if (scheduled) rawTask.copy(notificationScheduled = true) else rawTask))
    }

    suspend fun captureManualMemory(
        title: String,
        content: String,
        category: MemoryCategory,
        pin: Boolean,
        createTask: Boolean
    ): Result<MemoryItemEntity> = runCatching {
        val cleanContent = content.trim().ifBlank { title.trim() }
        require(cleanContent.isNotEmpty()) { "Note content cannot be empty." }
        val cleanTitle = title.trim().ifBlank { buildExecutiveHeadline(cleanContent) }
        val now = System.currentTimeMillis()
        val segId = "note-${UUID.randomUUID()}"
        val trId = "tr-${UUID.randomUUID()}"
        val memId = UUID.randomUUID().toString()
        val minSeq = syncedContentDao.getMinSequenceNumber()
        val syntheticSeq = minOf(0L, minSeq) - 1L

        val heuristicDrafts = offlineLlm.extractMemories("$cleanTitle. $cleanContent", "en", now).getOrDefault(emptyList())
        val resolvedCategory = if (category == MemoryCategory.FACT || category == MemoryCategory.IDEA) {
            val inferred = heuristicDrafts.firstOrNull()?.category
            if (inferred != null && inferred != MemoryCategory.FACT) inferred else category
        } else {
            category
        }
        val detectedEntities = heuristicDrafts
            .flatMap { it.entities }
            .map { ExtractedEntityDraft(it.name, LlmJsonHelper.inferEntityType(it.name, "$cleanTitle $cleanContent")) }
            .filter { EntityHygiene.isValidEntityName(it.name) }
            .distinctBy { it.name.lowercase() }
            .take(6)

        syncedContentDao.insertSegment(
            SyncedSegmentEntity(
                segmentId = segId,
                sessionId = "manual_notes",
                sequenceNumber = syntheticSeq,
                startTimestampMs = now,
                endTimestampMs = now,
                durationMs = 0L,
                localEncryptedAudioPath = "",
                wavSizeBytes = 0L,
                checksum = "manual",
                syncedAtMs = now,
                asrStatus = AsrProcessingStatus.COMPLETED,
                audioDeleted = true,
                audioDeletedAtMs = now
            )
        )

        val transcript = TranscriptEntity(
            transcriptId = trId,
            segmentId = segId,
            sessionId = "manual_notes",
            text = if (cleanTitle.equals(cleanContent, ignoreCase = true)) cleanContent else "$cleanTitle — $cleanContent",
            language = "en",
            startTimeMs = now,
            endTimeMs = now,
            confidence = 1.0f,
            asrProvider = "Manual 2nd Mind Note",
            createdAtMs = now,
            memoryExtractionStatus = MemoryExtractionStatus.COMPLETED
        )
        transcriptDao.upsert(transcript)
        runCatching { searchEngine.indexTranscript(transcript) }

        val memory = MemoryItemEntity(
            memoryId = memId,
            category = resolvedCategory,
            title = cleanTitle,
            content = cleanContent,
            sourceTranscriptId = trId,
            sourceSegmentId = segId,
            sessionId = "manual_notes",
            sourceTimestampMs = now,
            confidence = 1.0f,
            certaintyLevel = CertaintyLevel.EXPLICIT,
            entitiesCsv = detectedEntities.joinToString(", ") { it.name },
            extractedAtMs = now,
            isArchived = false,
            isPinned = pin,
            updatedAtMs = now
        )
        memoryDao.insertMemories(listOf(memory))
        runCatching { searchEngine.indexMemory(memory) }
        runCatching { executiveExtractionEngine.extractAndPersist(transcript = transcript, useLiteRt = false) }

        if (detectedEntities.isNotEmpty()) {
            val crossRefs = mutableListOf<MemoryEntityCrossRef>()
            for (ent in detectedEntities) {
                val normalized = ent.name.trim().lowercase()
                val existing = memoryDao.findEntityByNormalizedName(normalized)
                val nodeId = existing?.entityId ?: UUID.randomUUID().toString()
                memoryDao.upsertEntityNode(
                    EntityNodeEntity(
                        entityId = nodeId,
                        name = existing?.name ?: ent.name.trim(),
                        normalizedName = normalized,
                        entityType = existing?.entityType ?: ent.type,
                        mentionCount = (existing?.mentionCount ?: 0) + 1,
                        lastMentionedMs = maxOf(existing?.lastMentionedMs ?: 0L, now)
                    )
                )
                crossRefs.add(MemoryEntityCrossRef(memoryId = memId, entityId = nodeId))
            }
            memoryDao.insertMemoryEntityRefs(crossRefs)
        }

        if (createTask ||
            resolvedCategory == MemoryCategory.TASK ||
            resolvedCategory == MemoryCategory.COMMITMENT ||
            resolvedCategory == MemoryCategory.DEADLINE ||
            resolvedCategory == MemoryCategory.FOLLOW_UP
        ) {
            promoteMemoryToTask(memory, priority = if (pin || resolvedCategory == MemoryCategory.DEADLINE) 2 else 1)
        }
        memory
    }

    suspend fun deleteSummary(summaryId: String) {
        memoryDao.deleteSummaryById(summaryId)
    }

    suspend fun deleteAskHistoryItem(queryId: String) {
        memoryDao.deleteAskAiAuditById(queryId)
    }

    suspend fun clearAskHistory() {
        memoryDao.deleteAllAskAiHistory()
    }

    private fun buildExecutiveHeadline(content: String): String {
        val firstSentence = content.split(Regex("(?<=[.!?।\\n])\\s+")).firstOrNull()?.trim().orEmpty()
        val candidate = firstSentence.ifBlank { content.trim() }.replace(Regex("\\s+"), " ")
        return if (candidate.length <= 58) candidate else candidate.take(55).trimEnd() + "…"
    }

    suspend fun generateProductivityBrief(insights: SecondMindInsightsSnapshot): Result<String> {
        val memories = memoryDao.getActiveMemories(30)
        val openTasks = memoryDao.getOpenTasks()
        if (memories.isEmpty() && openTasks.isEmpty()) {
            return Result.failure(IllegalStateException("Capture a few thoughts or sync speech from Device B first."))
        }

        val sources = buildList {
            var idx = 1
            for (t in openTasks.take(8)) {
                add(
                    GroundedSourceSnippet(
                        citationTag = "T${idx++}",
                        transcriptId = t.sourceTranscriptId,
                        memoryId = t.memoryId,
                        timestampMs = t.createdAtMs,
                        formattedTime = searchEngine.formatTimestamp(t.createdAtMs),
                        category = MemoryCategory.TASK,
                        text = "[OPEN TASK] ${t.title}: ${t.notes}"
                    )
                )
            }
            for (m in memories.take(14)) {
                add(
                    GroundedSourceSnippet(
                        citationTag = "S${idx++}",
                        transcriptId = m.sourceTranscriptId,
                        memoryId = m.memoryId,
                        timestampMs = m.sourceTimestampMs,
                        formattedTime = searchEngine.formatTimestamp(m.sourceTimestampMs),
                        category = m.category,
                        certaintyLevel = m.certaintyLevel,
                        text = "${m.title}: ${m.content}"
                    )
                )
            }
        }

        val statsContext = buildString {
            appendLine("Today: ${insights.todayClipsCount} audio clips (${insights.todaySpokenSeconds}s), ${insights.todayMemoriesCount} new memories.")
            appendLine("Streak: ${insights.captureStreakDays} day(s) | Pinned: ${insights.pinnedCount} | Open Tasks: ${insights.openTasksCount} | Completed: ${insights.completedTasksCount}.")
            if (insights.cleanTopEntities.isNotEmpty()) {
                appendLine("Top Focus Entities: ${insights.cleanTopEntities.take(6).joinToString(", ") { it.name }}")
            }
        }

        val settings = settingsRepo.getSettings()
        if (settings.llmProviderType == LlmProviderType.LOCAL_LITERT_LM &&
            deviceTierManager.ensureLlmReady(isNightDeepBrief = false).isSuccess
        ) {
            val aiRes = llmEngine.generateProductivityBrief(
                statsContext = statsContext,
                sources = sources,
                thinkingConfig = LlmThinkingConfig(
                    enableThinking = settings.eodThinkingBudget > 0,
                    thinkingTokenBudget = settings.eodThinkingBudget
                )
            )
            deviceTierManager.onUserInteractionFinished()
            if (aiRes.isSuccess) {
                aiRes.getOrNull()?.let { settingsRepo.setCachedProductivityBrief(it) }
                return aiRes
            }
        }

        val fallback = buildString {
            appendLine("**Focus Themes**")
            val themes = insights.topCategories.take(3).joinToString(", ") { "${it.category.name} (${it.count})" }
            appendLine("- Active focus areas: ${themes.ifBlank { "General capture" }}.")
            appendLine()
            appendLine("**Priority Next Actions**")
            if (openTasks.isEmpty()) {
                appendLine("- All caught up — zero open tasks pending.")
            } else {
                openTasks.take(4).forEach { appendLine("- [ ] ${it.title}") }
            }
            appendLine()
            appendLine("**Quick 2nd-Mind Nudge**")
            appendLine("- Pin your highest-leverage decisions in the Vault and review open commitments before ending your day.")
        }.trim()
        settingsRepo.setCachedProductivityBrief(fallback)
        return Result.success(fallback)
    }

    suspend fun editTranscriptText(transcriptId: String, newText: String): Result<TranscriptEntity> = runCatching {
        val clean = newText.trim()
        require(clean.isNotEmpty()) { "Transcript text cannot be empty." }
        val existing = transcriptDao.getById(transcriptId)
            ?: throw IllegalArgumentException("Transcript not found.")
        val now = System.currentTimeMillis()
        transcriptDao.updateText(transcriptId, clean)
        speakerMeetingDao.updateTurnTextBySegmentId(existing.segmentId, clean, now)
        val updated = existing.copy(text = clean)
        runCatching { searchEngine.indexTranscript(updated) }
        updated
    }

    suspend fun cascadeRenameInSessionSummaries(
        sessionId: String,
        oldNames: List<String>,
        newName: String
    ) {
        val cleanNew = newName.trim()
        if (cleanNew.isEmpty() || oldNames.isEmpty()) return
        val summaries = memoryDao.getSummariesForSession(sessionId)
        for (summary in summaries) {
            var body = summary.markdownBody
            var decisions = summary.keyDecisionsJson
            var tasks = summary.pendingTasksJson
            var followUps = summary.followUpsJson
            var tldr = summary.tldr
            for (old in oldNames) {
                if (old.isNotBlank() && !old.equals(cleanNew, ignoreCase = true)) {
                    body = body.replace(old, cleanNew)
                    decisions = decisions.replace(old, cleanNew)
                    tasks = tasks.replace(old, cleanNew)
                    followUps = followUps.replace(old, cleanNew)
                    tldr = tldr.replace(old, cleanNew)
                }
            }
            if (body != summary.markdownBody ||
                decisions != summary.keyDecisionsJson ||
                tasks != summary.pendingTasksJson ||
                followUps != summary.followUpsJson ||
                tldr != summary.tldr
            ) {
                val updated = summary.copy(
                    markdownBody = body,
                    keyDecisionsJson = decisions,
                    pendingTasksJson = tasks,
                    followUpsJson = followUps,
                    tldr = tldr
                )
                memoryDao.upsertSummary(updated)
                runCatching { searchEngine.indexSummary(updated) }
            }
        }
    }

    private fun extractTldrSummary(
        markdownBody: String,
        keyDecisions: List<String>,
        periodLabel: String
    ): String {
        val plainLines = markdownBody
            .lineSequence()
            .map { it.trim().removePrefix("- ").removePrefix("* ").removePrefix("### ").removePrefix("## ").removePrefix("# ").trim() }
            .filter { it.length >= 24 && !it.startsWith("Subject:", ignoreCase = true) }
            .take(2)
            .toList()
        if (plainLines.isNotEmpty()) {
            return plainLines.joinToString(" ").take(320)
        }
        if (keyDecisions.isNotEmpty()) {
            return keyDecisions.take(2).joinToString(" · ").take(320)
        }
        return "Executive synthesis for $periodLabel."
    }

    private fun formatSummaryBodyForTemplate(
        rawMarkdown: String,
        draft: GeneratedSummaryDraft,
        templateKey: String
    ): String = when (templateKey) {
        "FOLLOW_UP_EMAIL" -> buildString {
            appendLine("Subject: Follow-up & Next Steps — ${draft.title}")
            appendLine()
            appendLine("Hi team,")
            appendLine()
            appendLine("Thank you for the discussion. Below is a concise recap of confirmed decisions and next actions:")
            appendLine()
            if (draft.keyDecisions.isNotEmpty()) {
                appendLine("**Confirmed Decisions**")
                draft.keyDecisions.forEach { appendLine("- $it") }
                appendLine()
            }
            if (draft.pendingTasks.isNotEmpty()) {
                appendLine("**Action Items**")
                draft.pendingTasks.forEach { appendLine("- $it") }
                appendLine()
            }
            if (draft.followUps.isNotEmpty()) {
                appendLine("**Open Follow-Ups**")
                draft.followUps.forEach { appendLine("- $it") }
                appendLine()
            }
            append("Best regards,")
        }.trim()
        "BOARD_MINUTES" -> buildString {
            appendLine("## Formal Minutes: ${draft.title}")
            appendLine()
            appendLine("### Resolutions & Key Decisions")
            if (draft.keyDecisions.isEmpty()) appendLine("- No formal resolutions recorded.")
            else draft.keyDecisions.forEachIndexed { idx, item -> appendLine("${idx + 1}. $item") }
            appendLine()
            appendLine("### Assigned Action Register")
            if (draft.pendingTasks.isEmpty()) appendLine("- No action items recorded.")
            else draft.pendingTasks.forEach { appendLine("- $it") }
            appendLine()
            appendLine("### Discussion Summary")
            appendLine(rawMarkdown)
        }.trim()
        else -> rawMarkdown
    }

    fun clearSearchCache() {
        searchEngine.clearVectorCache()
    }

    suspend fun searchMemories(query: String, filter: SearchFilter): List<ScoredMemoryResult> {
        return searchEngine.searchMemoriesHybrid(query, filter)
    }

    private data class SummaryScope(
        val startMs: Long,
        val endMs: Long,
        val label: String,
        val transcripts: List<TranscriptEntity>,
        val memories: List<MemoryItemEntity>
    )
}
