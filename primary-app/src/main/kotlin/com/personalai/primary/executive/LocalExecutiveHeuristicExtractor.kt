package com.personalai.primary.executive

import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.EntityKind
import com.personalai.primary.data.db.FinancialMetricType
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.OpportunityType
import com.personalai.primary.data.db.RelationshipType
import com.personalai.primary.data.db.RiskSeverity
import com.personalai.primary.data.db.StatementKind
import com.personalai.primary.data.db.VerificationStatus
import com.personalai.primary.memory.DueTimeParser

/**
 * Deterministic English + Hindi + Hinglish heuristic fallback for executive structured extraction
 * when LiteRT-LM is unavailable, plus currency/question enrichment alongside LLM extraction.
 */
object LocalExecutiveHeuristicExtractor {

    private val AMOUNT_REGEX = Regex(
        """((?:₹|rs\.?|inr|\$|usd|eur|€)\s*\d[\d,.]*(?:\s*(?:crore|cr|lakh|lakhs|million|mn|m|billion|bn|b|k|thousand))?|\d[\d,.]*\s*(?:crore|cr|lakh|lakhs|million|bn|%|percent|equity|stake))""",
        RegexOption.IGNORE_CASE
    )

    private val DECISION_MARKERS = listOf(
        "decided to", "we decided", "we agreed", "agreed to", "finalized", "approved",
        "locked in", "going ahead with", "will proceed with", "faisla", "फैसला", "तय हुआ"
    )

    private val COMMITMENT_MARKERS = listOf(
        "i promised", "promised ", "i will send", "i'll send", "i will share", "i'll share",
        "i need to ", "i have to ", "i will call", "i'll call", "we will send",
        "bhej dunga", "bhej dungi", "kar dunga", "वादा", "भेज दूंगा", "कॉल करना"
    )

    private val OPPORTUNITY_MARKERS = listOf(
        "invest", "investing", "fundraising", "fundraise", "raising ", "series a", "series b",
        "seed round", "acquisition", "acquire", "partnership", "deal ", "valuation", "term sheet"
    )

    private val RISK_MARKERS = listOf(
        "risk", "blocker", "concern", "legal issue", "regulatory", "lawsuit", "delay",
        "shortfall", "burn rate", "runway", "compliance", "threat", "problem", "जोखिम", "खतरा"
    )

    private val PROMISED_RECIPIENT_REGEX = Regex("""promised\s+([A-Z][a-z]{1,20})""")

    private val NUMBER_PARSE_REGEX = Regex("""(\d+(?:\.\d+)?)""")

    private val PERSON_AT_COMPANY_REGEX = Regex(
        """\b([A-Z][a-z]{1,18}(?:\s+[A-Z][a-z]{1,18})?)\s*,?\s+(?:the\s+)?(co-?founder|founder|ceo|cto|cfo|coo|partner|director|vp|advisor|investor|head)\s+(?:of|at)\s+([A-Z][A-Za-z0-9&.\-]*(?:\s+[A-Z][A-Za-z0-9&.\-]*){0,4})"""
    )

    private val MET_PERSON_FROM_REGEX = Regex(
        """\b(?:met|with|called|spoke\s+(?:to|with)|talked\s+(?:to|with)|introduced\s+to|from)\s+([A-Z][a-z]{1,18}(?:\s+[A-Z][a-z]{1,18})?)(?:\s+(?:from|at|of)\s+([A-Z][A-Za-z0-9&.\-]*(?:\s+[A-Z][A-Za-z0-9&.\-]*){0,3}))?"""
    )

    private val COMPANY_SUFFIX_EXTRACT_REGEX = Regex(
        """\b([A-Z][A-Za-z0-9&\-]*(?:\s+[A-Z][A-Za-z0-9&\-]*){0,3}\s+(?:Technologies\s+Private\s+Limited|Private\s+Limited|Pvt\.?\s*Ltd\.?|Limited|Ltd\.?|Inc\.?|LLC|LLP|Corp\.?|Ventures|Capital|Partners|Labs|Technologies|Group))\b"""
    )

    private val INVEST_IN_COMPANY_REGEX = Regex(
        """\b(?:invest(?:ing)?\s+in|acquir(?:e|ing)|valuation\s+of|revenue\s+(?:of|is\s+for))\s+([A-Z][A-Za-z0-9&\-]*(?:\s+[A-Z][A-Za-z0-9&\-]*){0,3})"""
    )

