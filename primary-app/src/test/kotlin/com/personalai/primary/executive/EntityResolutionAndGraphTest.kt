package com.personalai.primary.executive

import com.personalai.primary.ai.llm.LlmJsonHelper
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CompanyEntity
import com.personalai.primary.data.db.EntityKind
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.RelationshipType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntityResolutionAndGraphTest {

    @Test
    fun `normalizer strips honorifics and corporate legal suffixes consistently`() {
        assertEquals("rahul sharma", EntityNormalizer.normalizePersonName("Dr. Rahul Sharma"))
        assertEquals("rahul sharma", EntityNormalizer.normalizePersonName("Mr Rahul   Sharma ji"))

        assertEquals("acme labs", EntityNormalizer.normalizeCompanyName("Acme Labs Pvt. Ltd."))
        assertEquals("acme labs", EntityNormalizer.normalizeCompanyName("Acme Labs Private Limited"))
        assertEquals("acme labs", EntityNormalizer.normalizeCompanyName("Acme Labs Inc."))
        assertEquals("novatech", EntityNormalizer.normalizeCompanyName("NovaTech LLC"))
    }

    @Test
    fun `first name resolves uniquely when unambiguous or org-matched and refuses ambiguous collision`() {
        val rahulSharma = PersonEntity(
            personId = "p1",
            canonicalName = "Rahul Sharma",
            normalizedName = "rahul sharma",
            organization = "Acme Labs",
            firstSeenAtMs = 1L,
            lastInteractionAtMs = 1L,
            createdAtMs = 1L,
            updatedAtMs = 1L
        )
        val singleMatch = EntityNormalizer.resolveBestPersonMatch("Rahul", "", listOf(rahulSharma))
        assertEquals("p1", singleMatch?.personId)

        val rahulVerma = PersonEntity(
            personId = "p2",
            canonicalName = "Rahul Verma",
            normalizedName = "rahul verma",
            organization = "Beta Ventures",
            firstSeenAtMs = 1L,
            lastInteractionAtMs = 1L,
            createdAtMs = 1L,
            updatedAtMs = 1L
        )
        val ambiguous = EntityNormalizer.resolveBestPersonMatch("Rahul", "", listOf(rahulSharma, rahulVerma))
        assertNull("Ambiguous first name without org must not auto-merge", ambiguous)

        val disambiguated = EntityNormalizer.resolveBestPersonMatch("Rahul", "Beta Ventures Pvt Ltd", listOf(rahulSharma, rahulVerma))
        assertEquals("p2", disambiguated?.personId)
    }

    @Test
    fun `company matcher deduplicates legal suffix variants`() {
        val existing = CompanyEntity(
            companyId = "c1",
            canonicalName = "Acme Labs",
            normalizedName = "acme labs",
            firstSeenAtMs = 1L,
            lastMentionedAtMs = 1L,
            createdAtMs = 1L,
            updatedAtMs = 1L
        )
        val hit = EntityNormalizer.resolveBestCompanyMatch("Acme Labs Private Limited", listOf(existing))
        assertEquals("c1", hit?.companyId)
    }

    @Test
    fun `heuristic extractor identifies people companies relationships and linked financial amounts`() {
        val transcript = "Met Rahul Sharma, founder of Acme Labs Pvt. Ltd. He told me Acme Labs revenue is ₹12 crore and they are raising ₹20 crore."
        val bundle = LocalExecutiveHeuristicExtractor.extract(
            transcriptText = transcript,
            timestampMs = 1_760_000_000_000L,
            captureMode = CaptureMode.MEETING
        )

        assertTrue(bundle.people.any { it.name.contains("Rahul Sharma") })
        assertTrue(bundle.companies.any { it.name.contains("Acme Labs") })
        assertTrue(bundle.relationships.any { it.relationshipType == RelationshipType.FOUNDER_OF && it.fromName.contains("Rahul") })
        assertTrue(bundle.financials.any { it.rawAmountText.contains("12 crore") && it.relatedEntityName?.contains("Acme Labs") == true })
    }

    @Test
    fun `semantic guard drops hallucinated people companies and relationships not in transcript`() {
        val transcript = "Spoke with Ananya from Zenpay Capital about cloud burn."
        val fabricated = ExecutiveExtractionBundle(
            people = listOf(
                PersonDraft(name = "Ananya", organization = "Zenpay Capital", quoteText = transcript),
                PersonDraft(name = "Elon Musk", organization = "SpaceX", quoteText = transcript)
            ),
            companies = listOf(
                CompanyDraft(name = "Zenpay Capital", quoteText = transcript),
                CompanyDraft(name = "FakeCorp Ltd", quoteText = transcript)
            ),
            relationships = listOf(
                RelationshipDraft(
                    fromName = "Elon Musk",
                    fromType = EntityKind.PERSON,
                    toName = "FakeCorp Ltd",
                    toType = EntityKind.COMPANY,
                    relationshipType = RelationshipType.FOUNDER_OF,
                    quoteText = transcript
                )
            )
        )

        val safe = SemanticAttributionGuard.sanitize(fabricated, transcript)
        assertEquals(listOf("Ananya"), safe.people.map { it.name })
        assertEquals(listOf("Zenpay Capital"), safe.companies.map { it.name })
        assertTrue("Fabricated relationship must be dropped", safe.relationships.isEmpty())
    }

    @Test
    fun `LlmJsonHelper parses people companies and relationships alongside financial claims`() {
        val transcript = "Vikram Rao is CEO of Horizon Robotics Ltd and mentioned revenue of ₹40 crore."
        val json = """
            {
              "decisions": [],
              "commitments": [],
              "opportunities": [],
              "risks": [],
              "financials": [
                {"metricType":"REVENUE","rawAmount":"₹40 crore","currency":"INR","relatedEntity":"Horizon Robotics Ltd","statementKind":"CLAIMED","quote":"mentioned revenue of ₹40 crore","confidence":0.85}
              ],
              "questions": [],
              "people": [
                {"name":"Vikram Rao","organization":"Horizon Robotics Ltd","designation":"CEO","quote":"Vikram Rao is CEO of Horizon Robotics Ltd","confidence":0.9}
              ],
              "companies": [
                {"name":"Horizon Robotics Ltd","industry":"Robotics","revenue":"₹40 crore (Claimed)","quote":"Horizon Robotics Ltd","confidence":0.88}
              ],
              "relationships": [
                {"from":"Vikram Rao","fromType":"PERSON","to":"Horizon Robotics Ltd","toType":"COMPANY","type":"FOUNDER_OF","quote":"Vikram Rao is CEO of Horizon Robotics Ltd","confidence":0.85}
              ]
            }
        """.trimIndent()

        val parsed = LlmJsonHelper.parseExecutiveExtraction(json, transcript, 1_000L)
        assertEquals(1, parsed.people.size)
        assertEquals("Vikram Rao", parsed.people.first().name)
        assertEquals(1, parsed.companies.size)
        assertNotNull(parsed.companies.first().industry)
        assertEquals(1, parsed.relationships.size)
        assertEquals(RelationshipType.FOUNDER_OF, parsed.relationships.first().relationshipType)
    }
}
