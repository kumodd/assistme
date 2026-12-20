package com.personalai.primary.executive

import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.FinancialMetricType
import com.personalai.primary.memory.AskConversationTurn
import com.personalai.primary.memory.DueTimeParser
import com.personalai.primary.memory.TemporalWindow
import kotlin.math.abs

enum class ExecutiveQueryIntent(val displayLabel: String) {
    EXECUTION_COMMITMENTS("Execution & Commitments"),
    FINANCIAL_NUMERIC("Financial & Numeric"),
    INVESTMENT_PIPELINE("Investment & Deals"),
    STRATEGIC_DECISIONS("Strategic & Decisions"),
    PERSON_RELATIONSHIP("People & Relationships"),
    MEETING_RECALL("Meeting Recall"),
    GENERAL_MEMORY("Executive Memory")
}

enum class RetrievalChannel(val displayLabel: String) {
    STRUCTURED_COMMITMENTS("Commitments & Tasks"),
    STRUCTURED_DECISIONS("Decisions"),
    STRUCTURED_FINANCIALS("Financial Records"),
    STRUCTURED_OPPORTUNITIES("Opportunities & Deals"),
    STRUCTURED_RISKS("Risks & Blockers"),
    STRUCTURED_QUESTIONS("Open Questions"),
    ENTITY_GRAPH("People & Companies"),
    MEETING_SUMMARIES("Meeting Digests"),
    VECTOR_SEMANTIC("Vector Memory"),
    TRANSCRIPT_FTS_RAG("Transcript FTS & Chunks")
}

data class FinancialNumericHint(
    val rawText: String,
    val numberValue: Double?,
    val normalizedInrApprox: Double?,
    val unitToken: String?,
    val metricHint: FinancialMetricType?
)

data class ClassifiedExecutiveQuery(
    val originalQuestion: String,
    val expandedQuestion: String,
    val primaryIntent: ExecutiveQueryIntent,
    val secondaryIntents: Set<ExecutiveQueryIntent>,
    val channels: Set<RetrievalChannel>,
    val queryTokens: List<String>,
    val entityNameHints: List<String>,
    val financialHints: List<FinancialNumericHint>,
    val temporalWindow: TemporalWindow?,
    val principalOnlyCommitments: Boolean,
    val overdueOnly: Boolean,
    val deferredDecisionsOnly: Boolean,
    val dueDiligenceOnly: Boolean,
    val recurringProblemsQuery: Boolean,
    val latestMeetingQuery: Boolean,
    val isBroadStructuredListing: Boolean,
    val targetCaptureModes: Set<CaptureMode> = emptySet(),
    val includeManualNotesOnly: Boolean = false,
    val summaryOverviewQuery: Boolean = false,
    val isCalendarOrCatalogMetaQuery: Boolean = false,
    val isFollowUpTurn: Boolean = false,
    val carryOverSessionIds: Set<String> = emptySet(),
    val carryOverTranscriptIds: Set<String> = emptySet(),
    val pinnedSessionId: String? = null
)

/**
 * Pure JVM intent classifier & multi-channel query router for Sunbo's Executive AI Assistant.
 * Routes questions across relational tables, entity graph, meeting digests, vector similarity,
 * and full-text transcript search without cloud dependencies.
 */
object ExecutiveQueryClassifier {

