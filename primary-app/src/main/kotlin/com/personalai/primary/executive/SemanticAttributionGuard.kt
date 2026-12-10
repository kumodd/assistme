package com.personalai.primary.executive

import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.StatementKind
import com.personalai.primary.data.db.VerificationStatus

/**
 * Deterministic semantic attribution & hallucination guard applied after LLM or heuristic extraction.
 *
 * Enforces core executive reliability invariants:
 * - "I might invest ₹5 crore" must NEVER become a CONFIRMED investment or DECIDED decision.
 * - Suggestions & exploratory talk remain IDEA / SUGGESTION + PROPOSED + UNVERIFIED.
 * - Financial amounts and deadlines cannot be fabricated when absent from the source transcript.
 * - First-person Voice Journal thoughts attribute ownership cleanly to Principal.
 */
object SemanticAttributionGuard {

    private val HEDGING_PHRASES = listOf(
        "might", "maybe", "could ", "considering", "consider ", "exploring", "explore ",
        "thinking about", "thinking of", "what if", "potentially", "probably", "possibly",
        "tentative", "not sure", "unsure", "if we", "depending on", "looking for",
        "looking to raise", "want to raise", "hope to", "planning to explore",
        "shayed", "shayad", "soch raha", "soch rahi", "soch rahe", "ho sakta",
        "dekhte hain", "dekhenge", "शायद", "सोच रहा", "सोच रहे", "हो सकता"
    )

    private val SUGGESTION_PHRASES = listOf(
        "should we", "shall we", "we should", "why don't we", "how about", "let's discuss",
        "suggest", "proposed", "option is", "kya humein", "discuss karna chahiye"
    )

    private val CLAIMED_REPORTED_PHRASES = listOf(
        "told me", "he said", "she said", "they said", "founder said", "claims", "claimed",
        "mentioned revenue", "reported", "apparently", "according to", "unhone kaha", "bola"
    )

    private val FIRST_PERSON_COMMITMENT_PHRASES = listOf(
        "i will ", "i'll ", "i promised", "i commit", "i need to ", "i have to ",
        "i should ", "i'll send", "i will call", "main ", "mujhe "
    )

    private val DIGIT_REGEX = Regex("\\d+(?:\\.\\d+)?")

    fun isTentativeOrHedged(text: String): Boolean {
        val lower = text.lowercase()
        return HEDGING_PHRASES.any { lower.contains(it) }
    }

    fun isSuggestionOrDiscussion(text: String): Boolean {
        val lower = text.lowercase()
        return SUGGESTION_PHRASES.any { lower.contains(it) }
    }

