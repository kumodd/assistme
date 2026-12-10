package com.personalai.primary.speaker

import com.personalai.primary.data.db.SpeakerMatchState
import com.personalai.primary.data.db.SpeakerTurnEntity
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

object SpeakerMatcher {

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val va = a[i].toDouble()
            val vb = b[i].toDouble()
            dot += va * vb
            normA += va * va
            normB += vb * vb
        }
        val denom = sqrt(normA) * sqrt(normB)
        if (denom <= 1e-12) return 0f
        return (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    /**
     * Matches a speaker cluster embedding against enrolled voice profiles using conservative
     * thresholds and runner-up margin checks so unknown or similar-sounding voices are never forced.
     */
    fun matchEmbedding(
        embedding: FloatArray,
        enrolled: List<EnrolledSpeakerVector>,
        config: SpeakerMatchConfig = SpeakerMatchConfig()
    ): SpeakerMatchDecision {
        if (embedding.isEmpty() || enrolled.isEmpty()) {
            return SpeakerMatchDecision(
                state = SpeakerMatchState.UNKNOWN,
                profileId = null,
                displayName = null,
                confidence = 0f
            )
        }

        val scored = enrolled
            .filter { it.embedding.size == embedding.size }
            .map { candidate ->
                candidate to cosineSimilarity(embedding, candidate.embedding).coerceIn(0f, 1f)
            }
            .sortedByDescending { it.second }

        if (scored.isEmpty()) {
            return SpeakerMatchDecision(
                state = SpeakerMatchState.UNKNOWN,
                profileId = null,
                displayName = null,
                confidence = 0f
            )
        }

        val (best, bestScore) = scored[0]
        val runnerUp = scored.getOrNull(1)
        val runnerUpScore = runnerUp?.second ?: 0f
        val margin = if (runnerUp != null) bestScore - runnerUpScore else 1f

        val state = when {
            bestScore >= config.identifiedThreshold && margin >= config.ambiguityMargin -> SpeakerMatchState.IDENTIFIED
            bestScore >= config.identifiedThreshold -> SpeakerMatchState.NEEDS_CONFIRMATION
            bestScore >= config.suggestedThreshold && margin >= (config.ambiguityMargin / 2f) -> SpeakerMatchState.SUGGESTED
            bestScore >= config.suggestedThreshold -> SpeakerMatchState.NEEDS_CONFIRMATION
            else -> SpeakerMatchState.UNKNOWN
        }

        return if (state == SpeakerMatchState.UNKNOWN) {
            SpeakerMatchDecision(
                state = SpeakerMatchState.UNKNOWN,
                profileId = null,
                displayName = null,
                confidence = bestScore,
                runnerUpDisplayName = null,
                runnerUpConfidence = 0f
            )
        } else {
            SpeakerMatchDecision(
                state = state,
                profileId = best.profileId,
                displayName = best.displayName,
                confidence = bestScore,
                runnerUpDisplayName = runnerUp?.first?.displayName,
                runnerUpConfidence = runnerUpScore
            )
        }
    }
}

object SpeakerTurnAligner {

    fun detectOverlaps(
        raw: List<DiarizedSegment>,
        minOverlapSec: Float = 0.15f
    ): List<DiarizedSegment> {
        if (raw.size <= 1) return raw.sortedBy { it.startSec }
        val sorted = raw.sortedBy { it.startSec }
        val overlapFlags = BooleanArray(sorted.size)
        for (i in sorted.indices) {
            val a = sorted[i]
            for (j in i + 1 until sorted.size) {
                val b = sorted[j]
                if (b.startSec >= a.endSec) break
                if (a.speakerIndex != b.speakerIndex) {
                    val overlap = min(a.endSec, b.endSec) - max(a.startSec, b.startSec)
                    if (overlap >= minOverlapSec) {
                        overlapFlags[i] = true
                        overlapFlags[j] = true
                    }
                }
            }
        }
        return sorted.mapIndexed { idx, seg ->
            seg.copy(isOverlapping = seg.isOverlapping || overlapFlags[idx])
        }
    }

