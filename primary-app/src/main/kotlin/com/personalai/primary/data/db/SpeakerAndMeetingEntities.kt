package com.personalai.primary.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

enum class SpeakerMatchState {
    IDENTIFIED,
    SUGGESTED,
    UNKNOWN,
    NEEDS_CONFIRMATION
}

enum class VoiceConsentStatus {
    NOT_REQUESTED,
    CONSENT_GRANTED,
    CONSENT_REVOKED
}

enum class VoiceVerificationStatus {
    UNVERIFIED,
    SELF_ENROLLED,
    VERIFIED
}

enum class DiarizationStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    UNAVAILABLE_NO_MODELS,
    FAILED
}

@Entity(
    tableName = "meeting_participants",
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["voiceProfileId"])
    ]
)
data class MeetingParticipantEntity(
    @PrimaryKey val participantId: String,
    val sessionId: String,
    val displayName: String,
    val organization: String = "",
    val designation: String = "",
    val voiceProfileId: String? = null,
    val isPrincipal: Boolean = false,
    val createdAtMs: Long
)

@Entity(
    tableName = "voice_profiles",
    indices = [
        Index(value = ["personId"]),
        Index(value = ["displayName"])
    ]
)
data class VoiceProfileEntity(
    @PrimaryKey val profileId: String,
    val personId: String,
    val displayName: String,
    val organization: String = "",
    val designation: String = "",
    val isPrincipal: Boolean = false,
    val encryptedEmbeddingB64: String,
    val embeddingModelId: String,
    val embeddingDim: Int,
    val sampleCount: Int,
    val totalEnrollmentAudioMs: Long,
    val consentStatus: VoiceConsentStatus = VoiceConsentStatus.CONSENT_GRANTED,
    val consentRecordedAtMs: Long,
    val verificationStatus: VoiceVerificationStatus = VoiceVerificationStatus.SELF_ENROLLED,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "speaker_turns",
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["sessionId", "startTimeMs"]),
        Index(value = ["transcriptId"]),
        Index(value = ["matchedProfileId"])
    ]
)
data class SpeakerTurnEntity(
    @PrimaryKey val turnId: String,
    val sessionId: String,
    val segmentId: String? = null,
    val transcriptId: String? = null,
    val clusterSpeakerId: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val relativeStartMs: Long,
    val relativeEndMs: Long,
    val text: String = "",
    val matchedProfileId: String? = null,
    val matchedDisplayName: String? = null,
    val matchConfidence: Float = 0f,
    val matchState: SpeakerMatchState = SpeakerMatchState.UNKNOWN,
    val isOverlappingSpeech: Boolean = false,
    val isManuallyCorrected: Boolean = false,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "speaker_correction_audit",
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["correctedAtMs"])
    ]
)
data class SpeakerCorrectionAuditEntity(
    @PrimaryKey val auditId: String,
    val sessionId: String,
    val turnId: String? = null,
    val clusterSpeakerId: String,
    val previousDisplayName: String? = null,
    val previousProfileId: String? = null,
    val previousMatchState: SpeakerMatchState,
    val newDisplayName: String,
    val newProfileId: String? = null,
    val appliedToWholeCluster: Boolean = false,
    val note: String = "",
    val correctedAtMs: Long
)

