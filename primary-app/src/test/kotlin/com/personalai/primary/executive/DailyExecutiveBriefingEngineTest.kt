package com.personalai.primary.executive

import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.OpportunityType
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.RiskSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyExecutiveBriefingEngineTest {

    private val baseNowMs = 1_765_550_000_000L

    @Test
    fun `daily briefing surfaces overdue upcoming deadlines unresolved decisions follow-ups and exploratory opps without inventing urgency`() {
        val overdue = CommitmentEntity(
            commitmentId = "c_over",
            ownerRole = CommitmentOwnerRole.PRINCIPAL,
            ownerName = "Principal",
            recipientName = "Meera",
            actionText = "Send signed term sheet draft",
            dueAtMs = baseNowMs - 3_600_000L,
            status = CommitmentStatus.PENDING,
            sessionId = "s_mtg",
            sourceTranscriptId = "t1",
            confidence = 0.90f,
            createdAtMs = baseNowMs - 10_000_000L,
            updatedAtMs = baseNowMs - 10_000_000L
        )
        val upcoming = CommitmentEntity(
            commitmentId = "c_soon",
            ownerRole = CommitmentOwnerRole.PRINCIPAL,
            ownerName = "Principal",
            actionText = "Review Q4 compliance packet",
            dueAtMs = baseNowMs + 43_200_000L, // +12h
            dueLabel = "Tomorrow",
            status = CommitmentStatus.PENDING,
            sessionId = "s_mtg",
            sourceTranscriptId = "t2",
            confidence = 0.85f,
            createdAtMs = baseNowMs - 5_000_000L,
            updatedAtMs = baseNowMs - 5_000_000L
        )
        val deferred = DecisionEntity(
            decisionId = "d_def",
            title = "Delay Europe office lease",
            description = "Wait until Q2 revenue milestone",
            attributionType = DecisionAttributionType.DECISION,
            status = DecisionStatus.DEFERRED,
            sessionId = "s_mtg",
            sourceTranscriptId = "t3",
            decidedAtMs = baseNowMs - 8_000_000L,
            confidence = 0.88f,
            createdAtMs = baseNowMs - 8_000_000L,
            updatedAtMs = baseNowMs - 8_000_000L
        )
        val opp = OpportunityEntity(
            opportunityId = "o1",
            title = "SolarGrid Pre-Series A",
            description = "Exploring industrial battery partnership",
            opportunityType = OpportunityType.INVESTMENT,
            potentialValueText = "₹10 crore",
            stage = OpportunityStage.EXPLORING,
            sessionId = "s_mtg",
            sourceTranscriptId = "t4",
            confidence = 0.82f,
            createdAtMs = baseNowMs - 6_000_000L,
            updatedAtMs = baseNowMs - 6_000_000L
        )
        val risk = RiskEntity(
            riskId = "r1",
            description = "Single-vendor API rate limit risk",
            severity = RiskSeverity.HIGH,
            sessionId = "s_mtg",
            sourceTranscriptId = "t5",
            confidence = 0.84f,
            createdAtMs = baseNowMs - 4_000_000L,
            updatedAtMs = baseNowMs - 4_000_000L
        )
        val meera = PersonEntity(
            personId = "p_meera",
            canonicalName = "Meera Kapoor",
            normalizedName = "meera kapoor",
            firstSeenAtMs = baseNowMs - 100_000_000L,
            lastInteractionAtMs = baseNowMs - 10_000_000L,
            createdAtMs = baseNowMs - 100_000_000L,
            updatedAtMs = baseNowMs - 10_000_000L
        )
        val session = ConversationSessionEntity(
            sessionId = "s_mtg",
            captureMode = CaptureMode.MEETING,
            title = "Weekly Leadership Sync",
            createdAtMs = baseNowMs - 15_000_000L,
            updatedAtMs = baseNowMs - 2_000_000L
        )

        val report = DailyExecutiveBriefingEngine.generateReport(
            nowMs = baseNowMs,
            commitments = listOf(overdue, upcoming),
            decisions = listOf(deferred),
            opportunities = listOf(opp),
            risks = listOf(risk),
            people = listOf(meera),
            sessions = listOf(session)
        )

        assertTrue(report.hasAnyEvidence)
        assertEquals(1, report.overdueItems.size)
        assertEquals(1, report.upcomingDeadlines.size)
        assertEquals(1, report.unresolvedDecisions.size)
        assertEquals(1, report.peopleRequiringFollowUp.size)
        assertEquals(1, report.newOpportunities.size)
        assertTrue(report.newOpportunities.first().isExploratoryNotConfirmed)
        assertEquals(1, report.emergingRisks.size)
        assertEquals(1, report.recentMeetings.size)
        assertTrue(report.topPriorities.any { it.categoryLabel == "Overdue" && it.isUrgent })
        assertTrue(report.markdownBody.contains("Weekly Leadership Sync"))
        assertTrue(report.markdownBody.contains("Exploratory"))
    }

    @Test
    fun `empty repository produces zero fake priorities and honest empty guidance`() {
        val report = DailyExecutiveBriefingEngine.generateReport(nowMs = baseNowMs)
        assertFalse(report.hasAnyEvidence)
        assertTrue(report.topPriorities.isEmpty())
        assertTrue(report.overdueItems.isEmpty())
        assertTrue(report.markdownBody.contains("No structured commitments", ignoreCase = true))
    }

    @Test
    fun `undated pending commitments do not get marked urgent or invented deadlines`() {
        val undated = CommitmentEntity(
            commitmentId = "c_nodate",
            ownerRole = CommitmentOwnerRole.PRINCIPAL,
            ownerName = "Principal",
            actionText = "Look into employee wellness options",
            dueAtMs = null,
            dueLabel = null,
            status = CommitmentStatus.PENDING,
            sessionId = "s1",
            sourceTranscriptId = "t1",
            confidence = 0.80f,
            createdAtMs = baseNowMs - 60_000L,
            updatedAtMs = baseNowMs - 60_000L
        )
        val report = DailyExecutiveBriefingEngine.generateReport(
            nowMs = baseNowMs,
            commitments = listOf(undated)
        )
        assertTrue(report.overdueItems.isEmpty())
        assertTrue(report.upcomingDeadlines.isEmpty())
        assertEquals(1, report.pendingCommitments.size)
        assertEquals(1, report.topPriorities.size)
        assertFalse(report.topPriorities.first().isUrgent)
        assertTrue(report.topPriorities.first().detail.contains("no deadline specified", ignoreCase = true))
    }
}
