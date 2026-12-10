package com.personalai.primary.executive

import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.CompanyEntity
import com.personalai.primary.data.db.ConversationEntityLinkEntity
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.EmbeddingOwnerType
import com.personalai.primary.data.db.EntityAliasEntity
import com.personalai.primary.data.db.EntityKind
import com.personalai.primary.data.db.EvidenceOwnerType
import com.personalai.primary.data.db.EvidenceReferenceEntity
import com.personalai.primary.data.db.FinancialRecordEntity
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.OpenQuestionEntity
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.RelationshipEntity
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.RiskSeverity
import com.personalai.primary.data.db.SpeakerTurnEntity
import com.personalai.primary.data.db.StatementKind
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.data.db.VerificationStatus
import com.personalai.primary.data.db.CertaintyLevel
import com.personalai.primary.memory.DueTimeParser
import com.personalai.primary.memory.GroundedSourceSnippet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExecutiveRetrievalCorpus(
    val nowMs: Long,
    val people: List<PersonEntity> = emptyList(),
    val companies: List<CompanyEntity> = emptyList(),
    val aliases: List<EntityAliasEntity> = emptyList(),
    val relationships: List<RelationshipEntity> = emptyList(),
    val entityLinks: List<ConversationEntityLinkEntity> = emptyList(),
    val commitments: List<CommitmentEntity> = emptyList(),
    val decisions: List<DecisionEntity> = emptyList(),
    val opportunities: List<OpportunityEntity> = emptyList(),
    val risks: List<RiskEntity> = emptyList(),
    val financials: List<FinancialRecordEntity> = emptyList(),
    val openQuestions: List<OpenQuestionEntity> = emptyList(),
    val summaries: List<SummaryEntity> = emptyList(),
    val sessions: List<ConversationSessionEntity> = emptyList(),
    val transcripts: List<TranscriptEntity> = emptyList(),
    val speakerTurns: List<SpeakerTurnEntity> = emptyList(),
    val evidenceReferences: List<EvidenceReferenceEntity> = emptyList(),
    val baseRagSnippets: List<GroundedSourceSnippet> = emptyList(),
    val vectorScores: Map<Pair<EmbeddingOwnerType, String>, Float> = emptyMap()
)

data class HybridRetrievalResult(
    val classified: ClassifiedExecutiveQuery,
    val sources: List<GroundedSourceSnippet>,
    val channelsWithHits: List<RetrievalChannel>,
    val resolvedEntityNames: List<String>
)

/**
 * Pure JVM Hybrid Retrieval Router that fuses structured relational records, entity graph context,
 * meeting summaries, vector similarity, and FTS transcript/memory RAG with strict evidence provenance.
 */
object ExecutiveHybridRetrievalLogic {

    private data class CandidateHit(
        val channel: RetrievalChannel,
        val score: Float,
        val transcriptId: String,
        val memoryId: String? = null,
        val sessionId: String? = null,
        val timestampMs: Long,
        val category: MemoryCategory? = null,
        val certaintyLevel: CertaintyLevel? = null,
        val text: String,
        val recordType: String,
        val verificationLabel: String? = null,
        val explicitSpeakerLabel: String? = null,
        val explicitRelativeTsMs: Long? = null,
        val matchesExplicitEntityConstraint: Boolean = false,
        val matchesExplicitNumericConstraint: Boolean = false,
        val isGenericBaseRag: Boolean = false,
        val dedupeKey: String
    )

    private data class ResolvedEntityContext(
        val matchedPeople: List<PersonEntity>,
        val matchedCompanies: List<CompanyEntity>,
        val matchedNamesLower: Set<String>,
        val aliasNormsByPersonId: Map<String, Set<String>>,
        val aliasNormsByCompanyId: Map<String, Set<String>>,
        val linkedSessionIds: Set<String>,
        val linkedTranscriptIds: Set<String>
    )

