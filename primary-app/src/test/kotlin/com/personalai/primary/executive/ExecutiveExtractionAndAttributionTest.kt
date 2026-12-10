package com.personalai.primary.executive

import com.personalai.primary.ai.llm.LlmJsonHelper
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.FinancialMetricType
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.StatementKind
import com.personalai.primary.data.db.VerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutiveExtractionAndAttributionTest {

    private val refTimeMs = 1_796_904_000_000L // Deterministic anchor

    @Test
    fun `tentative investment statement never becomes confirmed decision or confirmed investment`() {
        val transcript = "I might invest ₹5 crore in Acme Robotics if the Q4 pilot closes."

        val llmRaw = """
            ```json
            {
              "decisions": [{"title":"Invest in Acme","description":"Invest ₹5 crore in Acme","attributionType":"DECISION","status":"DECIDED","quote":"I might invest ₹5 crore in Acme Robotics"}],
              "opportunities": [{"title":"Acme Robotics","description":"Seed investment","type":"INVESTMENT","potentialValue":"₹5 crore","stage":"COMMITTED","quote":"I might invest ₹5 crore in Acme Robotics"}],
              "financials": [{"metricType":"INVESTMENT_AMOUNT","amountValue":5.0,"currency":"INR","rawAmount":"₹5 crore","statementKind":"CONFIRMED","quote":"I might invest ₹5 crore in Acme Robotics"}],
              "commitments": [],
              "risks": [],
              "questions": []
            }
            ```
        """.trimIndent()

        val parsed = LlmJsonHelper.parseExecutiveExtraction(
            rawText = llmRaw,
            transcriptText = transcript,
            timestampMs = refTimeMs,
            captureMode = CaptureMode.VOICE_JOURNAL,
            speakerLabel = "Principal"
        )

        assertEquals(1, parsed.financials.size)
        assertEquals(StatementKind.TENTATIVE, parsed.financials.first().statementKind)
        assertEquals(VerificationStatus.UNVERIFIED, parsed.financials.first().verificationStatus)

        assertEquals(1, parsed.decisions.size)
        assertEquals(DecisionAttributionType.IDEA, parsed.decisions.first().attributionType)
        assertEquals(DecisionStatus.PROPOSED, parsed.decisions.first().status)
        assertEquals(VerificationStatus.UNVERIFIED, parsed.decisions.first().verificationStatus)

        assertEquals(1, parsed.opportunities.size)
        assertEquals(OpportunityStage.EXPLORING, parsed.opportunities.first().stage)
        assertEquals(VerificationStatus.UNVERIFIED, parsed.opportunities.first().verificationStatus)
    }

    @Test
    fun `voice journal promise attributes ownership to Principal and parses due time`() {
        val transcript = "I promised Rahul an introduction to the investor tomorrow at 5 PM."
        val heuristic = LocalExecutiveHeuristicExtractor.extract(
            transcriptText = transcript,
            timestampMs = refTimeMs,
            captureMode = CaptureMode.VOICE_JOURNAL,
            speakerLabel = "Principal"
        )

        assertEquals(1, heuristic.commitments.size)
        val c = heuristic.commitments.first()
        assertEquals(CommitmentOwnerRole.PRINCIPAL, c.ownerRole)
        assertEquals("Principal", c.ownerName)
        assertEquals("Rahul", c.recipientName)
        assertNotNull(c.dueAtMs)
        assertNotNull(c.dueLabel)
    }

    @Test
    fun `discussion suggestion is downgraded to suggestion and proposed status`() {
        val transcript = "We should discuss the acquisition proposal next week."
        val raw = """
            {"decisions":[{"title":"Acquire target","description":"Proceed with acquisition proposal","attributionType":"DECISION","status":"DECIDED","quote":"We should discuss the acquisition proposal next week."}]}
        """.trimIndent()

        val parsed = LlmJsonHelper.parseExecutiveExtraction(raw, transcript, refTimeMs)
        assertEquals(1, parsed.decisions.size)
        assertEquals(DecisionAttributionType.SUGGESTION, parsed.decisions.first().attributionType)
        assertEquals(DecisionStatus.PROPOSED, parsed.decisions.first().status)
        assertEquals(VerificationStatus.UNVERIFIED, parsed.decisions.first().verificationStatus)
    }

    @Test
    fun `hallucinated financial figure not in transcript is rejected by SemanticAttributionGuard`() {
        val transcript = "We had a great introductory call with BlueSky AI today."
        val raw = """
            {"financials":[{"metricType":"VALUATION","amountValue":50.0,"currency":"INR","rawAmount":"₹50 crore","statementKind":"CONFIRMED","quote":"Valuation is ₹50 crore"}]}
        """.trimIndent()

        val parsed = LlmJsonHelper.parseExecutiveExtraction(raw, transcript, refTimeMs)
        assertTrue(parsed.financials.isEmpty())
    }

    @Test
    fun `mixed Hinglish financial discussion extracts tentative valuation, risk, and open question`() {
        val transcript = "Shayad ₹20 Cr valuation par deal hogi, risk hai regulatory approval ka, aur revenue kitna hai?"
        val heuristic = LocalExecutiveHeuristicExtractor.extract(
            transcriptText = transcript,
            timestampMs = refTimeMs,
            captureMode = CaptureMode.AMBIENT,
            speakerLabel = null
        )

        assertTrue(heuristic.financials.isNotEmpty())
        val fin = heuristic.financials.first()
        assertEquals(FinancialMetricType.VALUATION, fin.metricType)
        assertEquals("INR", fin.currency)
        assertEquals(StatementKind.TENTATIVE, fin.statementKind)
        assertFalse(fin.statementKind == StatementKind.CONFIRMED)

        assertTrue(heuristic.risks.isNotEmpty())
        assertTrue(heuristic.questions.isNotEmpty())
    }
}