    private val QUERY_STOPWORDS = setOf(
        "what", "did", "when", "where", "who", "whom", "whose", "which", "how", "why",
        "the", "this", "that", "these", "those", "about", "with", "from", "have", "has", "had",
        "were", "was", "are", "for", "and", "or", "any", "anyone", "mention", "mentioned",
        "discuss", "discussed", "talk", "talked", "spoke", "tell", "told", "said", "say",
        "yesterday", "today", "tomorrow", "week", "month", "year", "last", "previous", "recent",
        "coming", "upcoming", "summarize", "summary", "happened", "conversations", "conversation",
        "my", "me", "i", "we", "our", "you", "your", "he", "him", "his", "she", "her",
        "they", "them", "their", "to", "in", "on", "at", "of", "is", "it", "its", "do", "does",
        "am", "be", "been", "being", "if", "an", "as", "by", "supposed", "need", "require",
        "pending", "open", "overdue", "due", "keep", "please", "give", "show", "list",
        "company", "companies", "deal", "deals", "decision", "decisions", "commitment",
        "commitments", "task", "tasks", "promise", "promised", "looking", "founder", "person",
        "people", "valuation", "revenue", "funding", "fundraising", "investment", "opportunity",
        "opportunities", "risk", "risks", "problem", "problems", "issue", "issues", "blocker",
        "blockers", "project", "projects", "meeting", "meetings", "unresolved", "postponed",
        "deferred", "recurring", "attention", "important", "waiting", "response", "kya", "kisne",
        "kab", "kaha", "kaun", "kitna", "batao", "baat", "hui", "maine", "humne",
        // Prompt-formatting & timeline-action words that must never trigger entity-constraint filtering
        "all", "every", "everything", "key", "takeaway", "takeaways", "transcript", "transcripts",
        "crisp", "concise", "brief", "detailed", "structured", "format", "formatted",
        "markdown", "bullet", "bullets", "heading", "headings", "checklist", "table", "json", "csv",
        "action", "actions", "item", "items", "owner", "owners", "deadline", "deadlines",
        "email", "draft", "quote", "quotes", "verbatim", "timeline", "note", "notes", "session", "sessions",
        "recap", "overview", "highlights", "highlight", "confirmed", "tentative", "idea", "ideas",
        "objection", "objections", "next", "step", "steps", "follow", "up", "date", "dates", "time",
        "separate", "extract", "pull", "focusing", "regarding", "explain", "context", "including"
    )

    private val PRONOUN_FOLLOW_UP_WORDS = setOf(
        "he", "him", "his", "she", "her", "they", "them", "their", "that", "those",
        "this", "these", "it", "its", "there", "first", "second", "third", "last",
        "same", "also", "more", "else", "point", "agenda", "draft", "convert", "explain",
        "elaborate", "company", "founder", "person", "deal", "again", "both",
        "उसने", "उनका", "उस", "वो", "यह", "इसके"
    )

    private val CURRENCY_UNIT_REGEX = Regex(
        """(₹|rs\.?|inr|\$|usd|eur|€|£)?\s*(\d+(?:[.,]\d+)?)\s*(crores?|cr|lakhs?|lac|lacs|millions?|mn|m|billions?|bn|b|k|%|percent)?""",
        RegexOption.IGNORE_CASE
    )

    private val PREP_ENTITY_REGEX = Regex(
        """\b(?:with|promise|promised|to|about|from|regarding|for|told|asked|met|company|founder|investor|partner|at)\s+([A-Za-z][A-Za-z0-9.&'-]{1,28}(?:\s+[A-Za-z][A-Za-z0-9.&'-]{1,24})?)"""
    )

    private val CAPITALIZED_ENTITY_REGEX = Regex(
        """\b([A-Z][A-Za-z0-9.&'-]{1,24}(?:\s+[A-Z][A-Za-z0-9.&'-]{1,24}){0,2})\b"""
    )

