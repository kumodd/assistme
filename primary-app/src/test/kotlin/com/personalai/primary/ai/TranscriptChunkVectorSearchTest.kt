package com.personalai.primary.ai

import com.personalai.primary.data.db.AskAiAuditEntity
import com.personalai.primary.data.db.EmbeddingOwnerType
import com.personalai.primary.data.db.EmbeddingVectorEntity
import com.personalai.primary.data.db.EntityNodeEntity
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.MemoryEntityCrossRef
import com.personalai.primary.data.db.MemoryExtractionStatus
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.db.TranscriptChunkDao
import com.personalai.primary.data.db.TranscriptChunkEntity
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.memory.MemorySearchEngine
import com.personalai.primary.memory.TranscriptChunkAggregator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptChunkVectorSearchTest {

    @Test
    fun `aggregator merges transcripts inside 5-minute window and splits after 12-minute gap or session change`() = runTest {
        val fakeChunkDao = FakeTranscriptChunkDao()
        val fakeTranscriptDao = FakeTranscriptDao()
        val fakeMemoryDao = FakeMemoryDao()
        val searchEngine = MemorySearchEngine(fakeTranscriptDao, fakeMemoryDao, fakeChunkDao, embeddingEngine = null)
        val aggregator = TranscriptChunkAggregator(fakeChunkDao, searchEngine)

        val t0 = 1_700_000_000_000L
        val c1 = aggregator.ingestTranscript(
            TranscriptEntity(
                transcriptId = "tr-1",
                segmentId = "seg-1",
                sessionId = "sess-a",
                startTimeMs = t0,
                endTimeMs = t0 + 30_000L,
                text = "Aarav: Aaj sprint review start karte hain.",
                language = "hi-en",
                confidence = 0.9f,
                asrProvider = "maya_transcribe",
                createdAtMs = t0
            )
        )
        val c2 = aggregator.ingestTranscript(
            TranscriptEntity(
                transcriptId = "tr-2",
                segmentId = "seg-2",
                sessionId = "sess-a",
                startTimeMs = t0 + 120_000L,
                endTimeMs = t0 + 150_000L,
                text = "Priya: Haan Q4 budget 1.5 lakh INR lock kar diya hai.",
                language = "hi-en",
                confidence = 0.92f,
                asrProvider = "maya_transcribe",
                createdAtMs = t0 + 150_000L
            )
        )
        assertEquals(c1?.chunkId, c2?.chunkId)
        assertTrue(c2?.mergedText?.contains("sprint review") == true)
        assertTrue(c2?.mergedText?.contains("budget 1.5 lakh") == true)

        // 12 minutes gap exceeds MAX_CHUNK_WINDOW_MS (10 minutes) -> new chunk
        val c3 = aggregator.ingestTranscript(
            TranscriptEntity(
                transcriptId = "tr-3",
                segmentId = "seg-3",
                sessionId = "sess-a",
                startTimeMs = t0 + 12 * 60_000L,
                endTimeMs = t0 + 12 * 60_000L + 20_000L,
                text = "Lunch break mein coffee peete hain.",
                language = "hi-en",
                confidence = 0.88f,
                asrProvider = "maya_transcribe",
                createdAtMs = t0 + 12 * 60_000L
            )
        )
        assertNotEquals(c2?.chunkId, c3?.chunkId)

        // Session change also starts a new chunk
        val c4 = aggregator.ingestTranscript(
            TranscriptEntity(
                transcriptId = "tr-4",
                segmentId = "seg-4",
                sessionId = "sess-b",
                startTimeMs = t0 + 12 * 60_000L + 30_000L,
                endTimeMs = t0 + 12 * 60_000L + 50_000L,
                text = "Separate evening call with client.",
                language = "en",
                confidence = 0.9f,
                asrProvider = "whisper_turbo",
                createdAtMs = t0 + 12 * 60_000L + 50_000L
            )
        )
        assertNotEquals(c3?.chunkId, c4?.chunkId)
        assertEquals(3, fakeChunkDao.allChunks().size)
    }

    @Test
    fun `retrieveTopChunksForQuery ranks matching Hinglish chunk top 1 using vector store`() = runTest {
        val fakeChunkDao = FakeTranscriptChunkDao()
        val fakeTranscriptDao = FakeTranscriptDao()
        val fakeMemoryDao = FakeMemoryDao()
        val searchEngine = MemorySearchEngine(fakeTranscriptDao, fakeMemoryDao, fakeChunkDao, embeddingEngine = null)
        val aggregator = TranscriptChunkAggregator(fakeChunkDao, searchEngine)

        val t0 = 1_700_000_000_000L
        val budgetChunk = aggregator.ingestTranscript(
            TranscriptEntity(
                transcriptId = "tr-budget",
                segmentId = "seg-b",
                sessionId = "sess-1",
                startTimeMs = t0,
                endTimeMs = t0 + 60_000L,
                text = "Budget approval aur hardware timeline Friday tak finalize karni hai for Snapdragon 8 Elite devices.",
                language = "hi-en",
                confidence = 0.91f,
                asrProvider = "maya_transcribe",
                createdAtMs = t0
            )
        )!!
        aggregator.ingestTranscript(
            TranscriptEntity(
                transcriptId = "tr-dinner",
                segmentId = "seg-d",
                sessionId = "sess-2",
                startTimeMs = t0 + 3_600_000L,
                endTimeMs = t0 + 3_660_000L,
                text = "Dinner ke liye paneer tikka aur dal makhani order karte hain aaj raat.",
                language = "hi-en",
                confidence = 0.89f,
                asrProvider = "maya_transcribe",
                createdAtMs = t0 + 3_600_000L
            )
        )
        aggregator.ingestTranscript(
            TranscriptEntity(
                transcriptId = "tr-cricket",
                segmentId = "seg-c",
                sessionId = "sess-3",
                startTimeMs = t0 + 7_200_000L,
                endTimeMs = t0 + 7_260_000L,
                text = "India ne last over mein match jeet liya, Kohli played an incredible innings.",
                language = "hi-en",
                confidence = 0.95f,
                asrProvider = "maya_transcribe",
                createdAtMs = t0 + 7_200_000L
            )
        )

        val storedChunkVectors = fakeMemoryDao.allEmbeddings()
            .filter { it.ownerType == EmbeddingOwnerType.TRANSCRIPT_CHUNK }
        assertEquals(3, storedChunkVectors.size)

        val hits = searchEngine.retrieveTopChunksForQuery(
            query = "budget approval aur hardware timeline",
            topK = 3
        )
        assertEquals(3, hits.size)
        assertEquals(budgetChunk.chunkId, hits.first().chunk.chunkId)
        assertTrue(hits.first().score > hits.last().score)
    }

    private class FakeTranscriptChunkDao : TranscriptChunkDao {
        private val chunks = mutableListOf<TranscriptChunkEntity>()
        fun allChunks(): List<TranscriptChunkEntity> = chunks.toList()

        override suspend fun upsert(chunk: TranscriptChunkEntity) {
            chunks.removeAll { it.chunkId == chunk.chunkId }
            chunks.add(chunk)
        }

        override suspend fun getLatestForSession(sessionId: String): TranscriptChunkEntity? =
            chunks.filter { it.sessionId == sessionId }.maxByOrNull { it.endTimeMs }

        override suspend fun getBySession(sessionId: String): List<TranscriptChunkEntity> =
            chunks.filter { it.sessionId == sessionId }.sortedBy { it.startTimeMs }

        override suspend fun getByDateRange(startMs: Long, endMs: Long): List<TranscriptChunkEntity> =
            chunks.filter { it.startTimeMs in startMs..endMs }.sortedBy { it.startTimeMs }

        override suspend fun getRecent(limit: Int): List<TranscriptChunkEntity> =
            chunks.sortedByDescending { it.endTimeMs }.take(limit)

        override suspend fun getUnsummarizedChunks(limit: Int): List<TranscriptChunkEntity> =
            chunks.filter { it.rollingSummary == null }.sortedByDescending { it.endTimeMs }.take(limit)

        override suspend fun getByIds(ids: List<String>): List<TranscriptChunkEntity> =
            chunks.filter { it.chunkId in ids }

        override suspend fun updateRollingSummary(chunkId: String, summary: String, updatedAtMs: Long) {
            val idx = chunks.indexOfFirst { it.chunkId == chunkId }
            if (idx >= 0) chunks[idx] = chunks[idx].copy(rollingSummary = summary, updatedAtMs = updatedAtMs)
        }

        override suspend fun deleteAll() {
            chunks.clear()
        }
    }

    private class FakeTranscriptDao : TranscriptDao {
        private val items = mutableListOf<TranscriptEntity>()
        override suspend fun upsert(transcript: TranscriptEntity) { items.add(transcript) }
        override suspend fun getById(id: String) = items.find { it.transcriptId == id }
        override suspend fun getBySegmentId(segmentId: String) = items.find { it.segmentId == segmentId }
        override suspend fun updateInPlace(transcriptId: String, text: String, language: String, confidence: Float, asrProvider: String, createdAtMs: Long) {}
        override suspend fun getByIds(ids: List<String>) = items.filter { it.transcriptId in ids }
        override fun observeRecentTranscripts(limit: Int): Flow<List<TranscriptEntity>> = flowOf(items.take(limit))
        override suspend fun getRecentTranscripts(limit: Int) = items.take(limit)
        override suspend fun getByDateRange(startMs: Long, endMs: Long) = items.filter { it.startTimeMs in startMs..endMs }
        override suspend fun getBySession(sessionId: String) = items.filter { it.sessionId == sessionId }
        override fun observeBySession(sessionId: String): Flow<List<TranscriptEntity>> = flowOf(items.filter { it.sessionId == sessionId })
        override suspend fun updateSpeakerLabel(transcriptId: String, speakerLabel: String?) {}
        override suspend fun updateText(transcriptId: String, text: String) {}
        override suspend fun renameSpeakerInSession(sessionId: String, oldLabel: String, newLabel: String) {}
        override suspend fun getPendingMemoryExtraction() = items.filter { it.memoryExtractionStatus == MemoryExtractionStatus.PENDING }
        override suspend fun updateMemoryExtractionStatus(transcriptId: String, status: MemoryExtractionStatus) {}
        override suspend fun resetFailedExtractionToPending() {}
        override suspend fun searchFts(ftsQuery: String): List<TranscriptEntity> = emptyList()
        override suspend fun searchSubstring(query: String): List<TranscriptEntity> = emptyList()
        override suspend fun deleteAll() { items.clear() }
    }

    private class FakeMemoryDao : MemoryDao {
        private val embeddings = mutableListOf<EmbeddingVectorEntity>()
        fun allEmbeddings(): List<EmbeddingVectorEntity> = embeddings.toList()

        override suspend fun insertMemories(items: List<MemoryItemEntity>) {}
        override fun observeActiveMemories(limit: Int): Flow<List<MemoryItemEntity>> = flowOf(emptyList())
        override fun observeArchivedMemories(limit: Int): Flow<List<MemoryItemEntity>> = flowOf(emptyList())
        override suspend fun getActiveMemories(limit: Int) = emptyList<MemoryItemEntity>()
        override suspend fun getById(memoryId: String): MemoryItemEntity? = null
        override suspend fun getByIds(ids: List<String>) = emptyList<MemoryItemEntity>()
        override suspend fun getByDateRange(startMs: Long, endMs: Long) = emptyList<MemoryItemEntity>()
        override suspend fun getBySession(sessionId: String) = emptyList<MemoryItemEntity>()
        override suspend fun deleteBySourceTranscript(transcriptId: String) {}
        override suspend fun archiveMemory(memoryId: String, updatedAtMs: Long) {}
        override suspend fun restoreMemory(memoryId: String, updatedAtMs: Long) {}
        override suspend fun setMemoryPinned(memoryId: String, pinned: Boolean, updatedAtMs: Long) {}
        override suspend fun searchActiveMemoriesKeyword(query: String, limit: Int) = emptyList<MemoryItemEntity>()
        override suspend fun updateMemoryContent(memoryId: String, title: String, content: String, category: MemoryCategory, updatedAtMs: Long) {}
        override suspend fun deleteMemoryById(memoryId: String) {}
        override suspend fun deleteEntitiesByNormalizedNames(names: List<String>) {}
        override suspend fun deleteAllMemories() {}
        override suspend fun upsertEntityNode(entity: EntityNodeEntity) {}
        override suspend fun findEntityByNormalizedName(normalized: String): EntityNodeEntity? = null
        override fun observeTopEntities(limit: Int): Flow<List<EntityNodeEntity>> = flowOf(emptyList())
        override suspend fun insertMemoryEntityRefs(refs: List<MemoryEntityCrossRef>) {}
        override suspend fun deleteAllEntities() {}
        override suspend fun insertTasks(tasks: List<TaskReminderEntity>) {}
        override fun observeTasks(): Flow<List<TaskReminderEntity>> = flowOf(emptyList())
        override suspend fun getAllTasksList() = emptyList<TaskReminderEntity>()
        override suspend fun getTaskById(taskId: String): TaskReminderEntity? = null
        override suspend fun getOpenTasks() = emptyList<TaskReminderEntity>()
        override suspend fun updateTaskStatus(taskId: String, status: TaskReminderStatus) {}
        override suspend fun updateTaskPriority(taskId: String, priority: Int) {}
        override suspend fun markTaskNotificationScheduled(taskId: String) {}
        override suspend fun deleteAllTasks() {}
        override suspend fun upsertSummary(summary: SummaryEntity) {}
        override fun observeSummaries(limit: Int): Flow<List<SummaryEntity>> = flowOf(emptyList())
        override suspend fun getSummaryById(summaryId: String): SummaryEntity? = null
        override fun observeSummaryBySession(sessionId: String): Flow<SummaryEntity?> = flowOf(null)
        override suspend fun getSummariesForSession(sessionId: String): List<SummaryEntity> = emptyList()
        override fun observeSummariesForSession(sessionId: String): Flow<List<SummaryEntity>> = flowOf(emptyList())
        override suspend fun findRecentSummaryByType(type: SummaryType, sinceStartMs: Long): SummaryEntity? = null
        override suspend fun deleteSummaryById(summaryId: String) {}
        override suspend fun deleteAllSummaries() {}
        override suspend fun upsertEmbedding(vector: EmbeddingVectorEntity) {
            embeddings.removeAll { it.ownerType == vector.ownerType && it.ownerId == vector.ownerId && it.modelId == vector.modelId }
            embeddings.add(vector)
        }
        override suspend fun getEmbeddingsByModel(modelId: String) = embeddings.filter { it.modelId == modelId }
        override suspend fun deleteAllEmbeddings() { embeddings.clear() }
        override suspend fun insertAskAiAudit(audit: AskAiAuditEntity) {}
        override fun observeAskAiHistory(limit: Int): Flow<List<AskAiAuditEntity>> = flowOf(emptyList())
        override suspend fun deleteAskAiAuditById(queryId: String) {}
        override suspend fun deleteAllAskAiHistory() {}
    }
}
