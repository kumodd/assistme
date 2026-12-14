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
    fun `exported Room v11 schema contains all legacy, executive, speaker, graph, and device-specific session columns`() {
        val candidates = listOf(
            File("schemas/com.personalai.primary.data.db.PrimaryDatabase/11.json"),
            File("primary-app/schemas/com.personalai.primary.data.db.PrimaryDatabase/11.json")
        )
        val schemaFile = candidates.firstOrNull { it.exists() }
        assertTrue(
            "Expected Room exported schema 11.json in one of: ${candidates.map { it.path }}",
            schemaFile != null
        )

        val root = Json.parseToJsonElement(schemaFile!!.readText()).jsonObject
        val entities = root["database"]!!.jsonObject["entities"]!!.jsonArray
        val tableNames = entities.map { it.jsonObject["tableName"]!!.jsonPrimitive.content }.toSet()
        val entitiesByTable = entities.associateBy { it.jsonObject["tableName"]!!.jsonPrimitive.content }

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
            assertTrue("Missing table $table in PrimaryDatabase v11 schema", table in tableNames)
        }

        val segmentCols = entitiesByTable["synced_segments"]!!.jsonObject["fields"]!!.jsonArray
            .map { it.jsonObject["columnName"]!!.jsonPrimitive.content }.toSet()
        assertTrue("captureMode" in segmentCols)
        assertTrue("sourceDeviceId" in segmentCols)
        assertTrue("transferState" in segmentCols)

        val sessionCols = entitiesByTable["conversation_sessions"]!!.jsonObject["fields"]!!.jsonArray
            .map { it.jsonObject["columnName"]!!.jsonPrimitive.content }.toSet()
        assertTrue("captureDevice" in sessionCols)
        assertTrue("sourceDeviceId" in sessionCols)
        assertTrue("recordingState" in sessionCols)
        assertTrue("transferState" in sessionCols)
        assertTrue("processingState" in sessionCols)
        assertTrue("startTimestampMs" in sessionCols)
        assertTrue("endTimestampMs" in sessionCols)
        assertTrue("userContext" in sessionCols)
        assertTrue("lastSyncedAtMs" in sessionCols)

        assertTrue(PrimaryDatabase.MIGRATION_7_8.startVersion == 7 && PrimaryDatabase.MIGRATION_7_8.endVersion == 8)
        assertTrue(PrimaryDatabase.MIGRATION_8_9.startVersion == 8 && PrimaryDatabase.MIGRATION_8_9.endVersion == 9)
        assertTrue(PrimaryDatabase.MIGRATION_9_10.startVersion == 9 && PrimaryDatabase.MIGRATION_9_10.endVersion == 10)
        assertTrue(PrimaryDatabase.MIGRATION_10_11.startVersion == 10 && PrimaryDatabase.MIGRATION_10_11.endVersion == 11)
        assertTrue(PrimaryDatabase.MIGRATION_11_12.startVersion == 11 && PrimaryDatabase.MIGRATION_11_12.endVersion == 12)
    }

    @Test
    fun `exported Room v12 schema includes session_bookmarks and summary tldr template columns`() {
        val candidates = listOf(
            File("schemas/com.personalai.primary.data.db.PrimaryDatabase/12.json"),
            File("primary-app/schemas/com.personalai.primary.data.db.PrimaryDatabase/12.json")
        )
        val schemaFile = candidates.firstOrNull { it.exists() }
        assertTrue("Expected Room exported schema 12.json", schemaFile != null)

        val root = Json.parseToJsonElement(schemaFile!!.readText()).jsonObject
        val entities = root["database"]!!.jsonObject["entities"]!!.jsonArray
        val entitiesByTable = entities.associateBy { it.jsonObject["tableName"]!!.jsonPrimitive.content }

        assertTrue("session_bookmarks" in entitiesByTable.keys)
        val summaryCols = entitiesByTable["summaries"]!!.jsonObject["fields"]!!.jsonArray
            .map { it.jsonObject["columnName"]!!.jsonPrimitive.content }.toSet()
        assertTrue("tldr" in summaryCols)
        assertTrue("templateKey" in summaryCols)
    }
}
