package com.personalai.primary.ai

import com.personalai.primary.ai.llm.LlmJsonHelper
import com.personalai.primary.data.db.MemoryCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmJsonHelperTest {

    @Test
    fun `parseStructuredBenchmarkSchema extracts topics, people, decisions, and actionItems from markdown fence`() {
        val raw = """
            Sure, here is the structured extraction:
            ```json
            {
              "topics": ["Q4 Budget", "Silero VAD Optimization"],
              "people": ["Aarav", "Priya"],
              "decisions": ["Ship Gemma 4 E2B build by Friday"],
              "actionItems": ["Rohan to benchmark Maya Transcribe RTF today"]
            }
            ```
        """.trimIndent()

        val parsed = LlmJsonHelper.parseStructuredBenchmarkSchema(raw)
        assertTrue(parsed.validJson)
        assertTrue(parsed.schemaComplete)
        assertEquals(listOf("Q4 Budget", "Silero VAD Optimization"), parsed.topics)
        assertEquals(listOf("Aarav", "Priya"), parsed.people)
        assertEquals(listOf("Ship Gemma 4 E2B build by Friday"), parsed.decisions)
        assertEquals(listOf("Rohan to benchmark Maya Transcribe RTF today"), parsed.actionItems)
    }

    @Test
    fun `parseStructuredBenchmarkSchema flags missing keys and invalid JSON cleanly`() {
        val partialRaw = """{"topics": ["Standup"], "people": ["Neha"]}"""
        val partial = LlmJsonHelper.parseStructuredBenchmarkSchema(partialRaw)
        assertTrue(partial.validJson)
        assertFalse(partial.schemaComplete)

        val broken = LlmJsonHelper.parseStructuredBenchmarkSchema("Not a JSON response")
        assertFalse(broken.validJson)
        assertFalse(broken.schemaComplete)
    }

    @Test
    fun `parseExtractedMemories preserves Hinglish Devanagari UTF-8 and action deadlines`() {
        val raw = """
            {
              "memories": [
                {
                  "category": "TASK",
                  "title": "Send benchmark sheet",
                  "content": "अनीता को कल 5 PM तक Qwen3-ASR benchmark sheet भेजनी है।",
                  "confidence": 0.92,
                  "certainty": "EXPLICIT",
                  "entities": [{"name": "Anita", "type": "PERSON"}],
                  "dueLabel": "Tomorrow 5 PM"
                }
              ]
            }
        """.trimIndent()

        val items = LlmJsonHelper.parseExtractedMemories(raw, timestampMs = 1_700_000_000_000L)
        assertEquals(1, items.size)
        val first = items.first()
        assertEquals(MemoryCategory.TASK, first.category)
        assertTrue(first.content.contains("अनीता"))
        assertEquals("Tomorrow 5 PM", first.dueLabel)
        assertEquals("Anita", first.entities.first().name)
    }
}