    /**
     * Aligns continuous diarized speech turns back to persisted VAD/ASR transcript slices.
     * Guarantees stable per-recording speaker labels (`Speaker 1`, `Speaker 2`, ...) and never
     * drops a transcript clip if diarization misses it.
     */
    fun alignToTranscripts(
        sessionId: String,
        sessionStartMs: Long,
        slices: List<SegmentTimelineSlice>,
        diarized: List<DiarizedSegment>,
        clusterMatches: Map<Int, SpeakerMatchDecision>,
        nowMs: Long = System.currentTimeMillis()
    ): List<SpeakerTurnEntity> {
        if (slices.isEmpty()) return emptyList()
        val orderedSlices = slices.sortedBy { it.epochStartMs }
        val normalizedDiarized = detectOverlaps(diarized)

        val stableNumberByIndex = linkedMapOf<Int, Int>()
        for (seg in normalizedDiarized) {
            stableNumberByIndex.getOrPut(seg.speakerIndex) { stableNumberByIndex.size + 1 }
        }

        val out = mutableListOf<SpeakerTurnEntity>()
        val coveredSliceIds = hashSetOf<String>()

        for (slice in orderedSlices) {
            val overlapping = normalizedDiarized.filter { d ->
                val ol = min(slice.concatEndSec, d.endSec) - max(slice.concatStartSec, d.startSec)
                ol > 0.08f
            }

            if (overlapping.isEmpty()) continue
            coveredSliceIds.add(slice.segmentId)

            val sliceConcatSpan = (slice.concatEndSec - slice.concatStartSec).coerceAtLeast(0.1f)
            val sliceEpochSpan = (slice.epochEndMs - slice.epochStartMs).coerceAtLeast(100L)

            if (overlapping.size == 1) {
                val d = overlapping.first()
                out.add(
                    buildTurnEntity(
                        sessionId = sessionId,
                        sessionStartMs = sessionStartMs,
                        slice = slice,
                        diarized = d,
                        stableNum = stableNumberByIndex[d.speakerIndex] ?: 1,
                        text = slice.transcriptText,
                        startMs = slice.epochStartMs,
                        endMs = slice.epochEndMs,
                        match = clusterMatches[d.speakerIndex],
                        nowMs = nowMs
                    )
                )
            } else {
                val words = slice.transcriptText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                val overlapDurations = overlapping.map { d ->
                    (min(slice.concatEndSec, d.endSec) - max(slice.concatStartSec, d.startSec)).coerceAtLeast(0.05f)
                }
                val totalOverlapDur = overlapDurations.sum().coerceAtLeast(0.05f)
                var wordCursor = 0

                overlapping.forEachIndexed { idx, d ->
                    val fracStart = ((max(slice.concatStartSec, d.startSec) - slice.concatStartSec) / sliceConcatSpan).coerceIn(0f, 1f)
                    val fracEnd = ((min(slice.concatEndSec, d.endSec) - slice.concatStartSec) / sliceConcatSpan).coerceIn(fracStart, 1f)
                    val turnStartMs = slice.epochStartMs + (fracStart * sliceEpochSpan).roundToLong()
                    val turnEndMs = maxOf(turnStartMs + 100L, slice.epochStartMs + (fracEnd * sliceEpochSpan).roundToLong())

                    val pieceText = if (words.isEmpty()) {
                        ""
                    } else if (idx == overlapping.lastIndex) {
                        words.drop(wordCursor).joinToString(" ")
                    } else {
                        val shareCount = ((overlapDurations[idx] / totalOverlapDur) * words.size).toInt().coerceAtLeast(1)
                        val takeCount = min(shareCount, (words.size - wordCursor).coerceAtLeast(0))
                        val sub = words.subList(wordCursor, wordCursor + takeCount).joinToString(" ")
                        wordCursor += takeCount
                        sub
                    }

                    out.add(
                        buildTurnEntity(
                            sessionId = sessionId,
                            sessionStartMs = sessionStartMs,
                            slice = slice,
                            diarized = d,
                            stableNum = stableNumberByIndex[d.speakerIndex] ?: 1,
                            text = pieceText,
                            startMs = turnStartMs,
                            endMs = turnEndMs,
                            match = clusterMatches[d.speakerIndex],
                            nowMs = nowMs
                        )
                    )
                }
            }
        }

        // Preserve any spoken clip not matched by segmentation as Speaker 1 (or single unmatched slot)
        for (slice in orderedSlices) {
            if (slice.segmentId in coveredSliceIds) continue
            out.add(
                SpeakerTurnEntity(
                    turnId = UUID.randomUUID().toString(),
                    sessionId = sessionId,
                    segmentId = slice.segmentId,
                    transcriptId = slice.transcriptId,
                    clusterSpeakerId = "Speaker 1",
                    startTimeMs = slice.epochStartMs,
                    endTimeMs = maxOf(slice.epochEndMs, slice.epochStartMs + 100L),
                    relativeStartMs = (slice.epochStartMs - sessionStartMs).coerceAtLeast(0L),
                    relativeEndMs = (slice.epochEndMs - sessionStartMs).coerceAtLeast(100L),
                    text = slice.transcriptText,
                    matchedProfileId = null,
                    matchedDisplayName = null,
                    matchConfidence = 0f,
                    matchState = SpeakerMatchState.UNKNOWN,
                    isOverlappingSpeech = false,
                    isManuallyCorrected = false,
                    createdAtMs = nowMs,
                    updatedAtMs = nowMs
                )
            )
        }

        return out.sortedWith(compareBy<SpeakerTurnEntity> { it.startTimeMs }.thenBy { it.relativeStartMs })
    }

    private fun buildTurnEntity(
        sessionId: String,
        sessionStartMs: Long,
        slice: SegmentTimelineSlice,
        diarized: DiarizedSegment,
        stableNum: Int,
        text: String,
        startMs: Long,
        endMs: Long,
        match: SpeakerMatchDecision?,
        nowMs: Long
    ): SpeakerTurnEntity {
        val state = match?.state ?: SpeakerMatchState.UNKNOWN
        val display = if (state == SpeakerMatchState.UNKNOWN) null else match?.displayName
        val profileId = if (state == SpeakerMatchState.UNKNOWN) null else match?.profileId
        return SpeakerTurnEntity(
            turnId = UUID.randomUUID().toString(),
            sessionId = sessionId,
            segmentId = slice.segmentId,
            transcriptId = slice.transcriptId,
            clusterSpeakerId = "Speaker $stableNum",
            startTimeMs = startMs,
            endTimeMs = endMs,
            relativeStartMs = (startMs - sessionStartMs).coerceAtLeast(0L),
            relativeEndMs = (endMs - sessionStartMs).coerceAtLeast(0L),
            text = text,
            matchedProfileId = profileId,
            matchedDisplayName = display,
            matchConfidence = match?.confidence ?: 0f,
            matchState = state,
            isOverlappingSpeech = diarized.isOverlapping,
            isManuallyCorrected = false,
            createdAtMs = nowMs,
            updatedAtMs = nowMs
        )
    }
}
