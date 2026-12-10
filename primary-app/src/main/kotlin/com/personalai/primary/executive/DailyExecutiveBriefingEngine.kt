package com.personalai.primary.executive

import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.CompanyEntity
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.EvidenceReferenceEntity
import com.personalai.primary.data.db.FinancialRecordEntity
import com.personalai.primary.data.db.OpenQuestionEntity
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.RelationshipEntity
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.RiskSeverity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DailyBriefingPriority(
    val title: String,
    val detail: String,
    val categoryLabel: String,
    val sessionId: String?,
    val isUrgent: Boolean
)

data class DailyExecutiveBriefingReport(
    val generatedAtMs: Long,
    val dateLabel: String,
    val topPriorities: List<DailyBriefingPriority> = emptyList(),
    val pendingCommitments: List<EnrichedCommitmentItem> = emptyList(),
    val upcomingDeadlines: List<EnrichedCommitmentItem> = emptyList(),
    val overdueItems: List<EnrichedCommitmentItem> = emptyList(),
    val unresolvedDecisions: List<EnrichedDecisionItem> = emptyList(),
    val peopleRequiringFollowUp: List<ContactFollowUpItem> = emptyList(),
    val newOpportunities: List<InvestmentDealCluster> = emptyList(),
    val emergingRisks: List<EnrichedRiskItem> = emptyList(),
    val recurringBlockers: List<RecurringBlockerCluster> = emptyList(),
    val recentMeetings: List<ConversationSessionEntity> = emptyList(),
    val markdownBody: String = ""
) {
    val hasAnyEvidence: Boolean
        get() = topPriorities.isNotEmpty() ||
            pendingCommitments.isNotEmpty() ||
            upcomingDeadlines.isNotEmpty() ||
            overdueItems.isNotEmpty() ||
            unresolvedDecisions.isNotEmpty() ||
            peopleRequiringFollowUp.isNotEmpty() ||
            newOpportunities.isNotEmpty() ||
            emergingRisks.isNotEmpty() ||
            recentMeetings.isNotEmpty()
}

/**
 * Pure JVM Daily Executive Briefing builder (Module G).
 * Synthesizes an evidence-backed report across stored executive tables without ever
 * inventing urgency, deadlines, people, or confirmed commitments.
 */
object DailyExecutiveBriefingEngine {

    private const val SEVEN_DAYS_MS = 7L * 86_400_000L
    private const val FORTY_EIGHT_HOURS_MS = 48L * 3_600_000L