    fun classify(
        question: String,
        nowMs: Long = System.currentTimeMillis(),
        priorTurns: List<AskConversationTurn> = emptyList(),
        sessionId: String? = null
    ): ClassifiedExecutiveQuery {
        val original = question.trim()
        val isFollowUp = isFollowUpQuestion(original, priorTurns)
        val expanded = if (isFollowUp) expandFollowUpQuery(original, priorTurns) else original
        val qLower = original.lowercase()
        val expLower = expanded.lowercase()

        var temporal = DueTimeParser.parseTemporalQueryWindowLabeled(original, nowMs)
            ?.let { TemporalWindow(it.first, it.second, it.third) }
        if (temporal == null && isFollowUp) {
            temporal = priorTurns.asReversed().firstNotNullOfOrNull { turn ->
                val lbl = turn.temporalLabel?.takeIf { it.isNotBlank() }
                (lbl?.let { DueTimeParser.parseTemporalQueryWindowLabeled(it, nowMs) }
                    ?: DueTimeParser.parseTemporalQueryWindowLabeled(turn.question, nowMs))
                    ?.let { TemporalWindow(it.first, it.second, it.third) }
            }
        }
        if (temporal == null) {
            temporal = DueTimeParser.parseTemporalQueryWindowLabeled(expanded, nowMs)
                ?.let { TemporalWindow(it.first, it.second, it.third) }
        }

        val financialHints = extractFinancialHints(expanded)
        val entityHints = extractEntityHints(original, expanded)
        val queryTokens = tokenizeForRetrieval(expanded)

        val scores = linkedMapOf<ExecutiveQueryIntent, Int>()
        fun bump(intent: ExecutiveQueryIntent, points: Int) {
            scores[intent] = (scores[intent] ?: 0) + points
        }

        // Execution & Commitments cues
        val executionCues = listOf(
            "supposed to do", "to do", "todo", "to-do", "commitment", "commitments",
            "promise", "promised", "pending", "overdue", "deadline", "deadlines",
            "waiting for my response", "waiting for response", "action item", "action items",
            "follow up", "follow-up", "remind", "owe", "task", "tasks", "वादा", "काम"
        )
        executionCues.forEach { if (expLower.contains(it)) bump(ExecutiveQueryIntent.EXECUTION_COMMITMENTS, 3) }
        if (qLower.contains("supposed to do") || qLower.contains("did i promise") || qLower.contains("overdue")) {
            bump(ExecutiveQueryIntent.EXECUTION_COMMITMENTS, 4)
        }

        // Financial & Numeric cues
        val financialCues = listOf(
            "valuation", "revenue", "arr", "mrr", "funding", "fundraising", "raise",
            "looking for", "invest", "investment amount", "ticket", "burn", "cost",
            "profit", "margin", "equity", "ownership", "stake", "crore", "lakh", "lac",
            "million", "billion", "rupees", "inr", "usd", "how much", "₹", "$"
        )
        financialCues.forEach { if (expLower.contains(it)) bump(ExecutiveQueryIntent.FINANCIAL_NUMERIC, 3) }
        if (financialHints.any { it.numberValue != null }) {
            bump(ExecutiveQueryIntent.FINANCIAL_NUMERIC, 5)
        }

        // Investment Pipeline cues
        val investmentCues = listOf(
            "investment", "opportunities", "opportunity", "fundraising", "fundraise",
            "deal", "deals", "due diligence", "thesis", "term sheet", "angel",
            "investor", "venture", "cap table", "pipeline", "founder", "risks"
        )
        investmentCues.forEach { if (expLower.contains(it)) bump(ExecutiveQueryIntent.INVESTMENT_PIPELINE, 3) }
        if (qLower.contains("investment opportunit") || qLower.contains("due diligence") || qLower.contains("deals")) {
            bump(ExecutiveQueryIntent.INVESTMENT_PIPELINE, 4)
        }

        // Strategic & Decisions cues
        val strategicCues = listOf(
            "decision", "decisions", "decided", "postponed", "deferred", "delayed",
            "revisit", "recurring", "keep recurring", "problem", "problems", "issue",
            "issues", "blocker", "blockers", "bottleneck", "unresolved", "priority",
            "priorities", "attention", "strategy", "strategic", "risk", "risks", "फैसला"
        )
        strategicCues.forEach { if (expLower.contains(it)) bump(ExecutiveQueryIntent.STRATEGIC_DECISIONS, 3) }
        if (qLower.contains("postponed") || qLower.contains("recurring") || qLower.contains("blockers")) {
            bump(ExecutiveQueryIntent.STRATEGIC_DECISIONS, 4)
        }

        // Meeting Recall cues
        val meetingCues = listOf(
            "previous meeting", "last meeting", "recent meeting", "latest meeting",
            "in my meeting", "in the meeting", "during the meeting", "what happened in",
            "meeting summary", "minutes", "agenda", "attendees", "participants", "मीटिंग"
        )
        meetingCues.forEach { if (expLower.contains(it)) bump(ExecutiveQueryIntent.MEETING_RECALL, 4) }

        // Person & Relationship cues
        val personCues = listOf(
            "discuss with", "talk with", "talk to", "spoke with", "meet with",
            "who is", "relationship", "background on", "profile of", "working on",
            "did i promise", "tell me about", "told me"
        )
        personCues.forEach { if (expLower.contains(it)) bump(ExecutiveQueryIntent.PERSON_RELATIONSHIP, 3) }
        if (entityHints.isNotEmpty()) {
            bump(ExecutiveQueryIntent.PERSON_RELATIONSHIP, 2)
        }

        val sortedIntents = scores.entries
            .sortedByDescending { it.value }
            .map { it.key }
        val primaryIntent = sortedIntents.firstOrNull() ?: ExecutiveQueryIntent.GENERAL_MEMORY
        val primaryScore = scores[primaryIntent] ?: 0
        val secondaryIntents = scores.entries
            .filter { it.key != primaryIntent && it.value >= 3 && it.value >= (primaryScore / 2) }
            .map { it.key }
            .toSet()

        val allActiveIntents = setOf(primaryIntent) + secondaryIntents
        val channels = LinkedHashSet<RetrievalChannel>()

        if (ExecutiveQueryIntent.EXECUTION_COMMITMENTS in allActiveIntents) {
            channels += RetrievalChannel.STRUCTURED_COMMITMENTS
            channels += RetrievalChannel.STRUCTURED_QUESTIONS
        }
        if (ExecutiveQueryIntent.FINANCIAL_NUMERIC in allActiveIntents) {
            channels += RetrievalChannel.STRUCTURED_FINANCIALS
            channels += RetrievalChannel.STRUCTURED_OPPORTUNITIES
            channels += RetrievalChannel.ENTITY_GRAPH
        }
        if (ExecutiveQueryIntent.INVESTMENT_PIPELINE in allActiveIntents) {
            channels += RetrievalChannel.STRUCTURED_OPPORTUNITIES
            channels += RetrievalChannel.STRUCTURED_FINANCIALS
            channels += RetrievalChannel.STRUCTURED_RISKS
            channels += RetrievalChannel.ENTITY_GRAPH
        }
        if (ExecutiveQueryIntent.STRATEGIC_DECISIONS in allActiveIntents) {
            channels += RetrievalChannel.STRUCTURED_DECISIONS
            channels += RetrievalChannel.STRUCTURED_RISKS
            channels += RetrievalChannel.STRUCTURED_QUESTIONS
        }
        if (ExecutiveQueryIntent.PERSON_RELATIONSHIP in allActiveIntents || entityHints.isNotEmpty()) {
            channels += RetrievalChannel.ENTITY_GRAPH
            channels += RetrievalChannel.STRUCTURED_COMMITMENTS
            channels += RetrievalChannel.STRUCTURED_DECISIONS
            channels += RetrievalChannel.STRUCTURED_OPPORTUNITIES
            channels += RetrievalChannel.STRUCTURED_FINANCIALS
        }
        if (ExecutiveQueryIntent.MEETING_RECALL in allActiveIntents || temporal != null) {
            channels += RetrievalChannel.MEETING_SUMMARIES
        }

        // General / open-ended questions also scan commitments + decisions + risks lightly alongside vector + FTS
        if (primaryIntent == ExecutiveQueryIntent.GENERAL_MEMORY) {
            channels += RetrievalChannel.STRUCTURED_COMMITMENTS
            channels += RetrievalChannel.STRUCTURED_DECISIONS
            channels += RetrievalChannel.STRUCTURED_FINANCIALS
            channels += RetrievalChannel.STRUCTURED_OPPORTUNITIES
            channels += RetrievalChannel.ENTITY_GRAPH
            channels += RetrievalChannel.MEETING_SUMMARIES
        }
        channels += RetrievalChannel.VECTOR_SEMANTIC
        channels += RetrievalChannel.TRANSCRIPT_FTS_RAG

        val principalOnlyCommitments = listOf(
            "did i promise", "i promised", "have i promised", "my commitments",
            "my promises", "am i supposed to", "what do i owe"
        ).any { qLower.contains(it) }
        val overdueOnly = qLower.contains("overdue") || qLower.contains("missed deadline") || qLower.contains("late")
        val deferredDecisionsOnly = listOf("postponed", "deferred", "delayed", "unresolved", "pending decision")
            .any { qLower.contains(it) }
        val dueDiligenceOnly = qLower.contains("due diligence") || qLower.contains("diligence")
        val recurringProblemsQuery = listOf("recurring", "keep happening", "repeated", "chronic", "keep coming up")
            .any { qLower.contains(it) }
        val latestMeetingQuery = listOf("previous meeting", "last meeting", "latest meeting", "most recent meeting")
            .any { qLower.contains(it) }
        val summaryOverviewQuery = listOf(
            "summarize", "summary", "recap", "overview", "highlights", "entire meeting",
            "whole meeting", "full meeting", "everything discussed", "all points",
            "what all happened", "list all", "brief me"
        ).any { qLower.contains(it) } || latestMeetingQuery

        val targetModes = linkedSetOf<CaptureMode>()
        if (listOf("meeting", "meetings", "standup", "boardroom", "call with", "मीटिंग").any { qLower.contains(it) }) {
            targetModes += CaptureMode.MEETING
        }
        if (listOf("voice journal", "journal", "diary", "personal reflection").any { qLower.contains(it) }) {
            targetModes += CaptureMode.VOICE_JOURNAL
        }
        if (listOf("quick capture", "quick note", "voice memo").any { qLower.contains(it) }) {
            targetModes += CaptureMode.QUICK_CAPTURE
        }
        if (listOf("ambient", "background recording", "background audio").any { qLower.contains(it) }) {
            targetModes += CaptureMode.AMBIENT
        }
        val includeManualNotesOnly = listOf("manual note", "typed note", "written note", "text note").any { qLower.contains(it) }

        val isCalendarOrCatalogMetaQuery = listOf(
            "what day is today", "what day is it", "what day, date", "what's the date", "what is the date",
            "what date is it", "what date is today", "what time is it", "date and time",
            "which week", "which day", "how many meetings", "how many notes",
            "how many recordings", "how many sessions", "list my meetings", "list all my meetings",
            "list meetings", "list sessions", "list all sessions", "list all my sessions",
            "which meetings did i", "what meetings did i"
        ).any { qLower.contains(it) }

        val carrySessions = if (isFollowUp) {
            priorTurns.takeLast(4).flatMap { it.citedSessionIds }.filter { it.isNotBlank() }.toSet()
        } else emptySet()
        val carryTranscripts = if (isFollowUp) {
            priorTurns.takeLast(4).flatMap { it.citedTranscriptIds }.filter { it.isNotBlank() }.toSet()
        } else emptySet()

        val isBroadListing = primaryIntent in setOf(
            ExecutiveQueryIntent.EXECUTION_COMMITMENTS,
            ExecutiveQueryIntent.INVESTMENT_PIPELINE,
            ExecutiveQueryIntent.STRATEGIC_DECISIONS,
            ExecutiveQueryIntent.MEETING_RECALL
        ) && entityHints.isEmpty() && financialHints.none { it.numberValue != null }

        return ClassifiedExecutiveQuery(
            originalQuestion = original,
            expandedQuestion = expanded,
            primaryIntent = primaryIntent,
            secondaryIntents = secondaryIntents,
            channels = channels,
            queryTokens = queryTokens,
            entityNameHints = entityHints,
            financialHints = financialHints,
            temporalWindow = temporal,
            principalOnlyCommitments = principalOnlyCommitments,
            overdueOnly = overdueOnly,
            deferredDecisionsOnly = deferredDecisionsOnly,
            dueDiligenceOnly = dueDiligenceOnly,
            recurringProblemsQuery = recurringProblemsQuery,
            latestMeetingQuery = latestMeetingQuery,
            isBroadStructuredListing = isBroadListing,
            targetCaptureModes = targetModes,
            includeManualNotesOnly = includeManualNotesOnly,
            summaryOverviewQuery = summaryOverviewQuery || (!sessionId.isNullOrBlank() && qLower.split(Regex("\\s+")).size <= 8),
            isCalendarOrCatalogMetaQuery = isCalendarOrCatalogMetaQuery,
            isFollowUpTurn = isFollowUp,
            carryOverSessionIds = carrySessions,
            carryOverTranscriptIds = carryTranscripts,
            pinnedSessionId = sessionId?.takeIf { it.isNotBlank() }
        )
    }

