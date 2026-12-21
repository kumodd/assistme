package com.personalai.primary.executive

import com.personalai.primary.data.db.AliasMatchType
import com.personalai.primary.data.db.AsrProcessingStatus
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
import com.personalai.primary.data.db.EntityAliasEntity
import com.personalai.primary.data.db.EntityKind
import com.personalai.primary.data.db.EvidenceOwnerType
import com.personalai.primary.data.db.EvidenceReferenceEntity
import com.personalai.primary.data.db.FinancialMetricType
import com.personalai.primary.data.db.FinancialRecordEntity
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.OpportunityType
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.RelationshipEntity
import com.personalai.primary.data.db.RelationshipType
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.RiskSeverity
import com.personalai.primary.data.db.StatementKind
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SpeakerMatchState
import com.personalai.primary.data.db.SpeakerTurnEntity
import com.personalai.primary.data.db.TranscriptChunkEntity
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.data.db.VerificationStatus
import com.personalai.primary.data.db.CertaintyLevel
import com.personalai.primary.memory.AskConversationTurn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HybridRetrievalRouterTest {

    private val baseNowMs = 1_765_550_000_000L

    @Test
    fun `classifies memory execution investment and strategic query families cleanly`() {
        val exec = ExecutiveQueryClassifier.classify("What did I promise Rahul?", baseNowMs)
        assertEquals(ExecutiveQueryIntent.EXECUTION_COMMITMENTS, exec.primaryIntent)
        assertTrue(exec.principalOnlyCommitments)
        assertTrue(RetrievalChannel.STRUCTURED_COMMITMENTS in exec.channels)
        assertTrue(RetrievalChannel.ENTITY_GRAPH in exec.channels)
        assertTrue(exec.entityNameHints.any { it.contains("Rahul", ignoreCase = true) })

        val fin = ExecutiveQueryClassifier.classify("Which company was looking for ₹20 crore?", baseNowMs)
        assertEquals(ExecutiveQueryIntent.FINANCIAL_NUMERIC, fin.primaryIntent)
        assertTrue(RetrievalChannel.STRUCTURED_FINANCIALS in fin.channels)
        assertEquals(20.0, fin.financialHints.firstOrNull()?.numberValue)

        val inv = ExecutiveQueryClassifier.classify("Which deals require due diligence?", baseNowMs)
        assertEquals(ExecutiveQueryIntent.INVESTMENT_PIPELINE, inv.primaryIntent)
        assertTrue(inv.dueDiligenceOnly)
        assertTrue(RetrievalChannel.STRUCTURED_OPPORTUNITIES in inv.channels)

        val strat = ExecutiveQueryClassifier.classify("What decisions have I postponed?", baseNowMs)
        assertEquals(ExecutiveQueryIntent.STRATEGIC_DECISIONS, strat.primaryIntent)
        assertTrue(strat.deferredDecisionsOnly)
        assertTrue(RetrievalChannel.STRUCTURED_DECISIONS in strat.channels)

        val mtg = ExecutiveQueryClassifier.classify("What happened in my previous meeting?", baseNowMs)
        assertEquals(ExecutiveQueryIntent.MEETING_RECALL, mtg.primaryIntent)
        assertTrue(mtg.latestMeetingQuery)
        assertTrue(RetrievalChannel.MEETING_SUMMARIES in mtg.channels)

        // Exact iOS FAQ #1 and FAQ #3 strings must be classified as calendar/catalog meta queries
        val faqClock = ExecutiveQueryClassifier.classify("What day, date, and time is it right now?", baseNowMs)
        assertTrue("Expected iOS FAQ #1 to match calendar/catalog meta query", faqClock.isCalendarOrCatalogMetaQuery)

        val faqListAll = ExecutiveQueryClassifier.classify(
            "List all my meetings, voice journals, and notes from this week",
            baseNowMs
        )
        assertTrue("Expected iOS FAQ #3 to match calendar/catalog meta query", faqListAll.isCalendarOrCatalogMetaQuery)
    }

    @Test
    fun `principal commitment query returns structured commitment with full meeting speaker timestamp provenance`() {
        val sessionStartMs = baseNowMs - 3_600_000L
        val promiseOffsetMs = (18 * 60 + 42) * 1_000L // 18:42 into meeting
        val promiseTsMs = sessionStartMs + promiseOffsetMs

        val session = ConversationSessionEntity(
            sessionId = "sess_biz",
            captureMode = CaptureMode.MEETING,
            title = "Business Discussion",
            category = "Investment",
            participantsCsv = "Principal, Rahul Sharma",
            preserveAudio = true,
            createdAtMs = sessionStartMs,
            updatedAtMs = promiseTsMs
        )
        val rahul = PersonEntity(
            personId = "p_rahul",
            canonicalName = "Rahul Sharma",
            normalizedName = "rahul sharma",
            organization = "FinPulse",
            firstSeenAtMs = sessionStartMs,
            lastInteractionAtMs = promiseTsMs,
            createdAtMs = sessionStartMs,
            updatedAtMs = promiseTsMs
        )
        val commitment = CommitmentEntity(
            commitmentId = "c_1",
            ownerRole = CommitmentOwnerRole.PRINCIPAL,
            ownerName = "Principal",
            recipientName = "Rahul Sharma",
            actionText = "Introduce Rahul to our seed lead investor",
            dueAtMs = baseNowMs + 86_400_000L,
            dueLabel = "Tomorrow",
            status = CommitmentStatus.PENDING,
            sessionId = "sess_biz",
            sourceTranscriptId = "tr_1",
            confidence = 0.92f,
            verificationStatus = VerificationStatus.EXTRACTED,
            createdAtMs = promiseTsMs,
            updatedAtMs = promiseTsMs
        )
        val evidence = EvidenceReferenceEntity(
            evidenceId = "ev_1",
            ownerType = EvidenceOwnerType.COMMITMENT,
            ownerId = "c_1",
            sessionId = "sess_biz",
            transcriptId = "tr_1",
            speakerLabel = "Principal",
            timestampStartMs = promiseTsMs,
            timestampEndMs = promiseTsMs + 4_000L,
            quoteText = "I promised Rahul an introduction to the investor.",
            confidence = 0.92f,
            verificationStatus = VerificationStatus.EXTRACTED,
            createdAtMs = promiseTsMs
        )

        val corpus = ExecutiveRetrievalCorpus(
            nowMs = baseNowMs,
            people = listOf(rahul),
            commitments = listOf(commitment),
            sessions = listOf(session),
            evidenceReferences = listOf(evidence)
        )

        val classified = ExecutiveQueryClassifier.classify("What did I promise Rahul?", baseNowMs)
        val res = ExecutiveHybridRetrievalLogic.retrieveAndFuse(classified, corpus)

        assertTrue(res.sources.isNotEmpty())
        val top = res.sources.first()
        assertEquals("Commitment", top.recordType)
        assertEquals("Business Discussion", top.sourceLabel)
        assertEquals("Principal", top.speakerLabel)
        assertEquals("18:42", top.relativeTimestampLabel)
        assertTrue(top.text.contains("Introduce Rahul", ignoreCase = true))
    }

    @Test
    fun `financial numeric query matches exact crore figure and preserves tentative investment qualifier`() {
        val session = ConversationSessionEntity(
            sessionId = "sess_deal",
            captureMode = CaptureMode.MEETING,
            title = "NovaTech Pitch",
            createdAtMs = baseNowMs - 7_200_000L,
            updatedAtMs = baseNowMs - 3_600_000L
        )
        val fundingAsk = FinancialRecordEntity(
            financialId = "fin_ask",
            metricType = FinancialMetricType.FUNDING_ASK,
            amountValue = 20.0,
            currency = "INR",
            rawAmountText = "₹20 crore",
            relatedEntityName = "NovaTech",
            statementKind = StatementKind.CLAIMED,
            originalStatement = "NovaTech is looking for ₹20 crore Series A.",
            sessionId = "sess_deal",
            sourceTranscriptId = "tr_deal",
            confidence = 0.90f,
            verificationStatus = VerificationStatus.EXTRACTED,
            createdAtMs = baseNowMs - 5_000_000L,
            updatedAtMs = baseNowMs - 5_000_000L
        )
        val tentativeInvest = FinancialRecordEntity(
            financialId = "fin_tentative",
            metricType = FinancialMetricType.INVESTMENT_AMOUNT,
            amountValue = 5.0,
            currency = "INR",
            rawAmountText = "₹5 crore",
            relatedEntityName = "NovaTech",
            statementKind = StatementKind.TENTATIVE,
            originalStatement = "I might invest ₹5 crore if unit economics hold.",
            sessionId = "sess_deal",
            sourceTranscriptId = "tr_deal",
            confidence = 0.78f,
            verificationStatus = VerificationStatus.UNVERIFIED,
            createdAtMs = baseNowMs - 4_000_000L,
            updatedAtMs = baseNowMs - 4_000_000L
        )

        val corpus = ExecutiveRetrievalCorpus(
            nowMs = baseNowMs,
            financials = listOf(fundingAsk, tentativeInvest),
            sessions = listOf(session)
        )

        val q1 = ExecutiveQueryClassifier.classify("Which company was looking for ₹20 crore?", baseNowMs)
        val r1 = ExecutiveHybridRetrievalLogic.retrieveAndFuse(q1, corpus)
        assertEquals(1, r1.sources.size)
        assertTrue(r1.sources[0].text.contains("NovaTech"))
        assertTrue(r1.sources[0].text.contains("20 crore"))
        assertTrue(r1.sources[0].verificationLabel?.contains("Claimed") == true)

        val q2 = ExecutiveQueryClassifier.classify("Did I talk about investing ₹5 crore?", baseNowMs)
        val r2 = ExecutiveHybridRetrievalLogic.retrieveAndFuse(q2, corpus)
        assertEquals(1, r2.sources.size)
        assertTrue(r2.sources[0].verificationLabel?.contains("Tentative") == true)
        assertEquals(CertaintyLevel.UNCERTAIN, r2.sources[0].certaintyLevel)
    }

    @Test
    fun `overdue commitments due diligence deals deferred decisions and recurring risks route accurately`() {
        val overdueCommitment = CommitmentEntity(
            commitmentId = "c_old",
            ownerRole = CommitmentOwnerRole.PRINCIPAL,
            ownerName = "Principal",
            recipientName = "CFO",
            actionText = "Approve Q4 audit sign-off",
            dueAtMs = baseNowMs - 172_800_000L,
            status = CommitmentStatus.PENDING,
            sessionId = "s1",
            sourceTranscriptId = "t1",
            confidence = 0.85f,
            createdAtMs = baseNowMs - 300_000_000L,
            updatedAtMs = baseNowMs - 300_000_000L
        )
        val ddDeal = OpportunityEntity(
            opportunityId = "opp_dd",
            title = "Kaveri Robotics Seed",
            description = "Autonomous warehouse robotics round",
            opportunityType = OpportunityType.INVESTMENT,
            relatedEntityName = "Kaveri Robotics",
            potentialValueText = "₹8 crore pre-money",
            nextStep = "Complete financial due diligence",
            stage = OpportunityStage.DUE_DILIGENCE,
            sessionId = "s2",
            sourceTranscriptId = "t2",
            confidence = 0.88f,
            createdAtMs = baseNowMs - 200_000_000L,
            updatedAtMs = baseNowMs - 200_000_000L
        )
        val deferredDec = DecisionEntity(
            decisionId = "d_def",
            title = "Singapore entity incorporation",
            description = "Defer Singapore holding decision until tax counsel review",
            attributionType = DecisionAttributionType.DECISION,
            status = DecisionStatus.DEFERRED,
            sessionId = "s1",
            sourceTranscriptId = "t1",
            decidedAtMs = baseNowMs - 100_000_000L,
            confidence = 0.85f,
            createdAtMs = baseNowMs - 100_000_000L,
            updatedAtMs = baseNowMs - 100_000_000L
        )
        val r1 = RiskEntity(
            riskId = "r1",
            description = "Supply chain delay in Chennai plant",
            severity = RiskSeverity.HIGH,
            sessionId = "s1",
            sourceTranscriptId = "t1",
            confidence = 0.85f,
            createdAtMs = baseNowMs - 250_000_000L,
            updatedAtMs = baseNowMs - 250_000_000L
        )
        val r2 = RiskEntity(
            riskId = "r2",
            description = "Supply chain delay worsening in Chennai",
            severity = RiskSeverity.CRITICAL,
            sessionId = "s2",
            sourceTranscriptId = "t2",
            confidence = 0.90f,
            createdAtMs = baseNowMs - 50_000_000L,
            updatedAtMs = baseNowMs - 50_000_000L
        )

        val corpus = ExecutiveRetrievalCorpus(
            nowMs = baseNowMs,
            commitments = listOf(overdueCommitment),
            opportunities = listOf(ddDeal),
            decisions = listOf(deferredDec),
            risks = listOf(r1, r2)
        )

        val overdueRes = ExecutiveHybridRetrievalLogic.retrieveAndFuse(
            ExecutiveQueryClassifier.classify("Which commitments are overdue?", baseNowMs),
            corpus
        )
        assertEquals(1, overdueRes.sources.size)
        assertTrue(overdueRes.sources[0].verificationLabel?.contains("Overdue") == true)

        // "What am I supposed to do today?" must surface overdue + today commitments while ignoring completed items
        val dueTodayCommitment = CommitmentEntity(
            commitmentId = "c_today",
            ownerRole = CommitmentOwnerRole.PRINCIPAL,
            ownerName = "Principal",
            recipientName = "Board",
            actionText = "Send board update memo",
            dueAtMs = baseNowMs + 3_600_000L,
            status = CommitmentStatus.PENDING,
            sessionId = "s1",
            sourceTranscriptId = "t1",
            confidence = 0.9f,
            createdAtMs = baseNowMs - 10_000_000L,
            updatedAtMs = baseNowMs - 10_000_000L
        )
        val completedCommitment = overdueCommitment.copy(
            commitmentId = "c_done",
            actionText = "Archived done action",
            status = CommitmentStatus.COMPLETED
        )
        val todayCorpus = corpus.copy(commitments = listOf(overdueCommitment, dueTodayCommitment, completedCommitment))
        val todayRes = ExecutiveHybridRetrievalLogic.retrieveAndFuse(
            ExecutiveQueryClassifier.classify("What am I supposed to do today?", baseNowMs),
            todayCorpus
        )
        assertTrue(todayRes.sources.any { it.text.contains("Send board update memo") })
        assertTrue(todayRes.sources.any { it.text.contains("Approve Q4 audit sign-off") })
        assertFalse(todayRes.sources.any { it.text.contains("Archived done action") })

        val ddRes = ExecutiveHybridRetrievalLogic.retrieveAndFuse(
            ExecutiveQueryClassifier.classify("Which deals require due diligence?", baseNowMs),
            corpus
        )
        assertEquals(1, ddRes.sources.size)
        assertTrue(ddRes.sources[0].text.contains("Kaveri Robotics"))

        val deferredRes = ExecutiveHybridRetrievalLogic.retrieveAndFuse(
            ExecutiveQueryClassifier.classify("What decisions have I postponed?", baseNowMs),
            corpus
        )
        assertEquals(1, deferredRes.sources.size)
        assertTrue(deferredRes.sources[0].text.contains("Singapore entity incorporation"))

        val recurringRes = ExecutiveHybridRetrievalLogic.retrieveAndFuse(
            ExecutiveQueryClassifier.classify("What problems keep recurring?", baseNowMs),
            corpus
        )
        assertTrue(recurringRes.sources.any { it.text.contains("Supply chain delay") })
    }

    @Test
    fun `alias graph resolution and multi-turn follow-up resolution surface linked records`() {
        val company = CompanyEntity(
            companyId = "comp_1",
            canonicalName = "Apex Technologies Pvt. Ltd.",
            normalizedName = "apex",
            industry = "Fintech",
            valuationSummary = "₹120 crore",
            firstSeenAtMs = baseNowMs - 10_000_000L,
            lastMentionedAtMs = baseNowMs - 1_000_000L,
            createdAtMs = baseNowMs - 10_000_000L,
            updatedAtMs = baseNowMs - 1_000_000L
        )
        val alias = EntityAliasEntity(
            aliasId = "al_1",
            entityType = EntityKind.COMPANY,
            entityId = "comp_1",
            aliasText = "ApolloPay",
            normalizedAlias = "apollopay",
            matchType = AliasMatchType.NICKNAME,
            createdAtMs = baseNowMs - 9_000_000L
        )
        val founder = PersonEntity(
            personId = "p_vikram",
            canonicalName = "Vikram Nair",
            normalizedName = "vikram nair",
            primaryCompanyId = "comp_1",
            organization = "Apex Technologies Pvt. Ltd.",
            designation = "Founder",
            firstSeenAtMs = baseNowMs - 10_000_000L,
            lastInteractionAtMs = baseNowMs - 1_000_000L,
            createdAtMs = baseNowMs - 10_000_000L,
            updatedAtMs = baseNowMs - 1_000_000L
        )
        val rel = RelationshipEntity(
            relationshipId = "rel_1",
            fromEntityType = EntityKind.PERSON,
            fromEntityId = "p_vikram",
            fromEntityName = "Vikram Nair",
            toEntityType = EntityKind.COMPANY,
            toEntityId = "comp_1",
            toEntityName = "Apex Technologies Pvt. Ltd.",
            relationshipType = RelationshipType.FOUNDER_OF,
            createdAtMs = baseNowMs - 10_000_000L,
            updatedAtMs = baseNowMs - 1_000_000L
        )
        val valFin = FinancialRecordEntity(
            financialId = "fin_val",
            metricType = FinancialMetricType.VALUATION,
            amountValue = 120.0,
            currency = "INR",
            rawAmountText = "₹120 crore",
            relatedEntityName = "Apex Technologies",
            statementKind = StatementKind.CLAIMED,
            originalStatement = "Vikram quoted ₹120 crore valuation for ApolloPay.",
            sessionId = "s_val",
            sourceTranscriptId = "tr_val",
            confidence = 0.86f,
            createdAtMs = baseNowMs - 1_000_000L,
            updatedAtMs = baseNowMs - 1_000_000L
        )
        val link = ConversationEntityLinkEntity(
            linkId = "lnk_1",
            sessionId = "s_val",
            transcriptId = "tr_val",
            entityType = EntityKind.COMPANY,
            entityId = "comp_1",
            mentionTimestampMs = baseNowMs - 1_000_000L,
            snippet = valFin.originalStatement
        )

        val corpus = ExecutiveRetrievalCorpus(
            nowMs = baseNowMs,
            people = listOf(founder),
            companies = listOf(company),
            aliases = listOf(alias),
            relationships = listOf(rel),
            entityLinks = listOf(link),
            financials = listOf(valFin)
        )

        // Alias lookup: user asks using nickname "ApolloPay" -> resolves Apex + linked ₹120 crore record
        val aliasClassified = ExecutiveQueryClassifier.classify("Tell me about ApolloPay", baseNowMs)
        val aliasRes = ExecutiveHybridRetrievalLogic.retrieveAndFuse(aliasClassified, corpus)
        assertTrue(aliasRes.resolvedEntityNames.contains("Apex Technologies Pvt. Ltd."))
        assertTrue(aliasRes.sources.any { it.text.contains("Apex Technologies Pvt. Ltd.") })

        // Follow-up pronoun resolution: "What valuation did he mention?" after discussing Vikram Nair
        val followUp = ExecutiveQueryClassifier.classify(
            question = "What valuation did he mention?",
            nowMs = baseNowMs,
            priorTurns = listOf(
                AskConversationTurn(
                    question = "Who is Vikram Nair?",
                    answer = "Vikram Nair is Founder at Apex Technologies Pvt. Ltd."
                )
            )
        )
        val followRes = ExecutiveHybridRetrievalLogic.retrieveAndFuse(followUp, corpus)
        assertTrue(followRes.sources.any { it.text.contains("120 crore") })
    }

    @Test
    fun `meeting recall retrieves latest meeting summary and non-existent entity or figure triggers empty strict refusal`() {
        val oldSession = ConversationSessionEntity(
            sessionId = "m_old",
            captureMode = CaptureMode.MEETING,
            title = "Q1 Kickoff",
            createdAtMs = baseNowMs - 86_400_000L,
            updatedAtMs = baseNowMs - 86_000_000L
        )
        val latestSession = ConversationSessionEntity(
            sessionId = "m_new",
            captureMode = CaptureMode.MEETING,
            title = "Board Strategy Review",
            createdAtMs = baseNowMs - 7_200_000L,
            updatedAtMs = baseNowMs - 3_600_000L
        )
        val latestSummary = SummaryEntity(
            summaryId = "sum_new",
            summaryType = SummaryType.MEETING,
            title = "Meeting Summary (Board Strategy Review)",
            periodStartMs = latestSession.createdAtMs,
            periodEndMs = latestSession.updatedAtMs,
            sessionId = "m_new",
            markdownBody = "Approved hiring plan and EMEA market entry.",
            keyDecisionsJson = "[]",
            pendingTasksJson = "[]",
            followUpsJson = "[]",
            sourceTranscriptIdsJson = "[]",
            createdAtMs = latestSession.updatedAtMs
        )
        val latestTranscript = TranscriptEntity(
            transcriptId = "tr_new",
            segmentId = "seg_new",
            sessionId = "m_new",
            text = "We agreed to expand into EMEA next quarter.",
            language = "en",
            startTimeMs = latestSession.createdAtMs + 125_000L,
            endTimeMs = latestSession.createdAtMs + 135_000L,
            confidence = 0.9f,
            asrProvider = "whisper",
            speakerLabel = "COO",
            createdAtMs = latestSession.createdAtMs + 125_000L
        )

        val corpus = ExecutiveRetrievalCorpus(
            nowMs = baseNowMs,
            sessions = listOf(oldSession, latestSession),
            summaries = listOf(latestSummary),
            transcripts = listOf(latestTranscript)
        )

        val mtgQuery = ExecutiveQueryClassifier.classify("What happened in my previous meeting?", baseNowMs)
        val mtgRes = ExecutiveHybridRetrievalLogic.retrieveAndFuse(mtgQuery, corpus)
        assertTrue(mtgRes.sources.isNotEmpty())
        assertTrue(mtgRes.sources.any { it.sourceLabel == "Board Strategy Review" })
        assertTrue(mtgRes.sources.any { it.speakerLabel == "COO" && it.relativeTimestampLabel == "02:05" })

        // Unknown person must return empty list rather than falling back to unrelated Board meeting
        val unknownPerson = ExecutiveQueryClassifier.classify("What did I discuss with Zorgon?", baseNowMs)
        val emptyRes = ExecutiveHybridRetrievalLogic.retrieveAndFuse(unknownPerson, corpus)
        assertTrue(emptyRes.sources.isEmpty())
        assertFalse(unknownPerson.isBroadStructuredListing)

        // Unknown numeric financial constraint must also refuse strictly
        val unknownNum = ExecutiveQueryClassifier.classify("Which company raised ₹999 crore?", baseNowMs)
        val emptyNumRes = ExecutiveHybridRetrievalLogic.retrieveAndFuse(unknownNum, corpus)
        assertTrue(emptyNumRes.sources.isEmpty())
    }

    @Test
    fun `pinned session enforces strict isolation, multi-speaker turns, userContext, and full chunk map coverage`() {
        val sessA = ConversationSessionEntity(
            sessionId = "sess_A",
            captureMode = CaptureMode.MEETING,
            title = "Q4 Pricing Review",
            userContext = "Finalize enterprise tier pricing before Jan launch",
            participantsCsv = "Rahul, Priya",
            createdAtMs = baseNowMs - 3_600_000L,
            updatedAtMs = baseNowMs - 1_800_000L
        )
        val sessB = ConversationSessionEntity(
            sessionId = "sess_B",
            captureMode = CaptureMode.MEETING,
            title = "Secret Unrelated Hiring Call",
            userContext = "Confidential HR",
            createdAtMs = baseNowMs - 1_200_000L,
            updatedAtMs = baseNowMs - 600_000L
        )
        val trA = TranscriptEntity(
            transcriptId = "tr_A1",
            segmentId = "seg_A1",
            sessionId = "sess_A",
            text = "We debated annual vs monthly billing.",
            language = "en",
            startTimeMs = sessA.createdAtMs + 60_000L,
            endTimeMs = sessA.createdAtMs + 90_000L,
            confidence = 0.92f,
            asrProvider = "whisper",
            createdAtMs = sessA.createdAtMs + 60_000L
        )
        val turn1 = SpeakerTurnEntity(
            turnId = "t1", sessionId = "sess_A", segmentId = "seg_A1", transcriptId = "tr_A1",
            clusterSpeakerId = "SPEAKER_00",
            startTimeMs = sessA.createdAtMs + 60_000L, endTimeMs = sessA.createdAtMs + 72_000L,
            relativeStartMs = 60_000L, relativeEndMs = 72_000L,
            matchedDisplayName = "Rahul", matchState = SpeakerMatchState.IDENTIFIED,
            text = "Let's lock annual tier at ₹4999.", createdAtMs = sessA.createdAtMs, updatedAtMs = sessA.createdAtMs
        )
        val turn2 = SpeakerTurnEntity(
            turnId = "t2", sessionId = "sess_A", segmentId = "seg_A1", transcriptId = "tr_A1",
            clusterSpeakerId = "SPEAKER_01",
            startTimeMs = sessA.createdAtMs + 75_000L, endTimeMs = sessA.createdAtMs + 88_000L,
            relativeStartMs = 75_000L, relativeEndMs = 88_000L,
            matchedDisplayName = "Priya", matchState = SpeakerMatchState.IDENTIFIED,
            text = "Agreed, I will update the billing page.", createdAtMs = sessA.createdAtMs, updatedAtMs = sessA.createdAtMs
        )
        val chunkA = TranscriptChunkEntity(
            chunkId = "chunk_A1", sessionId = "sess_A",
            startTimeMs = sessA.createdAtMs, endTimeMs = sessA.createdAtMs + 300_000L,
            transcriptIdsJson = "[\"tr_A1\"]", mergedText = "Debated enterprise annual tier pricing.",
            rollingSummary = "Pricing Alignment: Annual tier fixed at ₹4999.", createdAtMs = sessA.createdAtMs, updatedAtMs = sessA.createdAtMs
        )
        val unrelatedDecisionB = DecisionEntity(
            decisionId = "dec_B", title = "Hire VP Eng", description = "Approved VP hiring budget",
            sessionId = "sess_B", sourceTranscriptId = "tr_B1", decidedAtMs = sessB.createdAtMs,
            confidence = 0.9f, createdAtMs = sessB.createdAtMs, updatedAtMs = sessB.createdAtMs
        )

        val corpus = ExecutiveRetrievalCorpus(
            nowMs = baseNowMs,
            sessions = listOf(sessA, sessB),
            transcripts = listOf(trA),
            speakerTurns = listOf(turn1, turn2),
            chunks = listOf(chunkA),
            decisions = listOf(unrelatedDecisionB),
            pinnedSessionId = "sess_A"
        )

        val classified = ExecutiveQueryClassifier.classify("Summarize the full pricing meeting and what decisions were made", baseNowMs, sessionId = "sess_A")
        val res = ExecutiveHybridRetrievalLogic.retrieveAndFuse(classified, corpus, maxSources = 12)
        assertTrue(res.sources.isNotEmpty())
        assertTrue("All sources must belong strictly to sess_A", res.sources.all { it.sessionId == "sess_A" })
        assertFalse("Unrelated sess_B decision must never leak", res.sources.any { it.text.contains("Hire VP Eng") })
        assertTrue("Session userContext should be surfaced", res.sources.any { it.text.contains("Finalize enterprise tier pricing") })
        assertTrue("Chunk rolling summary must be surfaced", res.sources.any { it.text.contains("Pricing Alignment") })
        assertTrue("Both Rahul and Priya turns should be rendered", res.sources.any { it.text.contains("Rahul") && it.text.contains("Priya") })
    }

    @Test
    fun `timeline markdown formatting instructions never trigger bogus entity constraint`() {
        val prompts = listOf(
            "Summarize key takeaways from all transcripts in crisp Markdown bullets with headings.",
            "List all action items, owners, and deadlines from all transcripts as a Markdown checklist or table.",
            "Separate confirmed decisions from tentative ideas in all transcripts.",
            "Highlight risks, objections, and unresolved blockers mentioned in all transcripts.",
            "Draft a concise follow-up email summarizing all transcripts and next steps."
        )
        val tr = TranscriptEntity(
            transcriptId = "tr_1",
            segmentId = "seg_1",
            sessionId = "sess_1",
            text = "We agreed to ship the iOS companion update Friday with Rahul owning QA.",
            language = "en",
            startTimeMs = baseNowMs - 60_000L,
            endTimeMs = baseNowMs - 40_000L,
            confidence = 0.95f,
            speakerLabel = "Maya",
            asrProvider = "Whisper Base",
            createdAtMs = baseNowMs - 60_000L
        )
        val baseSnippet = com.personalai.primary.memory.GroundedSourceSnippet(
            citationTag = "S1",
            transcriptId = "tr_1",
            text = tr.text,
            timestampMs = tr.startTimeMs,
            formattedTime = "Dec 20, 16:00",
            sessionId = "sess_1"
        )
        val corpus = ExecutiveRetrievalCorpus(
            nowMs = baseNowMs,
            transcripts = listOf(tr),
            baseRagSnippets = listOf(baseSnippet)
        )
        for (p in prompts) {
            val classified = ExecutiveQueryClassifier.classify(p, baseNowMs)
            assertTrue("Expected empty entityNameHints for: $p but got ${classified.entityNameHints}", classified.entityNameHints.isEmpty())
            val res = ExecutiveHybridRetrievalLogic.retrieveAndFuse(classified, corpus, maxSources = 6)
            assertTrue("Expected real transcript sources for: $p", res.sources.isNotEmpty())
        }
    }
}
