package com.personalai.primary.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

enum class CaptureMode(val displayName: String) {
    AMBIENT("Ambient"),
    MEETING("Meeting"),
    VOICE_JOURNAL("Voice Journal"),
    QUICK_CAPTURE("Quick Capture")
}

enum class VerificationStatus {
    UNVERIFIED,
    EXTRACTED,
    USER_VERIFIED,
    REJECTED
}

enum class StatementKind {
    TENTATIVE,
    CLAIMED,
    CONFIRMED,
    HISTORICAL
}

enum class DecisionStatus {
    PROPOSED,
    DECIDED,
    DEFERRED,
    REVISITED,
    SUPERSEDED
}

enum class DecisionAttributionType {
    IDEA,
    SUGGESTION,
    DECISION
}

enum class CommitmentOwnerRole {
    PRINCIPAL,
    OTHER,
    UNKNOWN
}

enum class CommitmentStatus {
    PENDING,
    COMPLETED,
    OVERDUE,
    CANCELLED
}

enum class OpportunityType {
    INVESTMENT,
    BUSINESS,
    PARTNERSHIP,
    OTHER
}

enum class OpportunityStage {
    MENTIONED,
    EXPLORING,
    DUE_DILIGENCE,
    COMMITTED,
    PASSED
}

enum class RiskSeverity {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL
}

enum class FinancialMetricType {
    REVENUE,
    VALUATION,
    FUNDING_ASK,
    INVESTMENT_AMOUNT,
    COST,
    OWNERSHIP_PCT,
    OTHER
}

enum class EvidenceOwnerType {
    DECISION,
    COMMITMENT,
    OPPORTUNITY,
    RISK,
    FINANCIAL,
    QUESTION,
    MEMORY,
    SUMMARY,
    PERSON,
    COMPANY,
    RELATIONSHIP
}

@Entity(
    tableName = "conversation_sessions",
    indices = [
        Index(value = ["captureMode"]),
        Index(value = ["updatedAtMs"]),
        Index(value = ["captureDevice"]),
        Index(value = ["recordingState"])
    ]
)
data class ConversationSessionEntity(
    @PrimaryKey val sessionId: String,
    val captureMode: CaptureMode = CaptureMode.AMBIENT,
    val title: String = "",
    val category: String = "",
    val participantsCsv: String = "",
    val consentConfirmed: Boolean = true,
    val preserveAudio: Boolean = false,
    val summaryId: String? = null,
    @ColumnInfo(defaultValue = "'PENDING'") val diarizationStatus: DiarizationStatus = DiarizationStatus.PENDING,
    @ColumnInfo(defaultValue = "''") val diarizationNote: String = "",
    val createdAtMs: Long,
    val updatedAtMs: Long,
    @ColumnInfo(defaultValue = "'ANDROID'") val captureDevice: String = "ANDROID",
    @ColumnInfo(defaultValue = "'sovereign_local'") val sourceDeviceId: String = "sovereign_local",
    @ColumnInfo(defaultValue = "'COMPLETED'") val recordingState: String = "COMPLETED",
    @ColumnInfo(defaultValue = "'NOT_APPLICABLE'") val transferState: String = "NOT_APPLICABLE",
    @ColumnInfo(defaultValue = "'COMPLETED'") val processingState: String = "COMPLETED",
    @ColumnInfo(defaultValue = "0") val startTimestampMs: Long = 0L,
    val endTimestampMs: Long? = null,
    @ColumnInfo(defaultValue = "''") val userContext: String = "",
    @ColumnInfo(defaultValue = "0") val lastSyncedAtMs: Long = 0L
)

@Entity(
    tableName = "evidence_references",
    indices = [
        Index(value = ["ownerType", "ownerId"]),
        Index(value = ["transcriptId"]),
        Index(value = ["sessionId"])
    ]
)
data class EvidenceReferenceEntity(
    @PrimaryKey val evidenceId: String,
    val ownerType: EvidenceOwnerType,
    val ownerId: String,
    val sessionId: String,
    val segmentId: String? = null,
    val transcriptId: String? = null,
    val speakerLabel: String? = null,
    val timestampStartMs: Long,
    val timestampEndMs: Long,
    val quoteText: String,
    val confidence: Float,
    val verificationStatus: VerificationStatus = VerificationStatus.EXTRACTED,
    val createdAtMs: Long
)