    fun generateReport(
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
        evidenceReferences: List<EvidenceReferenceEntity> = emptyList()
    ): DailyExecutiveBriefingReport {
        val snapshot = ExecutiveIntelligenceEngine.buildSnapshot(
            nowMs = nowMs,
            commitments = commitments,
            decisions = decisions,
            opportunities = opportunities,
            risks = risks,
            financials = financials,
            openQuestions = openQuestions,
            people = people,
            companies = companies,
            relationships = relationships,
            sessions = sessions,
            evidenceReferences = evidenceReferences
        )

        val dateFmt = SimpleDateFormat("EEEE, MMM dd, yyyy", Locale.US)
        val dueFmt = SimpleDateFormat("MMM dd, HH:mm", Locale.US)
        val dateLabel = synchronized(dateFmt) { dateFmt.format(Date(nowMs)) }

        val activeCommitments = snapshot.commitmentTracker.items.filter {
            it.entity.status != CommitmentStatus.COMPLETED && it.entity.status != CommitmentStatus.CANCELLED
        }
        val overdueItems = activeCommitments.filter { it.isOverdue }
        val pendingNotOverdue = activeCommitments.filter { !it.isOverdue }
        val upcomingDeadlines = pendingNotOverdue.filter { item ->
            val due = item.entity.dueAtMs
            due != null && due in nowMs..(nowMs + SEVEN_DAYS_MS)
        }.sortedBy { it.entity.dueAtMs }

        val unresolvedDecisions = snapshot.decisionRegistry.items.filter {
            it.isUnresolved && it.entity.attributionType == DecisionAttributionType.DECISION ||
                it.entity.status == DecisionStatus.PROPOSED ||
                it.entity.status == DecisionStatus.DEFERRED
        }.distinctBy { it.entity.decisionId }

        val activeOpps = snapshot.investmentIntelligence.deals.filter {
            it.opportunity.stage != OpportunityStage.PASSED
        }
        val emergingRisks = snapshot.businessIntelligence.activeRisks
        val followUps = snapshot.relationshipPulse.contactsNeedingFollowUp
        val recentMeetings = sessions
            .filter { it.captureMode == CaptureMode.MEETING && it.updatedAtMs >= (nowMs - FORTY_EIGHT_HOURS_MS) }
            .sortedByDescending { it.updatedAtMs }

        val priorities = buildList {
            overdueItems.take(3).forEach { c ->
                val dueStr = c.entity.dueLabel ?: c.entity.dueAtMs?.let { synchronized(dueFmt) { dueFmt.format(Date(it)) } }
                add(
                    DailyBriefingPriority(
                        title = c.entity.actionText,
                        detail = listOfNotNull(
                            "Overdue commitment",
                            dueStr?.let { "Due: $it" },
                            c.sourceTitle
                        ).joinToString(" • "),
                        categoryLabel = "Overdue",
                        sessionId = c.entity.sessionId,
                        isUrgent = true
                    )
                )
            }
            upcomingDeadlines.filter { (it.entity.dueAtMs ?: Long.MAX_VALUE) <= nowMs + 86_400_000L }
                .take(2)
                .forEach { c ->
                    val dueStr = c.entity.dueLabel ?: c.entity.dueAtMs?.let { synchronized(dueFmt) { dueFmt.format(Date(it)) } }
                    add(
                        DailyBriefingPriority(
                            title = c.entity.actionText,
                            detail = listOfNotNull("Due within 24h", dueStr, c.sourceTitle).joinToString(" • "),
                            categoryLabel = "Due Soon",
                            sessionId = c.entity.sessionId,
                            isUrgent = true
                        )
                    )
                }
            emergingRisks.filter { it.entity.severity in setOf(RiskSeverity.CRITICAL, RiskSeverity.HIGH) }
                .take(2)
                .forEach { r ->
                    add(
                        DailyBriefingPriority(
                            title = r.entity.description,
                            detail = "${r.entity.severity.name} severity risk • ${r.sourceTitle}",
                            categoryLabel = "Risk",
                            sessionId = r.entity.sessionId,
                            isUrgent = r.entity.severity == RiskSeverity.CRITICAL
                        )
                    )
                }
            unresolvedDecisions.filter { it.entity.status == DecisionStatus.DEFERRED }
                .take(2)
                .forEach { d ->
                    add(
                        DailyBriefingPriority(
                            title = d.entity.title,
                            detail = "Deferred decision • ${d.sourceTitle}",
                            categoryLabel = "Decision",
                            sessionId = d.entity.sessionId,
                            isUrgent = false
                        )
                    )
                }
            // If nothing carried an explicit due date/severity, surface latest undated pending commitments neutrally
            if (isEmpty()) {
                pendingNotOverdue.take(3).forEach { c ->
                    add(
                        DailyBriefingPriority(
                            title = c.entity.actionText,
                            detail = "Pending commitment (no deadline specified) • ${c.sourceTitle}",
                            categoryLabel = "Pending",
                            sessionId = c.entity.sessionId,
                            isUrgent = false
                        )
                    )
                }
            }
        }.distinctBy { it.title.lowercase() }.take(6)

        val md = buildString {
            appendLine("# Daily Executive Briefing — $dateLabel")
            appendLine()
            if (!hasRecordsForMarkdown(
                    priorities, pendingNotOverdue, upcomingDeadlines, overdueItems,
                    unresolvedDecisions, followUps, activeOpps, emergingRisks
                )
            ) {
                appendLine("No structured commitments, decisions, opportunities, or risks found yet.")
                appendLine("Record a conversation or run Historical Backfill to populate evidence-backed intelligence.")
            } else {
                appendSection("Top Priorities", priorities.map { "- [${it.categoryLabel}] ${it.title} *(${it.detail})*" })
                appendSection("Overdue Commitments", overdueItems.map { c ->
                    "- ${c.entity.ownerName}${c.entity.recipientName?.let { " -> $it" }.orEmpty()}: ${c.entity.actionText} *(${c.sourceTitle})*"
                })
                appendSection("Upcoming Deadlines (Next 7 Days)", upcomingDeadlines.map { c ->
                    val d = c.entity.dueLabel ?: c.entity.dueAtMs?.let { synchronized(dueFmt) { dueFmt.format(Date(it)) } }.orEmpty()
                    "- $d: ${c.entity.actionText} *(${c.sourceTitle})*"
                })
                appendSection("Pending Commitments", pendingNotOverdue.take(8).map { c ->
                    "- ${c.entity.ownerName}${c.entity.recipientName?.let { " -> $it" }.orEmpty()}: ${c.entity.actionText} *(${c.sourceTitle})*"
                })
                appendSection("Unresolved Decisions", unresolvedDecisions.take(6).map { d ->
                    "- [${d.entity.status.name}] ${d.entity.title} *(${d.sourceTitle})*"
                })
                appendSection("People Requiring Follow-Up", followUps.take(6).map { f ->
                    "- ${f.person.canonicalName}: ${f.pendingCommitmentsCount} open commitment(s), ${f.openQuestionsCount} open question(s)"
                })
                appendSection("New & Active Opportunities", activeOpps.take(6).map { deal ->
                    val tag = if (deal.isExploratoryNotConfirmed) "Exploratory" else deal.opportunity.stage.name
                    "- [$tag] ${deal.opportunity.title}${deal.opportunity.potentialValueText?.let { " ($it)" }.orEmpty()}"
                })
                appendSection("Emerging Risks", emergingRisks.take(6).map { r ->
                    "- [${r.entity.severity.name}] ${r.entity.description} *(${r.sourceTitle})*"
                })
            }
        }.trim()

        return DailyExecutiveBriefingReport(
            generatedAtMs = nowMs,
            dateLabel = dateLabel,
            topPriorities = priorities,
            pendingCommitments = pendingNotOverdue,
            upcomingDeadlines = upcomingDeadlines,
            overdueItems = overdueItems,
            unresolvedDecisions = unresolvedDecisions,
            peopleRequiringFollowUp = followUps,
            newOpportunities = activeOpps,
            emergingRisks = emergingRisks,
            recurringBlockers = snapshot.businessIntelligence.recurringBlockers,
            recentMeetings = recentMeetings,
            markdownBody = md
        )
    }

    private fun StringBuilder.appendSection(title: String, lines: List<String>) {
        if (lines.isEmpty()) return
        appendLine("## $title")
        lines.forEach { appendLine(it) }
        appendLine()
    }

    private fun hasRecordsForMarkdown(
        p: List<DailyBriefingPriority>,
        pend: List<EnrichedCommitmentItem>,
        up: List<EnrichedCommitmentItem>,
        over: List<EnrichedCommitmentItem>,
        dec: List<EnrichedDecisionItem>,
        fol: List<ContactFollowUpItem>,
        opp: List<InvestmentDealCluster>,
        risk: List<EnrichedRiskItem>
    ): Boolean = p.isNotEmpty() || pend.isNotEmpty() || up.isNotEmpty() || over.isNotEmpty() ||
        dec.isNotEmpty() || fol.isNotEmpty() || opp.isNotEmpty() || risk.isNotEmpty()
}
