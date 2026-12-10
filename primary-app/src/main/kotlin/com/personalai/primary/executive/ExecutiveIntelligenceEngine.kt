package com.personalai.primary.executive

import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.CompanyEntity
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.EvidenceOwnerType
import com.personalai.primary.data.db.EvidenceReferenceEntity
import com.personalai.primary.data.db.FinancialRecordEntity
import com.personalai.primary.data.db.OpenQuestionEntity
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.OpportunityType
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.RelationshipEntity
import com.personalai.primary.data.db.RelationshipType
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.RiskSeverity
import com.personalai.primary.data.db.StatementKind
import com.personalai.primary.data.db.VerificationStatus

data class EnrichedCommitmentItem(
    val entity: CommitmentEntity,
    val isOverdue: Boolean,
    val sourceTitle: String,
    val evidenceQuote: String?,
    val speakerLabel: String?
)

data class CommitmentTrackerSnapshot(
    val items: List<EnrichedCommitmentItem> = emptyList(),
    val pendingCount: Int = 0,
    val overdueCount: Int = 0,
    val completedCount: Int = 0,
    val principalPendingCount: Int = 0,
    val waitingOnOthersCount: Int = 0
)

data class EnrichedDecisionItem(
    val entity: DecisionEntity,
    val sourceTitle: String,
    val evidenceQuote: String?,
    val speakerLabel: String?,
    val isUnresolved: Boolean,
    val isConfirmedDecision: Boolean
)

data class DecisionRegistrySnapshot(
    val items: List<EnrichedDecisionItem> = emptyList(),
    val decidedCount: Int = 0,
    val deferredOrProposedCount: Int = 0,
    val ideasAndSuggestionsCount: Int = 0
)

data class EnrichedFinancialItem(
    val entity: FinancialRecordEntity,
    val sourceTitle: String,
    val evidenceQuote: String?,
    val speakerLabel: String?
)

data class EnrichedRiskItem(
    val entity: RiskEntity,
    val sourceTitle: String,
    val evidenceQuote: String?,
    val speakerLabel: String?
)

data class InvestmentDealCluster(
    val opportunity: OpportunityEntity,
    val matchedCompany: CompanyEntity?,
    val founderNames: List<String>,
    val linkedFinancials: List<EnrichedFinancialItem>,
    val linkedRisks: List<EnrichedRiskItem>,
    val sourceTitle: String,
    val evidenceQuote: String?,
    val isExploratoryNotConfirmed: Boolean
)

data class InvestmentIntelligenceSnapshot(
    val deals: List<InvestmentDealCluster> = emptyList(),
    val standaloneFinancials: List<EnrichedFinancialItem> = emptyList(),
    val activeInvestmentDealsCount: Int = 0,
    val dueDiligenceCount: Int = 0,
    val exploratoryCount: Int = 0,
    val standaloneFinancialClaimsCount: Int = 0
)

data class RecurringBlockerCluster(
    val clusterKey: String,
    val topicLabel: String,
    val sessionCount: Int,
    val totalMentions: Int,
    val highestSeverity: RiskSeverity,
    val relatedEntityName: String?,
    val sampleRisks: List<EnrichedRiskItem>
)

data class EnrichedQuestionItem(
    val entity: OpenQuestionEntity,
    val sourceTitle: String,
    val evidenceQuote: String?
)

data class BusinessIntelligenceSnapshot(
    val recurringBlockers: List<RecurringBlockerCluster> = emptyList(),
    val activeRisks: List<EnrichedRiskItem> = emptyList(),
    val unansweredQuestions: List<EnrichedQuestionItem> = emptyList(),
    val answeredQuestionsCount: Int = 0,
    val strategicPriorities: List<EnrichedDecisionItem> = emptyList(),
    val businessOpportunities: List<InvestmentDealCluster> = emptyList()
)

data class ContactFollowUpItem(
    val person: PersonEntity,
    val pendingCommitmentsCount: Int,
    val overdueCommitmentsCount: Int,
    val openQuestionsCount: Int,
    val topPendingAction: String?
)