    internal fun isFollowUpQuestion(
        question: String,
        priorTurns: List<AskConversationTurn>
    ): Boolean {
        if (priorTurns.isEmpty()) return false
        val lower = question.trim().lowercase()
        val words = lower.split(Regex("\\s+")).map { it.trim(',', '.', '?', '!', ':', ';') }.filter { it.isNotEmpty() }
        val explicitCues = listOf("what about", "how about", "and what", "what else", "tell me more", "based on this", "from that")
        return words.size <= 8 || words.any { it in PRONOUN_FOLLOW_UP_WORDS } || explicitCues.any { lower.contains(it) }
    }

    internal fun expandFollowUpQuery(
        question: String,
        priorTurns: List<AskConversationTurn>
    ): String {
        if (!isFollowUpQuestion(question, priorTurns)) return question
        val recentTurns = priorTurns.takeLast(3).reversed()
        val carryCapitalized = mutableListOf<String>()
        val carryTokens = mutableListOf<String>()
        for (turn in recentTurns) {
            val snippet = "${turn.question} ${turn.answer.take(280)}"
            CAPITALIZED_ENTITY_REGEX.findAll(snippet)
                .map { it.groupValues[1].trim() }
                .filter { candidate -> !EntityNormalizer.isJunkName(candidate) && candidate.lowercase() !in QUERY_STOPWORDS }
                .forEach { if (it !in carryCapitalized) carryCapitalized += it }
            tokenizeForRetrieval(snippet).forEach { if (it !in carryTokens) carryTokens += it }
        }
        val extra = (carryCapitalized.take(5) + carryTokens.take(7)).distinct().joinToString(" ")
        return if (extra.isBlank()) question else "$question ($extra)"
    }

