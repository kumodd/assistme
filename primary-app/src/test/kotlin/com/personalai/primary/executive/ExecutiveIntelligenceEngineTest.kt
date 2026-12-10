package com.personalai.primary.executive

import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.CompanyEntity
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.EntityKind
import com.personalai.primary.data.db.EvidenceOwnerType
import com.personalai.primary.data.db.EvidenceReferenceEntity
import com.personalai.primary.data.db.FinancialMetricType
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutiveIntelligenceEngineTest {

    private val baseNowMs = 1_765_550_000_000L

    @Test
    fun `commitment tracker sorts overdue first then dated then undated and separates owner roles without inventing due dates`() {
        val overdue = CommitmentEntity(
            commitmentId = "c_over",
            ownerRole = CommitmentOwnerRole.PRINCIPAL,
            ownerName = "Principal",
            recipientName = "Rahul Sharma",
            actionText = "Send warm intro to seed investor",
            dueAtMs = baseNowMs - 7_200_000L,
            dueLabel = "Yesterday",
            status = CommitmentStatus.PENDING,
            sessionId = "s_meet",
            sourceTranscriptId = "t1",
            confidence = 0.9f,
            createdAtMs = baseNowMs - 20_000_000L,
            updatedAtMs = baseNowMs - 20_000_000L
        )
        val waitingOnOther = CommitmentEntity(
            commitmentId = "c_other",
            ownerRole = CommitmentOwnerRole.OTHER,
            ownerName = "Priya Nair",
            recipientName = "Principal",
            actionText = "Share audited Q3 deck",
            dueAtMs = baseNowMs + 86_400_000L,
            status = CommitmentStatus.PENDING,
            sessionId = "s_meet",
            sourceTranscriptId = "t2",
            confidence = 0.86f,
            createdAtMs = baseNowMs - 10_000_000L,
            updatedAtMs = baseNowMs - 10_000_000L
        )
        val undated = CommitmentEntity(
            commitmentId = "c_undated",
            ownerRole = CommitmentOwnerRole.PRINCIPAL,
            ownerName = "Principal",
            actionText = "Review legal retainer options",
            dueAtMs = null,
            dueLabel = null,
            status = CommitmentStatus.PENDING,
            sessionId = "s_meet",
            sourceTranscriptId = "t3",
            confidence = 0.80f,
            createdAtMs = baseNowMs - 5_000_000L,
            updatedAtMs = baseNowMs - 5_000_000L
        )
        val done = overdue.copy(commitmentId = "c_done", actionText = "Completed item", status = CommitmentStatus.COMPLETED)

        val snapshot = ExecutiveIntelligenceEngine.buildSnapshot(
            nowMs = baseNowMs,
            commitments = listOf(undated, done, waitingOnOther, overdue),
            sessions = listOf(
                ConversationSessionEntity(
                    sessionId = "s_meet",
                    captureMode = CaptureMode.MEETING,
                    title = "Investor Prep",
                    createdAtMs = baseNowMs - 30_000_000L,
                    updatedAtMs = baseNowMs - 5_000_000L
                )
            )
        )

        val tracker = snapshot.commitmentTracker
        assertEquals("c_over", tracker.items[0].entity.commitmentId)
        assertTrue(tracker.items[0].isOverdue)
        assertEquals("c_other", tracker.items[1].entity.commitmentId)
        assertEquals("c_undated", tracker.items[2].entity.commitmentId)
        assertEquals(null, tracker.items[2].entity.dueAtMs)
        assertEquals("c_done", tracker.items[3].entity.commitmentId)
        assertEquals(1, tracker.overdueCount)
        assertEquals(2, tracker.pendingCount)
        assertEquals(1, tracker.completedCount)
        assertEquals(2, tracker.principalPendingCount)
        assertEquals(1, tracker.waitingOnOthersCount)
        assertEquals("Investor Prep", tracker.items[0].sourceTitle)
    }

    @Test
    fun `decision registry separates confirmed decisions from deferred proposals ideas and suggestions`() {
        val confirmed = DecisionEntity(
            decisionId = "d_ok",
            title = "Approve Hyderabad hub lease",
            description = "Signed off on 3-year lease",
            attributionType = DecisionAttributionType.DECISION,
            status = DecisionStatus.DECIDED,
            sessionId = "s1",
            sourceTranscriptId = "t1",
            decidedAtMs = baseNowMs - 5_000L,
            confidence = 0.92f,
            createdAtMs = baseNowMs - 5_000L,
            updatedAtMs = baseNowMs - 5_000L
        )
        val deferred = confirmed.copy(
            decisionId = "d_def",
            title = "Hold Singapore subsidiary setup",
            status = DecisionStatus.DEFERRED,
            decidedAtMs = baseNowMs - 10_000L
        )
        val ideaOnly = confirmed.copy(
            decisionId = "d_idea",
            title = "Explore AI wealth advisor vertical",
            attributionType = DecisionAttributionType.IDEA,
            status = DecisionStatus.PROPOSED,
            decidedAtMs = baseNowMs - 15_000L
        )

        val snapshot = ExecutiveIntelligenceEngine.buildSnapshot(
            nowMs = baseNowMs,
            decisions = listOf(confirmed, deferred, ideaOnly)
        )
        val reg = snapshot.decisionRegistry
        assertEquals(1, reg.decidedCount)
        assertEquals(2, reg.deferredOrProposedCount)
        assertEquals(1, reg.ideasAndSuggestionsCount)
        assertTrue(reg.items.first { it.entity.decisionId == "d_ok" }.isConfirmedDecision)
        assertFalse(reg.items.first { it.entity.decisionId == "d_idea" }.isConfirmedDecision)
    }

    @Test
    fun `investment pipeline clusters company founder tentative financials and linked risks with exploratory guardrail`() {
        val company = CompanyEntity(
            companyId = "comp_nova",
            canonicalName = "NovaTech Pvt. Ltd.",
            normalizedName = "novatech",
            industry = "Logistics AI",
            firstSeenAtMs = baseNowMs - 10_000L,
            lastMentionedAtMs = baseNowMs - 1_000L,
            createdAtMs = baseNowMs - 10_000L,
            updatedAtMs = baseNowMs - 1_000L
        )
        val founder = PersonEntity(
            personId = "p_arjun",
            canonicalName = "Arjun Mehta",
            normalizedName = "arjun mehta",
            primaryCompanyId = "comp_nova",
            organization = "NovaTech Pvt. Ltd.",
            firstSeenAtMs = baseNowMs - 10_000L,
            lastInteractionAtMs = baseNowMs - 1_000L,
            createdAtMs = baseNowMs - 10_000L,
            updatedAtMs = baseNowMs - 1_000L
        )
        val rel = RelationshipEntity(
            relationshipId = "r_f",
            fromEntityType = EntityKind.PERSON,
            fromEntityId = "p_arjun",
            fromEntityName = "Arjun Mehta",
            toEntityType = EntityKind.COMPANY,
            toEntityId = "comp_nova",
            toEntityName = "NovaTech Pvt. Ltd.",
            relationshipType = RelationshipType.FOUNDER_OF,
            createdAtMs = baseNowMs - 10_000L,
            updatedAtMs = baseNowMs - 10_000L
        )
        val opp = OpportunityEntity(
            opportunityId = "opp_nova",
            title = "NovaTech Series A",
            description = "Considering participating in ₹20 crore round",
            opportunityType = OpportunityType.INVESTMENT,
            relatedEntityName = "NovaTech",
            potentialValueText = "₹5 crore tentative",
            nextStep = "Complete margin audit",
            stage = OpportunityStage.DUE_DILIGENCE,
            sessionId = "s_nova",
            sourceTranscriptId = "tr_n",
            confidence = 0.85f,
            verificationStatus = VerificationStatus.UNVERIFIED,
            createdAtMs = baseNowMs - 2_000L,
            updatedAtMs = baseNowMs - 2_000L
        )
        val tentativeFin = FinancialRecordEntity(
            financialId = "fin_nova",
            metricType = FinancialMetricType.INVESTMENT_AMOUNT,
            amountValue = 5.0,
            currency = "INR",
            rawAmountText = "₹5 crore",
            relatedEntityName = "NovaTech",
            statementKind = StatementKind.TENTATIVE,
            originalStatement = "I might invest ₹5 crore after unit economics review.",
            sessionId = "s_nova",
            sourceTranscriptId = "tr_n",
            confidence = 0.82f,
            createdAtMs = baseNowMs - 2_000L,
            updatedAtMs = baseNowMs - 2_000L
        )
        val dealRisk = RiskEntity(
            riskId = "risk_nova",
            description = "High customer concentration in top 2 shippers",
            relatedEntityName = "NovaTech",
            severity = RiskSeverity.HIGH,
            sessionId = "s_nova",
            sourceTranscriptId = "tr_n",
            confidence = 0.84f,
            createdAtMs = baseNowMs - 2_000L,
            updatedAtMs = baseNowMs - 2_000L
        )

        val snapshot = ExecutiveIntelligenceEngine.buildSnapshot(
            nowMs = baseNowMs,
            opportunities = listOf(opp),
            risks = listOf(dealRisk),
            financials = listOf(tentativeFin),
            people = listOf(founder),
            companies = listOf(company),
            relationships = listOf(rel)
        )

        val inv = snapshot.investmentIntelligence
        assertEquals(1, inv.activeInvestmentDealsCount)
        assertEquals(1, inv.dueDiligenceCount)
        assertEquals(1, inv.exploratoryCount)
        assertEquals(0, inv.standaloneFinancialClaimsCount)

        val cluster = inv.deals.first()
        assertTrue(cluster.isExploratoryNotConfirmed)
        assertEquals("NovaTech Pvt. Ltd.", cluster.matchedCompany?.canonicalName)
        assertTrue("Arjun Mehta" in cluster.founderNames)
        assertEquals(1, cluster.linkedFinancials.size)
        assertEquals(StatementKind.TENTATIVE, cluster.linkedFinancials.first().entity.statementKind)
        assertEquals(1, cluster.linkedRisks.size)
    }

    @Test
    fun `business intelligence clusters only multi-session recurring risks and surfaces contact follow-up pulse`() {
        val recurring1 = RiskEntity(
            riskId = "rk1",
            description = "Warehouse dispatch delay hurting SLAs",
            severity = RiskSeverity.HIGH,
            sessionId = "sess_1",
            sourceTranscriptId = "t1",
            confidence = 0.85f,
            createdAtMs = baseNowMs - 20_000L,
            updatedAtMs = baseNowMs - 20_000L
        )
        val recurring2 = RiskEntity(
            riskId = "rk2",
            description = "Warehouse dispatch bottleneck reported again",
            severity = RiskSeverity.CRITICAL,
            sessionId = "sess_2",
            sourceTranscriptId = "t2",
            confidence = 0.90f,
            createdAtMs = baseNowMs - 5_000L,
            updatedAtMs = baseNowMs - 5_000L
        )
        val oneOff = RiskEntity(
            riskId = "rk_single",
            description = "Minor printer calibration glitch",
            severity = RiskSeverity.LOW,
            sessionId = "sess_3",
            sourceTranscriptId = "t3",
            confidence = 0.70f,
            createdAtMs = baseNowMs - 2_000L,
            updatedAtMs = baseNowMs - 2_000L
        )
        val rahul = PersonEntity(
            personId = "p_rahul",
            canonicalName = "Rahul Verma",
            normalizedName = "rahul verma",
            firstSeenAtMs = baseNowMs - 50_000L,
            lastInteractionAtMs = baseNowMs - 10_000L,
            createdAtMs = baseNowMs - 50_000L,
            updatedAtMs = baseNowMs - 10_000L
        )
        val openQ = OpenQuestionEntity(
            questionId = "oq1",
            questionText = "Did Rahul confirm vendor payment terms?",
            isAnswered = false,
            responsibleName = "Rahul Verma",
            sessionId = "sess_2",
            sourceTranscriptId = "t2",
            confidence = 0.80f,
            createdAtMs = baseNowMs - 4_000L,
            updatedAtMs = baseNowMs - 4_000L
        )
        val ev = EvidenceReferenceEntity(
            evidenceId = "ev1",
            ownerType = EvidenceOwnerType.QUESTION,
            ownerId = "oq1",
            sessionId = "sess_2",
            timestampStartMs = baseNowMs - 4_000L,
            timestampEndMs = baseNowMs - 3_000L,
            quoteText = "Need Rahul to confirm vendor payment terms",
            confidence = 0.80f,
            createdAtMs = baseNowMs - 4_000L
        )

        val snapshot = ExecutiveIntelligenceEngine.buildSnapshot(
            nowMs = baseNowMs,
            risks = listOf(recurring1, recurring2, oneOff),
            openQuestions = listOf(openQ),
            people = listOf(rahul),
            evidenceReferences = listOf(ev)
        )

        val biz = snapshot.businessIntelligence
        assertEquals(1, biz.recurringBlockers.size)
        assertEquals(2, biz.recurringBlockers.first().sessionCount)
        assertEquals(RiskSeverity.CRITICAL, biz.recurringBlockers.first().highestSeverity)
        assertEquals(3, biz.activeRisks.size)
        assertEquals(1, biz.unansweredQuestions.size)

        val followUps = snapshot.relationshipPulse.contactsNeedingFollowUp
        assertEquals(1, followUps.size)
        assertEquals("Rahul Verma", followUps.first().person.canonicalName)
        assertEquals(1, followUps.first().openQuestionsCount)
    }
}