@Dao
interface SpeakerMeetingDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertParticipant(participant: MeetingParticipantEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertParticipants(participants: List<MeetingParticipantEntity>)

    @Query("SELECT * FROM meeting_participants WHERE sessionId = :sessionId ORDER BY isPrincipal DESC, createdAtMs ASC")
    fun observeParticipantsForSession(sessionId: String): Flow<List<MeetingParticipantEntity>>

    @Query("SELECT * FROM meeting_participants WHERE sessionId = :sessionId ORDER BY isPrincipal DESC, createdAtMs ASC")
    suspend fun getParticipantsForSession(sessionId: String): List<MeetingParticipantEntity>

    @Query("DELETE FROM meeting_participants WHERE participantId = :participantId")
    suspend fun deleteParticipant(participantId: String)

    @Query("DELETE FROM meeting_participants WHERE sessionId = :sessionId")
    suspend fun deleteParticipantsForSession(sessionId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVoiceProfile(profile: VoiceProfileEntity)

    @Query("SELECT * FROM voice_profiles ORDER BY isPrincipal DESC, displayName COLLATE NOCASE ASC")
    fun observeVoiceProfiles(): Flow<List<VoiceProfileEntity>>

    @Query("SELECT * FROM voice_profiles ORDER BY isPrincipal DESC, displayName COLLATE NOCASE ASC")
    suspend fun getAllVoiceProfiles(): List<VoiceProfileEntity>

    @Query("SELECT * FROM voice_profiles WHERE profileId = :profileId LIMIT 1")
    suspend fun getVoiceProfile(profileId: String): VoiceProfileEntity?

    @Query("UPDATE voice_profiles SET consentStatus = :status, updatedAtMs = :updatedAtMs WHERE profileId = :profileId")
    suspend fun updateVoiceProfileConsent(profileId: String, status: VoiceConsentStatus, updatedAtMs: Long)

    @Query("DELETE FROM voice_profiles WHERE profileId = :profileId")
    suspend fun deleteVoiceProfile(profileId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSpeakerTurns(turns: List<SpeakerTurnEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSpeakerTurn(turn: SpeakerTurnEntity)

    @Query("SELECT * FROM speaker_turns WHERE sessionId = :sessionId ORDER BY startTimeMs ASC, relativeStartMs ASC")
    fun observeTurnsForSession(sessionId: String): Flow<List<SpeakerTurnEntity>>

    @Query("SELECT * FROM speaker_turns WHERE sessionId = :sessionId ORDER BY startTimeMs ASC, relativeStartMs ASC")
    suspend fun getTurnsForSession(sessionId: String): List<SpeakerTurnEntity>

    @Query("SELECT * FROM speaker_turns WHERE turnId = :turnId LIMIT 1")
    suspend fun getTurnById(turnId: String): SpeakerTurnEntity?

    @Query("SELECT * FROM speaker_turns WHERE sessionId = :sessionId AND clusterSpeakerId = :clusterSpeakerId")
    suspend fun getTurnsForCluster(sessionId: String, clusterSpeakerId: String): List<SpeakerTurnEntity>

    @Query("SELECT * FROM speaker_turns ORDER BY startTimeMs DESC, relativeStartMs ASC LIMIT :limit")
    suspend fun getRecentTurns(limit: Int = 600): List<SpeakerTurnEntity>

    @Query("SELECT * FROM speaker_turns WHERE updatedAtMs >= :sinceMs OR createdAtMs >= :sinceMs ORDER BY startTimeMs DESC, relativeStartMs ASC LIMIT :limit")
    suspend fun getTurnsSince(sinceMs: Long, limit: Int = 300): List<SpeakerTurnEntity>

    @Query("UPDATE speaker_turns SET text = :text, isManuallyCorrected = 1, updatedAtMs = :updatedAtMs WHERE segmentId = :segmentId")
    suspend fun updateTurnTextBySegmentId(segmentId: String, text: String, updatedAtMs: Long)

    @Query("UPDATE speaker_turns SET text = :text, isManuallyCorrected = 1, updatedAtMs = :updatedAtMs WHERE turnId = :turnId")
    suspend fun updateTurnText(turnId: String, text: String, updatedAtMs: Long)

    @Query("DELETE FROM speaker_turns WHERE sessionId = :sessionId")
    suspend fun deleteTurnsForSession(sessionId: String)

    @Query("DELETE FROM speaker_turns WHERE sessionId = :sessionId AND isManuallyCorrected = 0")
    suspend fun deleteAutoTurnsForSession(sessionId: String)

    @Query(
        """
        UPDATE speaker_turns
        SET matchedProfileId = :profileId,
            matchedDisplayName = :displayName,
            matchConfidence = :confidence,
            matchState = :matchState,
            isManuallyCorrected = :manuallyCorrected,
            updatedAtMs = :updatedAtMs
        WHERE turnId = :turnId
        """
    )
    suspend fun updateTurnSpeaker(
        turnId: String,
        profileId: String?,
        displayName: String,
        confidence: Float,
        matchState: SpeakerMatchState,
        manuallyCorrected: Boolean,
        updatedAtMs: Long
    )

    @Query(
        """
        UPDATE speaker_turns
        SET matchedProfileId = :profileId,
            matchedDisplayName = :displayName,
            matchConfidence = :confidence,
            matchState = :matchState,
            isManuallyCorrected = :manuallyCorrected,
            updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND clusterSpeakerId = :clusterSpeakerId
        """
    )
    suspend fun updateClusterSpeaker(
        sessionId: String,
        clusterSpeakerId: String,
        profileId: String?,
        displayName: String,
        confidence: Float,
        matchState: SpeakerMatchState,
        manuallyCorrected: Boolean,
        updatedAtMs: Long
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCorrectionAudit(audit: SpeakerCorrectionAuditEntity)

    @Query("SELECT * FROM speaker_correction_audit WHERE sessionId = :sessionId ORDER BY correctedAtMs DESC")
    fun observeCorrectionsForSession(sessionId: String): Flow<List<SpeakerCorrectionAuditEntity>>

    @Query("SELECT * FROM speaker_correction_audit WHERE sessionId = :sessionId ORDER BY correctedAtMs DESC")
    suspend fun getCorrectionsForSession(sessionId: String): List<SpeakerCorrectionAuditEntity>

    @Query("DELETE FROM meeting_participants")
    suspend fun deleteAllParticipants()

    @Query("DELETE FROM voice_profiles")
    suspend fun deleteAllVoiceProfiles()

    @Query("DELETE FROM speaker_turns")
    suspend fun deleteAllSpeakerTurns()

    @Query("UPDATE conversation_sessions SET recordingState = 'INTERRUPTED' WHERE recordingState = 'RECORDING'")
    suspend fun markStaleRecordingSessionsInterrupted(): Int

    @Query("DELETE FROM speaker_correction_audit")
    suspend fun deleteAllCorrectionAudits()

    suspend fun deleteAllSpeakerAndMeetingData() {
        deleteAllCorrectionAudits()
        deleteAllSpeakerTurns()
        deleteAllParticipants()
        deleteAllVoiceProfiles()
    }
}