    internal fun extractFinancialHints(text: String): List<FinancialNumericHint> {
        val hints = mutableListOf<FinancialNumericHint>()
        val lower = text.lowercase()
        val metricHint = when {
            lower.contains("valuation") -> FinancialMetricType.VALUATION
            lower.contains("revenue") || lower.contains("arr") || lower.contains("mrr") -> FinancialMetricType.REVENUE
            lower.contains("funding") || lower.contains("fundraising") || lower.contains("raise") || lower.contains("looking for") -> FinancialMetricType.FUNDING_ASK
            lower.contains("invest") || lower.contains("ticket") -> FinancialMetricType.INVESTMENT_AMOUNT
            lower.contains("cost") || lower.contains("burn") || lower.contains("expense") -> FinancialMetricType.COST
            lower.contains("ownership") || lower.contains("equity") || lower.contains("stake") -> FinancialMetricType.OWNERSHIP_PCT
            else -> null
        }

        for (m in CURRENCY_UNIT_REGEX.findAll(text)) {
            val currencySym = m.groupValues[1].trim()
            val numStr = m.groupValues[2].replace(",", "")
            val unit = m.groupValues[3].trim().lowercase().takeIf { it.isNotEmpty() }
            val value = numStr.toDoubleOrNull() ?: continue
            // Require either a currency symbol or scale unit so stray dates/years aren't treated as currency
            val hasScaleOrCurrency = currencySym.isNotEmpty() || unit != null
            if (!hasScaleOrCurrency && value >= 1900 && value <= 2100) continue
            if (!hasScaleOrCurrency && metricHint == null) continue

            val multiplier = when {
                unit == null -> 1.0
                unit.startsWith("cr") -> 10_000_000.0
                unit.startsWith("lac") || unit.startsWith("lakh") -> 100_000.0
                unit == "m" || unit.startsWith("million") || unit == "mn" -> 1_000_000.0
                unit == "b" || unit.startsWith("billion") || unit == "bn" -> 1_000_000_000.0
                unit == "k" -> 1_000.0
                else -> 1.0
            }
            val approxInr = if (unit == "%" || unit == "percent") null else value * multiplier
            hints.add(
                FinancialNumericHint(
                    rawText = m.value.trim(),
                    numberValue = value,
                    normalizedInrApprox = approxInr,
                    unitToken = unit,
                    metricHint = metricHint
                )
            )
        }

        if (hints.isEmpty() && metricHint != null) {
            hints.add(
                FinancialNumericHint(
                    rawText = metricHint.name,
                    numberValue = null,
                    normalizedInrApprox = null,
                    unitToken = null,
                    metricHint = metricHint
                )
            )
        }
        return hints
    }