data class RelationshipFollowUpPulse(
    val contactsNeedingFollowUp: List<ContactFollowUpItem> = emptyList()
)

data class ExecutiveIntelligenceSnapshot(
    val commitmentTracker: CommitmentTrackerSnapshot = CommitmentTrackerSnapshot(),
    val decisionRegistry: DecisionRegistrySnapshot = DecisionRegistrySnapshot(),
    val investmentIntelligence: InvestmentIntelligenceSnapshot = InvestmentIntelligenceSnapshot(),
    val businessIntelligence: BusinessIntelligenceSnapshot = BusinessIntelligenceSnapshot(),
    val relationshipPulse: RelationshipFollowUpPulse = RelationshipFollowUpPulse()
)

/**
 * Pure JVM aggregator computing Executive Intelligence Modules (Commitment Tracker,
 * Decision Registry, Investment & Opportunity Pipeline, Business Intelligence,
 * and Relationship Follow-Ups) from stored database records with strict provenance
 * and zero invented deadlines, urgency, or confirmed investments.
 */
object ExecutiveIntelligenceEngine {

    private val RECURRING_STOPWORDS = setOf(
        "the", "and", "for", "with", "that", "this", "from", "into", "about", "there",
        "have", "has", "been", "being", "their", "issue", "problem", "risk", "concern",
        "delay", "delays", "very", "high", "low", "team", "work", "still", "more", "some"
    )