    fun sanitize(
        bundle: ExecutiveExtractionBundle,
        transcriptText: String,
        captureMode: CaptureMode = CaptureMode.AMBIENT,
        speakerLabel: String? = null
    ): ExecutiveExtractionBundle {
        val cleanTranscript = transcriptText.trim()
        if (cleanTranscript.isBlank()) return ExecutiveExtractionBundle()

        val sentences = splitSentences(cleanTranscript)

        val decisions = bundle.decisions.mapNotNull { d ->
            val quote = groundQuote(d.quoteText, d.description, sentences, cleanTranscript) ?: return@mapNotNull null
            val combined = "$quote ${d.title} ${d.description}"
            when {
                isSuggestionOrDiscussion(combined) -> d.copy(
                    attributionType = DecisionAttributionType.SUGGESTION,
                    status = DecisionStatus.PROPOSED,
                    quoteText = quote,
                    verificationStatus = VerificationStatus.UNVERIFIED,
                    confidence = minOf(d.confidence, 0.72f)
                )
                isTentativeOrHedged(combined) -> d.copy(
                    attributionType = DecisionAttributionType.IDEA,
                    status = DecisionStatus.PROPOSED,
                    quoteText = quote,
                    verificationStatus = VerificationStatus.UNVERIFIED,
                    confidence = minOf(d.confidence, 0.70f)
                )
                else -> d.copy(quoteText = quote)
            }
        }

        val financials = bundle.financials.mapNotNull { f ->
            if (f.rawAmountText.isBlank()) return@mapNotNull null
            val quote = groundQuote(f.originalStatement, f.rawAmountText, sentences, cleanTranscript) ?: return@mapNotNull null
            if (!numbersExistInTranscript(f.rawAmountText, cleanTranscript)) {
                return@mapNotNull null
            }
            val lower = quote.lowercase()
            val resolvedKind = when {
                isTentativeOrHedged(lower) || lower.contains("should ") -> StatementKind.TENTATIVE
                CLAIMED_REPORTED_PHRASES.any { lower.contains(it) } -> StatementKind.CLAIMED
                f.statementKind == StatementKind.CONFIRMED && isTentativeOrHedged(cleanTranscript) && lower.contains("invest") ->
                    StatementKind.TENTATIVE
                else -> f.statementKind
            }
            val verification = if (resolvedKind == StatementKind.TENTATIVE || resolvedKind == StatementKind.CLAIMED) {
                VerificationStatus.UNVERIFIED
            } else {
                f.verificationStatus
            }
            f.copy(
                originalStatement = quote,
                statementKind = resolvedKind,
                verificationStatus = verification
            )
        }

        val commitments = bundle.commitments.mapNotNull { c ->
            val quote = groundQuote(c.quoteText, c.actionText, sentences, cleanTranscript) ?: return@mapNotNull null
            val combined = "$quote ${c.actionText}"
            // Drop purely hypothetical "what if" or "should we discuss" non-commitments unless explicit "I need to" voice note
            if (combined.lowercase().contains("what if") && !combined.lowercase().contains("promise")) {
                return@mapNotNull null
            }
            val lower = combined.lowercase()
            val isFirstPerson = FIRST_PERSON_COMMITMENT_PHRASES.any { lower.contains(it) }
            val resolvedRole = when {
                captureMode == CaptureMode.VOICE_JOURNAL || speakerLabel.equals("Principal", ignoreCase = true) || isFirstPerson ->
                    CommitmentOwnerRole.PRINCIPAL
                c.ownerRole == CommitmentOwnerRole.PRINCIPAL && !isFirstPerson && speakerLabel == null ->
                    CommitmentOwnerRole.UNKNOWN
                else -> c.ownerRole
            }
            val resolvedOwner = when {
                resolvedRole == CommitmentOwnerRole.PRINCIPAL -> "Principal"
                c.ownerName.isBlank() -> "Unknown"
                else -> c.ownerName
            }
            val hedged = isTentativeOrHedged(quote) && !lower.contains("promise")
            val groundedDueLabel = c.dueLabel?.takeIf { dl ->
                dl.isNotBlank() && containsTemporalHintInTranscript(dl, cleanTranscript)
            }
            c.copy(
                ownerRole = resolvedRole,
                ownerName = resolvedOwner,
                dueLabel = groundedDueLabel,
                dueAtMs = if (groundedDueLabel == null) null else c.dueAtMs,
                quoteText = quote,
                verificationStatus = if (hedged) VerificationStatus.UNVERIFIED else c.verificationStatus,
                confidence = if (hedged) minOf(c.confidence, 0.68f) else c.confidence
            )
        }

        val opportunities = bundle.opportunities.mapNotNull { o ->
            val quote = groundQuote(o.quoteText, o.description, sentences, cleanTranscript) ?: return@mapNotNull null
            val hedged = isTentativeOrHedged(quote) || isSuggestionOrDiscussion(quote)
            val safeStage = if (hedged && o.stage == OpportunityStage.COMMITTED) {
                OpportunityStage.EXPLORING
            } else {
                o.stage
            }
            val safeValue = o.potentialValueText?.takeIf { numbersExistInTranscript(it, cleanTranscript) || cleanTranscript.contains(it, ignoreCase = true) }
            o.copy(
                stage = safeStage,
                potentialValueText = safeValue,
                quoteText = quote,
                verificationStatus = if (hedged) VerificationStatus.UNVERIFIED else o.verificationStatus
            )
        }

        val risks = bundle.risks.mapNotNull { r ->
            val quote = groundQuote(r.quoteText, r.description, sentences, cleanTranscript) ?: return@mapNotNull null
            r.copy(quoteText = quote)
        }

        val questions = bundle.questions.mapNotNull { q ->
            val quote = groundQuote(q.quoteText, q.questionText, sentences, cleanTranscript) ?: return@mapNotNull null
            q.copy(quoteText = quote)
        }

        val tLower = cleanTranscript.lowercase()
        val people = bundle.people.mapNotNull { p ->
            val cleanName = p.name.trim()
            if (EntityNormalizer.isJunkName(cleanName)) return@mapNotNull null
            val norm = EntityNormalizer.normalizePersonName(cleanName)
            if (norm.isBlank() || (!tLower.contains(norm) && !tLower.contains(cleanName.lowercase()))) {
                return@mapNotNull null
            }
            val safeOrg = p.organization.trim().takeIf { org ->
                org.isNotEmpty() && !EntityNormalizer.isJunkName(org) &&
                    (tLower.contains(org.lowercase()) || tLower.contains(EntityNormalizer.normalizeCompanyName(org)))
            }.orEmpty()
            val quote = groundQuote(p.quoteText, cleanName, sentences, cleanTranscript) ?: cleanTranscript.take(200)
            p.copy(name = cleanName, organization = safeOrg, quoteText = quote)
        }

        val companies = bundle.companies.mapNotNull { c ->
            val cleanName = c.name.trim()
            if (EntityNormalizer.isJunkName(cleanName)) return@mapNotNull null
            val norm = EntityNormalizer.normalizeCompanyName(cleanName)
            if (norm.isBlank() || (!tLower.contains(norm) && !tLower.contains(cleanName.lowercase()))) {
                return@mapNotNull null
            }
            val quote = groundQuote(c.quoteText, cleanName, sentences, cleanTranscript) ?: cleanTranscript.take(200)
            c.copy(name = cleanName, quoteText = quote)
        }

        val relationships = bundle.relationships.mapNotNull { r ->
            val from = r.fromName.trim()
            val to = r.toName.trim()
            if (EntityNormalizer.isJunkName(from) || EntityNormalizer.isJunkName(to)) return@mapNotNull null
            val fromPresent = tLower.contains(from.lowercase()) || tLower.contains(EntityNormalizer.normalizePersonName(from))
            val toPresent = tLower.contains(to.lowercase()) || tLower.contains(EntityNormalizer.normalizeCompanyName(to))
            if (!fromPresent || !toPresent) return@mapNotNull null
            val quote = groundQuote(r.quoteText, "$from $to", sentences, cleanTranscript) ?: cleanTranscript.take(200)
            r.copy(fromName = from, toName = to, quoteText = quote)
        }

        return ExecutiveExtractionBundle(
            decisions = decisions.distinctBy { it.title.lowercase() },
            commitments = commitments.distinctBy { it.actionText.lowercase() },
            opportunities = opportunities.distinctBy { it.title.lowercase() },
            risks = risks.distinctBy { it.description.lowercase() },
            financials = financials.distinctBy { "${it.metricType}_${it.rawAmountText.lowercase()}" },
            questions = questions.distinctBy { it.questionText.lowercase() },
            people = people.distinctBy { EntityNormalizer.normalizePersonName(it.name) },
            companies = companies.distinctBy { EntityNormalizer.normalizeCompanyName(it.name) },
            relationships = relationships.distinctBy { "${it.fromName.lowercase()}|${it.relationshipType}|${it.toName.lowercase()}" }
        )
    }