    internal fun extractEntityHints(originalQuestion: String, expandedQuestion: String): List<String> {
        val candidates = linkedSetOf<String>()

        fun scanText(src: String) {
            // Skip sentence-initial words like "What", "Which", "Who" and formatting/stopwords
            for (match in CAPITALIZED_ENTITY_REGEX.findAll(src)) {
                val raw = match.groupValues[1].trim().trimEnd('.', ',', '?', '!', '\'', '"')
                if (raw.length < 2) continue
                val parts = raw.split(Regex("\\s+"))
                val cleanedParts = parts
                    .dropWhile { it.lowercase() in QUERY_STOPWORDS }
                    .dropLastWhile { it.lowercase() in QUERY_STOPWORDS }
                val cleaned = cleanedParts.joinToString(" ")
                if (cleaned.length >= 2 &&
                    cleaned.lowercase() !in QUERY_STOPWORDS &&
                    !EntityNormalizer.isJunkName(cleaned)
                ) {
                    candidates += cleaned
                }
            }
            for (match in PREP_ENTITY_REGEX.findAll(src)) {
                val raw = match.groupValues[1].trim().trimEnd('.', ',', '?', '!', '\'', '"')
                val lower = raw.lowercase()
                val rawTokens = lower.split(Regex("\\s+"))
                if (raw.length >= 2 &&
                    lower !in QUERY_STOPWORDS &&
                    rawTokens.any { it !in QUERY_STOPWORDS } &&
                    !EntityNormalizer.isJunkName(raw)
                ) {
                    // Preserve hints after prepositions when lowercase (e.g. "what did i promise rahul")
                    val firstWord = rawTokens.firstOrNull().orEmpty()
                    if (firstWord !in QUERY_STOPWORDS) {
                        candidates += raw
                    }
                }
            }
        }

        scanText(originalQuestion)
        if (expandedQuestion != originalQuestion) {
            scanText(expandedQuestion)
        }
        return candidates.toList().take(6)
    }

