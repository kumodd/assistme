package com.personalai.primary.speaker

import com.personalai.primary.data.db.DiarizationStatus
import com.personalai.primary.data.db.SpeakerMatchState

data class DiarizedSegment(
    val startSec: Float,
    val endSec: Float,
    val speakerIndex: Int,
    val isOverlapping: Boolean = false
)

data class SpeakerMatchConfig(
    val identifiedThreshold: Float = 0.72f,
    val suggestedThreshold: Float = 0.58f,
    val ambiguityMargin: Float = 0.08f
)

data class EnrolledSpeakerVector(
    val profileId: String,
    val personId: String,
    val displayName: String,
    val isPrincipal: Boolean,
    val embedding: FloatArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EnrolledSpeakerVector) return false
        return profileId == other.profileId &&
            personId == other.personId &&
            displayName == other.displayName &&
            isPrincipal == other.isPrincipal &&
            embedding.contentEquals(other.embedding)
    }

    override fun hashCode(): Int {
        var result = profileId.hashCode()
        result = 31 * result + personId.hashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + isPrincipal.hashCode()
        result = 31 * result + embedding.contentHashCode()
        return result
    }
}

data class SpeakerMatchDecision(
    val state: SpeakerMatchState,
    val profileId: String?,
    val displayName: String?,
    val confidence: Float,
    val runnerUpDisplayName: String? = null,
    val runnerUpConfidence: Float = 0f
)

data class SegmentTimelineSlice(
    val segmentId: String,
    val transcriptId: String?,
    val transcriptText: String,
    val concatStartSec: Float,
    val concatEndSec: Float,
    val epochStartMs: Long,
    val epochEndMs: Long
)

data class SessionDiarizationResult(
    val sessionId: String,
    val status: DiarizationStatus,
    val distinctSpeakers: Int,
    val turnCount: Int,
    val note: String
)