    fun retrieveAndFuse(
        classified: ClassifiedExecutiveQuery,
        corpus: ExecutiveRetrievalCorpus,
        maxSources: Int = 10
    ): HybridRetrievalResult {
        val sessionsById = corpus.sessions.associateBy { it.sessionId }
        val transcriptsById = corpus.transcripts.associateBy { it.transcriptId }
        val turnsByTranscriptId = corpus.speakerTurns
            .filter { it.transcriptId != null }
            .groupBy { it.transcriptId!! }
        val evidenceByOwner = corpus.evidenceReferences.groupBy { it.ownerType to it.ownerId }
        val evidenceByTranscriptId = corpus.evidenceReferences
            .filter { it.transcriptId != null }
            .groupBy { it.transcriptId!! }

        val entityContext = resolveEntities(classified, corpus)
        val hits = mutableListOf<CandidateHit>()

        // 1. Entity Graph Profiles & Relationships
        if (RetrievalChannel.ENTITY_GRAPH in classified.channels &&
            (entityContext.matchedPeople.isNotEmpty() || entityContext.matchedCompanies.isNotEmpty())
        ) {
            for (person in entityContext.matchedPeople.take(3)) {
                val aliases = entityContext.aliasNormsByPersonId[person.personId].orEmpty()
                val relText = corpus.relationships
                    .filter {
                        (it.fromEntityType == EntityKind.PERSON && it.fromEntityId == person.personId) ||
                            (it.toEntityType == EntityKind.PERSON && it.toEntityId == person.personId)
                    }
                    .take(3)
                    .joinToString("; ") { "${it.fromEntityName} [${it.relationshipType.name.lowercase().replace('_', ' ')}] ${it.toEntityName}" }
                val summary = buildString {
                    append("Person Profile: ${person.canonicalName}")
                    if (person.designation.isNotBlank()) append(", ${person.designation}")
                    if (person.organization.isNotBlank()) append(" at ${person.organization}")
                    if (person.relationshipToPrincipal.isNotBlank()) append(" • Relationship: ${person.relationshipToPrincipal}")
                    if (aliases.isNotEmpty()) append(" • Aliases: ${aliases.joinToString(", ")}")
                    if (relText.isNotBlank()) append(" • Graph Links: $relText")
                }
                val firstLink = corpus.entityLinks.firstOrNull {
                    it.entityType == EntityKind.PERSON && it.entityId == person.personId
                }
                val vecBoost = corpus.vectorScores[EmbeddingOwnerType.PERSON to person.personId] ?: 0f
                hits += CandidateHit(
                    channel = RetrievalChannel.ENTITY_GRAPH,
                    score = 0.72f + (vecBoost * 0.20f),
                    transcriptId = firstLink?.transcriptId ?: "person_${person.personId}",
                    sessionId = firstLink?.sessionId,
                    timestampMs = person.lastInteractionAtMs,
                    text = summary,
                    recordType = "Person",
                    verificationLabel = verificationDisplay(person.verificationStatus),
                    matchesExplicitEntityConstraint = true,
                    dedupeKey = "person:${person.personId}"
                )
            }

            for (company in entityContext.matchedCompanies.take(3)) {
                val relText = corpus.relationships
                    .filter {
                        (it.fromEntityType == EntityKind.COMPANY && it.fromEntityId == company.companyId) ||
                            (it.toEntityType == EntityKind.COMPANY && it.toEntityId == company.companyId)
                    }
                    .take(4)
                    .joinToString("; ") { "${it.fromEntityName} [${it.relationshipType.name.lowercase().replace('_', ' ')}] ${it.toEntityName}" }
                val summary = buildString {
                    append("Company Profile: ${company.canonicalName}")
                    if (company.industry.isNotBlank()) append(" (${company.industry})")
                    if (company.revenueSummary.isNotBlank()) append(" • Revenue note: ${company.revenueSummary}")
                    if (company.valuationSummary.isNotBlank()) append(" • Valuation note: ${company.valuationSummary}")
                    if (relText.isNotBlank()) append(" • Linked People/Deals: $relText")
                }
                val firstLink = corpus.entityLinks.firstOrNull {
                    it.entityType == EntityKind.COMPANY && it.entityId == company.companyId
                }
                val vecBoost = corpus.vectorScores[EmbeddingOwnerType.COMPANY to company.companyId] ?: 0f
                hits += CandidateHit(
                    channel = RetrievalChannel.ENTITY_GRAPH,
                    score = 0.72f + (vecBoost * 0.20f),
                    transcriptId = firstLink?.transcriptId ?: "company_${company.companyId}",
                    sessionId = firstLink?.sessionId,
                    timestampMs = company.lastMentionedAtMs,
                    text = summary,
                    recordType = "Company",
                    verificationLabel = verificationDisplay(company.verificationStatus),
                    matchesExplicitEntityConstraint = true,
                    dedupeKey = "company:${company.companyId}"
                )
            }
        }

        // 2. Structured Commitments
        if (RetrievalChannel.STRUCTURED_COMMITMENTS in classified.channels) {
            val isTodayWindow = classified.temporalWindow?.label?.equals("Today", ignoreCase = true) == true
            for (c in corpus.commitments) {
                if (c.status == CommitmentStatus.CANCELLED) continue
                val isOverdue = c.status == CommitmentStatus.OVERDUE ||
                    (c.status == CommitmentStatus.PENDING && c.dueAtMs != null && c.dueAtMs < corpus.nowMs)
                if (classified.overdueOnly && !isOverdue) continue
                val isOpenOrOverdue = c.status == CommitmentStatus.PENDING || isOverdue
                val dueInTemporal = matchesTemporalWindow(c.dueAtMs ?: c.createdAtMs, classified, c.createdAtMs)
                var todayBoost = 0f
                if (isTodayWindow) {
                    val win = classified.temporalWindow!!
                    val dueToday = c.dueAtMs != null && c.dueAtMs in win.startMs..win.endMs
                    if (isOpenOrOverdue) {
                        when {
                            dueToday -> todayBoost = 0.28f
                            isOverdue -> todayBoost = 0.22f
                            c.dueAtMs == null -> todayBoost = 0.08f
                            else -> continue
                        }
                    } else if (!dueInTemporal) {
                        continue
                    }
                } else if (!dueInTemporal) {
                    continue
                }

                val hay = "${c.ownerName} ${c.recipientName.orEmpty()} ${c.actionText} ${c.dueLabel.orEmpty()}".lowercase()
                val lexScore = lexicalRatio(classified.queryTokens, hay)
                val entityHit = matchesResolvedEntity(hay, c.sessionId, c.sourceTranscriptId, entityContext, classified)
                val ownerBoost = if (classified.principalOnlyCommitments && c.ownerRole == CommitmentOwnerRole.PRINCIPAL) 0.34f else 0f
                val overdueBoost = if (classified.overdueOnly && isOverdue) 0.38f else if (isOverdue && c.status != CommitmentStatus.COMPLETED) 0.12f else 0f
                val intentBoost = if (ExecutiveQueryIntent.EXECUTION_COMMITMENTS == classified.primaryIntent ||
                    ExecutiveQueryIntent.EXECUTION_COMMITMENTS in classified.secondaryIntents
                ) 0.36f else 0.10f
                val entityBoost = if (entityHit) 0.42f else 0f
                val vecBoost = (corpus.vectorScores[EmbeddingOwnerType.COMMITMENT to c.commitmentId] ?: 0f) * 0.25f

                // When principal-only ("what did I promise...") exclude third-party commitments unless explicitly named
                if (classified.principalOnlyCommitments && c.ownerRole == CommitmentOwnerRole.OTHER && lexScore < 0.2f) continue
                if (c.status == CommitmentStatus.COMPLETED && !classified.originalQuestion.lowercase().contains("completed")) {
                    if (!entityHit && lexScore < 0.35f) continue
                }

                val score = intentBoost + ownerBoost + overdueBoost + todayBoost + entityBoost + (lexScore * 0.45f) + vecBoost
                val shouldInclude = entityHit ||
                    (classified.isBroadStructuredListing && (c.status == CommitmentStatus.PENDING || isOverdue)) ||
                    (classified.principalOnlyCommitments && c.ownerRole == CommitmentOwnerRole.PRINCIPAL) ||
                    (lexScore >= 0.20f) ||
                    score >= 0.48f

                if (shouldInclude) {
                    val ev = evidenceByOwner[EvidenceOwnerType.COMMITMENT to c.commitmentId]?.firstOrNull()
                    val statusTag = when {
                        c.status == CommitmentStatus.COMPLETED -> "Completed"
                        isOverdue -> "Overdue"
                        else -> "Pending"
                    }
                    val recipPart = c.recipientName?.takeIf { it.isNotBlank() }?.let { " -> $it" }.orEmpty()
                    val duePart = c.dueLabel?.takeIf { it.isNotBlank() }?.let { " (Due: $it)" }
                        ?: c.dueAtMs?.let { " (Due: ${DueTimeParser.formatFriendlyDue(it, corpus.nowMs)})" }.orEmpty()
                    val text = "Commitment [$statusTag] ${c.ownerName}$recipPart: ${c.actionText}$duePart" +
                        (ev?.quoteText?.takeIf { it.isNotBlank() }?.let { " — Evidence: \"$it\"" } ?: "")

                    hits += CandidateHit(
                        channel = RetrievalChannel.STRUCTURED_COMMITMENTS,
                        score = score,
                        transcriptId = c.sourceTranscriptId,
                        sessionId = c.sessionId,
                        timestampMs = c.dueAtMs ?: c.createdAtMs,
                        category = MemoryCategory.COMMITMENT,
                        certaintyLevel = certaintyFromVerification(c.verificationStatus, c.confidence),
                        text = text,
                        recordType = "Commitment",
                        verificationLabel = "$statusTag · ${verificationDisplay(c.verificationStatus)}",
                        explicitSpeakerLabel = ev?.speakerLabel ?: if (c.ownerRole == CommitmentOwnerRole.PRINCIPAL) "Principal" else null,
                        explicitRelativeTsMs = computeRelativeMs(ev?.timestampStartMs ?: c.createdAtMs, sessionsById[c.sessionId]),
                        matchesExplicitEntityConstraint = entityHit,
                        dedupeKey = "commitment:${c.commitmentId}"
                    )
                }
            }
        }

        // 3. Structured Financial Records (strict Tentative vs Claimed vs Confirmed)
        if (RetrievalChannel.STRUCTURED_FINANCIALS in classified.channels) {
            val hasExplicitNum = classified.financialHints.any { it.numberValue != null }
            for (fin in corpus.financials) {
                if (!matchesTemporalWindow(fin.createdAtMs, classified)) continue
                val hay = "${fin.metricType.name} ${fin.rawAmountText} ${fin.currency} ${fin.relatedEntityName.orEmpty()} ${fin.periodLabel.orEmpty()} ${fin.originalStatement}".lowercase()
                val lexScore = lexicalRatio(classified.queryTokens, hay)
                val entityHit = matchesResolvedEntity(hay, fin.sessionId, fin.sourceTranscriptId, entityContext, classified)

                var numericScore = 0f
                var numericMatched = false
                for (hint in classified.financialHints) {
                    val m = ExecutiveQueryClassifier.matchesFinancialHint(
                        hint = hint,
                        amountValue = fin.amountValue,
                        rawAmountText = fin.rawAmountText,
                        metricType = fin.metricType,
                        originalStatement = fin.originalStatement
                    )
                    if (m > numericScore) numericScore = m
                    if (hint.numberValue != null && m >= 0.55f) numericMatched = true
                }

                if (hasExplicitNum && !numericMatched) continue

                val intentBoost = if (ExecutiveQueryIntent.FINANCIAL_NUMERIC in setOf(classified.primaryIntent) + classified.secondaryIntents) 0.30f else 0.08f
                val entityBoost = if (entityHit) 0.36f else 0f
                val score = intentBoost + numericScore + entityBoost + (lexScore * 0.45f)

                val shouldInclude = numericMatched ||
                    entityHit ||
                    (classified.financialHints.isNotEmpty() && numericScore >= 0.25f) ||
                    (lexScore >= 0.25f)

                if (shouldInclude) {
                    val ev = evidenceByOwner[EvidenceOwnerType.FINANCIAL to fin.financialId]?.firstOrNull()
                    val qualifier = statementKindDisplay(fin.statementKind)
                    val entityPrefix = fin.relatedEntityName?.takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
                    val periodPart = fin.periodLabel?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    val statement = "Financial [${fin.metricType.name} · $qualifier] $entityPrefix${fin.rawAmountText}$periodPart — Original statement: \"${fin.originalStatement}\""

                    hits += CandidateHit(
                        channel = RetrievalChannel.STRUCTURED_FINANCIALS,
                        score = score,
                        transcriptId = fin.sourceTranscriptId,
                        sessionId = fin.sessionId,
                        timestampMs = fin.createdAtMs,
                        category = MemoryCategory.FACT,
                        certaintyLevel = if (fin.statementKind == StatementKind.TENTATIVE) CertaintyLevel.UNCERTAIN else certaintyFromVerification(fin.verificationStatus, fin.confidence),
                        text = statement,
                        recordType = "Financial · $qualifier",
                        verificationLabel = "$qualifier · ${verificationDisplay(fin.verificationStatus)}",
                        explicitSpeakerLabel = ev?.speakerLabel,
                        explicitRelativeTsMs = computeRelativeMs(ev?.timestampStartMs ?: fin.createdAtMs, sessionsById[fin.sessionId]),
                        matchesExplicitEntityConstraint = entityHit,
                        matchesExplicitNumericConstraint = numericMatched,
                        dedupeKey = "financial:${fin.financialId}"
                    )
                }
            }
        }

        // 4. Structured Opportunities & Investment Deals
        if (RetrievalChannel.STRUCTURED_OPPORTUNITIES in classified.channels) {
            for (opp in corpus.opportunities) {
                if (classified.dueDiligenceOnly && opp.stage != OpportunityStage.DUE_DILIGENCE &&
                    !opp.nextStep.orEmpty().lowercase().contains("diligence") &&
                    !opp.description.lowercase().contains("diligence")
                ) {
                    continue
                }
                if (!matchesTemporalWindow(opp.createdAtMs, classified)) continue
                val hay = "${opp.title} ${opp.description} ${opp.relatedEntityName.orEmpty()} ${opp.potentialValueText.orEmpty()} ${opp.nextStep.orEmpty()}".lowercase()
                val lexScore = lexicalRatio(classified.queryTokens, hay)
                val entityHit = matchesResolvedEntity(hay, opp.sessionId, opp.sourceTranscriptId, entityContext, classified)
                val intentBoost = if (ExecutiveQueryIntent.INVESTMENT_PIPELINE == classified.primaryIntent ||
                    ExecutiveQueryIntent.INVESTMENT_PIPELINE in classified.secondaryIntents
                ) 0.34f else 0.08f
                val dueDilBoost = if (classified.dueDiligenceOnly && opp.stage == OpportunityStage.DUE_DILIGENCE) 0.35f else 0f
                val pendingStageBoost = if (opp.stage in setOf(OpportunityStage.EXPLORING, OpportunityStage.DUE_DILIGENCE, OpportunityStage.MENTIONED)) 0.10f else 0f
                val vecBoost = (corpus.vectorScores[EmbeddingOwnerType.OPPORTUNITY to opp.opportunityId] ?: 0f) * 0.25f

                var numHit = false
                for (hint in classified.financialHints) {
                    if (hint.numberValue != null &&
                        ExecutiveQueryClassifier.matchesFinancialHint(hint, null, opp.potentialValueText.orEmpty(), com.personalai.primary.data.db.FinancialMetricType.INVESTMENT_AMOUNT, opp.description) >= 0.50f
                    ) {
                        numHit = true
                    }
                }
                val numBoost = if (numHit) 0.45f else 0f

                val score = intentBoost + dueDilBoost + pendingStageBoost + numBoost + (if (entityHit) 0.40f else 0f) + (lexScore * 0.45f) + vecBoost
                val shouldInclude = entityHit || numHit ||
                    (classified.dueDiligenceOnly && opp.stage == OpportunityStage.DUE_DILIGENCE) ||
                    (classified.isBroadStructuredListing && ExecutiveQueryIntent.INVESTMENT_PIPELINE in setOf(classified.primaryIntent) + classified.secondaryIntents && opp.stage != OpportunityStage.PASSED) ||
                    lexScore >= 0.20f

                if (shouldInclude) {
                    val ev = evidenceByOwner[EvidenceOwnerType.OPPORTUNITY to opp.opportunityId]?.firstOrNull()
                    val stageLabel = opp.stage.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                    val valPart = opp.potentialValueText?.takeIf { it.isNotBlank() }?.let { " • Value: $it" }.orEmpty()
                    val nextPart = opp.nextStep?.takeIf { it.isNotBlank() }?.let { " • Next step: $it" }.orEmpty()
                    val quotePart = ev?.quoteText?.takeIf { it.isNotBlank() }?.let { " — \"$it\"" }.orEmpty()
                    val body = "${opp.opportunityType.name} Opportunity [$stageLabel] ${opp.title}: ${opp.description}$valPart$nextPart$quotePart"

                    hits += CandidateHit(
                        channel = RetrievalChannel.STRUCTURED_OPPORTUNITIES,
                        score = score,
                        transcriptId = opp.sourceTranscriptId,
                        sessionId = opp.sessionId,
                        timestampMs = opp.updatedAtMs,
                        category = MemoryCategory.IDEA,
                        certaintyLevel = certaintyFromVerification(opp.verificationStatus, opp.confidence),
                        text = body,
                        recordType = "Opportunity",
                        verificationLabel = "$stageLabel · ${verificationDisplay(opp.verificationStatus)}",
                        explicitSpeakerLabel = ev?.speakerLabel,
                        explicitRelativeTsMs = computeRelativeMs(ev?.timestampStartMs ?: opp.createdAtMs, sessionsById[opp.sessionId]),
                        matchesExplicitEntityConstraint = entityHit,
                        matchesExplicitNumericConstraint = numHit,
                        dedupeKey = "opportunity:${opp.opportunityId}"
                    )
                }
            }
        }

        // 5. Structured Decisions (preserving IDEA vs SUGGESTION vs DECISION, plus DEFERRED/PROPOSED)
        if (RetrievalChannel.STRUCTURED_DECISIONS in classified.channels) {
            for (dec in corpus.decisions) {
                val isDeferredOrUnresolved = dec.status in setOf(DecisionStatus.DEFERRED, DecisionStatus.PROPOSED, DecisionStatus.REVISITED) ||
                    dec.attributionType != DecisionAttributionType.DECISION
                if (classified.deferredDecisionsOnly && !isDeferredOrUnresolved) continue
                if (!matchesTemporalWindow(dec.decidedAtMs, classified)) continue

                val hay = "${dec.title} ${dec.description} ${dec.ownerName.orEmpty()} ${dec.participantsCsv} ${dec.supportingContext}".lowercase()
                val lexScore = lexicalRatio(classified.queryTokens, hay)
                val entityHit = matchesResolvedEntity(hay, dec.sessionId, dec.sourceTranscriptId, entityContext, classified)
                val intentBoost = if (ExecutiveQueryIntent.STRATEGIC_DECISIONS == classified.primaryIntent ||
                    ExecutiveQueryIntent.STRATEGIC_DECISIONS in classified.secondaryIntents
                ) 0.34f else 0.08f
                val deferredBoost = if (classified.deferredDecisionsOnly && isDeferredOrUnresolved) 0.36f else 0f
                val vecBoost = (corpus.vectorScores[EmbeddingOwnerType.DECISION to dec.decisionId] ?: 0f) * 0.25f

                val score = intentBoost + deferredBoost + (if (entityHit) 0.40f else 0f) + (lexScore * 0.45f) + vecBoost
                val shouldInclude = entityHit ||
                    (classified.deferredDecisionsOnly && isDeferredOrUnresolved) ||
                    (classified.isBroadStructuredListing && ExecutiveQueryIntent.STRATEGIC_DECISIONS in setOf(classified.primaryIntent) + classified.secondaryIntents) ||
                    lexScore >= 0.20f

                if (shouldInclude) {
                    val ev = evidenceByOwner[EvidenceOwnerType.DECISION to dec.decisionId]?.firstOrNull()
                    val attrLabel = dec.attributionType.name.lowercase().replaceFirstChar { it.uppercase() }
                    val statusLabel = dec.status.name.lowercase().replaceFirstChar { it.uppercase() }
                    val ownerPart = dec.ownerName?.takeIf { it.isNotBlank() }?.let { " • Owner: $it" }.orEmpty()
                    val text = "$attrLabel [$statusLabel] ${dec.title}: ${dec.description}$ownerPart"

                    hits += CandidateHit(
                        channel = RetrievalChannel.STRUCTURED_DECISIONS,
                        score = score,
                        transcriptId = dec.sourceTranscriptId,
                        sessionId = dec.sessionId,
                        timestampMs = dec.decidedAtMs,
                        category = MemoryCategory.DECISION,
                        certaintyLevel = if (dec.attributionType == DecisionAttributionType.DECISION) {
                            certaintyFromVerification(dec.verificationStatus, dec.confidence)
                        } else {
                            CertaintyLevel.INFERRED_MEDIUM
                        },
                        text = text,
                        recordType = if (dec.attributionType == DecisionAttributionType.DECISION) "Decision" else "$attrLabel (Not Confirmed Decision)",
                        verificationLabel = "$statusLabel · ${verificationDisplay(dec.verificationStatus)}",
                        explicitSpeakerLabel = ev?.speakerLabel ?: dec.ownerName,
                        explicitRelativeTsMs = computeRelativeMs(ev?.timestampStartMs ?: dec.decidedAtMs, sessionsById[dec.sessionId]),
                        matchesExplicitEntityConstraint = entityHit,
                        dedupeKey = "decision:${dec.decisionId}"
                    )
                }
            }
        }

        // 6. Risks & Recurring Operational Blockers
        if (RetrievalChannel.STRUCTURED_RISKS in classified.channels) {
            val normalizedBuckets = corpus.risks.groupBy { r ->
                tokenizeWords(r.description).take(4).sorted().joinToString(" ")
            }
            for (risk in corpus.risks) {
                if (!matchesTemporalWindow(risk.createdAtMs, classified)) continue
                val hay = "${risk.description} ${risk.relatedEntityName.orEmpty()} ${risk.severity.name}".lowercase()
                val lexScore = lexicalRatio(classified.queryTokens, hay)
                val entityHit = matchesResolvedEntity(hay, risk.sessionId, risk.sourceTranscriptId, entityContext, classified)
                val key = tokenizeWords(risk.description).take(4).sorted().joinToString(" ")
                val recurrenceCount = normalizedBuckets[key]?.map { it.sessionId }?.distinct()?.size ?: 1
                val recurringBoost = if (classified.recurringProblemsQuery && recurrenceCount > 1) 0.40f else if (classified.recurringProblemsQuery) 0.16f else 0f
                val sevBoost = when (risk.severity) {
                    RiskSeverity.CRITICAL -> 0.16f
                    RiskSeverity.HIGH -> 0.10f
                    else -> 0.04f
                }
                val score = 0.22f + recurringBoost + sevBoost + (if (entityHit) 0.36f else 0f) + (lexScore * 0.45f)
                val shouldInclude = entityHit ||
                    classified.recurringProblemsQuery ||
                    (ExecutiveQueryIntent.INVESTMENT_PIPELINE == classified.primaryIntent && lexScore >= 0.15f) ||
                    lexScore >= 0.22f

                if (shouldInclude) {
                    val ev = evidenceByOwner[EvidenceOwnerType.RISK to risk.riskId]?.firstOrNull()
                    val recLabel = if (recurrenceCount > 1) " · Mentioned across $recurrenceCount sessions" else ""
                    val entPart = risk.relatedEntityName?.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
                    hits += CandidateHit(
                        channel = RetrievalChannel.STRUCTURED_RISKS,
                        score = score,
                        transcriptId = risk.sourceTranscriptId,
                        sessionId = risk.sessionId,
                        timestampMs = risk.updatedAtMs,
                        certaintyLevel = certaintyFromVerification(risk.verificationStatus, risk.confidence),
                        text = "Risk [${risk.severity.name}]$entPart$recLabel: ${risk.description}",
                        recordType = "Risk",
                        verificationLabel = "${risk.severity.name.lowercase().replaceFirstChar { it.uppercase() }} Severity",
                        explicitSpeakerLabel = ev?.speakerLabel,
                        explicitRelativeTsMs = computeRelativeMs(ev?.timestampStartMs ?: risk.createdAtMs, sessionsById[risk.sessionId]),
                        matchesExplicitEntityConstraint = entityHit,
                        dedupeKey = "risk:${risk.riskId}"
                    )
                }
            }
        }

        // 7. Unanswered Open Questions
        if (RetrievalChannel.STRUCTURED_QUESTIONS in classified.channels) {
            for (q in corpus.openQuestions) {
                if (q.isAnswered) continue
                val hay = "${q.questionText} ${q.responsibleName.orEmpty()}".lowercase()
                val lexScore = lexicalRatio(classified.queryTokens, hay)
                val entityHit = matchesResolvedEntity(hay, q.sessionId, q.sourceTranscriptId, entityContext, classified)
                val waitingQuery = classified.originalQuestion.lowercase().let {
                    it.contains("waiting") || it.contains("unanswered") || it.contains("unresolved") || it.contains("question")
                }
                if (!entityHit && !waitingQuery && lexScore < 0.25f) continue
                val score = 0.28f + (if (waitingQuery) 0.28f else 0f) + (if (entityHit) 0.38f else 0f) + (lexScore * 0.40f)
                hits += CandidateHit(
                    channel = RetrievalChannel.STRUCTURED_QUESTIONS,
                    score = score,
                    transcriptId = q.sourceTranscriptId,
                    sessionId = q.sessionId,
                    timestampMs = q.createdAtMs,
                    category = MemoryCategory.QUESTION,
                    certaintyLevel = CertaintyLevel.EXPLICIT,
                    text = "Unanswered Question${q.responsibleName?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()}: ${q.questionText}",
                    recordType = "Open Question",
                    verificationLabel = "Unanswered",
                    explicitSpeakerLabel = q.responsibleName,
                    explicitRelativeTsMs = computeRelativeMs(q.createdAtMs, sessionsById[q.sessionId]),
                    matchesExplicitEntityConstraint = entityHit,
                    dedupeKey = "question:${q.questionId}"
                )
            }
        }

        // 8. Meeting Recall & Summaries
        if (RetrievalChannel.MEETING_SUMMARIES in classified.channels) {
            val targetMeetingSession = if (classified.latestMeetingQuery) {
                corpus.sessions
                    .filter { it.captureMode == CaptureMode.MEETING }
                    .maxByOrNull { it.updatedAtMs }
                    ?: corpus.sessions.maxByOrNull { it.updatedAtMs }
            } else {
                null
            }

            if (targetMeetingSession != null) {
                val summary = corpus.summaries.firstOrNull { it.sessionId == targetMeetingSession.sessionId }
                if (summary != null) {
                    hits += CandidateHit(
                        channel = RetrievalChannel.MEETING_SUMMARIES,
                        score = 0.92f,
                        transcriptId = targetMeetingSession.sessionId,
                        sessionId = targetMeetingSession.sessionId,
                        timestampMs = summary.periodEndMs,
                        category = MemoryCategory.MEETING_NOTE,
                        certaintyLevel = CertaintyLevel.EXPLICIT,
                        text = "${summary.title}: ${summary.markdownBody.take(700)}",
                        recordType = "Meeting Summary",
                        verificationLabel = "Summary",
                        matchesExplicitEntityConstraint = true,
                        dedupeKey = "summary:${summary.summaryId}"
                    )
                }
                val sessionTranscripts = corpus.transcripts
                    .filter { it.sessionId == targetMeetingSession.sessionId }
                    .sortedBy { it.startTimeMs }
                for ((idx, tr) in sessionTranscripts.take(5).withIndex()) {
                    hits += CandidateHit(
                        channel = RetrievalChannel.MEETING_SUMMARIES,
                        score = 0.85f - (idx * 0.03f),
                        transcriptId = tr.transcriptId,
                        sessionId = tr.sessionId,
                        timestampMs = tr.startTimeMs,
                        category = MemoryCategory.MEETING_NOTE,
                        certaintyLevel = CertaintyLevel.EXPLICIT,
                        text = tr.text,
                        recordType = "Meeting Transcript",
                        verificationLabel = "Recorded",
                        explicitSpeakerLabel = tr.speakerLabel,
                        explicitRelativeTsMs = computeRelativeMs(tr.startTimeMs, targetMeetingSession),
                        matchesExplicitEntityConstraint = true,
                        dedupeKey = "tr:${tr.transcriptId}"
                    )
                }
            } else {
                for (sum in corpus.summaries) {
                    if (!matchesTemporalWindow(sum.periodEndMs, classified, sum.periodStartMs)) continue
                    val hay = "${sum.title} ${sum.markdownBody}".lowercase()
                    val lex = lexicalRatio(classified.queryTokens, hay)
                    val entityHit = sum.sessionId != null && sum.sessionId in entityContext.linkedSessionIds ||
                        entityContext.matchedNamesLower.any { hay.contains(it) }
                    val vec = corpus.vectorScores[EmbeddingOwnerType.SUMMARY to sum.summaryId] ?: 0f
                    val isMeetingSum = sum.summaryType == SummaryType.MEETING
                    val score = 0.25f + (if (isMeetingSum) 0.14f else 0f) + (if (entityHit) 0.38f else 0f) + (lex * 0.45f) + (vec * 0.25f)
                    if (entityHit || lex >= 0.20f || (classified.temporalWindow != null && isMeetingSum)) {
                        hits += CandidateHit(
                            channel = RetrievalChannel.MEETING_SUMMARIES,
                            score = score,
                            transcriptId = sum.sessionId ?: sum.summaryId,
                            sessionId = sum.sessionId,
                            timestampMs = sum.periodEndMs,
                            category = MemoryCategory.MEETING_NOTE,
                            certaintyLevel = CertaintyLevel.EXPLICIT,
                            text = "${sum.title}: ${sum.markdownBody.take(700)}",
                            recordType = if (isMeetingSum) "Meeting Summary" else "Digest Summary",
                            verificationLabel = "Summary",
                            matchesExplicitEntityConstraint = entityHit,
                            dedupeKey = "summary:${sum.summaryId}"
                        )
                    }
                }
            }
        }

        // 9. Existing Transcript / Memory / Chunk RAG Snippets (enriched with Entity Links & Provenance)
        for (base in corpus.baseRagSnippets) {
            val tr = transcriptsById[base.transcriptId]
            val resolvedSessionId = base.sessionId ?: tr?.sessionId
            val hay = base.text.lowercase()
            val entityHit = matchesResolvedEntity(hay, resolvedSessionId, base.transcriptId, entityContext, classified)
            val numHit = classified.financialHints.any { hint ->
                hint.numberValue != null &&
                    ExecutiveQueryClassifier.matchesFinancialHint(hint, null, base.text, hint.metricHint ?: com.personalai.primary.data.db.FinancialMetricType.OTHER, base.text) >= 0.50f
            }
            val lex = lexicalRatio(classified.queryTokens, hay)
            val baseBoost = when {
                numHit -> 0.58f
                entityHit -> 0.52f
                classified.primaryIntent == ExecutiveQueryIntent.GENERAL_MEMORY -> 0.48f
                lex >= 0.25f -> 0.36f
                else -> 0.20f
            }
            val rType = base.recordType ?: when {
                base.memoryId != null -> "Vault Memory"
                base.category == MemoryCategory.TASK -> "Open Task"
                tr != null -> "Audio Transcript"
                else -> "Transcript Chunk"
            }
            hits += CandidateHit(
                channel = RetrievalChannel.TRANSCRIPT_FTS_RAG,
                score = baseBoost,
                transcriptId = base.transcriptId,
                memoryId = base.memoryId,
                sessionId = resolvedSessionId,
                timestampMs = base.timestampMs,
                category = base.category,
                certaintyLevel = base.certaintyLevel,
                text = base.text,
                recordType = rType,
                verificationLabel = base.verificationLabel,
                explicitSpeakerLabel = base.speakerLabel,
                explicitRelativeTsMs = null,
                matchesExplicitEntityConstraint = entityHit || lex >= 0.40f,
                matchesExplicitNumericConstraint = numHit,
                isGenericBaseRag = !entityHit && !numHit && lex < 0.15f,
                dedupeKey = (base.memoryId ?: base.transcriptId) + ":" + base.text.trim().lowercase().take(48)
            )
        }

        // If entity links matched transcripts not already surfaced by FTS/recents, include them!
        if (entityContext.linkedTranscriptIds.isNotEmpty() || entityContext.linkedSessionIds.isNotEmpty()) {
            val linkedTranscripts = corpus.transcripts.filter {
                it.transcriptId in entityContext.linkedTranscriptIds || it.sessionId in entityContext.linkedSessionIds
            }.take(6)
            for (tr in linkedTranscripts) {
                val hay = tr.text.lowercase()
                val lex = lexicalRatio(classified.queryTokens, hay)
                val vec = corpus.vectorScores[EmbeddingOwnerType.TRANSCRIPT to tr.transcriptId] ?: 0f
                val entityHit = matchesResolvedEntity(hay, tr.sessionId, tr.transcriptId, entityContext, classified)
                val score = 0.44f + (if (entityHit) 0.16f else 0f) + (lex * 0.25f) + (vec * 0.15f)
                hits += CandidateHit(
                    channel = RetrievalChannel.ENTITY_GRAPH,
                    score = score,
                    transcriptId = tr.transcriptId,
                    sessionId = tr.sessionId,
                    timestampMs = tr.startTimeMs,
                    certaintyLevel = CertaintyLevel.EXPLICIT,
                    text = tr.text,
                    recordType = "Audio Transcript",
                    verificationLabel = "Recorded",
                    explicitSpeakerLabel = tr.speakerLabel,
                    explicitRelativeTsMs = computeRelativeMs(tr.startTimeMs, sessionsById[tr.sessionId]),
                    matchesExplicitEntityConstraint = true,
                    dedupeKey = "tr:${tr.transcriptId}"
                )
            }
        }

        // 10. Strict Grounding / Zero-Hallucination Constraint Filter
        val hasExplicitNumericConstraint = classified.financialHints.any { it.numberValue != null }
        val hasExplicitEntityConstraint = classified.entityNameHints.isNotEmpty() && !classified.isBroadStructuredListing

        val filteredHits = when {
            hasExplicitNumericConstraint -> hits.filter { it.matchesExplicitNumericConstraint }
            hasExplicitEntityConstraint -> {
                val entityMatched = hits.filter { it.matchesExplicitEntityConstraint }
                if (entityMatched.isNotEmpty()) {
                    entityMatched
                } else {
                    // Check if any token of the hinted entity appears in any hit verbatim
                    val hintedLowers = classified.entityNameHints.map { it.lowercase() }
                    hits.filter { h ->
                        val tLower = h.text.lowercase()
                        hintedLowers.any { hint -> tLower.contains(hint) }
                    }
                }
            }
            else -> hits
        }

        if (filteredHits.isEmpty()) {
            return HybridRetrievalResult(
                classified = classified,
                sources = emptyList(),
                channelsWithHits = emptyList(),
                resolvedEntityNames = (entityContext.matchedPeople.map { it.canonicalName } +
                    entityContext.matchedCompanies.map { it.canonicalName }).distinct()
            )
        }

        val deduped = filteredHits
            .sortedByDescending { it.score }
            .distinctBy { it.dedupeKey }
            .take(maxSources)

        val timeFmt = SimpleDateFormat("MMM dd, HH:mm", Locale.US)
        val snippets = deduped.mapIndexed { idx, hit ->
            val tr = transcriptsById[hit.transcriptId]
            val resolvedSessionId = hit.sessionId ?: tr?.sessionId
            val session = resolvedSessionId?.let { sessionsById[it] }
            val turns = turnsByTranscriptId[hit.transcriptId].orEmpty()
            val turn = turns.firstOrNull()
            val trEvidence = evidenceByTranscriptId[hit.transcriptId]?.firstOrNull()

            val speakerLabel = hit.explicitSpeakerLabel?.takeIf { it.isNotBlank() }
                ?: turn?.matchedDisplayName?.takeIf { it.isNotBlank() }
                ?: trEvidence?.speakerLabel?.takeIf { it.isNotBlank() }
                ?: tr?.speakerLabel?.takeIf { it.isNotBlank() }

            val sourceLabel = session?.title?.takeIf { it.isNotBlank() }
                ?: session?.captureMode?.displayName
                ?: if (resolvedSessionId == "manual_notes") "Manual Note" else null

            val relMs = hit.explicitRelativeTsMs
                ?: turn?.relativeStartMs?.takeIf { it >= 0L }
                ?: trEvidence?.let { computeRelativeMs(it.timestampStartMs, session) }
                ?: computeRelativeMs(hit.timestampMs, session)

            GroundedSourceSnippet(
                citationTag = "S${idx + 1}",
                transcriptId = hit.transcriptId,
                memoryId = hit.memoryId,
                timestampMs = hit.timestampMs,
                formattedTime = synchronized(timeFmt) { timeFmt.format(Date(hit.timestampMs)) },
                category = hit.category,
                certaintyLevel = hit.certaintyLevel,
                text = hit.text,
                sessionId = resolvedSessionId,
                sourceLabel = sourceLabel,
                sourceCaptureMode = session?.captureMode?.name,
                speakerLabel = speakerLabel,
                relativeTimestampLabel = relMs?.let(::formatRelativeMmSs),
                recordType = hit.recordType,
                verificationLabel = hit.verificationLabel
            )
        }

        return HybridRetrievalResult(
            classified = classified,
            sources = snippets,
            channelsWithHits = deduped.map { it.channel }.distinct(),
            resolvedEntityNames = (entityContext.matchedPeople.map { it.canonicalName } +
                entityContext.matchedCompanies.map { it.canonicalName }).distinct()
        )
    }