    internal fun tokenizeForRetrieval(raw: String): List<String> {
        return raw.lowercase()
            .split(Regex("[^a-z0-9\\u0900-\\u097F]+"))
            .filter { it.length >= 2 && it !in QUERY_STOPWORDS }
            .distinct()
    }

    fun matchesFinancialHint(
        hint: FinancialNumericHint,
        amountValue: Double?,
        rawAmountText: String,
        metricType: FinancialMetricType,
        originalStatement: String
    ): Float {
        var score = 0f
        if (hint.metricHint != null && hint.metricHint == metricType) {
            score += 0.25f
        }
        val targetNum = hint.numberValue
        if (targetNum != null && amountValue != null) {
            val rawMatch = abs(amountValue - targetNum) <= maxOf(0.01, targetNum * 0.02)
            val hintNorm = hint.normalizedInrApprox
            val normMatch = if (hintNorm != null) {
                val recNorm = inferNormalizedAmountFromRaw(amountValue, rawAmountText, originalStatement)
                recNorm != null && abs(recNorm - hintNorm) <= maxOf(100.0, hintNorm * 0.03)
            } else {
                false
            }
            if (rawMatch || normMatch) {
                score += 0.70f
            } else {
                return 0f
            }
        } else if (targetNum != null) {
            val cleanNum = if (targetNum % 1.0 == 0.0) targetNum.toLong().toString() else targetNum.toString()
            if ("$rawAmountText $originalStatement".contains(cleanNum)) {
                score += 0.55f
            }
        }
        return score
    }

    private fun inferNormalizedAmountFromRaw(
        amountValue: Double,
        rawAmountText: String,
        statement: String
    ): Double? {
        val text = "$rawAmountText $statement".lowercase()
        val unitMultiplier = when {
            text.contains("crore") || Regex("""\bcr\b""").containsMatchIn(text) -> 10_000_000.0
            text.contains("lakh") || text.contains("lac") -> 100_000.0
            text.contains("million") || Regex("""\bmn\b""").containsMatchIn(text) -> 1_000_000.0
            text.contains("billion") || Regex("""\bbn\b""").containsMatchIn(text) -> 1_000_000_000.0
            else -> 1.0
        }
        // Handle both cases: either amountValue was already stored in base rupees (200_000_000) or in unit scale (20.0)
        return if (amountValue >= 100_000.0 && unitMultiplier > 1.0) amountValue else amountValue * unitMultiplier
    }
}