@Entity(
    tableName = "decisions",
    indices = [
        Index(value = ["status"]),
        Index(value = ["sessionId"]),
        Index(value = ["sourceTranscriptId"])
    ]
)
data class DecisionEntity(
    @PrimaryKey val decisionId: String,
    val title: String,
    val description: String,
    val ownerName: String? = null,
    val participantsCsv: String = "",
    val supportingContext: String = "",
    val attributionType: DecisionAttributionType = DecisionAttributionType.DECISION,
    val status: DecisionStatus = DecisionStatus.DECIDED,
    val sessionId: String,
    val sourceTranscriptId: String,
    val decidedAtMs: Long,
    val confidence: Float,
    val verificationStatus: VerificationStatus = VerificationStatus.EXTRACTED,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "commitments",
    indices = [
        Index(value = ["status"]),
        Index(value = ["ownerRole"]),
        Index(value = ["dueAtMs"]),
        Index(value = ["sessionId"]),
        Index(value = ["sourceTranscriptId"])
    ]
)
data class CommitmentEntity(
    @PrimaryKey val commitmentId: String,
    val ownerRole: CommitmentOwnerRole = CommitmentOwnerRole.UNKNOWN,
    val ownerName: String,
    val recipientName: String? = null,
    val actionText: String,
    val dueAtMs: Long? = null,
    val dueLabel: String? = null,
    val status: CommitmentStatus = CommitmentStatus.PENDING,
    val linkedTaskId: String? = null,
    val sessionId: String,
    val sourceTranscriptId: String,
    val confidence: Float,
    val verificationStatus: VerificationStatus = VerificationStatus.EXTRACTED,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "opportunities",
    indices = [
        Index(value = ["opportunityType"]),
        Index(value = ["stage"]),
        Index(value = ["sessionId"]),
        Index(value = ["sourceTranscriptId"])
    ]
)
data class OpportunityEntity(
    @PrimaryKey val opportunityId: String,
    val title: String,
    val description: String,
    val opportunityType: OpportunityType = OpportunityType.INVESTMENT,
    val relatedEntityName: String? = null,
    val potentialValueText: String? = null,
    val nextStep: String? = null,
    val stage: OpportunityStage = OpportunityStage.MENTIONED,
    val sessionId: String,
    val sourceTranscriptId: String,
    val confidence: Float,
    val verificationStatus: VerificationStatus = VerificationStatus.UNVERIFIED,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "risks",
    indices = [
        Index(value = ["severity"]),
        Index(value = ["sessionId"]),
        Index(value = ["sourceTranscriptId"])
    ]
)
data class RiskEntity(
    @PrimaryKey val riskId: String,
    val description: String,
    val relatedEntityName: String? = null,
    val severity: RiskSeverity = RiskSeverity.MEDIUM,
    val sessionId: String,
    val sourceTranscriptId: String,
    val confidence: Float,
    val verificationStatus: VerificationStatus = VerificationStatus.UNVERIFIED,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "financial_records",
    indices = [
        Index(value = ["metricType"]),
        Index(value = ["statementKind"]),
        Index(value = ["sessionId"]),
        Index(value = ["sourceTranscriptId"])
    ]
)
data class FinancialRecordEntity(
    @PrimaryKey val financialId: String,
    val metricType: FinancialMetricType = FinancialMetricType.OTHER,
    val amountValue: Double? = null,
    val currency: String = "",
    val rawAmountText: String,
    val periodLabel: String? = null,
    val relatedEntityName: String? = null,
    val statementKind: StatementKind = StatementKind.TENTATIVE,
    val originalStatement: String,
    val sessionId: String,
    val sourceTranscriptId: String,
    val confidence: Float,
    val verificationStatus: VerificationStatus = VerificationStatus.UNVERIFIED,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "open_questions",
    indices = [
        Index(value = ["isAnswered"]),
        Index(value = ["sessionId"]),
        Index(value = ["sourceTranscriptId"])
    ]
)
data class OpenQuestionEntity(
    @PrimaryKey val questionId: String,
    val questionText: String,
    val isAnswered: Boolean = false,
    val answerSummary: String? = null,
    val responsibleName: String? = null,
    val sessionId: String,
    val sourceTranscriptId: String,
    val confidence: Float,
    val verificationStatus: VerificationStatus = VerificationStatus.EXTRACTED,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Dao
interface ExecutiveIntelligenceDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversationSession(session: ConversationSessionEntity)

    @Query("SELECT * FROM conversation_sessions WHERE sessionId = :sessionId LIMIT 1")
    suspend fun getConversationSession(sessionId: String): ConversationSessionEntity?

    @Query("SELECT * FROM conversation_sessions WHERE sessionId = :sessionId LIMIT 1")
    fun observeConversationSession(sessionId: String): Flow<ConversationSessionEntity?>

    @Query("SELECT * FROM conversation_sessions WHERE captureMode = :mode ORDER BY updatedAtMs DESC LIMIT :limit")
    fun observeSessionsByMode(mode: CaptureMode, limit: Int = 60): Flow<List<ConversationSessionEntity>>

    @Query("SELECT COALESCE((SELECT preserveAudio FROM conversation_sessions WHERE sessionId = :sessionId LIMIT 1), 0)")
    suspend fun isSessionAudioPreserved(sessionId: String): Boolean

    @Query(
        "UPDATE conversation_sessions SET diarizationStatus = :status, diarizationNote = :note, updatedAtMs = :updatedAtMs WHERE sessionId = :sessionId"
    )
    suspend fun updateConversationSessionDiarization(
        sessionId: String,
        status: DiarizationStatus,
        note: String,
        updatedAtMs: Long
    )

    @Query(
        "UPDATE conversation_sessions SET summaryId = :summaryId, updatedAtMs = :updatedAtMs WHERE sessionId = :sessionId"
    )
    suspend fun updateConversationSessionSummaryId(
        sessionId: String,
        summaryId: String,
        updatedAtMs: Long
    )

    @Query(
        "UPDATE conversation_sessions SET title = :title, category = :category, participantsCsv = :participantsCsv, updatedAtMs = :updatedAtMs WHERE sessionId = :sessionId"
    )
    suspend fun updateConversationSessionMetadata(
        sessionId: String,
        title: String,
        category: String,
        participantsCsv: String,
        updatedAtMs: Long
    )

    @Query("UPDATE evidence_references SET speakerLabel = :speakerLabel WHERE transcriptId = :transcriptId")
    suspend fun updateEvidenceSpeakerLabelForTranscript(transcriptId: String, speakerLabel: String?)

    @Query(
        "UPDATE conversation_sessions SET captureMode = :captureMode, title = :title, preserveAudio = :preserveAudio, updatedAtMs = :updatedAtMs WHERE sessionId = :sessionId"
    )
    suspend fun updateConversationSessionClassification(
        sessionId: String,
        captureMode: CaptureMode,
        title: String,
        preserveAudio: Boolean,
        updatedAtMs: Long
    )

    @Query(
        """
        UPDATE conversation_sessions
        SET recordingState = :recordingState,
            transferState = :transferState,
            processingState = :processingState,
            endTimestampMs = COALESCE(:endTimestampMs, endTimestampMs),
            updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId
        """
    )
    suspend fun updateConversationSessionStates(
        sessionId: String,
        recordingState: String,
        transferState: String,
        processingState: String,
        endTimestampMs: Long?,
        updatedAtMs: Long
    )

    @Query("UPDATE conversation_sessions SET lastSyncedAtMs = :syncedAtMs WHERE sessionId = :sessionId")
    suspend fun markSessionLastSynced(sessionId: String, syncedAtMs: Long)

    @Query("UPDATE conversation_sessions SET processingState = :processingState, updatedAtMs = :updatedAtMs WHERE sessionId = :sessionId")
    suspend fun updateConversationSessionProcessingState(
        sessionId: String,
        processingState: String,
        updatedAtMs: Long
    )

    @Query("SELECT * FROM conversation_sessions ORDER BY updatedAtMs DESC LIMIT :limit")
    fun observeRecentConversations(limit: Int = 100): Flow<List<ConversationSessionEntity>>

    @Query("SELECT * FROM conversation_sessions ORDER BY updatedAtMs DESC LIMIT :limit")
    suspend fun getRecentConversations(limit: Int = 80): List<ConversationSessionEntity>

    @Query("SELECT * FROM conversation_sessions WHERE sessionId IN (:ids)")
    suspend fun getConversationsByIds(ids: List<String>): List<ConversationSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvidence(items: List<EvidenceReferenceEntity>)

    @Query("SELECT * FROM evidence_references WHERE ownerType = :ownerType AND ownerId = :ownerId ORDER BY timestampStartMs ASC")
    suspend fun getEvidenceForOwner(ownerType: EvidenceOwnerType, ownerId: String): List<EvidenceReferenceEntity>

    @Query("SELECT * FROM evidence_references WHERE transcriptId IN (:transcriptIds) ORDER BY timestampStartMs ASC")
    suspend fun getEvidenceForTranscripts(transcriptIds: List<String>): List<EvidenceReferenceEntity>

    @Query("SELECT * FROM evidence_references WHERE sessionId = :sessionId ORDER BY timestampStartMs ASC")
    fun observeEvidenceBySession(sessionId: String): Flow<List<EvidenceReferenceEntity>>

    @Query("SELECT * FROM evidence_references ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun getRecentEvidence(limit: Int = 400): List<EvidenceReferenceEntity>

    @Query("SELECT * FROM evidence_references ORDER BY createdAtMs DESC LIMIT :limit")
    fun observeRecentEvidence(limit: Int = 400): Flow<List<EvidenceReferenceEntity>>

    @Query("DELETE FROM evidence_references WHERE transcriptId = :transcriptId")
    suspend fun deleteEvidenceByTranscript(transcriptId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDecisions(items: List<DecisionEntity>)

    @Query("SELECT * FROM decisions ORDER BY decidedAtMs DESC LIMIT :limit")
    fun observeDecisions(limit: Int = 200): Flow<List<DecisionEntity>>

    @Query("SELECT * FROM decisions WHERE sessionId = :sessionId ORDER BY decidedAtMs ASC")
    suspend fun getDecisionsBySession(sessionId: String): List<DecisionEntity>

    @Query("SELECT * FROM decisions WHERE sessionId = :sessionId ORDER BY decidedAtMs ASC")
    fun observeDecisionsBySession(sessionId: String): Flow<List<DecisionEntity>>

    @Query("SELECT * FROM decisions ORDER BY decidedAtMs DESC LIMIT :limit")
    suspend fun getAllDecisions(limit: Int = 400): List<DecisionEntity>

    @Query(
        "UPDATE decisions SET status = :status, attributionType = :attributionType, verificationStatus = :verificationStatus, updatedAtMs = :updatedAtMs WHERE decisionId = :decisionId"
    )
    suspend fun updateDecisionStatusAndAttribution(
        decisionId: String,
        status: DecisionStatus,
        attributionType: DecisionAttributionType,
        verificationStatus: VerificationStatus,
        updatedAtMs: Long
    )

    @Query("DELETE FROM decisions WHERE decisionId = :decisionId")
    suspend fun deleteDecisionById(decisionId: String)

    @Query("DELETE FROM decisions WHERE sourceTranscriptId = :transcriptId")
    suspend fun deleteDecisionsByTranscript(transcriptId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCommitments(items: List<CommitmentEntity>)

    @Query("SELECT * FROM commitments ORDER BY createdAtMs DESC LIMIT :limit")
    fun observeCommitments(limit: Int = 200): Flow<List<CommitmentEntity>>

    @Query("SELECT * FROM commitments WHERE status IN ('PENDING', 'OVERDUE') ORDER BY COALESCE(dueAtMs, 9223372036854775807) ASC, createdAtMs DESC")
    suspend fun getOpenCommitments(): List<CommitmentEntity>

    @Query("SELECT * FROM commitments WHERE sessionId = :sessionId ORDER BY createdAtMs ASC")
    fun observeCommitmentsBySession(sessionId: String): Flow<List<CommitmentEntity>>

    @Query("SELECT * FROM commitments ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun getAllCommitments(limit: Int = 400): List<CommitmentEntity>

    @Query(
        "UPDATE commitments SET status = :status, verificationStatus = :verificationStatus, updatedAtMs = :updatedAtMs WHERE commitmentId = :commitmentId"
    )
    suspend fun updateCommitmentStatus(
        commitmentId: String,
        status: CommitmentStatus,
        verificationStatus: VerificationStatus,
        updatedAtMs: Long
    )

    @Query(
        """
        UPDATE commitments
        SET ownerName = :ownerName,
            ownerRole = :ownerRole,
            recipientName = :recipientName,
            actionText = :actionText,
            dueAtMs = :dueAtMs,
            dueLabel = :dueLabel,
            status = :status,
            verificationStatus = :verificationStatus,
            updatedAtMs = :updatedAtMs
        WHERE commitmentId = :commitmentId
        """
    )
    suspend fun updateCommitmentDetails(
        commitmentId: String,
        ownerName: String,
        ownerRole: CommitmentOwnerRole,
        recipientName: String?,
        actionText: String,
        dueAtMs: Long?,
        dueLabel: String?,
        status: CommitmentStatus,
        verificationStatus: VerificationStatus,
        updatedAtMs: Long
    )

    @Query("DELETE FROM commitments WHERE commitmentId = :commitmentId")
    suspend fun deleteCommitmentById(commitmentId: String)

    @Query(
        """
        UPDATE commitments
        SET ownerName = :ownerName,
            ownerRole = :ownerRole,
            verificationStatus = :verificationStatus,
            updatedAtMs = :updatedAtMs
        WHERE commitmentId = :commitmentId
        """
    )
    suspend fun updateCommitmentOwner(
        commitmentId: String,
        ownerName: String,
        ownerRole: CommitmentOwnerRole,
        verificationStatus: VerificationStatus,
        updatedAtMs: Long
    )

    @Query("UPDATE commitments SET ownerName = :newOwner, updatedAtMs = :updatedAtMs WHERE sessionId = :sessionId AND ownerName = :oldOwner")
    suspend fun renameCommitmentOwnerForSession(sessionId: String, oldOwner: String, newOwner: String, updatedAtMs: Long)

    @Query("UPDATE decisions SET ownerName = :newOwner, updatedAtMs = :updatedAtMs WHERE sessionId = :sessionId AND ownerName = :oldOwner")
    suspend fun renameDecisionOwnerForSession(sessionId: String, oldOwner: String, newOwner: String, updatedAtMs: Long)

    @Query(
        """
        SELECT * FROM commitments
        WHERE ownerName LIKE '%' || :name || '%' OR COALESCE(recipientName, '') LIKE '%' || :name || '%'
        ORDER BY COALESCE(dueAtMs, 9223372036854775807) ASC, createdAtMs DESC
        LIMIT :limit
        """
    )
    fun observeCommitmentsForPersonName(name: String, limit: Int = 80): Flow<List<CommitmentEntity>>

    @Query("DELETE FROM commitments WHERE sourceTranscriptId = :transcriptId")
    suspend fun deleteCommitmentsByTranscript(transcriptId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOpportunities(items: List<OpportunityEntity>)

    @Query("SELECT * FROM opportunities ORDER BY updatedAtMs DESC LIMIT :limit")
    fun observeOpportunities(limit: Int = 200): Flow<List<OpportunityEntity>>

    @Query("SELECT * FROM opportunities WHERE sessionId = :sessionId ORDER BY createdAtMs ASC")
    fun observeOpportunitiesBySession(sessionId: String): Flow<List<OpportunityEntity>>

    @Query("SELECT * FROM opportunities ORDER BY updatedAtMs DESC LIMIT :limit")
    suspend fun getAllOpportunities(limit: Int = 400): List<OpportunityEntity>

    @Query(
        "UPDATE opportunities SET stage = :stage, nextStep = :nextStep, verificationStatus = :verificationStatus, updatedAtMs = :updatedAtMs WHERE opportunityId = :opportunityId"
    )
    suspend fun updateOpportunityStage(
        opportunityId: String,
        stage: OpportunityStage,
        nextStep: String?,
        verificationStatus: VerificationStatus,
        updatedAtMs: Long
    )

    @Query("DELETE FROM opportunities WHERE opportunityId = :opportunityId")
    suspend fun deleteOpportunityById(opportunityId: String)

    @Query(
        """
        SELECT * FROM opportunities
        WHERE COALESCE(relatedEntityName, '') LIKE '%' || :name || '%' OR description LIKE '%' || :name || '%'
        ORDER BY updatedAtMs DESC
        LIMIT :limit
        """
    )
    fun observeOpportunitiesForEntityName(name: String, limit: Int = 80): Flow<List<OpportunityEntity>>

    @Query("DELETE FROM opportunities WHERE sourceTranscriptId = :transcriptId")
    suspend fun deleteOpportunitiesByTranscript(transcriptId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRisks(items: List<RiskEntity>)

    @Query("SELECT * FROM risks ORDER BY updatedAtMs DESC LIMIT :limit")
    fun observeRisks(limit: Int = 200): Flow<List<RiskEntity>>

    @Query("SELECT * FROM risks ORDER BY updatedAtMs DESC LIMIT :limit")
    suspend fun getAllRisks(limit: Int = 400): List<RiskEntity>

    @Query(
        "UPDATE risks SET severity = :severity, verificationStatus = :verificationStatus, updatedAtMs = :updatedAtMs WHERE riskId = :riskId"
    )
    suspend fun updateRiskVerification(
        riskId: String,
        severity: RiskSeverity,
        verificationStatus: VerificationStatus,
        updatedAtMs: Long
    )

    @Query("DELETE FROM risks WHERE riskId = :riskId")
    suspend fun deleteRiskById(riskId: String)

    @Query("SELECT * FROM risks WHERE sessionId = :sessionId ORDER BY createdAtMs ASC")
    fun observeRisksBySession(sessionId: String): Flow<List<RiskEntity>>

    @Query(
        """
        SELECT * FROM risks
        WHERE COALESCE(relatedEntityName, '') LIKE '%' || :name || '%' OR description LIKE '%' || :name || '%'
        ORDER BY updatedAtMs DESC
        LIMIT :limit
        """
    )
    fun observeRisksForEntityName(name: String, limit: Int = 80): Flow<List<RiskEntity>>

    @Query("DELETE FROM risks WHERE sourceTranscriptId = :transcriptId")
    suspend fun deleteRisksByTranscript(transcriptId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFinancialRecords(items: List<FinancialRecordEntity>)

    @Query("SELECT * FROM financial_records ORDER BY updatedAtMs DESC LIMIT :limit")
    fun observeFinancialRecords(limit: Int = 200): Flow<List<FinancialRecordEntity>>

    @Query(
        "UPDATE financial_records SET statementKind = :statementKind, verificationStatus = :verificationStatus, updatedAtMs = :updatedAtMs WHERE financialId = :financialId"
    )
    suspend fun updateFinancialVerification(
        financialId: String,
        statementKind: StatementKind,
        verificationStatus: VerificationStatus,
        updatedAtMs: Long
    )

    @Query("SELECT * FROM financial_records WHERE sessionId = :sessionId ORDER BY createdAtMs ASC")
    fun observeFinancialRecordsBySession(sessionId: String): Flow<List<FinancialRecordEntity>>

    @Query("SELECT * FROM financial_records ORDER BY updatedAtMs DESC LIMIT :limit")
    suspend fun getAllFinancialRecords(limit: Int = 400): List<FinancialRecordEntity>

    @Query(
        """
        SELECT * FROM financial_records
        WHERE COALESCE(relatedEntityName, '') LIKE '%' || :name || '%' OR originalStatement LIKE '%' || :name || '%'
        ORDER BY updatedAtMs DESC
        LIMIT :limit
        """
    )
    fun observeFinancialsForEntityName(name: String, limit: Int = 80): Flow<List<FinancialRecordEntity>>

    @Query("DELETE FROM financial_records WHERE sourceTranscriptId = :transcriptId")
    suspend fun deleteFinancialRecordsByTranscript(transcriptId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOpenQuestions(items: List<OpenQuestionEntity>)

    @Query("SELECT * FROM open_questions WHERE isAnswered = 0 ORDER BY updatedAtMs DESC LIMIT :limit")
    fun observeUnansweredQuestions(limit: Int = 200): Flow<List<OpenQuestionEntity>>

    @Query("SELECT * FROM open_questions ORDER BY isAnswered ASC, updatedAtMs DESC LIMIT :limit")
    fun observeAllOpenQuestions(limit: Int = 200): Flow<List<OpenQuestionEntity>>

    @Query(
        "UPDATE open_questions SET isAnswered = :isAnswered, answerSummary = :answerSummary, updatedAtMs = :updatedAtMs WHERE questionId = :questionId"
    )
    suspend fun markQuestionAnswered(
        questionId: String,
        isAnswered: Boolean,
        answerSummary: String?,
        updatedAtMs: Long
    )

    @Query("SELECT * FROM open_questions WHERE isAnswered = 0 ORDER BY updatedAtMs DESC LIMIT :limit")
    suspend fun getUnansweredQuestions(limit: Int = 200): List<OpenQuestionEntity>

    @Query("SELECT * FROM open_questions ORDER BY updatedAtMs DESC LIMIT :limit")
    suspend fun getAllOpenQuestions(limit: Int = 200): List<OpenQuestionEntity>

    @Query("SELECT * FROM open_questions WHERE sessionId = :sessionId ORDER BY createdAtMs ASC")
    fun observeQuestionsBySession(sessionId: String): Flow<List<OpenQuestionEntity>>

    @Query(
        """
        SELECT * FROM open_questions
        WHERE COALESCE(responsibleName, '') LIKE '%' || :name || '%' OR questionText LIKE '%' || :name || '%'
        ORDER BY updatedAtMs DESC
        LIMIT :limit
        """
    )
    fun observeQuestionsForEntityName(name: String, limit: Int = 80): Flow<List<OpenQuestionEntity>>

    @Query("DELETE FROM open_questions WHERE sourceTranscriptId = :transcriptId")
    suspend fun deleteQuestionsByTranscript(transcriptId: String)

    @Query("DELETE FROM evidence_references")
    suspend fun deleteAllEvidence()

    @Query("DELETE FROM decisions")
    suspend fun deleteAllDecisions()

    @Query("DELETE FROM commitments")
    suspend fun deleteAllCommitments()

    @Query("DELETE FROM opportunities")
    suspend fun deleteAllOpportunities()

    @Query("DELETE FROM risks")
    suspend fun deleteAllRisks()

    @Query("DELETE FROM financial_records")
    suspend fun deleteAllFinancialRecords()

    @Query("DELETE FROM open_questions")
    suspend fun deleteAllQuestions()

    @Query("DELETE FROM conversation_sessions")
    suspend fun deleteAllConversationSessions()

    suspend fun deleteBySourceTranscript(transcriptId: String) {
        deleteEvidenceByTranscript(transcriptId)
        deleteDecisionsByTranscript(transcriptId)
        deleteCommitmentsByTranscript(transcriptId)
        deleteOpportunitiesByTranscript(transcriptId)
        deleteRisksByTranscript(transcriptId)
        deleteFinancialRecordsByTranscript(transcriptId)
        deleteQuestionsByTranscript(transcriptId)
    }

    suspend fun deleteAllExecutiveData() {
        deleteAllEvidence()
        deleteAllDecisions()
        deleteAllCommitments()
        deleteAllOpportunities()
        deleteAllRisks()
        deleteAllFinancialRecords()
        deleteAllQuestions()
        deleteAllConversationSessions()
    }
}