    private fun numbersExistInTranscript(rawAmountText: String, transcriptText: String): Boolean {
        val candidateNums = DIGIT_REGEX.findAll(rawAmountText).map { it.value }.toList()
        if (candidateNums.isEmpty()) {
            return transcriptText.contains(rawAmountText.trim(), ignoreCase = true)
        }
        val normalizedTranscript = transcriptText.replace(",", "")
        return candidateNums.all { num -> normalizedTranscript.contains(num) }
    }

    private fun containsTemporalHintInTranscript(dueLabel: String, transcriptText: String): Boolean {
        val tLower = transcriptText.lowercase()
        val dTokens = dueLabel.lowercase().split(Regex("\\s+")).filter { it.length >= 2 }
        if (dTokens.any { tLower.contains(it) }) return true
        // Support derived ISO / clock conversion when source had Hindi/relative keywords
        val markers = listOf("tomorrow", "today", "tonight", "next", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "kal", "parso", "aaj", "am", "pm", "baje", "कल", "आज", "परसों", "बजे")
        return markers.any { tLower.contains(it) }
    }

    private fun groundQuote(
        candidateQuote: String,
        fallbackHint: String,
        sentences: List<String>,
        fullTranscript: String
    ): String? {
        val cleanQuote = candidateQuote.trim()
        if (cleanQuote.isNotEmpty() && fullTranscript.contains(cleanQuote, ignoreCase = true)) {
            return cleanQuote
        }
        val tokens = (cleanQuote.ifEmpty { fallbackHint })
            .lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }
            .distinct()
        if (tokens.isNotEmpty()) {
            val bestSentence = sentences.maxByOrNull { s ->
                val sl = s.lowercase()
                tokens.count { sl.contains(it) }
            }
            if (bestSentence != null && tokens.any { bestSentence.lowercase().contains(it) }) {
                return bestSentence
            }
        }
        return sentences.firstOrNull()?.take(240)
    }

    private fun splitSentences(text: String): List<String> =
        text.split(Regex("(?<=[.!?।])\\s+|\\n+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
}
