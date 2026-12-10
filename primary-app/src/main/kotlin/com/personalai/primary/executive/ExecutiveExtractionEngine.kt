package com.personalai.primary.executive

import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.EmbeddingOwnerType
import com.personalai.primary.data.db.EvidenceOwnerType
import com.personalai.primary.data.db.EvidenceReferenceEntity
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.FinancialRecordEntity
import com.personalai.primary.data.db.OpenQuestionEntity
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.memory.MemorySearchEngine
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Extracts structured executive intelligence (decisions vs ideas, commitments with owner/recipient,
 * opportunities, risks, claimed/tentative/confirmed financial figures, and open questions) and
 * links every persisted record to verbatim [EvidenceReferenceEntity] citations.
 */
@Singleton
class ExecutiveExtractionEngine @Inject constructor(
    private val llmEngine: LlmEngine,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val searchEngine: MemorySearchEngine,
    private val entityResolutionEngine: EntityResolutionEngine
) {

    suspend fun extractAndPersist(
        transcript: TranscriptEntity,
        useLiteRt: Boolean
    ): Result<ExecutiveExtractionBundle> = runCatching {
        val session = runCatching { executiveDao.getConversationSession(transcript.sessionId) }.getOrNull()
        val captureMode = session?.captureMode ?: CaptureMode.AMBIENT
        val speakerLabel = transcript.speakerLabel
            ?: if (captureMode == CaptureMode.VOICE_JOURNAL) "Principal" else null

        val heuristicBundle = LocalExecutiveHeuristicExtractor.extract(
            transcriptText = transcript.text,
            timestampMs = transcript.startTimeMs,
            captureMode = captureMode,
            speakerLabel = speakerLabel
        )

        val llmBundle = if (useLiteRt) {
            llmEngine.extractExecutiveIntelligence(
                transcriptText = transcript.text,
                language = transcript.language,
                captureMode = captureMode,
                speakerLabel = speakerLabel,
                timestampMs = transcript.startTimeMs
            ).getOrNull()
        } else {
            null
        }

        val combined = if (llmBundle != null) {
            ExecutiveExtractionBundle(
                decisions = llmBundle.decisions.ifEmpty { heuristicBundle.decisions },
                commitments = llmBundle.commitments.ifEmpty { heuristicBundle.commitments },
                opportunities = llmBundle.opportunities.ifEmpty { heuristicBundle.opportunities },
                risks = llmBundle.risks.ifEmpty { heuristicBundle.risks },
                financials = (llmBundle.financials + heuristicBundle.financials)
                    .distinctBy { "${it.metricType}_${it.rawAmountText.lowercase()}" },
                questions = (llmBundle.questions + heuristicBundle.questions)
                    .distinctBy { it.questionText.lowercase() },
                people = (llmBundle.people + heuristicBundle.people)
                    .distinctBy { EntityNormalizer.normalizePersonName(it.name) },
                companies = (llmBundle.companies + heuristicBundle.companies)
                    .distinctBy { EntityNormalizer.normalizeCompanyName(it.name) },
                relationships = (llmBundle.relationships + heuristicBundle.relationships)
                    .distinctBy { "${it.fromName.lowercase()}|${it.relationshipType}|${it.toName.lowercase()}" }
            )
        } else {
            heuristicBundle
        }

        val sanitized = SemanticAttributionGuard.sanitize(
            bundle = combined,
            transcriptText = transcript.text,
            captureMode = captureMode,
            speakerLabel = speakerLabel
        )

        persistBundle(
            transcript = transcript,
            speakerLabel = speakerLabel,
            bundle = sanitized
        )
        sanitized
    }

    private suspend fun persistBundle(
        transcript: TranscriptEntity,
        speakerLabel: String?,
        bundle: ExecutiveExtractionBundle
    ) {
        executiveDao.deleteBySourceTranscript(transcript.transcriptId)

        val now = System.currentTimeMillis()
        val evidence = mutableListOf<EvidenceReferenceEntity>()

        fun addEvidence(
            ownerType: EvidenceOwnerType,
            ownerId: String,
            quote: String,
            confidence: Float,
            verificationStatus: com.personalai.primary.data.db.VerificationStatus
        ) {
            evidence.add(
                EvidenceReferenceEntity(
                    evidenceId = UUID.randomUUID().toString(),
                    ownerType = ownerType,
                    ownerId = ownerId,
                    sessionId = transcript.sessionId,
                    segmentId = transcript.segmentId,
                    transcriptId = transcript.transcriptId,
                    speakerLabel = speakerLabel,
                    timestampStartMs = transcript.startTimeMs,
                    timestampEndMs = transcript.endTimeMs,
                    quoteText = quote,
                    confidence = confidence,
                    verificationStatus = verificationStatus,
                    createdAtMs = now
                )
            )
        }

        val decisions = bundle.decisions.map { d ->
            val id = UUID.randomUUID().toString()
            addEvidence(EvidenceOwnerType.DECISION, id, d.quoteText, d.confidence, d.verificationStatus)
            DecisionEntity(
                decisionId = id,
                title = d.title,
                description = d.description,
                ownerName = d.ownerName ?: speakerLabel,
                participantsCsv = d.participants.joinToString(", "),
                supportingContext = d.supportingContext,
                attributionType = d.attributionType,
                status = d.status,
                sessionId = transcript.sessionId,
                sourceTranscriptId = transcript.transcriptId,
                decidedAtMs = transcript.startTimeMs,
                confidence = d.confidence,
                verificationStatus = d.verificationStatus,
                createdAtMs = now,
                updatedAtMs = now
            )
        }

        val commitments = bundle.commitments.map { c ->
            val id = UUID.randomUUID().toString()
            addEvidence(EvidenceOwnerType.COMMITMENT, id, c.quoteText, c.confidence, c.verificationStatus)
            val status = if (c.dueAtMs != null && c.dueAtMs < now) CommitmentStatus.OVERDUE else CommitmentStatus.PENDING
            CommitmentEntity(
                commitmentId = id,
                ownerRole = c.ownerRole,
                ownerName = c.ownerName,
                recipientName = c.recipientName,
                actionText = c.actionText,
                dueAtMs = c.dueAtMs,
                dueLabel = c.dueLabel,
                status = status,
                sessionId = transcript.sessionId,
                sourceTranscriptId = transcript.transcriptId,
                confidence = c.confidence,
                verificationStatus = c.verificationStatus,
                createdAtMs = now,
                updatedAtMs = now
            )
        }

        val opportunities = bundle.opportunities.map { o ->
            val id = UUID.randomUUID().toString()
            addEvidence(EvidenceOwnerType.OPPORTUNITY, id, o.quoteText, o.confidence, o.verificationStatus)
            OpportunityEntity(
                opportunityId = id,
                title = o.title,
                description = o.description,
                opportunityType = o.opportunityType,
                relatedEntityName = o.relatedEntityName,
                potentialValueText = o.potentialValueText,
                nextStep = o.nextStep,
                stage = o.stage,
                sessionId = transcript.sessionId,
                sourceTranscriptId = transcript.transcriptId,
                confidence = o.confidence,
                verificationStatus = o.verificationStatus,
                createdAtMs = now,
                updatedAtMs = now
            )
        }

        val risks = bundle.risks.map { r ->
            val id = UUID.randomUUID().toString()
            addEvidence(EvidenceOwnerType.RISK, id, r.quoteText, r.confidence, r.verificationStatus)
            RiskEntity(
                riskId = id,
                description = r.description,
                relatedEntityName = r.relatedEntityName,
                severity = r.severity,
                sessionId = transcript.sessionId,
                sourceTranscriptId = transcript.transcriptId,
                confidence = r.confidence,
                verificationStatus = r.verificationStatus,
                createdAtMs = now,
                updatedAtMs = now
            )
        }

        val financials = bundle.financials.map { f ->
            val id = UUID.randomUUID().toString()
            addEvidence(EvidenceOwnerType.FINANCIAL, id, f.originalStatement, f.confidence, f.verificationStatus)
            FinancialRecordEntity(
                financialId = id,
                metricType = f.metricType,
                amountValue = f.amountValue,
                currency = f.currency,
                rawAmountText = f.rawAmountText,
                periodLabel = f.periodLabel,
                relatedEntityName = f.relatedEntityName,
                statementKind = f.statementKind,
                originalStatement = f.originalStatement,
                sessionId = transcript.sessionId,
                sourceTranscriptId = transcript.transcriptId,
                confidence = f.confidence,
                verificationStatus = f.verificationStatus,
                createdAtMs = now,
                updatedAtMs = now
            )
        }

        val questions = bundle.questions.map { q ->
            val id = UUID.randomUUID().toString()
            addEvidence(EvidenceOwnerType.QUESTION, id, q.quoteText, q.confidence, q.verificationStatus)
            OpenQuestionEntity(
                questionId = id,
                questionText = q.questionText,
                isAnswered = false,
                responsibleName = q.responsibleName,
                sessionId = transcript.sessionId,
                sourceTranscriptId = transcript.transcriptId,
                confidence = q.confidence,
                verificationStatus = q.verificationStatus,
                createdAtMs = now,
                updatedAtMs = now
            )
        }

        if (decisions.isNotEmpty()) {
            executiveDao.insertDecisions(decisions)
            decisions.forEach { d ->
                runCatching {
                    searchEngine.indexExecutiveRecord(
                        EmbeddingOwnerType.DECISION,
                        d.decisionId,
                        "${d.attributionType.name} ${d.title} ${d.description} ${d.ownerName.orEmpty()}"
                    )
                }
            }
        }
        if (commitments.isNotEmpty()) {
            executiveDao.insertCommitments(commitments)
            commitments.forEach { c ->
                runCatching {
                    searchEngine.indexExecutiveRecord(
                        EmbeddingOwnerType.COMMITMENT,
                        c.commitmentId,
                        "${c.ownerName} -> ${c.recipientName.orEmpty()} ${c.actionText} ${c.dueLabel.orEmpty()}"
                    )
                }
            }
        }
        if (opportunities.isNotEmpty()) {
            executiveDao.insertOpportunities(opportunities)
            opportunities.forEach { o ->
                runCatching {
                    searchEngine.indexExecutiveRecord(
                        EmbeddingOwnerType.OPPORTUNITY,
                        o.opportunityId,
                        "${o.opportunityType.name} ${o.title} ${o.relatedEntityName.orEmpty()} ${o.potentialValueText.orEmpty()} ${o.description}"
                    )
                }
            }
        }
        if (risks.isNotEmpty()) executiveDao.insertRisks(risks)
        if (financials.isNotEmpty()) executiveDao.insertFinancialRecords(financials)
        if (questions.isNotEmpty()) executiveDao.insertOpenQuestions(questions)
        if (evidence.isNotEmpty()) executiveDao.insertEvidence(evidence)

        // Persist normalized People, Companies, and Relationships + link financial claims honestly
        for (p in bundle.people) {
            runCatching {
                entityResolutionEngine.resolveOrUpsertPerson(
                    draft = p,
                    sessionId = transcript.sessionId,
                    transcriptId = transcript.transcriptId,
                    timestampMs = transcript.startTimeMs,
                    snippet = p.quoteText.ifBlank { transcript.text }
                )
            }
        }
        for (c in bundle.companies) {
            runCatching {
                entityResolutionEngine.resolveOrUpsertCompany(
                    draft = c,
                    sessionId = transcript.sessionId,
                    transcriptId = transcript.transcriptId,
                    timestampMs = transcript.startTimeMs,
                    snippet = c.quoteText.ifBlank { transcript.text }
                )
            }
        }
        for (f in financials) {
            val entName = f.relatedEntityName?.takeIf { !EntityNormalizer.isJunkName(it) } ?: continue
            val tag = "${f.rawAmountText} (${f.statementKind.name.lowercase()})"
            runCatching {
                entityResolutionEngine.resolveOrUpsertCompany(
                    draft = CompanyDraft(
                        name = entName,
                        revenueSummary = if (f.metricType == com.personalai.primary.data.db.FinancialMetricType.REVENUE) tag else "",
                        valuationSummary = if (f.metricType == com.personalai.primary.data.db.FinancialMetricType.VALUATION) tag else "",
                        quoteText = f.originalStatement
                    ),
                    sessionId = transcript.sessionId,
                    transcriptId = transcript.transcriptId,
                    timestampMs = transcript.startTimeMs,
                    snippet = f.originalStatement
                )
            }
        }
        for (rel in bundle.relationships) {
            runCatching {
                entityResolutionEngine.upsertRelationship(
                    draft = rel,
                    sessionId = transcript.sessionId,
                    transcriptId = transcript.transcriptId,
                    timestampMs = transcript.startTimeMs
                )
            }
        }
    }
}