    fun buildSnapshot(
        nowMs: Long,
        commitments: List<CommitmentEntity> = emptyList(),
        decisions: List<DecisionEntity> = emptyList(),
        opportunities: List<OpportunityEntity> = emptyList(),
        risks: List<RiskEntity> = emptyList(),
        financials: List<FinancialRecordEntity> = emptyList(),
        openQuestions: List<OpenQuestionEntity> = emptyList(),
        people: List<PersonEntity> = emptyList(),
        companies: List<CompanyEntity> = emptyList(),
        relationships: List<RelationshipEntity> = emptyList(),
        sessions: List<ConversationSessionEntity> = emptyList(),
        evidenceReferences: List<EvidenceReferenceEntity> = emptyList(),
        searchQuery: String = ""
    ): ExecutiveIntelligenceSnapshot {
        val sessionsById = sessions.associateBy { it.sessionId }
        val evidenceByOwner = evidenceReferences.groupBy { it.ownerType to it.ownerId }
        val q = searchQuery.trim().lowercase()

        fun resolveSessionTitle(sessionId: String): String {
            val s = sessionsById[sessionId] ?: return if (sessionId == "manual_notes" || sessionId.startsWith("manual_")) "Manual Entry" else "Conversation"
            return s.title.takeIf { it.isNotBlank() } ?: s.captureMode.displayName
        }

        // 1. Commitments
        val enrichedCommitments = commitments
            .filter { c ->
                q.isEmpty() || "${c.ownerName} ${c.recipientName.orEmpty()} ${c.actionText} ${c.dueLabel.orEmpty()}"
                    .lowercase().contains(q)
            }
            .map { c ->
                val isOverdue = c.status == CommitmentStatus.OVERDUE ||
                    (c.status == CommitmentStatus.PENDING && c.dueAtMs != null && c.dueAtMs < nowMs)
                val ev = evidenceByOwner[EvidenceOwnerType.COMMITMENT to c.commitmentId]?.firstOrNull()
                EnrichedCommitmentItem(
                    entity = c,
                    isOverdue = isOverdue,
                    sourceTitle = resolveSessionTitle(c.sessionId),
                    evidenceQuote = ev?.quoteText?.takeIf { it.isNotBlank() },
                    speakerLabel = ev?.speakerLabel?.takeIf { it.isNotBlank() }
                )
            }
            .sortedWith(
                compareBy<EnrichedCommitmentItem>(
                    { item ->
                        when {
                            item.isOverdue -> 0
                            item.entity.status == CommitmentStatus.PENDING && item.entity.dueAtMs != null -> 1
                            item.entity.status == CommitmentStatus.PENDING -> 2
                            item.entity.status == CommitmentStatus.COMPLETED -> 3
                            else -> 4
                        }
                    },
                    { item -> item.entity.dueAtMs ?: Long.MAX_VALUE },
                    { item -> -item.entity.createdAtMs }
                )
            )

        val pendingItems = enrichedCommitments.filter { it.entity.status == CommitmentStatus.PENDING || it.isOverdue }
        val commitmentSnapshot = CommitmentTrackerSnapshot(
            items = enrichedCommitments,
            pendingCount = pendingItems.count { !it.isOverdue },
            overdueCount = enrichedCommitments.count { it.isOverdue && it.entity.status != CommitmentStatus.COMPLETED && it.entity.status != CommitmentStatus.CANCELLED },
            completedCount = enrichedCommitments.count { it.entity.status == CommitmentStatus.COMPLETED },
            principalPendingCount = pendingItems.count { it.entity.ownerRole == CommitmentOwnerRole.PRINCIPAL },
            waitingOnOthersCount = pendingItems.count { it.entity.ownerRole == CommitmentOwnerRole.OTHER }
        )

        // 2. Decisions
        val enrichedDecisions = decisions
            .filter { d ->
                q.isEmpty() || "${d.title} ${d.description} ${d.ownerName.orEmpty()} ${d.participantsCsv} ${d.supportingContext}"
                    .lowercase().contains(q)
            }
            .map { d ->
                val ev = evidenceByOwner[EvidenceOwnerType.DECISION to d.decisionId]?.firstOrNull()
                val isUnresolved = d.status in setOf(DecisionStatus.PROPOSED, DecisionStatus.DEFERRED, DecisionStatus.REVISITED)
                val isConfirmed = d.attributionType == DecisionAttributionType.DECISION && d.status == DecisionStatus.DECIDED
                EnrichedDecisionItem(
                    entity = d,
                    sourceTitle = resolveSessionTitle(d.sessionId),
                    evidenceQuote = ev?.quoteText?.takeIf { it.isNotBlank() },
                    speakerLabel = ev?.speakerLabel?.takeIf { it.isNotBlank() },
                    isUnresolved = isUnresolved,
                    isConfirmedDecision = isConfirmed
                )
            }
            .sortedByDescending { it.entity.decidedAtMs }

        val decisionSnapshot = DecisionRegistrySnapshot(
            items = enrichedDecisions,
            decidedCount = enrichedDecisions.count { it.isConfirmedDecision },
            deferredOrProposedCount = enrichedDecisions.count { it.isUnresolved },
            ideasAndSuggestionsCount = enrichedDecisions.count { it.entity.attributionType != DecisionAttributionType.DECISION }
        )

        // 3. Financials & Risks enrichment
        val enrichedFinancials = financials
            .filter { f ->
                q.isEmpty() || "${f.metricType.name} ${f.rawAmountText} ${f.relatedEntityName.orEmpty()} ${f.originalStatement}"
                    .lowercase().contains(q)
            }
            .map { f ->
                val ev = evidenceByOwner[EvidenceOwnerType.FINANCIAL to f.financialId]?.firstOrNull()
                EnrichedFinancialItem(
                    entity = f,
                    sourceTitle = resolveSessionTitle(f.sessionId),
                    evidenceQuote = ev?.quoteText?.takeIf { it.isNotBlank() },
                    speakerLabel = ev?.speakerLabel?.takeIf { it.isNotBlank() }
                )
            }
            .sortedByDescending { it.entity.updatedAtMs }

        val enrichedRisks = risks
            .filter { r ->
                q.isEmpty() || "${r.description} ${r.relatedEntityName.orEmpty()} ${r.severity.name}"
                    .lowercase().contains(q)
            }
            .map { r ->
                val ev = evidenceByOwner[EvidenceOwnerType.RISK to r.riskId]?.firstOrNull()
                EnrichedRiskItem(
                    entity = r,
                    sourceTitle = resolveSessionTitle(r.sessionId),
                    evidenceQuote = ev?.quoteText?.takeIf { it.isNotBlank() },
                    speakerLabel = ev?.speakerLabel?.takeIf { it.isNotBlank() }
                )
            }
            .sortedWith(
                compareBy<EnrichedRiskItem>(
                    { -severityRank(it.entity.severity) },
                    { -it.entity.updatedAtMs }
                )
            )

        // 4. Investment & Business Opportunity Clusters
        val companiesByNorm = companies.associateBy { it.normalizedName }
        val peopleById = people.associateBy { it.personId }
        val attachedFinancialIds = mutableSetOf<String>()

        val allDealClusters = opportunities
            .filter { opp ->
                q.isEmpty() || "${opp.title} ${opp.description} ${opp.relatedEntityName.orEmpty()} ${opp.potentialValueText.orEmpty()} ${opp.nextStep.orEmpty()}"
                    .lowercase().contains(q)
            }
            .map { opp ->
                val entityNorm = opp.relatedEntityName?.takeIf { it.isNotBlank() }?.let(EntityNormalizer::normalizeCompanyName)
                val matchedCompany = entityNorm?.let { companiesByNorm[it] } ?: companies.firstOrNull { comp ->
                    opp.title.lowercase().contains(comp.normalizedName) ||
                        opp.description.lowercase().contains(comp.normalizedName)
                }

                val founderNames = buildSet {
                    if (matchedCompany != null) {
                        relationships.filter { rel ->
                            rel.toEntityId == matchedCompany.companyId &&
                                rel.relationshipType in setOf(RelationshipType.FOUNDER_OF, RelationshipType.CO_FOUNDER, RelationshipType.WORKS_AT)
                        }.forEach { rel ->
                            val personName = peopleById[rel.fromEntityId]?.canonicalName ?: rel.fromEntityName
                            if (personName.isNotBlank()) add(personName)
                        }
                        people.filter { it.primaryCompanyId == matchedCompany.companyId }.forEach { add(it.canonicalName) }
                    }
                }.toList()

                val matchTerms = buildSet {
                    opp.relatedEntityName?.takeIf { it.isNotBlank() }?.let { add(EntityNormalizer.normalizeCompanyName(it)) }
                    matchedCompany?.normalizedName?.let { add(it) }
                }.filter { it.length >= 2 }

                val linkedFins = enrichedFinancials.filter { fin ->
                    val finEnt = fin.entity.relatedEntityName?.takeIf { it.isNotBlank() }?.let(EntityNormalizer::normalizeCompanyName)
                    val matchesEntity = matchTerms.any { term ->
                        finEnt == term || fin.entity.originalStatement.lowercase().contains(term)
                    }
                    val sameSessionAndMatched = opp.sessionId == fin.entity.sessionId &&
                        matchTerms.isEmpty() && opp.opportunityType == OpportunityType.INVESTMENT
                    matchesEntity || sameSessionAndMatched
                }
                linkedFins.forEach { attachedFinancialIds += it.entity.financialId }

                val linkedRisks = enrichedRisks.filter { risk ->
                    val rEnt = risk.entity.relatedEntityName?.takeIf { it.isNotBlank() }?.let(EntityNormalizer::normalizeCompanyName)
                    matchTerms.any { term ->
                        rEnt == term || risk.entity.description.lowercase().contains(term)
                    } || (risk.entity.sessionId == opp.sessionId && matchTerms.isNotEmpty())
                }

                val ev = evidenceByOwner[EvidenceOwnerType.OPPORTUNITY to opp.opportunityId]?.firstOrNull()
                val isExploratory = !(opp.stage == OpportunityStage.COMMITTED && opp.verificationStatus == VerificationStatus.USER_VERIFIED)

                InvestmentDealCluster(
                    opportunity = opp,
                    matchedCompany = matchedCompany,
                    founderNames = founderNames,
                    linkedFinancials = linkedFins,
                    linkedRisks = linkedRisks,
                    sourceTitle = resolveSessionTitle(opp.sessionId),
                    evidenceQuote = ev?.quoteText?.takeIf { it.isNotBlank() },
                    isExploratoryNotConfirmed = isExploratory
                )
            }
            .sortedWith(
                compareBy<InvestmentDealCluster>(
                    { stageSortRank(it.opportunity.stage) },
                    { -it.opportunity.updatedAtMs }
                )
            )

        val standaloneFinancials = enrichedFinancials.filter { it.entity.financialId !in attachedFinancialIds }
        val investmentOnlyDeals = allDealClusters.filter { it.opportunity.opportunityType == OpportunityType.INVESTMENT }
        val investmentSnapshot = InvestmentIntelligenceSnapshot(
            deals = allDealClusters,
            standaloneFinancials = standaloneFinancials,
            activeInvestmentDealsCount = investmentOnlyDeals.count { it.opportunity.stage != OpportunityStage.PASSED },
            dueDiligenceCount = allDealClusters.count { it.opportunity.stage == OpportunityStage.DUE_DILIGENCE },
            exploratoryCount = allDealClusters.count { it.isExploratoryNotConfirmed && it.opportunity.stage != OpportunityStage.PASSED },
            standaloneFinancialClaimsCount = standaloneFinancials.size
        )

        // 5. Business Intelligence: Recurring Operational Blockers & Unanswered Questions
        val recurringClusters = clusterRecurringRisks(enrichedRisks)
        val allEnrichedQuestions = openQuestions
            .filter { oq ->
                q.isEmpty() || "${oq.questionText} ${oq.responsibleName.orEmpty()} ${oq.answerSummary.orEmpty()}"
                    .lowercase().contains(q)
            }
            .map { oq ->
                val ev = evidenceByOwner[EvidenceOwnerType.QUESTION to oq.questionId]?.firstOrNull()
                EnrichedQuestionItem(
                    entity = oq,
                    sourceTitle = resolveSessionTitle(oq.sessionId),
                    evidenceQuote = ev?.quoteText?.takeIf { it.isNotBlank() }
                )
            }
        val unansweredQs = allEnrichedQuestions.filter { !it.entity.isAnswered }
        val answeredQsCount = allEnrichedQuestions.count { it.entity.isAnswered }
        val strategicPriorities = enrichedDecisions.filter { it.isConfirmedDecision || it.isUnresolved }.take(8)
        val businessOpps = allDealClusters.filter { it.opportunity.opportunityType != OpportunityType.INVESTMENT }

        val businessSnapshot = BusinessIntelligenceSnapshot(
            recurringBlockers = recurringClusters,
            activeRisks = enrichedRisks,
            unansweredQuestions = unansweredQs,
            answeredQuestionsCount = answeredQsCount,
            strategicPriorities = strategicPriorities,
            businessOpportunities = businessOpps
        )

        // 6. Relationship Follow-Up Pulse (contacts with open commitments or unanswered questions)
        val followUps = people
            .filter { !it.isPrincipal }
            .mapNotNull { person ->
                val pFirst = person.normalizedName.split(" ").firstOrNull().orEmpty()
                val matchingCommitments = pendingItems.filter { item ->
                    val target = "${item.entity.ownerName} ${item.entity.recipientName.orEmpty()}".lowercase()
                    target.contains(person.normalizedName) || (pFirst.length >= 3 && target.contains(pFirst))
                }
                val matchingQs = unansweredQs.filter { qItem ->
                    val target = "${qItem.entity.responsibleName.orEmpty()} ${qItem.entity.questionText}".lowercase()
                    target.contains(person.normalizedName) || (pFirst.length >= 3 && target.contains(pFirst))
                }
                if (matchingCommitments.isEmpty() && matchingQs.isEmpty()) {
                    null
                } else {
                    ContactFollowUpItem(
                        person = person,
                        pendingCommitmentsCount = matchingCommitments.size,
                        overdueCommitmentsCount = matchingCommitments.count { it.isOverdue },
                        openQuestionsCount = matchingQs.size,
                        topPendingAction = matchingCommitments.firstOrNull()?.entity?.actionText
                            ?: matchingQs.firstOrNull()?.entity?.questionText
                    )
                }
            }
            .sortedWith(
                compareByDescending<ContactFollowUpItem> { it.overdueCommitmentsCount }
                    .thenByDescending { it.pendingCommitmentsCount + it.openQuestionsCount }
            )

        return ExecutiveIntelligenceSnapshot(
            commitmentTracker = commitmentSnapshot,
            decisionRegistry = decisionSnapshot,
            investmentIntelligence = investmentSnapshot,
            businessIntelligence = businessSnapshot,
            relationshipPulse = RelationshipFollowUpPulse(followUps)
        )
    }