    private fun resolveEntities(
        classified: ClassifiedExecutiveQuery,
        corpus: ExecutiveRetrievalCorpus
    ): ResolvedEntityContext {
        val hintLowerSet = classified.entityNameHints.map { it.lowercase() }.toSet()
        val tokenSet = classified.queryTokens.toSet()

        val aliasesByPersonId = corpus.aliases
            .filter { it.entityType == EntityKind.PERSON }
            .groupBy { it.entityId }
            .mapValues { (_, list) -> list.map { it.normalizedAlias }.toSet() }
        val aliasesByCompanyId = corpus.aliases
            .filter { it.entityType == EntityKind.COMPANY }
            .groupBy { it.entityId }
            .mapValues { (_, list) -> list.map { it.normalizedAlias }.toSet() }

        val matchedPeople = corpus.people.filter { person ->
            val pNorm = person.normalizedName
            val pFirst = pNorm.split(" ").firstOrNull().orEmpty()
            val pAliases = aliasesByPersonId[person.personId].orEmpty()
            val hintMatches = hintLowerSet.any { h ->
                val hNorm = EntityNormalizer.normalizePersonName(h)
                pNorm == hNorm || hNorm in pAliases || (hNorm.length >= 3 && pFirst == hNorm) ||
                    (hNorm.length >= 4 && pNorm.contains(hNorm))
            }
            val tokenMatches = tokenSet.any { t ->
                t.length >= 3 && (t == pFirst || t == pNorm || t in pAliases)
            }
            hintMatches || tokenMatches
        }

        val matchedCompanies = corpus.companies.filter { company ->
            val cNorm = company.normalizedName
            val cFirst = cNorm.split(" ").firstOrNull().orEmpty()
            val cAliases = aliasesByCompanyId[company.companyId].orEmpty()
            val hintMatches = hintLowerSet.any { h ->
                val hNorm = EntityNormalizer.normalizeCompanyName(h)
                cNorm == hNorm || hNorm in cAliases || (hNorm.length >= 3 && cFirst == hNorm) ||
                    (hNorm.length >= 4 && cNorm.contains(hNorm))
            }
            val tokenMatches = tokenSet.any { t ->
                val tNorm = EntityNormalizer.normalizeCompanyName(t)
                tNorm.length >= 3 && (tNorm == cNorm || tNorm in cAliases || tNorm == cFirst)
            }
            hintMatches || tokenMatches
        }

        val matchedPersonIds = matchedPeople.map { it.personId }.toSet()
        val matchedCompanyIds = matchedCompanies.map { it.companyId }.toSet()

        val linkedSessionIds = mutableSetOf<String>()
        val linkedTranscriptIds = mutableSetOf<String>()
        for (link in corpus.entityLinks) {
            val match = (link.entityType == EntityKind.PERSON && link.entityId in matchedPersonIds) ||
                (link.entityType == EntityKind.COMPANY && link.entityId in matchedCompanyIds)
            if (match) {
                linkedSessionIds += link.sessionId
                link.transcriptId?.let { linkedTranscriptIds += it }
            }
        }

        val matchedNamesLower = buildSet {
            matchedPeople.forEach { p ->
                add(p.canonicalName.lowercase())
                add(p.normalizedName)
                p.normalizedName.split(" ").firstOrNull()?.takeIf { it.length >= 3 }?.let(::add)
                aliasesByPersonId[p.personId].orEmpty().forEach(::add)
            }
            matchedCompanies.forEach { c ->
                add(c.canonicalName.lowercase())
                add(c.normalizedName)
                c.normalizedName.split(" ").firstOrNull()?.takeIf { it.length >= 3 }?.let(::add)
                aliasesByCompanyId[c.companyId].orEmpty().forEach(::add)
            }
        }

        return ResolvedEntityContext(
            matchedPeople = matchedPeople,
            matchedCompanies = matchedCompanies,
            matchedNamesLower = matchedNamesLower,
            aliasNormsByPersonId = aliasesByPersonId,
            aliasNormsByCompanyId = aliasesByCompanyId,
            linkedSessionIds = linkedSessionIds,
            linkedTranscriptIds = linkedTranscriptIds
        )
    }