    fun extract(
        transcriptText: String,
        timestampMs: Long,
        captureMode: CaptureMode = CaptureMode.AMBIENT,
        speakerLabel: String? = null
    ): ExecutiveExtractionBundle {
        val clean = transcriptText.trim()
        if (clean.isBlank()) return ExecutiveExtractionBundle()

        val sentences = clean.split(Regex("(?<=[.!?।])\\s+|\\n+"))
            .map { it.trim() }
            .filter { it.length >= 4 }

        val decisions = mutableListOf<DecisionDraft>()
        val commitments = mutableListOf<CommitmentDraft>()
        val opportunities = mutableListOf<OpportunityDraft>()
        val risks = mutableListOf<RiskDraft>()
        val financials = mutableListOf<FinancialRecordDraft>()
        val questions = mutableListOf<OpenQuestionDraft>()
        val people = mutableListOf<PersonDraft>()
        val companies = mutableListOf<CompanyDraft>()
        val relationships = mutableListOf<RelationshipDraft>()

        for (s in sentences) {
            val lower = s.lowercase()
            val sentencePeople = mutableListOf<String>()
            val sentenceCompanies = mutableListOf<String>()

            COMPANY_SUFFIX_EXTRACT_REGEX.findAll(s).forEach { m ->
                val cname = m.groupValues[1].trim()
                if (!EntityNormalizer.isJunkName(cname)) {
                    sentenceCompanies.add(cname)
                    companies.add(CompanyDraft(name = cname, quoteText = s, confidence = 0.78f))
                }
            }
            INVEST_IN_COMPANY_REGEX.findAll(s).forEach { m ->
                val cname = m.groupValues[1].trim()
                if (!EntityNormalizer.isJunkName(cname)) {
                    sentenceCompanies.add(cname)
                    companies.add(CompanyDraft(name = cname, quoteText = s, confidence = 0.73f))
                }
            }
            PERSON_AT_COMPANY_REGEX.findAll(s).forEach { m ->
                val pName = m.groupValues[1].trim()
                val role = m.groupValues[2].trim()
                val comp = m.groupValues[3].trim()
                if (!EntityNormalizer.isJunkName(pName) && !EntityNormalizer.isJunkName(comp)) {
                    sentencePeople.add(pName)
                    sentenceCompanies.add(comp)
                    people.add(
                        PersonDraft(
                            name = pName,
                            organization = comp,
                            designation = role.replaceFirstChar { it.uppercase() },
                            roleLabel = role.replaceFirstChar { it.uppercase() },
                            quoteText = s,
                            confidence = 0.80f
                        )
                    )
                    companies.add(CompanyDraft(name = comp, quoteText = s, confidence = 0.78f))
                    val relType = when {
                        role.contains("co-founder", true) || role.contains("cofounder", true) -> RelationshipType.CO_FOUNDER
                        role.contains("founder", true) -> RelationshipType.FOUNDER_OF
                        role.contains("investor", true) -> RelationshipType.INVESTOR_IN
                        role.contains("advisor", true) -> RelationshipType.ADVISOR_TO
                        else -> RelationshipType.WORKS_AT
                    }
                    relationships.add(
                        RelationshipDraft(
                            fromName = pName,
                            fromType = EntityKind.PERSON,
                            toName = comp,
                            toType = EntityKind.COMPANY,
                            relationshipType = relType,
                            description = role,
                            quoteText = s,
                            confidence = 0.78f
                        )
                    )
                }
            }
            MET_PERSON_FROM_REGEX.findAll(s).forEach { m ->
                val pName = m.groupValues[1].trim()
                val comp = m.groupValues[2].trim()
                if (!EntityNormalizer.isJunkName(pName)) {
                    sentencePeople.add(pName)
                    if (comp.isNotBlank() && !EntityNormalizer.isJunkName(comp)) {
                        sentenceCompanies.add(comp)
                        companies.add(CompanyDraft(name = comp, quoteText = s, confidence = 0.75f))
                        relationships.add(
                            RelationshipDraft(
                                fromName = pName,
                                fromType = EntityKind.PERSON,
                                toName = comp,
                                toType = EntityKind.COMPANY,
                                relationshipType = RelationshipType.WORKS_AT,
                                quoteText = s,
                                confidence = 0.74f
                            )
                        )
                    }
                    people.add(
                        PersonDraft(
                            name = pName,
                            organization = if (!EntityNormalizer.isJunkName(comp)) comp else "",
                            quoteText = s,
                            confidence = 0.74f
                        )
                    )
                }
            }
            PROMISED_RECIPIENT_REGEX.find(s)?.groupValues?.getOrNull(1)?.trim()?.let { rec ->
                if (!EntityNormalizer.isJunkName(rec)) {
                    sentencePeople.add(rec)
                    people.add(PersonDraft(name = rec, quoteText = s, confidence = 0.75f))
                }
            }
            val primarySentenceEntity = sentenceCompanies.firstOrNull() ?: sentencePeople.firstOrNull()

            // Financial amounts
            AMOUNT_REGEX.findAll(s).forEach { match ->
                val rawAmt = match.value.trim()
                val metric = classifyFinancialMetric(lower, rawAmt)
                val currency = detectCurrency(rawAmt, lower)
                val parsedNum = NUMBER_PARSE_REGEX.find(rawAmt.replace(",", ""))?.value?.toDoubleOrNull()
                financials.add(
                    FinancialRecordDraft(
                        metricType = metric,
                        amountValue = parsedNum,
                        currency = currency,
                        rawAmountText = rawAmt,
                        periodLabel = extractPeriodHint(lower),
                        relatedEntityName = primarySentenceEntity,
                        statementKind = if (SemanticAttributionGuard.isTentativeOrHedged(lower)) {
                            StatementKind.TENTATIVE
                        } else {
                            StatementKind.CLAIMED
                        },
                        originalStatement = s,
                        confidence = 0.78f,
                        verificationStatus = VerificationStatus.UNVERIFIED
                    )
                )
            }

            // Commitments
            if (COMMITMENT_MARKERS.any { lower.contains(it) }) {
                val parsedDue = DueTimeParser.parseDueTime(dueLabel = null, fallbackText = s, referenceMs = timestampMs)
                val recipient = PROMISED_RECIPIENT_REGEX.find(s)?.groupValues?.getOrNull(1)
                commitments.add(
                    CommitmentDraft(
                        ownerRole = if (captureMode == CaptureMode.VOICE_JOURNAL || lower.contains("i ") || lower.contains("i'll")) {
                            CommitmentOwnerRole.PRINCIPAL
                        } else {
                            CommitmentOwnerRole.UNKNOWN
                        },
                        ownerName = speakerLabel ?: "Principal",
                        recipientName = recipient,
                        actionText = s,
                        dueAtMs = parsedDue?.dueAtMs,
                        dueLabel = parsedDue?.formattedLabel,
                        quoteText = s,
                        confidence = 0.76f,
                        verificationStatus = VerificationStatus.EXTRACTED
                    )
                )
            }

            // Decisions vs ideas
            if (DECISION_MARKERS.any { lower.contains(it) } ||
                SemanticAttributionGuard.isSuggestionOrDiscussion(lower)
            ) {
                decisions.add(
                    DecisionDraft(
                        title = s.take(90),
                        description = s,
                        ownerName = speakerLabel,
                        attributionType = if (SemanticAttributionGuard.isTentativeOrHedged(lower) ||
                            SemanticAttributionGuard.isSuggestionOrDiscussion(lower)
                        ) {
                            DecisionAttributionType.IDEA
                        } else {
                            DecisionAttributionType.DECISION
                        },
                        status = if (SemanticAttributionGuard.isTentativeOrHedged(lower)) {
                            DecisionStatus.PROPOSED
                        } else {
                            DecisionStatus.DECIDED
                        },
                        quoteText = s,
                        confidence = 0.74f
                    )
                )
            }

            // Opportunities
            if (OPPORTUNITY_MARKERS.any { lower.contains(it) }) {
                val isInvestment = lower.contains("invest") || lower.contains("valuation") ||
                    lower.contains("fund") || lower.contains("series") || lower.contains("round") ||
                    lower.contains("acquisition") || lower.contains("equity")
                val amtHint = AMOUNT_REGEX.find(s)?.value?.trim()
                opportunities.add(
                    OpportunityDraft(
                        title = s.take(90),
                        description = s,
                        opportunityType = if (isInvestment) OpportunityType.INVESTMENT else OpportunityType.BUSINESS,
                        relatedEntityName = primarySentenceEntity,
                        potentialValueText = amtHint,
                        stage = if (SemanticAttributionGuard.isTentativeOrHedged(lower)) OpportunityStage.EXPLORING else OpportunityStage.MENTIONED,
                        quoteText = s,
                        confidence = 0.72f,
                        verificationStatus = VerificationStatus.UNVERIFIED
                    )
                )
            }

            // Risks
            if (RISK_MARKERS.any { lower.contains(it) }) {
                val sev = when {
                    lower.contains("critical") || lower.contains("lawsuit") || lower.contains("urgent") -> RiskSeverity.HIGH
                    lower.contains("minor") || lower.contains("low") -> RiskSeverity.LOW
                    else -> RiskSeverity.MEDIUM
                }
                risks.add(
                    RiskDraft(
                        description = s,
                        relatedEntityName = primarySentenceEntity,
                        severity = sev,
                        quoteText = s,
                        confidence = 0.72f,
                        verificationStatus = VerificationStatus.UNVERIFIED
                    )
                )
            }

            // Open Questions
            if (s.endsWith("?") || lower.contains("need to check") || lower.contains("need to confirm") || lower.contains("kitna hai")) {
                questions.add(
                    OpenQuestionDraft(
                        questionText = s,
                        quoteText = s,
                        confidence = 0.74f,
                        verificationStatus = VerificationStatus.EXTRACTED
                    )
                )
            }
        }

        val raw = ExecutiveExtractionBundle(
            decisions = decisions.take(4),
            commitments = commitments.take(4),
            opportunities = opportunities.take(3),
            risks = risks.take(4),
            financials = financials.take(5),
            questions = questions.take(4),
            people = people.take(6),
            companies = companies.take(6),
            relationships = relationships.take(6)
        )
        return SemanticAttributionGuard.sanitize(raw, clean, captureMode, speakerLabel)
    }