    private fun clusterRecurringRisks(risks: List<EnrichedRiskItem>): List<RecurringBlockerCluster> {
        if (risks.size < 2) return emptyList()

        data class KeyedRisk(val item: EnrichedRiskItem, val tokens: Set<String>, val entityNorm: String?)

        val keyed = risks.map { r ->
            val words = r.entity.description.lowercase()
                .split(Regex("[^a-z0-9]+"))
                .filter { it.length >= 3 && it !in RECURRING_STOPWORDS }
                .toSet()
            val entNorm = r.entity.relatedEntityName?.takeIf { it.isNotBlank() }?.let(EntityNormalizer::normalizeCompanyName)
            KeyedRisk(r, words, entNorm)
        }

        val used = BooleanArray(keyed.size)
        val clusters = mutableListOf<RecurringBlockerCluster>()

        for (i in keyed.indices) {
            if (used[i]) continue
            val seed = keyed[i]
            val group = mutableListOf(seed)
            used[i] = true
            for (j in (i + 1) until keyed.size) {
                if (used[j]) continue
                val other = keyed[j]
                val sameEntity = seed.entityNorm != null && seed.entityNorm == other.entityNorm
                val overlap = seed.tokens.intersect(other.tokens).size
                val unionSize = maxOf(1, seed.tokens.union(other.tokens).size)
                val jaccard = overlap.toFloat() / unionSize.toFloat()
                if (sameEntity || overlap >= 2 || jaccard >= 0.35f) {
                    group += other
                    used[j] = true
                }
            }

            val distinctSessions = group.map { it.item.entity.sessionId }.distinct().size
            if (distinctSessions >= 2) {
                val sortedSamples = group.map { it.item }
                    .sortedWith(compareBy<EnrichedRiskItem>({ -severityRank(it.entity.severity) }, { -it.entity.updatedAtMs }))
                val topTitle = sortedSamples.first().entity.relatedEntityName?.takeIf { it.isNotBlank() }
                    ?: seed.tokens.take(3).joinToString(" ").replaceFirstChar { it.uppercase() }
                        .ifBlank { sortedSamples.first().entity.description.take(40) }
                clusters += RecurringBlockerCluster(
                    clusterKey = "blocker_${clusters.size}_${seed.tokens.take(2).joinToString("_")}",
                    topicLabel = topTitle,
                    sessionCount = distinctSessions,
                    totalMentions = group.size,
                    highestSeverity = sortedSamples.maxBy { severityRank(it.entity.severity) }.entity.severity,
                    relatedEntityName = sortedSamples.firstNotNullOfOrNull { it.entity.relatedEntityName?.takeIf { s -> s.isNotBlank() } },
                    sampleRisks = sortedSamples
                )
            }
        }

        return clusters.sortedWith(
            compareBy<RecurringBlockerCluster>({ -severityRank(it.highestSeverity) }, { -it.sessionCount })
        )
    }

    private fun severityRank(sev: RiskSeverity): Int = when (sev) {
        RiskSeverity.CRITICAL -> 4
        RiskSeverity.HIGH -> 3
        RiskSeverity.MEDIUM -> 2
        RiskSeverity.LOW -> 1
    }

    private fun stageSortRank(stage: OpportunityStage): Int = when (stage) {
        OpportunityStage.DUE_DILIGENCE -> 0
        OpportunityStage.EXPLORING -> 1
        OpportunityStage.MENTIONED -> 2
        OpportunityStage.COMMITTED -> 3
        OpportunityStage.PASSED -> 4
    }
}
