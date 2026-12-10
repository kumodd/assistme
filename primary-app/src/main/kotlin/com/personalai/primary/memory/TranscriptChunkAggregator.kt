package com.personalai.primary.memory

import com.personalai.primary.data.db.TranscriptChunkDao
import com.personalai.primary.data.db.TranscriptChunkEntity
import com.personalai.primary.data.db.TranscriptEntity
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Aggregates sequential spoken transcripts into 5–10 minute conversation chunks so full-day/week
 * embeddings and rolling summaries fit cleanly within mobile 2K–8K LLM context windows.
 */
@Singleton
class TranscriptChunkAggregator @Inject constructor(
    private val transcriptChunkDao: TranscriptChunkDao,
    private val searchEngine: MemorySearchEngine
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun ingestTranscript(transcript: TranscriptEntity): TranscriptChunkEntity? {
        val text = transcript.text.trim()
        if (text.isBlank() || text.startsWith("[Inaudible")) return null

        val now = System.currentTimeMillis()
        val latest = transcriptChunkDao.getLatestForSession(transcript.sessionId)
        val shouldAppendToLatest = latest != null &&
            (transcript.endTimeMs - latest.startTimeMs) <= MAX_CHUNK_WINDOW_MS &&
            (transcript.startTimeMs - latest.endTimeMs) <= TARGET_CHUNK_WINDOW_MS &&
            latest.mergedText.length + text.length < MAX_CHUNK_CHARS

        val updatedChunk = if (shouldAppendToLatest && latest != null) {
            val existingIds = runCatching { json.decodeFromString<List<String>>(latest.transcriptIdsJson) }
                .getOrDefault(emptyList())
            val nextIds = if (transcript.transcriptId in existingIds) existingIds else existingIds + transcript.transcriptId
            val nextMerged = if (transcript.transcriptId in existingIds) {
                latest.mergedText
            } else {
                "${latest.mergedText}\n$text".trim()
            }
            latest.copy(
                endTimeMs = maxOf(latest.endTimeMs, transcript.endTimeMs),
                transcriptIdsJson = json.encodeToString(nextIds),
                mergedText = nextMerged,
                updatedAtMs = now
            )
        } else {
            TranscriptChunkEntity(
                chunkId = "chunk_${UUID.randomUUID()}",
                sessionId = transcript.sessionId,
                startTimeMs = transcript.startTimeMs,
                endTimeMs = maxOf(transcript.startTimeMs, transcript.endTimeMs),
                transcriptIdsJson = json.encodeToString(listOf(transcript.transcriptId)),
                mergedText = text,
                rollingSummary = null,
                createdAtMs = now,
                updatedAtMs = now
            )
        }

        transcriptChunkDao.upsert(updatedChunk)
        runCatching { searchEngine.indexTranscriptChunk(updatedChunk) }
        return updatedChunk
    }

    companion object {
        const val TARGET_CHUNK_WINDOW_MS = 5 * 60 * 1_000L // 5 minutes
        const val MAX_CHUNK_WINDOW_MS = 10 * 60 * 1_000L   // 10 minutes cap
        const val MAX_CHUNK_CHARS = 6_000
    }
}