    private fun classifyFinancialMetric(lower: String, rawAmt: String): FinancialMetricType = when {
        rawAmt.contains("%") || lower.contains("equity") || lower.contains("stake") || lower.contains("ownership") ->
            FinancialMetricType.OWNERSHIP_PCT
        lower.contains("valuation") || lower.contains("valued at") -> FinancialMetricType.VALUATION
        lower.contains("revenue") || lower.contains("arr") || lower.contains("mrr") || lower.contains("sales") ->
            FinancialMetricType.REVENUE
        lower.contains("raising") || lower.contains("looking for") || lower.contains("funding") || lower.contains("fundraise") ->
            FinancialMetricType.FUNDING_ASK
        lower.contains("invest") -> FinancialMetricType.INVESTMENT_AMOUNT
        lower.contains("cost") || lower.contains("expense") || lower.contains("burn") -> FinancialMetricType.COST
        else -> FinancialMetricType.OTHER
    }

    private fun detectCurrency(rawAmt: String, lower: String): String {
        val rLower = rawAmt.lowercase()
        return when {
            rLower.contains("₹") || rLower.contains("rs") || rLower.contains("inr") ||
                rLower.contains("crore") || rLower.contains("cr") || rLower.contains("lakh") -> "INR"
            rLower.contains("$") || rLower.contains("usd") -> "USD"
            rLower.contains("€") || rLower.contains("eur") -> "EUR"
            rLower.contains("%") || rLower.contains("percent") -> "PCT"
            lower.contains("rupee") -> "INR"
            else -> ""
        }
    }

    private fun extractPeriodHint(lower: String): String? {
        return when {
            lower.contains("arr") || lower.contains("annual") || lower.contains("per year") -> "Annual"
            lower.contains("mrr") || lower.contains("monthly") || lower.contains("per month") -> "Monthly"
            lower.contains("fy2") -> Regex("fy\\d{2,4}", RegexOption.IGNORE_CASE).find(lower)?.value?.uppercase()
            lower.contains("q1") || lower.contains("q2") || lower.contains("q3") || lower.contains("q4") ->
                Regex("q[1-4](?:\\s*\\d{4})?", RegexOption.IGNORE_CASE).find(lower)?.value?.uppercase()
            else -> null
        }
    }
}
