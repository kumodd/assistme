package com.personalai.primary.memory

import com.personalai.primary.data.db.SpeakerTurnEntity
import com.personalai.primary.data.db.TranscriptChunkDao
import com.personalai.primary.data.db.TranscriptChunkEntity
import com.personalai.primary.data.db.TranscriptEntity
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Aggregates sequential spoken transcripts into 5–10 minute conversation chunks so full-day/week
 * embeddings and rolling summaries fit cleanly within mobile 4K–8K LLM context windows.
 */
@Singleton
class TranscriptChunkAggregator @Inject constructor(
    private val transcriptChunkDao: TranscriptChunkDao,
    private val searchEngine: MemorySearchEngine
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val clipTimeFmt = SimpleDateFormat("HH:mm", Locale.US)

    private fun formatClipLine(
        text: String,
        timestampMs: Long,
        speakerLabel: String?
    ): String {
        val timePart = synchronized(clipTimeFmt) { clipTimeFmt.format(Date(timestampMs)) }
        val cleanSpeaker = speakerLabel?.trim()?.takeIf { it.isNotEmpty() }
        return if (cleanSpeaker != null) "[$cleanSpeaker | $timePart] $text" else "[$timePart] $text"
    }

    suspend fun ingestTranscript(transcript: TranscriptEntity): TranscriptChunkEntity? {
        val text = transcript.text.trim()
        if (text.isBlank() || text.startsWith("[Inaudible")) return null

        val formattedLine = formatClipLine(text, transcript.startTimeMs, transcript.speakerLabel)
        val now = System.currentTimeMillis()
        val latest = transcriptChunkDao.getLatestForSession(transcript.sessionId)
        val shouldAppendToLatest = latest != null &&
            (transcript.endTimeMs - latest.startTimeMs) <= MAX_CHUNK_WINDOW_MS &&
            (transcript.startTimeMs - latest.endTimeMs) <= TARGET_CHUNK_WINDOW_MS &&
            latest.mergedText.length + formattedLine.length < MAX_CHUNK_CHARS

        val updatedChunk = if (shouldAppendToLatest && latest != null) {
            val existingIds = runCatching { json.decodeFromString<List<String>>(latest.transcriptIdsJson) }
                .getOrDefault(emptyList())
            val nextIds = if (transcript.transcriptId in existingIds) existingIds else existingIds + transcript.transcriptId
            val nextMerged = if (transcript.transcriptId in existingIds) {
                latest.mergedText
            } else {
                "${latest.mergedText}\n$formattedLine".trim()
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
                mergedText = formattedLine,
                rollingSummary = null,
                createdAtMs = now,
                updatedAtMs = now
            )
        }

        transcriptChunkDao.upsert(updatedChunk)
        runCatching { searchEngine.indexTranscriptChunk(updatedChunk) }
        return updatedChunk
    }

    /**
     * Refreshes chunk text with diarized speaker labels once meeting diarization completes.
     */
    suspend fun refreshSessionChunks(
        sessionId: String,
        transcripts: List<TranscriptEntity>,
        turnsByTranscriptId: Map<String, List<SpeakerTurnEntity>>
    ) {
        val existingChunks = transcriptChunkDao.getBySession(sessionId)
        if (existingChunks.isEmpty() || transcripts.isEmpty()) return
        val transcriptsById = transcripts.associateBy { it.transcriptId }
        val now = System.currentTimeMillis()
        for (chunk in existingChunks) {
            val ids = runCatching { json.decodeFromString<List<String>>(chunk.transcriptIdsJson) }
                .getOrDefault(emptyList())
            if (ids.isEmpty()) continue
            val rebuiltLines = ids.mapNotNull { tid ->
                val tr = transcriptsById[tid] ?: return@mapNotNull null
                val turns = turnsByTranscriptId[tid].orEmpty()
                if (turns.isNotEmpty()) {
                    turns.joinToString("\n") { turn ->
                        val who = turn.matchedDisplayName?.takeIf { it.isNotBlank() } ?: turn.clusterSpeakerId
                        val ts = if (turn.relativeStartMs >= 0L) {
                            val sec = turn.relativeStartMs / 1000L
                            String.format(Locale.US, "%02d:%02d", sec / 60L, sec % 60L)
                        } else {
                            synchronized(clipTimeFmt) { clipTimeFmt.format(Date(tr.startTimeMs)) }
                        }
                        "[$who | $ts] ${turn.text}"
                    }
                } else {
                    formatClipLine(tr.text.trim(), tr.startTimeMs, tr.speakerLabel)
                }
            }
            if (rebuiltLines.isNotEmpty()) {
                val updated = chunk.copy(
                    mergedText = rebuiltLines.joinToString("\n").take(MAX_CHUNK_CHARS),
                    updatedAtMs = now
                )
                transcriptChunkDao.upsert(updated)
                runCatching { searchEngine.indexTranscriptChunk(updated) }
            }
        }
    }

    companion object {
        const val TARGET_CHUNK_WINDOW_MS = 5 * 60 * 1_000L // 5 minutes
        const val MAX_CHUNK_WINDOW_MS = 10 * 60 * 1_000L   // 10 minutes cap
        const val MAX_CHUNK_CHARS = 6_000
    }
}
