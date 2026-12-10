package com.personalai.primary.ai.llm

import com.personalai.primary.data.db.CertaintyLevel
import com.personalai.primary.data.db.EntityNodeType
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.memory.DueTimeParser
import com.personalai.primary.memory.EntityHygiene
import com.personalai.primary.memory.ExtractedEntityDraft
import com.personalai.primary.memory.ExtractedMemoryDraft
import com.personalai.primary.memory.GeneratedSummaryDraft
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
}
