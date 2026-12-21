package com.personalai.primary.memory

import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.data.db.CertaintyLevel
import com.personalai.primary.data.db.EmbeddingOwnerType
import com.personalai.primary.data.db.EmbeddingVectorEntity
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.db.TranscriptChunkDao
import com.personalai.primary.data.db.TranscriptChunkEntity
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.db.TranscriptEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class SearchFilter(
    val category: MemoryCategory? = null,
    val startMs: Long? = null,
    val endMs: Long? = null
)

data class ScoredMemoryResult(
    val memory: MemoryItemEntity,
    val score: Float
)

data class TemporalWindow(
    val startMs: Long,
    val endMs: Long,
    val label: String
)

data class ChunkRetrievalHit(
    val chunk: TranscriptChunkEntity,
    val score: Float
)

@Singleton
class MemorySearchEngine @Inject constructor(
    private val transcriptDao: TranscriptDao,
    private val memoryDao: MemoryDao,
    private val transcriptChunkDao: TranscriptChunkDao?,
    private val embeddingEngine: EmbeddingEngine?
) {
    constructor(transcriptDao: TranscriptDao, memoryDao: MemoryDao) : this(
        transcriptDao = transcriptDao,
        memoryDao = memoryDao,
        transcriptChunkDao = null,
        embeddingEngine = null
    )

    private val timeFormatter = SimpleDateFormat("EEE, MMM dd yyyy HH:mm", Locale.getDefault())

    // Bounded LRU vector cache keyed by (ownerType, ownerId) for the active embedding modelId.
    private val vectorCache = java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<Pair<EmbeddingOwnerType, String>, FloatArray>(256, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Pair<EmbeddingOwnerType, String>, FloatArray>?
            ): Boolean = size > MAX_VECTOR_CACHE_ENTRIES
        }
    )
    @Volatile
    private var cachedModelId: String? = null

    private fun activeModelId(): String = embeddingEngine?.activeModelId ?: LocalSemanticEmbedder.MODEL_ID

    private suspend fun embedDoc(text: String): FloatArray {
        return embeddingEngine?.embedDocument(text)?.getOrNull() ?: LocalSemanticEmbedder.embed(text)
    }

    private suspend fun embedQuery(text: String): FloatArray {
        return embeddingEngine?.embedQuery(text)?.getOrNull() ?: LocalSemanticEmbedder.embed(text)
    }

    private suspend fun ensureVectorCacheWarmed() {
        val modelId = activeModelId()
        if (cachedModelId == modelId && vectorCache.isNotEmpty()) return
        if (cachedModelId != modelId) {
            vectorCache.clear()
        }
        val rows = memoryDao.getEmbeddingsByModel(modelId)
        for (row in rows) {
            vectorCache[row.ownerType to row.ownerId] = LocalSemanticEmbedder.fromByteArray(row.vectorBlob)
        }
        cachedModelId = modelId
    }

    fun evictMemoryVector(memoryId: String) {
        vectorCache.remove(EmbeddingOwnerType.MEMORY to memoryId)
    }

    fun clearVectorCache() {
        vectorCache.clear()
        cachedModelId = null
    }

    suspend fun indexTranscript(transcript: TranscriptEntity) {
        val modelId = activeModelId()
        val vector = embedDoc(transcript.text)
        if (cachedModelId == modelId || cachedModelId == null) {
            cachedModelId = modelId
            vectorCache[EmbeddingOwnerType.TRANSCRIPT to transcript.transcriptId] = vector
        }
        memoryDao.upsertEmbedding(
            EmbeddingVectorEntity(
                vectorId = UUID.randomUUID().toString(),
                ownerType = EmbeddingOwnerType.TRANSCRIPT,
                ownerId = transcript.transcriptId,
                modelId = modelId,
                dimensions = vector.size,
                vectorBlob = LocalSemanticEmbedder.toByteArray(vector),
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun indexTranscriptChunk(chunk: TranscriptChunkEntity) {
        val modelId = activeModelId()
        val text = buildString {
            chunk.rollingSummary?.takeIf { it.isNotBlank() }?.let {
                appendLine(it)
            }
            append(chunk.mergedText)
        }.trim()
        if (text.isBlank()) return
        val vector = embedDoc(text)
        if (cachedModelId == modelId || cachedModelId == null) {
            cachedModelId = modelId
            vectorCache[EmbeddingOwnerType.TRANSCRIPT_CHUNK to chunk.chunkId] = vector
        }
        memoryDao.upsertEmbedding(
            EmbeddingVectorEntity(
                vectorId = UUID.randomUUID().toString(),
                ownerType = EmbeddingOwnerType.TRANSCRIPT_CHUNK,
                ownerId = chunk.chunkId,
                modelId = modelId,
                dimensions = vector.size,
                vectorBlob = LocalSemanticEmbedder.toByteArray(vector),
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun indexSummary(summary: SummaryEntity) {
        val modelId = activeModelId()
        val vector = embedDoc("${summary.title}\n${summary.markdownBody}")
        if (cachedModelId == modelId || cachedModelId == null) {
            cachedModelId = modelId
            vectorCache[EmbeddingOwnerType.SUMMARY to summary.summaryId] = vector
        }
        memoryDao.upsertEmbedding(
            EmbeddingVectorEntity(
                vectorId = UUID.randomUUID().toString(),
                ownerType = EmbeddingOwnerType.SUMMARY,
                ownerId = summary.summaryId,
                modelId = modelId,
                dimensions = vector.size,
                vectorBlob = LocalSemanticEmbedder.toByteArray(vector),
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun indexMemory(memory: MemoryItemEntity) {
        val modelId = activeModelId()
        val text = "${memory.category.name} ${memory.title} ${memory.content} ${memory.entitiesCsv}"
        val vector = embedDoc(text)
        if (cachedModelId == modelId || cachedModelId == null) {
            cachedModelId = modelId
            vectorCache[EmbeddingOwnerType.MEMORY to memory.memoryId] = vector
        }
        memoryDao.upsertEmbedding(
            EmbeddingVectorEntity(
                vectorId = UUID.randomUUID().toString(),
                ownerType = EmbeddingOwnerType.MEMORY,
                ownerId = memory.memoryId,
                modelId = modelId,
                dimensions = vector.size,
                vectorBlob = LocalSemanticEmbedder.toByteArray(vector),
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun indexExecutiveRecord(
        ownerType: EmbeddingOwnerType,
        ownerId: String,
        text: String
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val modelId = activeModelId()
        val vector = embedDoc(clean)
        if (cachedModelId == modelId || cachedModelId == null) {
            cachedModelId = modelId
            vectorCache[ownerType to ownerId] = vector
        }
        memoryDao.upsertEmbedding(
            EmbeddingVectorEntity(
                vectorId = UUID.randomUUID().toString(),
                ownerType = ownerType,
                ownerId = ownerId,
                modelId = modelId,
                dimensions = vector.size,
                vectorBlob = LocalSemanticEmbedder.toByteArray(vector),
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun scoreRecordsByVector(
        query: String,
        candidates: List<Triple<EmbeddingOwnerType, String, String>>
    ): Map<Pair<EmbeddingOwnerType, String>, Float> {
        if (candidates.isEmpty() || query.isBlank()) return emptyMap()
        ensureVectorCacheWarmed()
        val qVec = embedQuery(query)
        val out = LinkedHashMap<Pair<EmbeddingOwnerType, String>, Float>(candidates.size)
        for ((ownerType, ownerId, fallbackText) in candidates) {
            val key = ownerType to ownerId
            val vec = vectorCache[key] ?: run {
                val clean = fallbackText.trim()
                if (clean.isEmpty()) null else embedDoc(clean).also { vectorCache[key] = it }
            }
            if (vec != null) {
                out[key] = LocalSemanticEmbedder.cosineSimilarity(qVec, vec).coerceAtLeast(0f)
            }
        }
        return out
    }

    suspend fun retrieveTopChunksForQuery(
        query: String,
        topK: Int = 3,
        startMs: Long? = null,
        endMs: Long? = null
    ): List<ChunkRetrievalHit> {
        val dao = transcriptChunkDao ?: return emptyList()
        val chunks = if (startMs != null && endMs != null) {
            dao.getByDateRange(startMs, endMs)
        } else {
            dao.getRecent(160)
        }
        if (chunks.isEmpty()) return emptyList()

        ensureVectorCacheWarmed()
        val qVec = embedQuery(query)
        val qTokens = tokenizeForBoost(query)

        return chunks.map { chunk ->
            val chunkText = chunk.rollingSummary?.takeIf { it.isNotBlank() }?.let { "$it\n${chunk.mergedText}" }
                ?: chunk.mergedText
            val vec = vectorCache[EmbeddingOwnerType.TRANSCRIPT_CHUNK to chunk.chunkId]
                ?: embedDoc(chunkText).also { vectorCache[EmbeddingOwnerType.TRANSCRIPT_CHUNK to chunk.chunkId] = it }
            val sem = LocalSemanticEmbedder.cosineSimilarity(qVec, vec).coerceAtLeast(0f)
            val lower = chunkText.lowercase()
            val lex = if (qTokens.isEmpty()) 0f else qTokens.count { lower.contains(it) }.toFloat() / qTokens.size
            val score = (sem * 0.65f) + (lex * 0.35f)
            ChunkRetrievalHit(chunk, score)
        }
            .sortedByDescending { it.score }
            .take(topK)
    }

    suspend fun searchMemoriesHybrid(
        query: String,
        filter: SearchFilter = SearchFilter(),
        limit: Int = 40
    ): List<ScoredMemoryResult> {
        val q = query.trim()
        val queryTokens = tokenizeForBoost(q)
        val basePool = if (filter.startMs != null && filter.endMs != null) {
            memoryDao.getByDateRange(filter.startMs, filter.endMs)
        } else {
            val recent = memoryDao.getActiveMemories(500)
            if (queryTokens.isEmpty()) {
                recent
            } else {
                val keywordHits = queryTokens.take(4).flatMap { tok ->
                    runCatching { memoryDao.searchActiveMemoriesKeyword(tok, 150) }.getOrDefault(emptyList())
                }
                (recent + keywordHits).distinctBy { it.memoryId }
            }
        }.filter { m -> filter.category == null || m.category == filter.category }

        if (q.isEmpty()) {
            return basePool.take(limit).map { ScoredMemoryResult(it, 1.0f) }
        }

        ensureVectorCacheWarmed()
        val queryVec = embedQuery(q)

        return basePool.mapNotNull { mem ->
            val rawText = "${mem.title} ${mem.content} ${mem.entitiesCsv}".lowercase()
            val keywordHits = queryTokens.count { tok -> rawText.contains(tok) }
            val keywordScore = if (queryTokens.isEmpty()) 0f else keywordHits.toFloat() / queryTokens.size
            val storedVec = vectorCache[EmbeddingOwnerType.MEMORY to mem.memoryId]
                ?: embedDoc("${mem.category.name} ${mem.title} ${mem.content} ${mem.entitiesCsv}")
                    .also { vectorCache[EmbeddingOwnerType.MEMORY to mem.memoryId] = it }
            val semScore = LocalSemanticEmbedder.cosineSimilarity(queryVec, storedVec).coerceAtLeast(0f)
            val pinBoost = if (mem.isPinned) 0.05f else 0f
            val combined = (keywordScore * 0.60f) + (semScore * 0.40f) + pinBoost
            if (combined >= 0.14f || keywordHits > 0) {
                ScoredMemoryResult(mem, combined)
            } else {
                null
            }
        }
            .sortedByDescending { it.score }
            .take(limit)
    }

    suspend fun retrieveGroundedContextForQuestion(
        question: String,
        nowMs: Long = System.currentTimeMillis(),
        maxSources: Int = 8,
        priorTurns: List<AskConversationTurn> = emptyList(),
        sessionId: String? = null
    ): List<GroundedSourceSnippet> {
        val scopedSessionId = sessionId?.takeIf { it.isNotBlank() }
        val expandedQuestion = expandFollowUpQueryIfNeeded(question, priorTurns)
        val temporal = parseTemporalWindow(question, nowMs) ?: parseTemporalWindow(expandedQuestion, nowMs)
        val boostedCategories = detectIntentCategories(expandedQuestion)
        val isAskingTasksOrCommitments = isTaskOrCommitmentQuery(question) || isTaskOrCommitmentQuery(expandedQuestion)
        val queryVec = embedQuery(expandedQuestion)
        val queryTokens = tokenizeForBoost(expandedQuestion)

        // Full-corpus lexical FTS4 + substring retrieval (scoped when inside a single session)
        val ftsTranscripts = mutableListOf<TranscriptEntity>()
        val ftsMatchedIds = mutableSetOf<String>()
        if (scopedSessionId == null) {
            val ftsQuery = buildSafeFtsQuery(queryTokens)
            if (ftsQuery.isNotEmpty()) {
                runCatching { transcriptDao.searchFts(ftsQuery) }.getOrDefault(emptyList()).forEach { tr ->
                    if (ftsMatchedIds.add(tr.transcriptId)) ftsTranscripts.add(tr)
                }
            }
            for (tok in queryTokens.take(6)) {
                runCatching { transcriptDao.searchSubstring(tok) }.getOrDefault(emptyList()).forEach { tr ->
                    if (ftsMatchedIds.add(tr.transcriptId)) ftsTranscripts.add(tr)
                }
            }
        }

        val keywordMemories = if (scopedSessionId == null && temporal == null && queryTokens.isNotEmpty()) {
            queryTokens.take(6).flatMap { tok ->
                runCatching { memoryDao.searchActiveMemoriesKeyword(tok, 120) }.getOrDefault(emptyList())
            }
        } else {
            emptyList()
        }

        val candidateTranscripts = when {
            scopedSessionId != null -> {
                val allInSession = transcriptDao.getBySession(scopedSessionId)
                if (temporal != null) allInSession.filter { it.startTimeMs in temporal.startMs..temporal.endMs } else allInSession
            }
            temporal != null -> {
                val inWindow = transcriptDao.getByDateRange(temporal.startMs, temporal.endMs)
                val ftsInWindow = ftsTranscripts.filter { it.startTimeMs in temporal.startMs..temporal.endMs }
                (inWindow + ftsInWindow).distinctBy { it.transcriptId }
            }
            else -> (transcriptDao.getRecentTranscripts(200) + ftsTranscripts).distinctBy { it.transcriptId }
        }

        val candidateMemories = when {
            scopedSessionId != null -> {
                val inSession = memoryDao.getBySession(scopedSessionId)
                if (temporal != null) inSession.filter { it.sourceTimestampMs in temporal.startMs..temporal.endMs } else inSession
            }
            temporal != null -> memoryDao.getByDateRange(temporal.startMs, temporal.endMs)
            else -> (memoryDao.getActiveMemories(350) + keywordMemories).distinctBy { it.memoryId }
        }

        val candidateChunks = transcriptChunkDao?.let { dao ->
            when {
                scopedSessionId != null -> dao.getBySession(scopedSessionId)
                temporal != null -> dao.getByDateRange(temporal.startMs, temporal.endMs)
                else -> dao.getRecent(120)
            }
        }.orEmpty()

        val allTasks = runCatching { memoryDao.getAllTasksList() }.getOrDefault(emptyList())
        val sessionTranscriptIds = if (scopedSessionId != null) candidateTranscripts.map { it.transcriptId }.toSet() else emptySet()
        val openTasks = allTasks.filter { task ->
            task.status == TaskReminderStatus.OPEN &&
                (scopedSessionId == null || task.sourceTranscriptId in sessionTranscriptIds)
        }
        val resolvedTaskStatusByMemoryId = allTasks
            .filter { it.memoryId != null && it.status != TaskReminderStatus.OPEN }
            .associate { it.memoryId!! to it.status }

        if (candidateTranscripts.isEmpty() && candidateMemories.isEmpty() && openTasks.isEmpty() && candidateChunks.isEmpty()) {
            return emptyList()
        }

        ensureVectorCacheWarmed()

        data class RankedSnippet(
            val score: Float,
            val transcriptId: String,
            val memoryId: String?,
            val sessionId: String?,
            val timestampMs: Long,
            val category: MemoryCategory?,
            val certainty: CertaintyLevel?,
            val text: String
        )

        val ranked = mutableListOf<RankedSnippet>()
        val isBroadTemporalAsk = temporal != null && isGenericSummaryOrRecallQuestion(question)

        // 1. Authoritative Open Tasks
        for (task in openTasks) {
            if (temporal != null && task.createdAtMs !in temporal.startMs..temporal.endMs &&
                (task.dueAtMs == null || task.dueAtMs !in temporal.startMs..temporal.endMs)
            ) {
                continue
            }
            val lower = "${task.title} ${task.notes} ${task.dueLabel.orEmpty()}".lowercase()
            val tokenRatio = if (queryTokens.isEmpty()) 0f else queryTokens.count { lower.contains(it) }.toFloat() / queryTokens.size
            val sem = LocalSemanticEmbedder.cosineSimilarity(
                queryVec,
                embedDoc("TASK ${task.title} ${task.notes}")
            ).coerceAtLeast(0f)
            val taskIntentBoost = if (isAskingTasksOrCommitments) 0.52f else 0f
            val priorityBoost = when (task.priority) {
                2 -> 0.08f
                1 -> 0.03f
                else -> 0f
            }
            val totalScore = (tokenRatio * 0.55f) + (sem * 0.30f) + taskIntentBoost + priorityBoost

            if (totalScore >= 0.25f || isAskingTasksOrCommitments) {
                val prioLabel = when (task.priority) {
                    2 -> "High Priority"
                    0 -> "Low Priority"
                    else -> "Normal Priority"
                }
                val duePart = task.dueLabel?.takeIf { it.isNotBlank() }?.let { " • Due: $it" }
                    ?: task.dueAtMs?.let { " • Due: ${DueTimeParser.formatFriendlyDue(it, nowMs)}" }
                    ?: ""
                val detailPart = task.notes.takeIf { it.isNotBlank() && !it.equals(task.title, ignoreCase = true) }
                    ?.let { " — $it" }.orEmpty()
                ranked.add(
                    RankedSnippet(
                        score = totalScore,
                        transcriptId = task.sourceTranscriptId,
                        memoryId = task.memoryId,
                        sessionId = scopedSessionId,
                        timestampMs = task.dueAtMs ?: task.createdAtMs,
                        category = MemoryCategory.TASK,
                        certainty = CertaintyLevel.EXPLICIT,
                        text = "[OPEN TASK • $prioLabel$duePart] ${task.title}$detailPart"
                    )
                )
            }
        }

        // 2. Active Vault Memories
        for (mem in candidateMemories) {
            val resolvedStatus = resolvedTaskStatusByMemoryId[mem.memoryId]
            if (isAskingTasksOrCommitments && resolvedStatus != null) {
                continue
            }
            val lower = "${mem.title} ${mem.content} ${mem.entitiesCsv}".lowercase()
            val tokenRatio = if (queryTokens.isEmpty()) 0f else queryTokens.count { lower.contains(it) }.toFloat() / queryTokens.size
            val vec = vectorCache[EmbeddingOwnerType.MEMORY to mem.memoryId]
                ?: embedDoc("${mem.category.name} ${mem.title} ${mem.content} ${mem.entitiesCsv}")
                    .also { vectorCache[EmbeddingOwnerType.MEMORY to mem.memoryId] = it }
            val sem = LocalSemanticEmbedder.cosineSimilarity(queryVec, vec).coerceAtLeast(0f)
            val catBoost = if (mem.category in boostedCategories && resolvedStatus == null) 0.28f else 0f
            val temporalBoost = if (isBroadTemporalAsk) 0.25f else 0f
            val pinBoost = if (mem.isPinned) 0.05f else 0f
            val totalScore = (tokenRatio * 0.55f) + (sem * 0.35f) + catBoost + temporalBoost + pinBoost

            if (totalScore >= 0.22f || (mem.category in boostedCategories && resolvedStatus == null && (tokenRatio > 0f || isBroadTemporalAsk || boostedCategories.isNotEmpty()))) {
                val statusPrefix = if (resolvedStatus != null) "[Task ${resolvedStatus.name}] " else ""
                val entitySuffix = mem.entitiesCsv.takeIf { it.isNotBlank() }?.let { " (Entities: $it)" }.orEmpty()
                ranked.add(
                    RankedSnippet(
                        score = totalScore,
                        transcriptId = mem.sourceTranscriptId,
                        memoryId = mem.memoryId,
                        sessionId = mem.sessionId,
                        timestampMs = mem.sourceTimestampMs,
                        category = mem.category,
                        certainty = mem.certaintyLevel,
                        text = "$statusPrefix${mem.title}: ${mem.content}$entitySuffix"
                    )
                )
            }
        }

        // 3. 5–10 Minute Transcript Chunks (Full-Day / Multi-Week RAG)
        for (chunk in candidateChunks) {
            val body = chunk.rollingSummary?.takeIf { it.isNotBlank() }?.let { "$it\n${chunk.mergedText}" } ?: chunk.mergedText
            if (body.isBlank()) continue
            val lower = body.lowercase()
            val tokenRatio = if (queryTokens.isEmpty()) 0f else queryTokens.count { lower.contains(it) }.toFloat() / queryTokens.size
            val vec = vectorCache[EmbeddingOwnerType.TRANSCRIPT_CHUNK to chunk.chunkId]
                ?: embedDoc(body).also { vectorCache[EmbeddingOwnerType.TRANSCRIPT_CHUNK to chunk.chunkId] = it }
            val sem = LocalSemanticEmbedder.cosineSimilarity(queryVec, vec).coerceAtLeast(0f)
            val temporalBoost = if (isBroadTemporalAsk) 0.35f else 0f
            val totalScore = (tokenRatio * 0.42f) + (sem * 0.45f) + temporalBoost
            if (totalScore >= 0.24f) {
                ranked.add(
                    RankedSnippet(
                        score = totalScore,
                        transcriptId = chunk.chunkId,
                        memoryId = null,
                        sessionId = chunk.sessionId,
                        timestampMs = chunk.startTimeMs,
                        category = null,
                        certainty = null,
                        text = body.take(900)
                    )
                )
            }
        }

        // 4. Spoken & Manual Transcripts across Full FTS Corpus
        for (tr in candidateTranscripts) {
            if (tr.text.isBlank() || tr.text.startsWith("[Inaudible")) continue
            val lower = tr.text.lowercase()
            val tokenRatio = if (queryTokens.isEmpty()) 0f else queryTokens.count { lower.contains(it) }.toFloat() / queryTokens.size
            val ftsBoost = if (tr.transcriptId in ftsMatchedIds) 0.34f else 0f
            val vec = vectorCache[EmbeddingOwnerType.TRANSCRIPT to tr.transcriptId]
                ?: embedDoc(tr.text).also { vectorCache[EmbeddingOwnerType.TRANSCRIPT to tr.transcriptId] = it }
            val sem = LocalSemanticEmbedder.cosineSimilarity(queryVec, vec).coerceAtLeast(0f)
            val temporalBoost = if (isBroadTemporalAsk) 0.35f else 0f
            val totalScore = (tokenRatio * 0.45f) + (sem * 0.35f) + ftsBoost + temporalBoost

            if (totalScore >= 0.22f || tr.transcriptId in ftsMatchedIds || scopedSessionId != null) {
                ranked.add(
                    RankedSnippet(
                        score = totalScore,
                        transcriptId = tr.transcriptId,
                        memoryId = null,
                        sessionId = tr.sessionId,
                        timestampMs = tr.startTimeMs,
                        category = null,
                        certainty = null,
                        text = tr.text
                    )
                )
            }
        }

        val deduped = ranked
            .sortedByDescending { it.score }
            .distinctBy { (it.memoryId ?: it.transcriptId) to it.text.trim().lowercase().take(56) }
            .take(maxSources)

        return deduped.mapIndexed { idx, item ->
            GroundedSourceSnippet(
                citationTag = "S${idx + 1}",
                transcriptId = item.transcriptId,
                memoryId = item.memoryId,
                timestampMs = item.timestampMs,
                formattedTime = formatTimestamp(item.timestampMs),
                category = item.category,
                certaintyLevel = item.certainty,
                text = item.text,
                sessionId = item.sessionId
            )
        }
    }

    fun parseTemporalWindow(question: String, nowMs: Long = System.currentTimeMillis()): TemporalWindow? {
        val (start, end, label) = DueTimeParser.parseTemporalQueryWindowLabeled(question, nowMs) ?: return null
        return TemporalWindow(start, end, label)
    }

    private fun expandFollowUpQueryIfNeeded(
        question: String,
        priorTurns: List<AskConversationTurn>
    ): String {
        if (priorTurns.isEmpty()) return question
        val lower = question.trim().lowercase()
        val pronouns = setOf(
            "he", "him", "his", "she", "her", "they", "them", "their",
            "that", "those", "this", "these", "it", "its", "there",
            "first", "second", "third", "last", "same", "also", "more",
            "उसने", "उनका", "उस", "वो", "यह", "इसके"
        )
        val words = lower.split(Regex("\\s+")).map { it.trim(',', '.', '?', '!') }
        val needsContext = words.size <= 6 || words.any { it in pronouns }
        if (!needsContext) return question
        val prev = priorTurns.last()
        val carryTokens = tokenizeForBoost("${prev.question} ${prev.answer.take(220)}").take(8)
        return if (carryTokens.isEmpty()) question else "$question (${carryTokens.joinToString(" ")})"
    }

    private fun isTaskOrCommitmentQuery(question: String): Boolean {
        val q = question.lowercase()
        return listOf(
            "task", "tasks", "action item", "action items", "todo", "to-do", "to do",
            "open item", "pending", "deadline", "deadlines", "commitment", "commitments",
            "remind", "follow up", "follow-up", "need to do", "काम", "याद", "वादा"
        ).any { q.contains(it) }
    }

    fun formatTimestamp(tsMs: Long): String = synchronized(timeFormatter) {
        timeFormatter.format(Date(tsMs))
    }

    private fun detectIntentCategories(question: String): Set<MemoryCategory> {
        val lower = question.lowercase()
        return buildSet {
            if (lower.contains("promise") || lower.contains("commit") || lower.contains("वादा")) {
                add(MemoryCategory.COMMITMENT)
                add(MemoryCategory.TASK)
                add(MemoryCategory.FOLLOW_UP)
            }
            if (lower.contains("task") || lower.contains("todo") || lower.contains("to do") || lower.contains("करना")) {
                add(MemoryCategory.TASK)
                add(MemoryCategory.COMMITMENT)
            }
            if (lower.contains("deadline") || lower.contains("due") || lower.contains("upcoming")) {
                add(MemoryCategory.DEADLINE)
                add(MemoryCategory.TASK)
                add(MemoryCategory.EVENT)
            }
            if (lower.contains("idea") || lower.contains("business") || lower.contains("विचार")) {
                add(MemoryCategory.IDEA)
            }
            if (lower.contains("decid") || lower.contains("decision") || lower.contains("फैसला")) {
                add(MemoryCategory.DECISION)
            }
            if (lower.contains("project") || lower.contains("प्रोजेक्ट")) {
                add(MemoryCategory.PROJECT)
            }
            if (lower.contains("meeting") || lower.contains("मीटिंग")) {
                add(MemoryCategory.MEETING_NOTE)
            }
            if (lower.contains("prefer") || lower.contains("like")) {
                add(MemoryCategory.PREFERENCE)
            }
        }
    }

    private fun isGenericSummaryOrRecallQuestion(question: String): Boolean {
        val lower = question.lowercase()
        return lower.contains("what did i discuss") ||
            lower.contains("summarize") ||
            lower.contains("summary") ||
            lower.contains("what happened") ||
            lower.contains("क्या बात")
    }

    private fun tokenizeForBoost(raw: String): List<String> {
        val stop = setOf(
            "what", "did", "when", "where", "who", "how", "why", "the", "this", "that", "about",
            "with", "from", "have", "were", "was", "are", "for", "and", "any", "anyone", "mention",
            "discuss", "yesterday", "today", "week", "last", "coming", "summarize", "conversations", "my",
            "to", "in", "on", "at", "of", "is", "me", "it", "do", "am", "be", "we", "he", "or",
            "so", "up", "no", "if", "an", "as", "by"
        )
        return raw.lowercase()
            .split(Regex("[^a-z0-9\\u0900-\\u097F]+"))
            .filter { it.length >= 2 && it !in stop }
            .distinct()
    }

    private fun buildSafeFtsQuery(tokens: List<String>): String {
        val asciiTokens = tokens.filter { it.all { ch -> ch in 'a'..'z' || ch in '0'..'9' } }.take(5)
        if (asciiTokens.isEmpty()) return ""
        return asciiTokens.joinToString(" OR ") { "$it*" }
    }

    companion object {
        const val MAX_VECTOR_CACHE_ENTRIES = 2_500
    }
}
