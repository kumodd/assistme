package com.personalai.primary.executive

import com.personalai.primary.data.db.EmbeddingOwnerType
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.SessionBookmarkDao
import com.personalai.primary.data.db.SessionBookmarkEntity
import com.personalai.primary.data.db.SpeakerMeetingDao
import com.personalai.primary.data.db.SpeakerTurnEntity
import com.personalai.primary.data.db.SovereignSyncDao
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.TranscriptChunkDao
import com.personalai.primary.data.db.TranscriptChunkEntity
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.memory.AskConversationTurn
import com.personalai.primary.memory.MemorySearchEngine
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Room-backed Hybrid Retrieval Router for Sunbo's Executive AI Assistant.
 * Routes each query across relational executive tables, entity graph, meeting digests,
 * vector similarity, and existing FTS4 transcript/memory RAG without bypassing offline privacy.
 */
@Singleton
class ExecutiveHybridRetriever @Inject constructor(
    private val searchEngine: MemorySearchEngine,
    private val transcriptDao: TranscriptDao,
    private val sovereignSyncDao: SovereignSyncDao,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val executiveGraphDao: ExecutiveGraphDao,
    private val speakerMeetingDao: SpeakerMeetingDao,
    private val transcriptChunkDao: TranscriptChunkDao,
    private val sessionBookmarkDao: SessionBookmarkDao
) {

    suspend fun retrieve(
        question: String,
        nowMs: Long = System.currentTimeMillis(),
        maxSources: Int = 10,
        priorTurns: List<AskConversationTurn> = emptyList(),
        sessionId: String? = null
    ): HybridRetrievalResult {
        val scopedSessionId = sessionId?.takeIf { it.isNotBlank() }
        val classified = ExecutiveQueryClassifier.classify(
            question = question,
            nowMs = nowMs,
            priorTurns = priorTurns,
            sessionId = scopedSessionId
        )

        val effectiveMaxSources = if (scopedSessionId != null || classified.summaryOverviewQuery) {
            maxOf(maxSources, 16)
        } else {
            maxSources
        }

        // 1. Existing Transcript + Memory + Chunk + Task FTS/Vector RAG foundation (strictly session-scoped when active)
        val baseSnippets = runCatching {
            searchEngine.retrieveGroundedContextForQuestion(
                question = classified.expandedQuestion,
                nowMs = nowMs,
                maxSources = effectiveMaxSources,
                priorTurns = priorTurns,
                sessionId = scopedSessionId
            )
        }.getOrDefault(emptyList())

        // 2. Entity Graph tables (when Entity Graph channel is active)
        val people = if (RetrievalChannel.ENTITY_GRAPH in classified.channels) {
            runCatching { executiveGraphDao.getAllPeople() }.getOrDefault(emptyList())
        } else emptyList()
        val companies = if (RetrievalChannel.ENTITY_GRAPH in classified.channels) {
            runCatching { executiveGraphDao.getAllCompanies() }.getOrDefault(emptyList())
        } else emptyList()

        // Pre-resolve lightweight entity IDs (including alias table lookup) to fetch aliases, relationships, and conversation links cleanly
        val candidateEntityNames = (classified.entityNameHints + classified.queryTokens).map { it.lowercase() }.toSet()
        val aliasHitPersonIds = mutableSetOf<String>()
        val aliasHitCompanyIds = mutableSetOf<String>()
        for (rawHint in classified.entityNameHints) {
            val pNorm = EntityNormalizer.normalizePersonName(rawHint)
            if (pNorm.length >= 2) {
                runCatching { executiveGraphDao.findAlias(com.personalai.primary.data.db.EntityKind.PERSON, pNorm) }
                    .getOrNull()?.let { aliasHitPersonIds += it.entityId }
            }
            val cNorm = EntityNormalizer.normalizeCompanyName(rawHint)
            if (cNorm.length >= 2) {
                runCatching { executiveGraphDao.findAlias(com.personalai.primary.data.db.EntityKind.COMPANY, cNorm) }
                    .getOrNull()?.let { aliasHitCompanyIds += it.entityId }
            }
        }
        val matchedPeopleIds = people.filter { p ->
            val pFirst = p.normalizedName.split(" ").firstOrNull().orEmpty()
            p.personId in aliasHitPersonIds ||
                candidateEntityNames.any { it == p.normalizedName || it == pFirst || p.normalizedName.contains(it) }
        }.map { it.personId }.take(6)
        val matchedCompanyIds = companies.filter { c ->
            val cFirst = c.normalizedName.split(" ").firstOrNull().orEmpty()
            c.companyId in aliasHitCompanyIds ||
                candidateEntityNames.any { it == c.normalizedName || it == cFirst || c.normalizedName.contains(it) }
        }.map { it.companyId }.take(6)

        val aliases = buildList {
            for (pid in matchedPeopleIds) {
                addAll(runCatching { executiveGraphDao.getAliasesForEntity(com.personalai.primary.data.db.EntityKind.PERSON, pid) }.getOrDefault(emptyList()))
            }
            for (cid in matchedCompanyIds) {
                addAll(runCatching { executiveGraphDao.getAliasesForEntity(com.personalai.primary.data.db.EntityKind.COMPANY, cid) }.getOrDefault(emptyList()))
            }
        }.distinctBy { it.aliasId }

        val relationships = buildList {
            for (pid in matchedPeopleIds) {
                addAll(runCatching { executiveGraphDao.getRelationshipsForEntity(com.personalai.primary.data.db.EntityKind.PERSON, pid) }.getOrDefault(emptyList()))
            }
            for (cid in matchedCompanyIds) {
                addAll(runCatching { executiveGraphDao.getRelationshipsForEntity(com.personalai.primary.data.db.EntityKind.COMPANY, cid) }.getOrDefault(emptyList()))
            }
        }.distinctBy { it.relationshipId }

        val entityLinks = buildList {
            for (pid in matchedPeopleIds) {
                addAll(runCatching { executiveGraphDao.getLinksForEntity(com.personalai.primary.data.db.EntityKind.PERSON, pid, 20) }.getOrDefault(emptyList()))
            }
            for (cid in matchedCompanyIds) {
                addAll(runCatching { executiveGraphDao.getLinksForEntity(com.personalai.primary.data.db.EntityKind.COMPANY, cid, 20) }.getOrDefault(emptyList()))
            }
        }.distinctBy { it.linkId }
            .let { links -> if (scopedSessionId != null) links.filter { it.sessionId == scopedSessionId } else links }

        // 3. Structured Relational Channels (strictly session-scoped when scopedSessionId != null)
        val commitments = if (RetrievalChannel.STRUCTURED_COMMITMENTS in classified.channels) {
            runCatching { executiveDao.getAllCommitments(300) }.getOrDefault(emptyList())
                .let { list -> if (scopedSessionId != null) list.filter { it.sessionId == scopedSessionId } else list }
        } else emptyList()

        val decisions = if (RetrievalChannel.STRUCTURED_DECISIONS in classified.channels) {
            runCatching { executiveDao.getAllDecisions(300) }.getOrDefault(emptyList())
                .let { list -> if (scopedSessionId != null) list.filter { it.sessionId == scopedSessionId } else list }
        } else emptyList()

        val opportunities = if (RetrievalChannel.STRUCTURED_OPPORTUNITIES in classified.channels) {
            runCatching { executiveDao.getAllOpportunities(300) }.getOrDefault(emptyList())
                .let { list -> if (scopedSessionId != null) list.filter { it.sessionId == scopedSessionId } else list }
        } else emptyList()

        val risks = if (RetrievalChannel.STRUCTURED_RISKS in classified.channels) {
            runCatching { executiveDao.getAllRisks(300) }.getOrDefault(emptyList())
                .let { list -> if (scopedSessionId != null) list.filter { it.sessionId == scopedSessionId } else list }
        } else emptyList()

        val financials = if (RetrievalChannel.STRUCTURED_FINANCIALS in classified.channels) {
            runCatching { executiveDao.getAllFinancialRecords(300) }.getOrDefault(emptyList())
                .let { list -> if (scopedSessionId != null) list.filter { it.sessionId == scopedSessionId } else list }
        } else emptyList()

        val openQuestions = if (RetrievalChannel.STRUCTURED_QUESTIONS in classified.channels) {
            runCatching { executiveDao.getUnansweredQuestions(200) }.getOrDefault(emptyList())
                .let { list -> if (scopedSessionId != null) list.filter { it.sessionId == scopedSessionId } else list }
        } else emptyList()

        val summaries: List<SummaryEntity> = if (RetrievalChannel.MEETING_SUMMARIES in classified.channels || scopedSessionId != null) {
            runCatching { sovereignSyncDao.getAllSummaries(80) }.getOrDefault(emptyList())
                .let { list -> if (scopedSessionId != null) list.filter { it.sessionId == scopedSessionId } else list }
        } else emptyList()

        val recentSessions = if (scopedSessionId != null) {
            runCatching { executiveDao.getConversationsByIds(listOf(scopedSessionId)) }.getOrDefault(emptyList())
        } else {
            runCatching { executiveDao.getRecentConversations(120) }.getOrDefault(emptyList())
        }
        val extraTranscriptIds = (
            baseSnippets.map { it.transcriptId } +
                classified.carryOverTranscriptIds +
                commitments.map { it.sourceTranscriptId } +
                decisions.map { it.sourceTranscriptId } +
                opportunities.map { it.sourceTranscriptId } +
                risks.map { it.sourceTranscriptId } +
                financials.map { it.sourceTranscriptId } +
                openQuestions.map { it.sourceTranscriptId } +
                entityLinks.mapNotNull { it.transcriptId }
            ).filter { it.isNotBlank() && !it.startsWith("manual_task_") && !it.startsWith("person_") && !it.startsWith("company_") && !it.startsWith("chunk_") }
            .distinct()
            .take(150)

        val transcripts = buildList {
            if (scopedSessionId != null) {
                addAll(runCatching { transcriptDao.getBySession(scopedSessionId) }.getOrDefault(emptyList()))
            } else {
                if (extraTranscriptIds.isNotEmpty()) {
                    addAll(runCatching { transcriptDao.getByIds(extraTranscriptIds) }.getOrDefault(emptyList()))
                }
                for (carrySid in classified.carryOverSessionIds.take(4)) {
                    addAll(runCatching { transcriptDao.getBySession(carrySid) }.getOrDefault(emptyList()))
                }
                if (classified.latestMeetingQuery) {
                    val latestMeeting = recentSessions
                        .filter { it.captureMode == com.personalai.primary.data.db.CaptureMode.MEETING }
                        .maxByOrNull { it.updatedAtMs }
                        ?: recentSessions.maxByOrNull { it.updatedAtMs }
                    if (latestMeeting != null) {
                        addAll(runCatching { transcriptDao.getBySession(latestMeeting.sessionId) }.getOrDefault(emptyList()))
                    }
                }
                if (classified.temporalWindow != null) {
                    val win = classified.temporalWindow
                    addAll(runCatching { transcriptDao.getByDateRange(win.startMs, win.endMs) }.getOrDefault(emptyList()))
                }
            }
        }.distinctBy { it.transcriptId }

        val chunks: List<TranscriptChunkEntity> = buildList {
            if (scopedSessionId != null) {
                addAll(runCatching { transcriptChunkDao.getBySession(scopedSessionId) }.getOrDefault(emptyList()))
            } else {
                for (carrySid in classified.carryOverSessionIds.take(4)) {
                    addAll(runCatching { transcriptChunkDao.getBySession(carrySid) }.getOrDefault(emptyList()))
                }
                if (classified.latestMeetingQuery) {
                    val latestMeeting = recentSessions
                        .filter { it.captureMode == com.personalai.primary.data.db.CaptureMode.MEETING }
                        .maxByOrNull { it.updatedAtMs }
                    if (latestMeeting != null) {
                        addAll(runCatching { transcriptChunkDao.getBySession(latestMeeting.sessionId) }.getOrDefault(emptyList()))
                    }
                }
                val win = classified.temporalWindow
                if (win != null) {
                    addAll(runCatching { transcriptChunkDao.getByDateRange(win.startMs, win.endMs) }.getOrDefault(emptyList()))
                } else {
                    addAll(runCatching { transcriptChunkDao.getRecent(40) }.getOrDefault(emptyList()))
                }
            }
        }.distinctBy { it.chunkId }

        val bookmarks: List<SessionBookmarkEntity> = if (scopedSessionId != null) {
            runCatching { sessionBookmarkDao.getBookmarksForSession(scopedSessionId) }.getOrDefault(emptyList())
        } else {
            runCatching { sessionBookmarkDao.getAllBookmarks(100) }.getOrDefault(emptyList())
        }

        val allSessionIds = (
            listOfNotNull(scopedSessionId) +
                recentSessions.map { it.sessionId } +
                transcripts.map { it.sessionId } +
                chunks.map { it.sessionId } +
                classified.carryOverSessionIds +
                commitments.map { it.sessionId } +
                decisions.map { it.sessionId } +
                opportunities.map { it.sessionId } +
                financials.map { it.sessionId }
            ).filter { it.isNotBlank() }.distinct().take(120)

        val extraSessions = if (allSessionIds.isNotEmpty() && scopedSessionId == null) {
            val knownIds = recentSessions.map { it.sessionId }.toSet()
            val missingIds = allSessionIds.filterNot { it in knownIds }
            if (missingIds.isNotEmpty()) {
                runCatching { executiveDao.getConversationsByIds(missingIds) }.getOrDefault(emptyList())
            } else emptyList()
        } else emptyList()
        val sessions = (recentSessions + extraSessions).distinctBy { it.sessionId }

        val speakerTurns = buildList<SpeakerTurnEntity> {
            val activeSessionIds = buildList {
                if (scopedSessionId != null) add(scopedSessionId)
                addAll(classified.carryOverSessionIds)
                addAll(transcripts.map { it.sessionId })
                addAll(chunks.map { it.sessionId })
            }.distinct().take(16)
            for (sid in activeSessionIds) {
                addAll(runCatching { speakerMeetingDao.getTurnsForSession(sid) }.getOrDefault(emptyList()))
            }
        }.distinctBy { it.turnId }

        val evidenceReferences = runCatching {
            val recentEv = executiveDao.getRecentEvidence(300)
            val forTr = if (extraTranscriptIds.isNotEmpty()) {
                executiveDao.getEvidenceForTranscripts(extraTranscriptIds.take(80))
            } else emptyList()
            (recentEv + forTr).distinctBy { it.evidenceId }
        }.getOrDefault(emptyList())

        // 4. Semantic Vector Scoring across structured & graph candidates
        val vectorCandidates = buildList {
            commitments.take(40).forEach { c ->
                add(Triple(EmbeddingOwnerType.COMMITMENT, c.commitmentId, "${c.ownerName} ${c.recipientName.orEmpty()} ${c.actionText}"))
            }
            decisions.take(40).forEach { d ->
                add(Triple(EmbeddingOwnerType.DECISION, d.decisionId, "${d.title} ${d.description}"))
            }
            opportunities.take(30).forEach { o ->
                add(Triple(EmbeddingOwnerType.OPPORTUNITY, o.opportunityId, "${o.title} ${o.description} ${o.relatedEntityName.orEmpty()}"))
            }
            people.filter { it.personId in matchedPeopleIds }.forEach { p ->
                add(Triple(EmbeddingOwnerType.PERSON, p.personId, "${p.canonicalName} ${p.organization} ${p.designation}"))
            }
            companies.filter { it.companyId in matchedCompanyIds }.forEach { c ->
                add(Triple(EmbeddingOwnerType.COMPANY, c.companyId, "${c.canonicalName} ${c.industry} ${c.businessModel}"))
            }
            summaries.take(20).forEach { s ->
                add(Triple(EmbeddingOwnerType.SUMMARY, s.summaryId, "${s.title} ${s.markdownBody.take(400)}"))
            }
        }
        val vectorScores = runCatching {
            searchEngine.scoreRecordsByVector(classified.expandedQuestion, vectorCandidates)
        }.getOrDefault(emptyMap())

        val corpus = ExecutiveRetrievalCorpus(
            nowMs = nowMs,
            people = people,
            companies = companies,
            aliases = aliases,
            relationships = relationships,
            entityLinks = entityLinks,
            commitments = commitments,
            decisions = decisions,
            opportunities = opportunities,
            risks = risks,
            financials = financials,
            openQuestions = openQuestions,
            summaries = summaries,
            sessions = sessions,
            transcripts = transcripts,
            speakerTurns = speakerTurns,
            evidenceReferences = evidenceReferences,
            baseRagSnippets = baseSnippets,
            vectorScores = vectorScores,
            chunks = chunks,
            bookmarks = bookmarks,
            pinnedSessionId = scopedSessionId
        )

        return ExecutiveHybridRetrievalLogic.retrieveAndFuse(
            classified = classified,
            corpus = corpus,
            maxSources = effectiveMaxSources
        )
    }
}