    private fun matchesResolvedEntity(
        haystackLower: String,
        sessionId: String?,
        transcriptId: String?,
        ctx: ResolvedEntityContext,
        classified: ClassifiedExecutiveQuery
    ): Boolean {
        if (ctx.matchedNamesLower.any { name -> haystackLower.contains(name) }) return true
        if (transcriptId != null && transcriptId in ctx.linkedTranscriptIds) {
            // Confirm text also overlaps query or resolved entity matches
            if (classified.entityNameHints.isNotEmpty() || classified.primaryIntent == ExecutiveQueryIntent.PERSON_RELATIONSHIP) {
                return true
            }
        }
        val hintMatches = classified.entityNameHints.any { hint ->
            val clean = hint.trim().lowercase()
            clean.length >= 3 && haystackLower.contains(clean)
        }
        return hintMatches
    }

    private fun matchesTemporalWindow(
        primaryTsMs: Long,
        classified: ClassifiedExecutiveQuery,
        secondaryTsMs: Long? = null
    ): Boolean {
        val win = classified.temporalWindow ?: return true
        if (primaryTsMs in win.startMs..win.endMs) return true
        if (secondaryTsMs != null && secondaryTsMs in win.startMs..win.endMs) return true
        return false
    }

    private fun lexicalRatio(tokens: List<String>, haystackLower: String): Float {
        if (tokens.isEmpty()) return 0f
        val hits = tokens.count { tok -> haystackLower.contains(tok) }
        return hits.toFloat() / tokens.size.toFloat()
    }

