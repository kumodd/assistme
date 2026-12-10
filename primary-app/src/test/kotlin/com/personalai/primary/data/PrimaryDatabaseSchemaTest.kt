package com.personalai.primary.data

import com.personalai.primary.data.db.PrimaryDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PrimaryDatabaseSchemaTest {

    @Test
    fun `exported Room v10 schema contains all legacy, executive Phase 1, speaker Phase 2, and graph Phase 3 tables`() {
        val candidates = listOf(
            File("schemas/com.personalai.primary.data.db.PrimaryDatabase/10.json"),
            File("primary-app/schemas/com.personalai.primary.data.db.PrimaryDatabase/10.json")
        )
        val schemaFile = candidates.firstOrNull { it.exists() }
        assertTrue(
            "Expected Room exported schema 10.json in one of: ${candidates.map { it.path }}",
            schemaFile != null
        )

        val root = Json.parseToJsonElement(schemaFile!!.readText()).jsonObject
        val entities = root["database"]!!.jsonObject["entities"]!!.jsonArray
        val tableNames = entities.map { it.jsonObject["tableName"]!!.jsonPrimitive.content }.toSet()

        val expectedTables = setOf(
            "paired_recorders",
            "command_audit",
            "synced_sessions",
            "synced_segments",
            "transcripts",
            "memory_items",
            "entity_nodes",
            "memory_entity_cross_ref",
            "task_reminders",
            "summaries",
            "embedding_vectors",
            "ask_ai_audit",
            "vault_tombstones",
            "sovereign_command_dedupe",
            "transcript_chunks",
            "conversation_sessions",
            "evidence_references",
            "decisions",
            "commitments",
            "opportunities",
            "risks",
            "financial_records",
            "open_questions",
            "meeting_participants",
            "voice_profiles",
            "speaker_turns",
            "speaker_correction_audit",
            "people",
            "companies",
            "relationships",
            "entity_aliases",
            "conversation_entity_links"
        )

        for (table in expectedTables) {
            assertTrue("Missing table $table in PrimaryDatabase v10 schema", table in tableNames)
        }
        assertTrue(PrimaryDatabase.MIGRATION_7_8.startVersion == 7 && PrimaryDatabase.MIGRATION_7_8.endVersion == 8)
        assertTrue(PrimaryDatabase.MIGRATION_8_9.startVersion == 8 && PrimaryDatabase.MIGRATION_8_9.endVersion == 9)
        assertTrue(PrimaryDatabase.MIGRATION_9_10.startVersion == 9 && PrimaryDatabase.MIGRATION_9_10.endVersion == 10)
    }
}
