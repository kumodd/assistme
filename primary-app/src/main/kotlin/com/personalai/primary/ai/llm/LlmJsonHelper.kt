package com.personalai.primary.ai.llm

import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CertaintyLevel
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.EntityKind
import com.personalai.primary.data.db.EntityNodeType
import com.personalai.primary.data.db.FinancialMetricType
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.OpportunityType
import com.personalai.primary.data.db.RelationshipType
import com.personalai.primary.data.db.RiskSeverity
import com.personalai.primary.data.db.StatementKind
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.VerificationStatus
import com.personalai.primary.executive.CommitmentDraft
import com.personalai.primary.executive.CompanyDraft
import com.personalai.primary.executive.DecisionDraft
import com.personalai.primary.executive.ExecutiveExtractionBundle
import com.personalai.primary.executive.FinancialRecordDraft
import com.personalai.primary.executive.OpenQuestionDraft
import com.personalai.primary.executive.OpportunityDraft
import com.personalai.primary.executive.PersonDraft
import com.personalai.primary.executive.RelationshipDraft
import com.personalai.primary.executive.RiskDraft
import com.personalai.primary.executive.SemanticAttributionGuard
import com.personalai.primary.memory.DueTimeParser
import com.personalai.primary.memory.EntityHygiene
import com.personalai.primary.memory.ExtractedEntityDraft
import com.personalai.primary.memory.ExtractedMemoryDraft
import com.personalai.primary.memory.GeneratedSummaryDraft
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class MemoryExtractionWrapperDto(
    val memories: List<MemoryExtractionItemDto> = emptyList()
)

@Serializable
data class MemoryExtractionItemDto(
    val category: String = "FACT",
    val title: String = "",
    val content: String = "",
    val confidence: Float = 0.75f,
    val certainty: String = "INFERRED_MEDIUM",
    val entities: List<JsonElement> = emptyList(),
    val dueLabel: String? = null
)

@Serializable
data class SummaryWrapperDto(
    val title: String = "",
    val markdownBody: String = "",
    val keyDecisions: List<String> = emptyList(),
    val pendingTasks: List<String> = emptyList(),
    val followUps: List<String> = emptyList()
)

@Serializable
data class StructuredBenchmarkSchemaDto(
    val topics: List<String> = emptyList(),
    val people: List<String> = emptyList(),
    val decisions: List<String> = emptyList(),
    val actionItems: List<String> = emptyList()
)

data class ParsedBenchmarkSchema(
    val validJson: Boolean,
    val schemaComplete: Boolean,
    val topics: List<String>,
    val people: List<String>,
    val decisions: List<String>,
    val actionItems: List<String>
)

/**
 * Pure JVM helper for extracting fenced/raw JSON from local LLM responses, validating structured
 * benchmark schemas (Topics, People, Decisions, Action Items), and parsing memory/summary DTOs.
 */
object LlmJsonHelper {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val actionableCategories = setOf(
        MemoryCategory.TASK,
        MemoryCategory.COMMITMENT,
        MemoryCategory.DEADLINE,
        MemoryCategory.FOLLOW_UP,
        MemoryCategory.EVENT
    )

    fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
        val unfenced = if (trimmed.contains("```")) {
            val startFence = trimmed.indexOf("```")
            val afterOpening = trimmed.indexOf('\n', startFence).let { if (it >= 0) it + 1 else startFence + 3 }
            val endFence = trimmed.lastIndexOf("```")
            if (endFence > afterOpening) trimmed.substring(afterOpening, endFence).trim() else trimmed
        } else {
            trimmed
        }
        val firstBrace = unfenced.indexOf('{')
        val lastBrace = unfenced.lastIndexOf('}')
        return if (firstBrace >= 0 && lastBrace > firstBrace) {
            unfenced.substring(firstBrace, lastBrace + 1)
        } else {
            unfenced
        }
    }

    fun parseExtractedMemories(raw: String, timestampMs: Long): List<ExtractedMemoryDraft> {
        val clean = extractJsonObject(raw)
        val parsed = json.decodeFromString<MemoryExtractionWrapperDto>(clean)
        return parsed.memories.filter { it.content.isNotBlank() }.map { item ->
            val cat = runCatching { MemoryCategory.valueOf(item.category.trim().uppercase()) }
                .getOrDefault(MemoryCategory.FACT)
            val cert = runCatching { CertaintyLevel.valueOf(item.certainty.trim().uppercase()) }
                .getOrDefault(if (item.confidence >= 0.85f) CertaintyLevel.EXPLICIT else CertaintyLevel.INFERRED_MEDIUM)
            val typedEntities = item.entities.mapNotNull { elem ->
                parseEntityElement(elem, item.content)
            }
                .filter { EntityHygiene.isValidEntityName(it.name) }
                .distinctBy { it.name.lowercase() }
            val parsedDue = DueTimeParser.parseDueTime(
                dueLabel = item.dueLabel,
                fallbackText = if (cat in actionableCategories) item.content else null,
                referenceMs = timestampMs
            )
            ExtractedMemoryDraft(
                category = cat,
                title = item.title.ifBlank { item.content.take(64) },
                content = item.content.trim(),
                confidence = item.confidence.coerceIn(0.1f, 1.0f),
                certaintyLevel = cert,
                entities = typedEntities,
                dueLabel = item.dueLabel?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                    ?: parsedDue?.formattedLabel,
                dueAtMs = parsedDue?.dueAtMs
            )
        }
    }

    fun parseSummaryDraft(
        raw: String,
        summaryType: SummaryType,
        periodLabel: String
    ): GeneratedSummaryDraft {
        val clean = extractJsonObject(raw)
        val parsed = runCatching { json.decodeFromString<SummaryWrapperDto>(clean) }.getOrNull()
        return if (parsed != null && parsed.markdownBody.isNotBlank()) {
            GeneratedSummaryDraft(
                title = parsed.title.ifBlank { "${summaryType.name} Summary ($periodLabel)" },
                markdownBody = parsed.markdownBody.trim(),
                keyDecisions = parsed.keyDecisions,
                pendingTasks = parsed.pendingTasks,
                followUps = parsed.followUps
            )
        } else {
            GeneratedSummaryDraft(
                title = "${summaryType.name} Summary ($periodLabel)",
                markdownBody = raw.trim(),
                keyDecisions = emptyList(),
                pendingTasks = emptyList(),
                followUps = emptyList()
            )
        }
    }

    fun parseStructuredBenchmarkSchema(raw: String): ParsedBenchmarkSchema {
        val clean = extractJsonObject(raw)
        val jsonObj = runCatching { json.decodeFromString<JsonObject>(clean) }.getOrNull()
            ?: return ParsedBenchmarkSchema(
                validJson = false,
                schemaComplete = false,
                topics = emptyList(),
                people = emptyList(),
                decisions = emptyList(),
                actionItems = emptyList()
            )
        val dto = runCatching { json.decodeFromString<StructuredBenchmarkSchemaDto>(clean) }.getOrNull()
            ?: return ParsedBenchmarkSchema(
                validJson = false,
                schemaComplete = false,
                topics = emptyList(),
                people = emptyList(),
                decisions = emptyList(),
                actionItems = emptyList()
            )
        val requiredKeys = setOf("topics", "people", "decisions", "actionItems")
        val hasAllKeys = requiredKeys.all { it in jsonObj.keys }
        return ParsedBenchmarkSchema(
            validJson = true,
            schemaComplete = hasAllKeys,
            topics = dto.topics.map { it.trim() }.filter { it.isNotEmpty() },
            people = dto.people.map { it.trim() }.filter { it.isNotEmpty() },
            decisions = dto.decisions.map { it.trim() }.filter { it.isNotEmpty() },
            actionItems = dto.actionItems.map { it.trim() }.filter { it.isNotEmpty() }
        )
    }

    private fun parseEntityElement(elem: JsonElement, contextText: String): ExtractedEntityDraft? {
        return when (elem) {
            is JsonPrimitive -> {
                val rawName = elem.content.trim()
                if (rawName.isEmpty()) null else ExtractedEntityDraft(rawName, inferEntityType(rawName, contextText))
            }
            is JsonObject -> {
                val rawName = elem["name"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (rawName.isEmpty()) return null
                val rawType = elem["type"]?.jsonPrimitive?.content?.trim()?.uppercase()
                val mappedType = when (rawType) {
                    "PERSON", "PEOPLE", "HUMAN" -> EntityNodeType.PERSON
                    "PROJECT", "INITIATIVE", "PRODUCT" -> EntityNodeType.PROJECT
                    "ORG", "ORGANIZATION", "COMPANY", "FIRM", "TEAM" -> EntityNodeType.ORGANIZATION
                    "PLACE", "LOCATION", "CITY", "COUNTRY" -> EntityNodeType.PLACE
                    else -> inferEntityType(rawName, contextText)
                }
                ExtractedEntityDraft(rawName, mappedType)
            }
            else -> null
        }
    }

    fun inferEntityType(name: String, contextText: String): EntityNodeType {
        val lower = name.lowercase()
        val ctx = contextText.lowercase()
        val orgSuffixes = listOf(
            " inc", " ltd", " llc", " corp", " ventures", " capital", " partners",
            " labs", " technologies", " tech", " bank", " group", " studio", " foundation", " team"
        )
        if (lower.startsWith("project ") || lower.contains("series ") || lower.contains("sprint") ||
            lower.contains("roadmap") || ctx.contains("project $lower")
        ) {
            return EntityNodeType.PROJECT
        }
        if (orgSuffixes.any { lower.endsWith(it) || lower.contains(it) }) {
            return EntityNodeType.ORGANIZATION
        }
        val commonPlaces = setOf(
            "mumbai", "delhi", "bengaluru", "bangalore", "hyderabad", "pune", "gurgaon",
            "gurugram", "noida", "chennai", "london", "dubai", "singapore", "san francisco", "new york"
        )
        if (lower in commonPlaces) return EntityNodeType.PLACE
        val words = name.trim().split(Regex("\\s+"))
        if (words.size in 1..3 && words.all { w -> w.firstOrNull()?.isUpperCase() == true && w.drop(1).any { it.isLowerCase() } }) {
            return EntityNodeType.PERSON
        }
        return EntityNodeType.TOPIC
    }

    fun parseExecutiveExtraction(
        rawText: String,
        transcriptText: String,
        timestampMs: Long,
        captureMode: CaptureMode = CaptureMode.AMBIENT,
        speakerLabel: String? = null
    ): ExecutiveExtractionBundle {
        val cleaned = extractJsonObject(rawText) ?: return ExecutiveExtractionBundle()
        val obj = runCatching { json.parseToJsonElement(cleaned).jsonObject }.getOrNull()
            ?: return ExecutiveExtractionBundle()

        val decisions = (obj["decisions"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val title = o.str("title").ifBlank { o.str("description").take(80) }.trim()
            val desc = o.str("description").ifBlank { title }.trim()
            if (desc.isBlank()) return@mapNotNull null
            DecisionDraft(
                title = title,
                description = desc,
                ownerName = o.optStr("owner"),
                participants = (o["participants"] as? JsonArray)?.mapNotNull {
                    runCatching { it.jsonPrimitive.content.trim() }.getOrNull()?.takeIf { s -> s.isNotEmpty() }
                }.orEmpty(),
                supportingContext = o.str("context"),
                attributionType = parseEnum(o.optStr("attributionType"), DecisionAttributionType.DECISION),
                status = parseEnum(o.optStr("status"), DecisionStatus.DECIDED),
                quoteText = o.str("quote"),
                confidence = o.float("confidence", 0.76f)
            )
        }.orEmpty()

        val commitments = (obj["commitments"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val action = o.str("action").ifBlank { o.str("actionText") }.trim()
            if (action.isBlank()) return@mapNotNull null
            val rawDue = o.optStr("dueLabel")
            val parsedDue = DueTimeParser.parseDueTime(dueLabel = rawDue, fallbackText = action, referenceMs = timestampMs)
            val ownerRole = parseEnum(o.optStr("ownerRole"), CommitmentOwnerRole.UNKNOWN)
            CommitmentDraft(
                ownerRole = ownerRole,
                ownerName = o.optStr("owner") ?: if (ownerRole == CommitmentOwnerRole.PRINCIPAL) "Principal" else "Unknown",
                recipientName = o.optStr("recipient"),
                actionText = action,
                dueAtMs = parsedDue?.dueAtMs,
                dueLabel = parsedDue?.formattedLabel ?: rawDue,
                quoteText = o.str("quote"),
                confidence = o.float("confidence", 0.76f)
            )
        }.orEmpty()

        val opportunities = (obj["opportunities"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val title = o.str("title").ifBlank { o.str("description").take(80) }.trim()
            val desc = o.str("description").ifBlank { title }.trim()
            if (desc.isBlank()) return@mapNotNull null
            OpportunityDraft(
                title = title,
                description = desc,
                opportunityType = parseEnum(o.optStr("type"), OpportunityType.INVESTMENT),
                relatedEntityName = o.optStr("relatedEntity"),
                potentialValueText = o.optStr("potentialValue"),
                nextStep = o.optStr("nextStep"),
                stage = parseEnum(o.optStr("stage"), OpportunityStage.MENTIONED),
                quoteText = o.str("quote"),
                confidence = o.float("confidence", 0.72f),
                verificationStatus = VerificationStatus.UNVERIFIED
            )
        }.orEmpty()

        val risks = (obj["risks"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val desc = o.str("description").ifBlank { o.str("title") }.trim()
            if (desc.isBlank()) return@mapNotNull null
            RiskDraft(
                description = desc,
                relatedEntityName = o.optStr("relatedEntity"),
                severity = parseEnum(o.optStr("severity"), RiskSeverity.MEDIUM),
                quoteText = o.str("quote"),
                confidence = o.float("confidence", 0.72f),
                verificationStatus = VerificationStatus.UNVERIFIED
            )
        }.orEmpty()

        val financials = (obj["financials"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val rawAmt = o.str("rawAmount").ifBlank { o.str("amountText") }.trim()
            if (rawAmt.isBlank()) return@mapNotNull null
            FinancialRecordDraft(
                metricType = parseEnum(o.optStr("metricType"), FinancialMetricType.OTHER),
                amountValue = runCatching { o["amountValue"]?.jsonPrimitive?.content?.toDoubleOrNull() }.getOrNull(),
                currency = o.str("currency"),
                rawAmountText = rawAmt,
                periodLabel = o.optStr("period"),
                relatedEntityName = o.optStr("relatedEntity"),
                statementKind = parseEnum(o.optStr("statementKind"), StatementKind.TENTATIVE),
                originalStatement = o.str("quote").ifBlank { o.str("originalStatement") },
                confidence = o.float("confidence", 0.75f),
                verificationStatus = VerificationStatus.UNVERIFIED
            )
        }.orEmpty()

        val questions = (obj["questions"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val qText = o.str("question").ifBlank { o.str("questionText") }.trim()
            if (qText.isBlank()) return@mapNotNull null
            OpenQuestionDraft(
                questionText = qText,
                responsibleName = o.optStr("responsiblePerson"),
                quoteText = o.str("quote").ifBlank { qText },
                confidence = o.float("confidence", 0.74f)
            )
        }.orEmpty()

        val people = (obj["people"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = o.str("name").trim()
            if (name.isBlank()) return@mapNotNull null
            PersonDraft(
                name = name,
                organization = o.str("organization"),
                designation = o.str("designation"),
                roleLabel = o.str("role"),
                relationshipToPrincipal = o.str("relationship"),
                contactAssociation = o.str("contact"),
                quoteText = o.str("quote"),
                confidence = o.float("confidence", 0.75f)
            )
        }.orEmpty()

        val companies = (obj["companies"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = o.str("name").trim()
            if (name.isBlank()) return@mapNotNull null
            CompanyDraft(
                name = name,
                industry = o.str("industry"),
                businessModel = o.str("businessModel"),
                productsSummary = o.str("products"),
                revenueSummary = o.str("revenue"),
                valuationSummary = o.str("valuation"),
                quoteText = o.str("quote"),
                confidence = o.float("confidence", 0.75f)
            )
        }.orEmpty()

        val relationships = (obj["relationships"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val from = o.str("from").trim()
            val to = o.str("to").trim()
            if (from.isBlank() || to.isBlank()) return@mapNotNull null
            RelationshipDraft(
                fromName = from,
                fromType = parseEnum(o.optStr("fromType"), EntityKind.PERSON),
                toName = to,
                toType = parseEnum(o.optStr("toType"), EntityKind.COMPANY),
                relationshipType = parseEnum(o.optStr("type"), RelationshipType.OTHER),
                description = o.str("description"),
                quoteText = o.str("quote"),
                confidence = o.float("confidence", 0.74f)
            )
        }.orEmpty()

        return SemanticAttributionGuard.sanitize(
            bundle = ExecutiveExtractionBundle(
                decisions = decisions,
                commitments = commitments,
                opportunities = opportunities,
                risks = risks,
                financials = financials,
                questions = questions,
                people = people,
                companies = companies,
                relationships = relationships
            ),
            transcriptText = transcriptText,
            captureMode = captureMode,
            speakerLabel = speakerLabel
        )
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, default: T): T {
        val clean = raw?.trim()?.uppercase() ?: return default
        return enumValues<T>().firstOrNull { it.name == clean } ?: default
    }

    private fun JsonObject.str(key: String): String =
        runCatching { this[key]?.jsonPrimitive?.content.orEmpty() }.getOrDefault("")

    private fun JsonObject.optStr(key: String): String? =
        str(key).trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

    private fun JsonObject.float(key: String, default: Float): Float =
        (runCatching { this[key]?.jsonPrimitive?.content?.toFloatOrNull() }.getOrNull() ?: default)
            .coerceIn(0.1f, 1.0f)
}