    private fun tokenizeWords(text: String): List<String> =
        text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.distinct()

    private fun computeRelativeMs(
        targetMs: Long,
        session: ConversationSessionEntity?
    ): Long? {
        if (session == null || session.sessionId == "manual_notes") return null
        val diff = targetMs - session.createdAtMs
        return if (diff in 0L..43_200_000L) diff else null
    }

    internal fun formatRelativeMmSs(relativeMs: Long): String {
        val totalSec = (relativeMs / 1_000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }

    private fun certaintyFromVerification(status: VerificationStatus, confidence: Float): CertaintyLevel =
        when (status) {
            VerificationStatus.USER_VERIFIED -> CertaintyLevel.EXPLICIT
            VerificationStatus.UNVERIFIED -> CertaintyLevel.UNCERTAIN
            else -> if (confidence >= 0.78f) CertaintyLevel.INFERRED_MEDIUM else CertaintyLevel.UNCERTAIN
        }

    private fun verificationDisplay(status: VerificationStatus): String = when (status) {
        VerificationStatus.USER_VERIFIED -> "Verified"
        VerificationStatus.EXTRACTED -> "Extracted"
        VerificationStatus.UNVERIFIED -> "Unverified"
        VerificationStatus.REJECTED -> "Rejected"
    }

    private fun statementKindDisplay(kind: StatementKind): String = when (kind) {
        StatementKind.TENTATIVE -> "Tentative"
        StatementKind.CLAIMED -> "Claimed"
        StatementKind.CONFIRMED -> "Confirmed"
        StatementKind.HISTORICAL -> "Historical"
    }
}
