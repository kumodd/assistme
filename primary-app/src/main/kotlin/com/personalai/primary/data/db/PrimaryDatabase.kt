package com.personalai.primary.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.personalai.protocol.CommandType
import com.personalai.protocol.PeerRoleType
import com.personalai.protocol.ProtocolErrorCode
import com.personalai.protocol.RecorderState
import kotlinx.coroutines.flow.Flow

enum class AsrProcessingStatus {
    PENDING,
    PROCESSING,
    COMPLETED,
    FAILED
}

enum class MemoryExtractionStatus {
    PENDING,
    COMPLETED,
    FAILED
}

enum class MemoryCategory {
    FACT,
    PREFERENCE,
    DECISION,
    COMMITMENT,
    TASK,
    DEADLINE,
    EVENT,
    IDEA,
    QUESTION,
    ENTITY,
    PROJECT,
    MEETING_NOTE,
    FOLLOW_UP
}

enum class CertaintyLevel {
    EXPLICIT,
    INFERRED_MEDIUM,
    UNCERTAIN
}

enum class EntityNodeType {
    PERSON,
    PROJECT,
    ORGANIZATION,
    PLACE,
    TOPIC
}

enum class TaskReminderStatus {
    OPEN,
    DONE,
    DISMISSED
}

enum class SummaryType {
    CONVERSATION,
    DAILY,
    WEEKLY,
    MEETING
}

enum class EmbeddingOwnerType {
    TRANSCRIPT,
    MEMORY,
    TRANSCRIPT_CHUNK,
    SUMMARY,
    DECISION,
    COMMITMENT,
    OPPORTUNITY,
    PERSON,
    COMPANY
}

@Entity(tableName = "paired_recorders")
data class PairedRecorderEntity(
    @PrimaryKey val deviceId: String,
    val deviceName: String,
    val bleAddress: String,
    val firmwareVersion: String,
    val pairedAtMs: Long,
    val lastConnectedAtMs: Long? = null,
    val lastSyncTimestampMs: Long? = null,
    val lastKnownRecorderState: RecorderState = RecorderState.UNCONFIGURED,
    val lastBatteryPct: Int = -1,
    val lastFreeStorageBytes: Long = 0L,
    val lastTotalStorageBytes: Long = 0L,
    val lastPendingSyncCount: Int = 0,
    @ColumnInfo(defaultValue = "'SECONDARY_RECORDER'")
    val peerRole: PeerRoleType = PeerRoleType.SECONDARY_RECORDER,
    @ColumnInfo(defaultValue = "0")
    val lastVaultRevision: Long = 0L
)

@Entity(tableName = "command_audit")
data class CommandAuditEntity(
    @PrimaryKey val commandId: String,
    val commandType: CommandType,
    val sentAtMs: Long,
    val success: Boolean,
    val errorCode: ProtocolErrorCode,
    val message: String,
    val rttMs: Long
)

@Entity(
    tableName = "synced_sessions",
    indices = [Index(value = ["lastSegmentAtMs"])]
)
data class SyncedSessionEntity(
    @PrimaryKey val sessionId: String,
    val deviceId: String,
    val firstSegmentAtMs: Long,
    val lastSegmentAtMs: Long,
    val segmentCount: Int
)

@Entity(
    tableName = "synced_segments",
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["sequenceNumber"]),
        Index(value = ["asrStatus"]),
        Index(value = ["startTimestampMs"]),
        Index(value = ["audioDeleted", "startTimestampMs"]),
        Index(value = ["captureMode"])
    ]
)
data class SyncedSegmentEntity(
    @PrimaryKey val segmentId: String,
    val sessionId: String,
    val sequenceNumber: Long,
    val startTimestampMs: Long,
    val endTimestampMs: Long,
    val durationMs: Long,
    val localEncryptedAudioPath: String,
    val wavSizeBytes: Long,
    val checksum: String,
    val syncedAtMs: Long,
    val asrStatus: AsrProcessingStatus = AsrProcessingStatus.PENDING,
    val asrError: String? = null,
    @ColumnInfo(defaultValue = "0") val audioDeleted: Boolean = false,
    val audioDeletedAtMs: Long? = null,
    @ColumnInfo(defaultValue = "'AMBIENT'") val captureMode: CaptureMode = CaptureMode.AMBIENT,
    @ColumnInfo(defaultValue = "'sovereign_local'") val sourceDeviceId: String = "sovereign_local",
    @ColumnInfo(defaultValue = "'LOCAL'") val transferState: String = "LOCAL"
)

@Entity(
    tableName = "transcripts",
    foreignKeys = [
        ForeignKey(
            entity = SyncedSegmentEntity::class,
            parentColumns = ["segmentId"],
            childColumns = ["segmentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["segmentId"], unique = true),
        Index(value = ["sessionId"]),
        Index(value = ["language"]),
        Index(value = ["startTimeMs"])
    ]
)
data class TranscriptEntity(
    @PrimaryKey val transcriptId: String,
    val segmentId: String,
    val sessionId: String,
    val text: String,
    val language: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val confidence: Float,
    val speakerLabel: String? = null,
    val asrProvider: String,
    val createdAtMs: Long,
    val memoryExtractionStatus: MemoryExtractionStatus = MemoryExtractionStatus.PENDING
)

@Fts4(contentEntity = TranscriptEntity::class)
@Entity(tableName = "transcripts_fts")
data class TranscriptFtsEntity(
    val text: String,
    val language: String
)

@Entity(
    tableName = "memory_items",
    foreignKeys = [
        ForeignKey(
            entity = TranscriptEntity::class,
            parentColumns = ["transcriptId"],
            childColumns = ["sourceTranscriptId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["sourceTranscriptId"]),
        Index(value = ["sessionId"]),
        Index(value = ["category"]),
        Index(value = ["sourceTimestampMs"]),
        Index(value = ["isArchived", "isPinned", "sourceTimestampMs"])
    ]
)
data class MemoryItemEntity(
    @PrimaryKey val memoryId: String,
    val category: MemoryCategory,
    val title: String,
    val content: String,
    val sourceTranscriptId: String,
    val sourceSegmentId: String,
    val sessionId: String,
    val sourceTimestampMs: Long,
    val confidence: Float,
    val certaintyLevel: CertaintyLevel,
    val entitiesCsv: String = "",
    val extractedAtMs: Long,
    val isArchived: Boolean = false,
    @ColumnInfo(defaultValue = "0") val isPinned: Boolean = false,
    @ColumnInfo(defaultValue = "0") val updatedAtMs: Long = 0L
)

@Entity(
    tableName = "entity_nodes",
    indices = [Index(value = ["normalizedName"], unique = true)]
)
data class EntityNodeEntity(
    @PrimaryKey val entityId: String,
    val name: String,
    val normalizedName: String,
    val entityType: EntityNodeType,
    val mentionCount: Int = 1,
    val lastMentionedMs: Long
)

@Entity(
    tableName = "memory_entity_cross_ref",
    primaryKeys = ["memoryId", "entityId"],
    foreignKeys = [
        ForeignKey(
            entity = MemoryItemEntity::class,
            parentColumns = ["memoryId"],
            childColumns = ["memoryId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = EntityNodeEntity::class,
            parentColumns = ["entityId"],
            childColumns = ["entityId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["entityId"])]
)
data class MemoryEntityCrossRef(
    val memoryId: String,
    val entityId: String
)

@Entity(
    tableName = "task_reminders",
    foreignKeys = [
        ForeignKey(
            entity = MemoryItemEntity::class,
            parentColumns = ["memoryId"],
            childColumns = ["memoryId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["memoryId"]),
        Index(value = ["status"]),
        Index(value = ["dueAtMs"])
    ]
)
data class TaskReminderEntity(
    @PrimaryKey val taskId: String,
    val memoryId: String?,
    val sourceTranscriptId: String,
    val title: String,
    val notes: String,
    val dueAtMs: Long? = null,
    val dueLabel: String? = null,
    val status: TaskReminderStatus = TaskReminderStatus.OPEN,
    val notificationScheduled: Boolean = false,
    val createdAtMs: Long,
    @ColumnInfo(defaultValue = "1") val priority: Int = 1
)

@Entity(
    tableName = "summaries",
    indices = [
        Index(value = ["summaryType"]),
        Index(value = ["periodEndMs"]),
        Index(value = ["sessionId"])
    ]
)
data class SummaryEntity(
    @PrimaryKey val summaryId: String,
    val summaryType: SummaryType,
    val title: String,
    val periodStartMs: Long,
    val periodEndMs: Long,
    val sessionId: String? = null,
    val markdownBody: String,
    val keyDecisionsJson: String = "[]",
    val pendingTasksJson: String = "[]",
    val followUpsJson: String = "[]",
    val sourceTranscriptIdsJson: String = "[]",
    val createdAtMs: Long,
    @ColumnInfo(defaultValue = "''") val tldr: String = "",
    @ColumnInfo(defaultValue = "'EXECUTIVE_BRIEF'") val templateKey: String = "EXECUTIVE_BRIEF"
)

@Entity(
    tableName = "session_bookmarks",
    indices = [
        Index(value = ["sessionId", "timestampMs"]),
        Index(value = ["createdAtMs"])
    ]
)
data class SessionBookmarkEntity(
    @PrimaryKey val bookmarkId: String,
    val sessionId: String,
    val timestampMs: Long,
    val relativeMs: Long,
    @ColumnInfo(defaultValue = "'Highlight'") val label: String = "Highlight",
    @ColumnInfo(defaultValue = "''") val note: String = "",
    val createdAtMs: Long
)

@Entity(
    tableName = "embedding_vectors",
    indices = [Index(value = ["ownerType", "ownerId", "modelId"], unique = true)]
)
data class EmbeddingVectorEntity(
    @PrimaryKey val vectorId: String,
    val ownerType: EmbeddingOwnerType,
    val ownerId: String,
    val modelId: String,
    val dimensions: Int,
    val vectorBlob: ByteArray,
    val updatedAtMs: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EmbeddingVectorEntity) return false
        return vectorId == other.vectorId &&
            ownerType == other.ownerType &&
            ownerId == other.ownerId &&
            modelId == other.modelId &&
            dimensions == other.dimensions &&
            vectorBlob.contentEquals(other.vectorBlob) &&
            updatedAtMs == other.updatedAtMs
    }

    override fun hashCode(): Int {
        var result = vectorId.hashCode()
        result = 31 * result + ownerType.hashCode()
        result = 31 * result + ownerId.hashCode()
        result = 31 * result + modelId.hashCode()
        result = 31 * result + dimensions
        result = 31 * result + vectorBlob.contentHashCode()
        result = 31 * result + updatedAtMs.hashCode()
        return result
    }
}

@Entity(
    tableName = "ask_ai_audit",
    indices = [Index(value = ["createdAtMs"])]
)
data class AskAiAuditEntity(
    @PrimaryKey val queryId: String,
    val question: String,
    val answer: String,
    val citedTranscriptIdsJson: String,
    val citedMemoryIdsJson: String,
    val providerUsed: String,
    val createdAtMs: Long
)

@Entity(
    tableName = "vault_tombstones",
    indices = [Index(value = ["revision"])]
)
data class VaultTombstoneEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val entityType: String,
    val entityId: String,
    val revision: Long,
    val deletedAtMs: Long
)

@Entity(
    tableName = "transcript_chunks",
    indices = [
        Index(value = ["sessionId", "startTimeMs"]),
        Index(value = ["startTimeMs"]),
        Index(value = ["endTimeMs"])
    ]
)
data class TranscriptChunkEntity(
    @PrimaryKey val chunkId: String,
    val sessionId: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val transcriptIdsJson: String,
    val mergedText: String,
    val rollingSummary: String? = null,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "sovereign_command_dedupe",
    indices = [Index(value = ["expiresAtMs"])]
)
data class SovereignCommandDedupeEntity(
    @PrimaryKey val commandId: String,
    val sequenceNumber: Long,
    val expiresAtMs: Long,
    val ackJson: String
)

data class SegmentWithTranscript(
    @Embedded val segment: SyncedSegmentEntity,
    @Relation(
        parentColumn = "segmentId",
        entityColumn = "segmentId"
    )
    val transcript: TranscriptEntity?
)

class PrimaryTypeConverters {
    @TypeConverter fun fromRecorderState(value: RecorderState): String = value.name
    @TypeConverter fun toRecorderState(value: String): RecorderState = RecorderState.valueOf(value)

    @TypeConverter fun fromCommandType(value: CommandType): String = value.name
    @TypeConverter fun toCommandType(value: String): CommandType = CommandType.valueOf(value)

    @TypeConverter fun fromErrorCode(value: ProtocolErrorCode): String = value.name
    @TypeConverter fun toErrorCode(value: String): ProtocolErrorCode = ProtocolErrorCode.valueOf(value)

    @TypeConverter fun fromAsrStatus(value: AsrProcessingStatus): String = value.name
    @TypeConverter fun toAsrStatus(value: String): AsrProcessingStatus = AsrProcessingStatus.valueOf(value)

    @TypeConverter fun fromMemExtStatus(value: MemoryExtractionStatus): String = value.name
    @TypeConverter fun toMemExtStatus(value: String): MemoryExtractionStatus = MemoryExtractionStatus.valueOf(value)

    @TypeConverter fun fromMemoryCategory(value: MemoryCategory): String = value.name
    @TypeConverter fun toMemoryCategory(value: String): MemoryCategory = MemoryCategory.valueOf(value)

    @TypeConverter fun fromCertainty(value: CertaintyLevel): String = value.name
    @TypeConverter fun toCertainty(value: String): CertaintyLevel = CertaintyLevel.valueOf(value)

    @TypeConverter fun fromEntityType(value: EntityNodeType): String = value.name
    @TypeConverter fun toEntityType(value: String): EntityNodeType = EntityNodeType.valueOf(value)

    @TypeConverter fun fromTaskStatus(value: TaskReminderStatus): String = value.name
    @TypeConverter fun toTaskStatus(value: String): TaskReminderStatus = TaskReminderStatus.valueOf(value)

    @TypeConverter fun fromSummaryType(value: SummaryType): String = value.name
    @TypeConverter fun toSummaryType(value: String): SummaryType = SummaryType.valueOf(value)

    @TypeConverter fun fromEmbeddingOwner(value: EmbeddingOwnerType): String = value.name
    @TypeConverter fun toEmbeddingOwner(value: String): EmbeddingOwnerType = EmbeddingOwnerType.valueOf(value)

    @TypeConverter fun fromPeerRole(value: PeerRoleType): String = value.name
    @TypeConverter fun toPeerRole(value: String): PeerRoleType = PeerRoleType.parseOrDefault(value)

    @TypeConverter fun fromCaptureMode(value: CaptureMode): String = value.name
    @TypeConverter fun toCaptureMode(value: String): CaptureMode =
        runCatching { CaptureMode.valueOf(value) }.getOrDefault(CaptureMode.AMBIENT)

    @TypeConverter fun fromVerificationStatus(value: VerificationStatus): String = value.name
    @TypeConverter fun toVerificationStatus(value: String): VerificationStatus =
        runCatching { VerificationStatus.valueOf(value) }.getOrDefault(VerificationStatus.UNVERIFIED)

    @TypeConverter fun fromStatementKind(value: StatementKind): String = value.name
    @TypeConverter fun toStatementKind(value: String): StatementKind =
        runCatching { StatementKind.valueOf(value) }.getOrDefault(StatementKind.TENTATIVE)

    @TypeConverter fun fromDecisionStatus(value: DecisionStatus): String = value.name
    @TypeConverter fun toDecisionStatus(value: String): DecisionStatus =
        runCatching { DecisionStatus.valueOf(value) }.getOrDefault(DecisionStatus.PROPOSED)

    @TypeConverter fun fromDecisionAttributionType(value: DecisionAttributionType): String = value.name
    @TypeConverter fun toDecisionAttributionType(value: String): DecisionAttributionType =
        runCatching { DecisionAttributionType.valueOf(value) }.getOrDefault(DecisionAttributionType.IDEA)

    @TypeConverter fun fromCommitmentOwnerRole(value: CommitmentOwnerRole): String = value.name
    @TypeConverter fun toCommitmentOwnerRole(value: String): CommitmentOwnerRole =
        runCatching { CommitmentOwnerRole.valueOf(value) }.getOrDefault(CommitmentOwnerRole.UNKNOWN)

    @TypeConverter fun fromCommitmentStatus(value: CommitmentStatus): String = value.name
    @TypeConverter fun toCommitmentStatus(value: String): CommitmentStatus =
        runCatching { CommitmentStatus.valueOf(value) }.getOrDefault(CommitmentStatus.PENDING)

    @TypeConverter fun fromOpportunityType(value: OpportunityType): String = value.name
    @TypeConverter fun toOpportunityType(value: String): OpportunityType =
        runCatching { OpportunityType.valueOf(value) }.getOrDefault(OpportunityType.OTHER)

    @TypeConverter fun fromOpportunityStage(value: OpportunityStage): String = value.name
    @TypeConverter fun toOpportunityStage(value: String): OpportunityStage =
        runCatching { OpportunityStage.valueOf(value) }.getOrDefault(OpportunityStage.MENTIONED)

    @TypeConverter fun fromRiskSeverity(value: RiskSeverity): String = value.name
    @TypeConverter fun toRiskSeverity(value: String): RiskSeverity =
        runCatching { RiskSeverity.valueOf(value) }.getOrDefault(RiskSeverity.MEDIUM)

    @TypeConverter fun fromFinancialMetricType(value: FinancialMetricType): String = value.name
    @TypeConverter fun toFinancialMetricType(value: String): FinancialMetricType =
        runCatching { FinancialMetricType.valueOf(value) }.getOrDefault(FinancialMetricType.OTHER)

    @TypeConverter fun fromEvidenceOwnerType(value: EvidenceOwnerType): String = value.name
    @TypeConverter fun toEvidenceOwnerType(value: String): EvidenceOwnerType =
        runCatching { EvidenceOwnerType.valueOf(value) }.getOrDefault(EvidenceOwnerType.MEMORY)

    @TypeConverter fun fromSpeakerMatchState(value: SpeakerMatchState): String = value.name
    @TypeConverter fun toSpeakerMatchState(value: String): SpeakerMatchState =
        runCatching { SpeakerMatchState.valueOf(value) }.getOrDefault(SpeakerMatchState.UNKNOWN)

    @TypeConverter fun fromVoiceConsentStatus(value: VoiceConsentStatus): String = value.name
    @TypeConverter fun toVoiceConsentStatus(value: String): VoiceConsentStatus =
        runCatching { VoiceConsentStatus.valueOf(value) }.getOrDefault(VoiceConsentStatus.NOT_REQUESTED)

    @TypeConverter fun fromVoiceVerificationStatus(value: VoiceVerificationStatus): String = value.name
    @TypeConverter fun toVoiceVerificationStatus(value: String): VoiceVerificationStatus =
        runCatching { VoiceVerificationStatus.valueOf(value) }.getOrDefault(VoiceVerificationStatus.UNVERIFIED)

    @TypeConverter fun fromDiarizationStatus(value: DiarizationStatus): String = value.name
    @TypeConverter fun toDiarizationStatus(value: String): DiarizationStatus =
        runCatching { DiarizationStatus.valueOf(value) }.getOrDefault(DiarizationStatus.PENDING)

    @TypeConverter fun fromEntityKind(value: EntityKind): String = value.name
    @TypeConverter fun toEntityKind(value: String): EntityKind =
        runCatching { EntityKind.valueOf(value) }.getOrDefault(EntityKind.OTHER)

    @TypeConverter fun fromRelationshipType(value: RelationshipType): String = value.name
    @TypeConverter fun toRelationshipType(value: String): RelationshipType =
        runCatching { RelationshipType.valueOf(value) }.getOrDefault(RelationshipType.OTHER)

    @TypeConverter fun fromAliasMatchType(value: AliasMatchType): String = value.name
    @TypeConverter fun toAliasMatchType(value: String): AliasMatchType =
        runCatching { AliasMatchType.valueOf(value) }.getOrDefault(AliasMatchType.EXACT)
}

@Dao
interface PairedRecorderDao {
    @Query("SELECT * FROM paired_recorders LIMIT 1")
    fun observePairedDevice(): Flow<PairedRecorderEntity?>

    @Query("SELECT * FROM paired_recorders LIMIT 1")
    suspend fun getPairedDevice(): PairedRecorderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: PairedRecorderEntity)

    @Query("DELETE FROM paired_recorders")
    suspend fun deleteAll()
}

@Dao
interface CommandAuditDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: CommandAuditEntity)

    @Query("SELECT * FROM command_audit ORDER BY sentAtMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 40): Flow<List<CommandAuditEntity>>

    @Query("DELETE FROM command_audit WHERE commandId NOT IN (SELECT commandId FROM command_audit ORDER BY sentAtMs DESC LIMIT :keepCount)")
    suspend fun pruneKeepingLatest(keepCount: Int = 500)

    @Query("DELETE FROM command_audit")
    suspend fun deleteAll()
}

@Dao
interface SyncedContentDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: SyncedSessionEntity)

    @Query("SELECT * FROM synced_sessions WHERE sessionId = :sessionId LIMIT 1")
    suspend fun getSession(sessionId: String): SyncedSessionEntity?

    @Query("SELECT * FROM synced_sessions ORDER BY lastSegmentAtMs DESC")
    fun observeSessions(): Flow<List<SyncedSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSegment(segment: SyncedSegmentEntity): Long

    @Query("SELECT * FROM synced_segments WHERE sessionId = :sessionId ORDER BY startTimestampMs ASC")
    suspend fun getSegmentsBySession(sessionId: String): List<SyncedSegmentEntity>

    @Query("SELECT * FROM synced_segments WHERE segmentId = :segmentId LIMIT 1")
    suspend fun getSegment(segmentId: String): SyncedSegmentEntity?

    @Query("SELECT * FROM synced_segments WHERE checksum = :checksum LIMIT 1")
    suspend fun getSegmentByChecksum(checksum: String): SyncedSegmentEntity?

    @Query("SELECT COUNT(*) FROM synced_segments WHERE sessionId = :sessionId")
    suspend fun getSegmentsCountForSession(sessionId: String): Int

    @Query("SELECT COUNT(*) FROM synced_segments WHERE sessionId = :sessionId AND asrStatus IN ('PENDING', 'PROCESSING')")
    suspend fun getIncompleteAsrCountForSession(sessionId: String): Int

    @Query("SELECT * FROM synced_segments WHERE asrStatus = 'PENDING' ORDER BY sequenceNumber ASC")
    suspend fun getPendingAsrSegments(): List<SyncedSegmentEntity>

    @Query("UPDATE synced_segments SET asrStatus = :status, asrError = :error WHERE segmentId = :segmentId")
    suspend fun updateAsrStatus(segmentId: String, status: AsrProcessingStatus, error: String?)

    @Query("UPDATE synced_segments SET asrStatus = 'PENDING', asrError = NULL WHERE asrStatus = 'FAILED' AND audioDeleted = 0")
    suspend fun resetFailedAsrToPending()

    @Query("UPDATE synced_segments SET asrStatus = 'PENDING', asrError = NULL WHERE asrStatus = 'PROCESSING'")
    suspend fun resetInterruptedProcessingToPending()

    @androidx.room.Transaction
    @Query("SELECT * FROM synced_segments ORDER BY startTimestampMs DESC LIMIT :limit")
    fun observeSegmentsWithTranscripts(limit: Int = 200): Flow<List<SegmentWithTranscript>>

    @Query("SELECT COUNT(*) FROM synced_segments")
    fun observeTotalSyncedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM synced_segments WHERE asrStatus = 'PENDING' OR asrStatus = 'PROCESSING'")
    fun observePendingAsrCount(): Flow<Int>

    @Query(
        """
        SELECT * FROM synced_segments
        WHERE audioDeleted = 0
          AND asrStatus = 'COMPLETED'
          AND MAX(syncedAtMs, startTimestampMs) <= :cutoffMs
        ORDER BY syncedAtMs ASC
        """
    )
    suspend fun getAudioSegmentsOlderThan(cutoffMs: Long): List<SyncedSegmentEntity>

    @Query(
        """
        SELECT * FROM synced_segments
        WHERE audioDeleted = 0
          AND asrStatus = 'COMPLETED'
          AND MAX(syncedAtMs, startTimestampMs) < :cutoffMs
          AND EXISTS (
              SELECT 1 FROM transcripts t
              WHERE t.segmentId = synced_segments.segmentId
                AND TRIM(t.text) != ''
                AND t.text != '[Inaudible / No Speech Text]'
          )
        ORDER BY syncedAtMs ASC
        """
    )
    suspend fun getRetentionEligibleAudioSegments(cutoffMs: Long): List<SyncedSegmentEntity>

    @Query(
        """
        SELECT * FROM synced_segments
        WHERE audioDeleted = 0
          AND asrStatus = 'COMPLETED'
          AND EXISTS (
              SELECT 1 FROM transcripts t
              WHERE t.segmentId = synced_segments.segmentId
                AND TRIM(t.text) != ''
                AND t.text != '[Inaudible / No Speech Text]'
          )
        ORDER BY syncedAtMs ASC
        """
    )
    suspend fun getAllVerifiedTranscribedAudioSegments(): List<SyncedSegmentEntity>

    @Query(
        """
        SELECT EXISTS (
            SELECT 1 FROM synced_segments s
            INNER JOIN transcripts t ON t.segmentId = s.segmentId
            WHERE s.segmentId = :segmentId
              AND s.audioDeleted = 0
              AND s.asrStatus = 'COMPLETED'
              AND TRIM(t.text) != ''
              AND t.text != '[Inaudible / No Speech Text]'
        )
        """
    )
    suspend fun isSegmentVerifiedTranscribed(segmentId: String): Boolean

    @Query("SELECT COUNT(*) FROM synced_segments WHERE audioDeleted = 0")
    fun observeActiveAudioChunkCount(): Flow<Int>

    @Query("SELECT COALESCE(SUM(wavSizeBytes), 0) FROM synced_segments WHERE audioDeleted = 0")
    fun observeActiveAudioBytes(): Flow<Long>

    @Query("SELECT COALESCE(MIN(sequenceNumber), 0) FROM synced_segments")
    suspend fun getMinSequenceNumber(): Long

    @Query("UPDATE synced_segments SET audioDeleted = 1, audioDeletedAtMs = :deletedAtMs WHERE segmentId = :segmentId")
    suspend fun markAudioDeleted(segmentId: String, deletedAtMs: Long)

    @Query("DELETE FROM synced_segments")
    suspend fun deleteAllSegments()

    @Query("DELETE FROM synced_sessions")
    suspend fun deleteAllSessions()
}

@Dao
interface TranscriptDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(transcript: TranscriptEntity)

    @Query("SELECT * FROM transcripts WHERE transcriptId = :id LIMIT 1")
    suspend fun getById(id: String): TranscriptEntity?

    @Query("SELECT * FROM transcripts WHERE segmentId = :segmentId LIMIT 1")
    suspend fun getBySegmentId(segmentId: String): TranscriptEntity?

    @Query(
        """
        UPDATE transcripts
        SET text = :text,
            language = :language,
            confidence = :confidence,
            asrProvider = :asrProvider,
            createdAtMs = :createdAtMs
        WHERE transcriptId = :transcriptId
        """
    )
    suspend fun updateInPlace(
        transcriptId: String,
        text: String,
        language: String,
        confidence: Float,
        asrProvider: String,
        createdAtMs: Long
    )

    @Query("SELECT * FROM transcripts WHERE transcriptId IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<TranscriptEntity>

    @Query("SELECT * FROM transcripts ORDER BY startTimeMs DESC LIMIT :limit")
    fun observeRecentTranscripts(limit: Int = 100): Flow<List<TranscriptEntity>>

    @Query("SELECT * FROM transcripts ORDER BY startTimeMs DESC LIMIT :limit")
    suspend fun getRecentTranscripts(limit: Int = 200): List<TranscriptEntity>

    @Query("SELECT * FROM transcripts WHERE startTimeMs BETWEEN :startMs AND :endMs ORDER BY startTimeMs ASC")
    suspend fun getByDateRange(startMs: Long, endMs: Long): List<TranscriptEntity>

    @Query("SELECT * FROM transcripts WHERE sessionId = :sessionId ORDER BY startTimeMs ASC")
    suspend fun getBySession(sessionId: String): List<TranscriptEntity>

    @Query("SELECT * FROM transcripts WHERE sessionId = :sessionId ORDER BY startTimeMs ASC")
    fun observeBySession(sessionId: String): Flow<List<TranscriptEntity>>

    @Query("UPDATE transcripts SET speakerLabel = :speakerLabel WHERE transcriptId = :transcriptId")
    suspend fun updateSpeakerLabel(transcriptId: String, speakerLabel: String?)

    @Query("UPDATE transcripts SET text = :text WHERE transcriptId = :transcriptId")
    suspend fun updateText(transcriptId: String, text: String)

    @Query("UPDATE transcripts SET speakerLabel = :newLabel WHERE sessionId = :sessionId AND speakerLabel = :oldLabel")
    suspend fun renameSpeakerInSession(sessionId: String, oldLabel: String, newLabel: String)

    @Query("SELECT * FROM transcripts WHERE memoryExtractionStatus = 'PENDING' ORDER BY startTimeMs ASC")
    suspend fun getPendingMemoryExtraction(): List<TranscriptEntity>

    @Query("UPDATE transcripts SET memoryExtractionStatus = :status WHERE transcriptId = :transcriptId")
    suspend fun updateMemoryExtractionStatus(transcriptId: String, status: MemoryExtractionStatus)

    @Query("UPDATE transcripts SET memoryExtractionStatus = 'PENDING' WHERE memoryExtractionStatus = 'FAILED'")
    suspend fun resetFailedExtractionToPending()

    @Query(
        """
        SELECT transcripts.* FROM transcripts
        JOIN transcripts_fts ON transcripts.rowid = transcripts_fts.rowid
        WHERE transcripts_fts MATCH :ftsQuery
        ORDER BY transcripts.startTimeMs DESC
        """
    )
    suspend fun searchFts(ftsQuery: String): List<TranscriptEntity>

    @Query("SELECT * FROM transcripts WHERE text LIKE '%' || :query || '%' ORDER BY startTimeMs DESC LIMIT 100")
    suspend fun searchSubstring(query: String): List<TranscriptEntity>

    @Query("DELETE FROM transcripts")
    suspend fun deleteAll()
}

@Dao
interface MemoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemories(items: List<MemoryItemEntity>)

    @Query("SELECT * FROM memory_items WHERE isArchived = 0 ORDER BY isPinned DESC, sourceTimestampMs DESC LIMIT :limit")
    fun observeActiveMemories(limit: Int = 300): Flow<List<MemoryItemEntity>>

    @Query("SELECT * FROM memory_items WHERE isArchived = 1 ORDER BY sourceTimestampMs DESC LIMIT :limit")
    fun observeArchivedMemories(limit: Int = 200): Flow<List<MemoryItemEntity>>

    @Query("SELECT * FROM memory_items WHERE isArchived = 0 ORDER BY isPinned DESC, sourceTimestampMs DESC LIMIT :limit")
    suspend fun getActiveMemories(limit: Int = 500): List<MemoryItemEntity>

    @Query("SELECT * FROM memory_items WHERE memoryId = :memoryId LIMIT 1")
    suspend fun getById(memoryId: String): MemoryItemEntity?

    @Query("SELECT * FROM memory_items WHERE memoryId IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<MemoryItemEntity>

    @Query("SELECT * FROM memory_items WHERE sourceTimestampMs BETWEEN :startMs AND :endMs AND isArchived = 0 ORDER BY isPinned DESC, sourceTimestampMs DESC")
    suspend fun getByDateRange(startMs: Long, endMs: Long): List<MemoryItemEntity>

    @Query("SELECT * FROM memory_items WHERE sessionId = :sessionId AND isArchived = 0 ORDER BY isPinned DESC, sourceTimestampMs ASC")
    suspend fun getBySession(sessionId: String): List<MemoryItemEntity>

    @Query("DELETE FROM memory_items WHERE sourceTranscriptId = :transcriptId")
    suspend fun deleteBySourceTranscript(transcriptId: String)

    @Query("UPDATE memory_items SET isArchived = 1, isPinned = 0, updatedAtMs = :updatedAtMs WHERE memoryId = :memoryId")
    suspend fun archiveMemory(memoryId: String, updatedAtMs: Long = System.currentTimeMillis())

    @Query("UPDATE memory_items SET isArchived = 0, updatedAtMs = :updatedAtMs WHERE memoryId = :memoryId")
    suspend fun restoreMemory(memoryId: String, updatedAtMs: Long = System.currentTimeMillis())

    @Query("UPDATE memory_items SET isPinned = :pinned, updatedAtMs = :updatedAtMs WHERE memoryId = :memoryId")
    suspend fun setMemoryPinned(memoryId: String, pinned: Boolean, updatedAtMs: Long = System.currentTimeMillis())

    @Query(
        """
        SELECT * FROM memory_items
        WHERE isArchived = 0
          AND (title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%' OR entitiesCsv LIKE '%' || :query || '%')
        ORDER BY isPinned DESC, sourceTimestampMs DESC
        LIMIT :limit
        """
    )
    suspend fun searchActiveMemoriesKeyword(query: String, limit: Int = 150): List<MemoryItemEntity>

    @Query("UPDATE memory_items SET title = :title, content = :content, category = :category, updatedAtMs = :updatedAtMs WHERE memoryId = :memoryId")
    suspend fun updateMemoryContent(
        memoryId: String,
        title: String,
        content: String,
        category: MemoryCategory,
        updatedAtMs: Long
    )

    @Query("DELETE FROM memory_items WHERE memoryId = :memoryId")
    suspend fun deleteMemoryById(memoryId: String)

    @Query("DELETE FROM entity_nodes WHERE normalizedName IN (:names)")
    suspend fun deleteEntitiesByNormalizedNames(names: List<String>)

    @Query("DELETE FROM memory_items")
    suspend fun deleteAllMemories()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEntityNode(entity: EntityNodeEntity)

    @Query("SELECT * FROM entity_nodes WHERE normalizedName = :normalized LIMIT 1")
    suspend fun findEntityByNormalizedName(normalized: String): EntityNodeEntity?

    @Query("SELECT * FROM entity_nodes ORDER BY mentionCount DESC, lastMentionedMs DESC LIMIT :limit")
    fun observeTopEntities(limit: Int = 50): Flow<List<EntityNodeEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMemoryEntityRefs(refs: List<MemoryEntityCrossRef>)

    @Query("DELETE FROM entity_nodes")
    suspend fun deleteAllEntities()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTasks(tasks: List<TaskReminderEntity>)

    @Query("SELECT * FROM task_reminders ORDER BY CASE status WHEN 'OPEN' THEN 0 WHEN 'DONE' THEN 1 ELSE 2 END, priority DESC, COALESCE(dueAtMs, 9223372036854775807) ASC, createdAtMs DESC")
    fun observeTasks(): Flow<List<TaskReminderEntity>>

    @Query("SELECT * FROM task_reminders ORDER BY CASE status WHEN 'OPEN' THEN 0 WHEN 'DONE' THEN 1 ELSE 2 END, priority DESC, COALESCE(dueAtMs, 9223372036854775807) ASC, createdAtMs DESC")
    suspend fun getAllTasksList(): List<TaskReminderEntity>

    @Query("SELECT * FROM task_reminders WHERE taskId = :taskId LIMIT 1")
    suspend fun getTaskById(taskId: String): TaskReminderEntity?

    @Query("SELECT * FROM task_reminders WHERE status = 'OPEN' ORDER BY priority DESC, COALESCE(dueAtMs, 9223372036854775807) ASC")
    suspend fun getOpenTasks(): List<TaskReminderEntity>

    @Query("UPDATE task_reminders SET status = :status WHERE taskId = :taskId")
    suspend fun updateTaskStatus(taskId: String, status: TaskReminderStatus)

    @Query("UPDATE task_reminders SET priority = :priority WHERE taskId = :taskId")
    suspend fun updateTaskPriority(taskId: String, priority: Int)

    @Query("UPDATE task_reminders SET notificationScheduled = 1 WHERE taskId = :taskId")
    suspend fun markTaskNotificationScheduled(taskId: String)

    @Query("DELETE FROM task_reminders")
    suspend fun deleteAllTasks()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSummary(summary: SummaryEntity)

    @Query("SELECT * FROM summaries ORDER BY periodEndMs DESC, createdAtMs DESC LIMIT :limit")
    fun observeSummaries(limit: Int = 60): Flow<List<SummaryEntity>>

    @Query("SELECT * FROM summaries WHERE summaryId = :summaryId LIMIT 1")
    suspend fun getSummaryById(summaryId: String): SummaryEntity?

    @Query("SELECT * FROM summaries WHERE sessionId = :sessionId ORDER BY createdAtMs DESC LIMIT 1")
    fun observeSummaryBySession(sessionId: String): Flow<SummaryEntity?>

    @Query("SELECT * FROM summaries WHERE sessionId = :sessionId ORDER BY createdAtMs DESC")
    suspend fun getSummariesForSession(sessionId: String): List<SummaryEntity>

    @Query("SELECT * FROM summaries WHERE sessionId = :sessionId ORDER BY createdAtMs DESC")
    fun observeSummariesForSession(sessionId: String): Flow<List<SummaryEntity>>

    @Query("SELECT * FROM summaries WHERE summaryType = :type AND periodStartMs >= :sinceStartMs ORDER BY createdAtMs DESC LIMIT 1")
    suspend fun findRecentSummaryByType(type: SummaryType, sinceStartMs: Long): SummaryEntity?

    @Query("DELETE FROM summaries WHERE summaryId = :summaryId")
    suspend fun deleteSummaryById(summaryId: String)

    @Query("DELETE FROM summaries")
    suspend fun deleteAllSummaries()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEmbedding(vector: EmbeddingVectorEntity)

    @Query("SELECT * FROM embedding_vectors WHERE modelId = :modelId")
    suspend fun getEmbeddingsByModel(modelId: String): List<EmbeddingVectorEntity>

    @Query("DELETE FROM embedding_vectors")
    suspend fun deleteAllEmbeddings()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAskAiAudit(audit: AskAiAuditEntity)

    @Query("SELECT * FROM ask_ai_audit ORDER BY createdAtMs DESC LIMIT :limit")
    fun observeAskAiHistory(limit: Int = 40): Flow<List<AskAiAuditEntity>>

    @Query("DELETE FROM ask_ai_audit WHERE queryId = :queryId")
    suspend fun deleteAskAiAuditById(queryId: String)

    @Query("DELETE FROM ask_ai_audit")
    suspend fun deleteAllAskAiHistory()
}

@Dao
interface SovereignSyncDao {
    @Query("SELECT * FROM synced_sessions ORDER BY lastSegmentAtMs DESC LIMIT :limit")
    suspend fun getRecentSessions(limit: Int = 300): List<SyncedSessionEntity>

    @Query("SELECT * FROM synced_sessions WHERE lastSegmentAtMs >= :sinceMs ORDER BY lastSegmentAtMs DESC LIMIT :limit")
    suspend fun getSessionsSince(sinceMs: Long, limit: Int = 200): List<SyncedSessionEntity>

    @Query("SELECT * FROM synced_segments ORDER BY startTimestampMs DESC LIMIT :limit")
    suspend fun getRecentSegments(limit: Int = 400): List<SyncedSegmentEntity>

    @Query("SELECT * FROM synced_segments WHERE syncedAtMs >= :sinceMs OR startTimestampMs >= :sinceMs OR COALESCE(audioDeletedAtMs, 0) >= :sinceMs ORDER BY startTimestampMs DESC LIMIT :limit")
    suspend fun getSegmentsSince(sinceMs: Long, limit: Int = 200): List<SyncedSegmentEntity>

    @Query("SELECT * FROM transcripts ORDER BY startTimeMs DESC LIMIT :limit")
    suspend fun getRecentTranscripts(limit: Int = 400): List<TranscriptEntity>

    @Query("SELECT * FROM transcripts WHERE createdAtMs >= :sinceMs OR startTimeMs >= :sinceMs ORDER BY startTimeMs DESC LIMIT :limit")
    suspend fun getTranscriptsSince(sinceMs: Long, limit: Int = 200): List<TranscriptEntity>

    @Query("SELECT * FROM memory_items ORDER BY sourceTimestampMs DESC LIMIT :limit")
    suspend fun getAllMemories(limit: Int = 600): List<MemoryItemEntity>

    @Query("SELECT * FROM memory_items WHERE extractedAtMs >= :sinceMs OR updatedAtMs >= :sinceMs ORDER BY sourceTimestampMs DESC LIMIT :limit")
    suspend fun getMemoriesSince(sinceMs: Long, limit: Int = 300): List<MemoryItemEntity>

    @Query("SELECT * FROM entity_nodes ORDER BY mentionCount DESC, lastMentionedMs DESC LIMIT :limit")
    suspend fun getTopEntities(limit: Int = 120): List<EntityNodeEntity>

    @Query("SELECT * FROM memory_entity_cross_ref WHERE memoryId IN (:memoryIds)")
    suspend fun getCrossRefsForMemories(memoryIds: List<String>): List<MemoryEntityCrossRef>

    @Query("SELECT * FROM task_reminders ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun getAllTasks(limit: Int = 400): List<TaskReminderEntity>

    @Query("SELECT * FROM task_reminders WHERE taskId = :taskId LIMIT 1")
    suspend fun getTaskById(taskId: String): TaskReminderEntity?

    @Query("SELECT * FROM summaries ORDER BY periodEndMs DESC, createdAtMs DESC LIMIT :limit")
    suspend fun getAllSummaries(limit: Int = 80): List<SummaryEntity>

    @Query("SELECT * FROM summaries WHERE createdAtMs >= :sinceMs ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun getSummariesSince(sinceMs: Long, limit: Int = 60): List<SummaryEntity>

    @Query("SELECT * FROM ask_ai_audit ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun getAskHistory(limit: Int = 60): List<AskAiAuditEntity>

    @Query("SELECT * FROM ask_ai_audit WHERE createdAtMs >= :sinceMs ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun getAskHistorySince(sinceMs: Long, limit: Int = 40): List<AskAiAuditEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTombstone(tombstone: VaultTombstoneEntity)

    @Query("SELECT * FROM vault_tombstones WHERE revision > :sinceRevision ORDER BY revision ASC")
    suspend fun getTombstonesSince(sinceRevision: Long): List<VaultTombstoneEntity>

    @Query("DELETE FROM vault_tombstones WHERE deletedAtMs < :beforeMs")
    suspend fun pruneOldTombstones(beforeMs: Long)

    @Query("SELECT * FROM sovereign_command_dedupe WHERE commandId = :commandId LIMIT 1")
    suspend fun findCommandDedupe(commandId: String): SovereignCommandDedupeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCommandDedupe(entity: SovereignCommandDedupeEntity)

    @Query("DELETE FROM sovereign_command_dedupe WHERE expiresAtMs < :nowMs")
    suspend fun pruneCommandDedupe(nowMs: Long)
}

@Dao
interface SessionBookmarkDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: SessionBookmarkEntity)

    @Query("SELECT * FROM session_bookmarks WHERE sessionId = :sessionId ORDER BY timestampMs ASC")
    fun observeBookmarksForSession(sessionId: String): Flow<List<SessionBookmarkEntity>>

    @Query("SELECT * FROM session_bookmarks WHERE sessionId = :sessionId ORDER BY timestampMs ASC")
    suspend fun getBookmarksForSession(sessionId: String): List<SessionBookmarkEntity>

    @Query("SELECT COUNT(*) FROM session_bookmarks WHERE sessionId = :sessionId")
    suspend fun countForSession(sessionId: String): Int

    @Query("SELECT * FROM session_bookmarks ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getAllBookmarks(limit: Int = 300): List<SessionBookmarkEntity>

    @Query("SELECT * FROM session_bookmarks WHERE createdAtMs >= :sinceMs ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getBookmarksSince(sinceMs: Long, limit: Int = 200): List<SessionBookmarkEntity>

    @Query("DELETE FROM session_bookmarks WHERE bookmarkId = :bookmarkId")
    suspend fun deleteBookmark(bookmarkId: String)

    @Query("DELETE FROM session_bookmarks WHERE sessionId = :sessionId")
    suspend fun deleteBookmarksForSession(sessionId: String)
}

@Dao
interface TranscriptChunkDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(chunk: TranscriptChunkEntity)

    @Query("SELECT * FROM transcript_chunks WHERE sessionId = :sessionId ORDER BY endTimeMs DESC LIMIT 1")
    suspend fun getLatestForSession(sessionId: String): TranscriptChunkEntity?

    @Query("SELECT * FROM transcript_chunks WHERE sessionId = :sessionId ORDER BY startTimeMs ASC")
    suspend fun getBySession(sessionId: String): List<TranscriptChunkEntity>

    @Query("SELECT * FROM transcript_chunks WHERE startTimeMs BETWEEN :startMs AND :endMs ORDER BY startTimeMs ASC")
    suspend fun getByDateRange(startMs: Long, endMs: Long): List<TranscriptChunkEntity>

    @Query("SELECT * FROM transcript_chunks ORDER BY endTimeMs DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 120): List<TranscriptChunkEntity>

    @Query("SELECT * FROM transcript_chunks WHERE rollingSummary IS NULL ORDER BY endTimeMs DESC LIMIT :limit")
    suspend fun getUnsummarizedChunks(limit: Int = 3): List<TranscriptChunkEntity>

    @Query("SELECT * FROM transcript_chunks WHERE chunkId IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<TranscriptChunkEntity>

    @Query("UPDATE transcript_chunks SET rollingSummary = :summary, updatedAtMs = :updatedAtMs WHERE chunkId = :chunkId")
    suspend fun updateRollingSummary(chunkId: String, summary: String, updatedAtMs: Long)

    @Query("DELETE FROM transcript_chunks")
    suspend fun deleteAll()
}

@Database(
    entities = [
        PairedRecorderEntity::class,
        CommandAuditEntity::class,
        SyncedSessionEntity::class,
        SyncedSegmentEntity::class,
        TranscriptEntity::class,
        TranscriptFtsEntity::class,
        MemoryItemEntity::class,
        EntityNodeEntity::class,
        MemoryEntityCrossRef::class,
        TaskReminderEntity::class,
        SummaryEntity::class,
        EmbeddingVectorEntity::class,
        AskAiAuditEntity::class,
        VaultTombstoneEntity::class,
        SovereignCommandDedupeEntity::class,
        TranscriptChunkEntity::class,
        ConversationSessionEntity::class,
        EvidenceReferenceEntity::class,
        DecisionEntity::class,
        CommitmentEntity::class,
        OpportunityEntity::class,
        RiskEntity::class,
        FinancialRecordEntity::class,
        OpenQuestionEntity::class,
        MeetingParticipantEntity::class,
        VoiceProfileEntity::class,
        SpeakerTurnEntity::class,
        SpeakerCorrectionAuditEntity::class,
        PersonEntity::class,
        CompanyEntity::class,
        RelationshipEntity::class,
        EntityAliasEntity::class,
        ConversationEntityLinkEntity::class,
        SessionBookmarkEntity::class
    ],
    version = 12,
    exportSchema = true
)
@TypeConverters(PrimaryTypeConverters::class)
abstract class PrimaryDatabase : RoomDatabase() {
    abstract fun pairedRecorderDao(): PairedRecorderDao
    abstract fun commandAuditDao(): CommandAuditDao
    abstract fun syncedContentDao(): SyncedContentDao
    abstract fun transcriptDao(): TranscriptDao
    abstract fun memoryDao(): MemoryDao
    abstract fun sovereignSyncDao(): SovereignSyncDao
    abstract fun transcriptChunkDao(): TranscriptChunkDao
    abstract fun executiveIntelligenceDao(): ExecutiveIntelligenceDao
    abstract fun speakerMeetingDao(): SpeakerMeetingDao
    abstract fun executiveGraphDao(): ExecutiveGraphDao
    abstract fun sessionBookmarkDao(): SessionBookmarkDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `synced_sessions` (
                        `sessionId` TEXT NOT NULL,
                        `deviceId` TEXT NOT NULL,
                        `firstSegmentAtMs` INTEGER NOT NULL,
                        `lastSegmentAtMs` INTEGER NOT NULL,
                        `segmentCount` INTEGER NOT NULL,
                        PRIMARY KEY(`sessionId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_synced_sessions_lastSegmentAtMs` ON `synced_sessions` (`lastSegmentAtMs`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `synced_segments` (
                        `segmentId` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `sequenceNumber` INTEGER NOT NULL,
                        `startTimestampMs` INTEGER NOT NULL,
                        `endTimestampMs` INTEGER NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `localEncryptedAudioPath` TEXT NOT NULL,
                        `wavSizeBytes` INTEGER NOT NULL,
                        `checksum` TEXT NOT NULL,
                        `syncedAtMs` INTEGER NOT NULL,
                        `asrStatus` TEXT NOT NULL,
                        `asrError` TEXT,
                        PRIMARY KEY(`segmentId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_synced_segments_sessionId` ON `synced_segments` (`sessionId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_synced_segments_sequenceNumber` ON `synced_segments` (`sequenceNumber`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_synced_segments_asrStatus` ON `synced_segments` (`asrStatus`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_synced_segments_startTimestampMs` ON `synced_segments` (`startTimestampMs`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `transcripts` (
                        `transcriptId` TEXT NOT NULL,
                        `segmentId` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `text` TEXT NOT NULL,
                        `language` TEXT NOT NULL,
                        `startTimeMs` INTEGER NOT NULL,
                        `endTimeMs` INTEGER NOT NULL,
                        `confidence` REAL NOT NULL,
                        `speakerLabel` TEXT,
                        `asrProvider` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`transcriptId`),
                        FOREIGN KEY(`segmentId`) REFERENCES `synced_segments`(`segmentId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_transcripts_segmentId` ON `transcripts` (`segmentId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transcripts_sessionId` ON `transcripts` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transcripts_language` ON `transcripts` (`language`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transcripts_startTimeMs` ON `transcripts` (`startTimeMs`)")

                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS `transcripts_fts` USING FTS4(
                        `text` TEXT NOT NULL,
                        `language` TEXT NOT NULL,
                        content=`transcripts`
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_transcripts_fts_BEFORE_UPDATE BEFORE UPDATE ON `transcripts` BEGIN DELETE FROM `transcripts_fts` WHERE `docid`=OLD.`rowid`; END")
                db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_transcripts_fts_BEFORE_DELETE BEFORE DELETE ON `transcripts` BEGIN DELETE FROM `transcripts_fts` WHERE `docid`=OLD.`rowid`; END")
                db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_transcripts_fts_AFTER_UPDATE AFTER UPDATE ON `transcripts` BEGIN INSERT INTO `transcripts_fts`(`docid`, `text`, `language`) VALUES (NEW.`rowid`, NEW.`text`, NEW.`language`); END")
                db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_transcripts_fts_AFTER_INSERT AFTER INSERT ON `transcripts` BEGIN INSERT INTO `transcripts_fts`(`docid`, `text`, `language`) VALUES (NEW.`rowid`, NEW.`text`, NEW.`language`); END")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `transcripts` ADD COLUMN `memoryExtractionStatus` TEXT NOT NULL DEFAULT 'PENDING'")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `memory_items` (
                        `memoryId` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `sourceTranscriptId` TEXT NOT NULL,
                        `sourceSegmentId` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `sourceTimestampMs` INTEGER NOT NULL,
                        `confidence` REAL NOT NULL,
                        `certaintyLevel` TEXT NOT NULL,
                        `entitiesCsv` TEXT NOT NULL,
                        `extractedAtMs` INTEGER NOT NULL,
                        `isArchived` INTEGER NOT NULL,
                        PRIMARY KEY(`memoryId`),
                        FOREIGN KEY(`sourceTranscriptId`) REFERENCES `transcripts`(`transcriptId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_items_sourceTranscriptId` ON `memory_items` (`sourceTranscriptId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_items_sessionId` ON `memory_items` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_items_category` ON `memory_items` (`category`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_items_sourceTimestampMs` ON `memory_items` (`sourceTimestampMs`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `entity_nodes` (
                        `entityId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `normalizedName` TEXT NOT NULL,
                        `entityType` TEXT NOT NULL,
                        `mentionCount` INTEGER NOT NULL,
                        `lastMentionedMs` INTEGER NOT NULL,
                        PRIMARY KEY(`entityId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_entity_nodes_normalizedName` ON `entity_nodes` (`normalizedName`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `memory_entity_cross_ref` (
                        `memoryId` TEXT NOT NULL,
                        `entityId` TEXT NOT NULL,
                        PRIMARY KEY(`memoryId`, `entityId`),
                        FOREIGN KEY(`memoryId`) REFERENCES `memory_items`(`memoryId`) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`entityId`) REFERENCES `entity_nodes`(`entityId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_entity_cross_ref_entityId` ON `memory_entity_cross_ref` (`entityId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `task_reminders` (
                        `taskId` TEXT NOT NULL,
                        `memoryId` TEXT,
                        `sourceTranscriptId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `dueAtMs` INTEGER,
                        `dueLabel` TEXT,
                        `status` TEXT NOT NULL,
                        `notificationScheduled` INTEGER NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`taskId`),
                        FOREIGN KEY(`memoryId`) REFERENCES `memory_items`(`memoryId`) ON UPDATE NO ACTION ON DELETE SET NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_reminders_memoryId` ON `task_reminders` (`memoryId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_reminders_status` ON `task_reminders` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_reminders_dueAtMs` ON `task_reminders` (`dueAtMs`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `summaries` (
                        `summaryId` TEXT NOT NULL,
                        `summaryType` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `periodStartMs` INTEGER NOT NULL,
                        `periodEndMs` INTEGER NOT NULL,
                        `sessionId` TEXT,
                        `markdownBody` TEXT NOT NULL,
                        `keyDecisionsJson` TEXT NOT NULL,
                        `pendingTasksJson` TEXT NOT NULL,
                        `followUpsJson` TEXT NOT NULL,
                        `sourceTranscriptIdsJson` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`summaryId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_summaries_summaryType` ON `summaries` (`summaryType`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_summaries_periodEndMs` ON `summaries` (`periodEndMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_summaries_sessionId` ON `summaries` (`sessionId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `embedding_vectors` (
                        `vectorId` TEXT NOT NULL,
                        `ownerType` TEXT NOT NULL,
                        `ownerId` TEXT NOT NULL,
                        `modelId` TEXT NOT NULL,
                        `dimensions` INTEGER NOT NULL,
                        `vectorBlob` BLOB NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`vectorId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_embedding_vectors_ownerType_ownerId_modelId` ON `embedding_vectors` (`ownerType`, `ownerId`, `modelId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ask_ai_audit` (
                        `queryId` TEXT NOT NULL,
                        `question` TEXT NOT NULL,
                        `answer` TEXT NOT NULL,
                        `citedTranscriptIdsJson` TEXT NOT NULL,
                        `citedMemoryIdsJson` TEXT NOT NULL,
                        `providerUsed` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`queryId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ask_ai_audit_createdAtMs` ON `ask_ai_audit` (`createdAtMs`)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `synced_segments` ADD COLUMN `audioDeleted` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `synced_segments` ADD COLUMN `audioDeletedAtMs` INTEGER")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_synced_segments_audioDeleted_startTimestampMs` ON `synced_segments` (`audioDeleted`, `startTimestampMs`)")

                db.execSQL("ALTER TABLE `memory_items` ADD COLUMN `isPinned` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `memory_items` ADD COLUMN `updatedAtMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_items_isArchived_isPinned_sourceTimestampMs` ON `memory_items` (`isArchived`, `isPinned`, `sourceTimestampMs`)")

                db.execSQL("ALTER TABLE `task_reminders` ADD COLUMN `priority` INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Replace global UNIQUE(sequenceNumber) with a non-unique index so re-pairing or
                // resetting a Secondary recorder never silently drops segments whose sequence restarts at #1.
                db.execSQL("DROP INDEX IF EXISTS `index_synced_segments_sequenceNumber`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_synced_segments_sequenceNumber` ON `synced_segments` (`sequenceNumber`)")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `paired_recorders` ADD COLUMN `peerRole` TEXT NOT NULL DEFAULT 'SECONDARY_RECORDER'")
                db.execSQL("ALTER TABLE `paired_recorders` ADD COLUMN `lastVaultRevision` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `vault_tombstones` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `entityType` TEXT NOT NULL,
                        `entityId` TEXT NOT NULL,
                        `revision` INTEGER NOT NULL,
                        `deletedAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_vault_tombstones_revision` ON `vault_tombstones` (`revision`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sovereign_command_dedupe` (
                        `commandId` TEXT NOT NULL,
                        `sequenceNumber` INTEGER NOT NULL,
                        `expiresAtMs` INTEGER NOT NULL,
                        `ackJson` TEXT NOT NULL,
                        PRIMARY KEY(`commandId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sovereign_command_dedupe_expiresAtMs` ON `sovereign_command_dedupe` (`expiresAtMs`)")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `transcript_chunks` (
                        `chunkId` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `startTimeMs` INTEGER NOT NULL,
                        `endTimeMs` INTEGER NOT NULL,
                        `transcriptIdsJson` TEXT NOT NULL,
                        `mergedText` TEXT NOT NULL,
                        `rollingSummary` TEXT,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`chunkId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transcript_chunks_sessionId_startTimeMs` ON `transcript_chunks` (`sessionId`, `startTimeMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transcript_chunks_startTimeMs` ON `transcript_chunks` (`startTimeMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transcript_chunks_endTimeMs` ON `transcript_chunks` (`endTimeMs`)")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `conversation_sessions` (
                        `sessionId` TEXT NOT NULL,
                        `captureMode` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `participantsCsv` TEXT NOT NULL,
                        `consentConfirmed` INTEGER NOT NULL,
                        `preserveAudio` INTEGER NOT NULL,
                        `summaryId` TEXT,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`sessionId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversation_sessions_captureMode` ON `conversation_sessions` (`captureMode`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversation_sessions_updatedAtMs` ON `conversation_sessions` (`updatedAtMs`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `evidence_references` (
                        `evidenceId` TEXT NOT NULL,
                        `ownerType` TEXT NOT NULL,
                        `ownerId` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `segmentId` TEXT,
                        `transcriptId` TEXT,
                        `speakerLabel` TEXT,
                        `timestampStartMs` INTEGER NOT NULL,
                        `timestampEndMs` INTEGER NOT NULL,
                        `quoteText` TEXT NOT NULL,
                        `confidence` REAL NOT NULL,
                        `verificationStatus` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`evidenceId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_evidence_references_ownerType_ownerId` ON `evidence_references` (`ownerType`, `ownerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_evidence_references_transcriptId` ON `evidence_references` (`transcriptId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_evidence_references_sessionId` ON `evidence_references` (`sessionId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `decisions` (
                        `decisionId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `ownerName` TEXT,
                        `participantsCsv` TEXT NOT NULL,
                        `supportingContext` TEXT NOT NULL,
                        `attributionType` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `sourceTranscriptId` TEXT NOT NULL,
                        `decidedAtMs` INTEGER NOT NULL,
                        `confidence` REAL NOT NULL,
                        `verificationStatus` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`decisionId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_decisions_status` ON `decisions` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_decisions_sessionId` ON `decisions` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_decisions_sourceTranscriptId` ON `decisions` (`sourceTranscriptId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `commitments` (
                        `commitmentId` TEXT NOT NULL,
                        `ownerRole` TEXT NOT NULL,
                        `ownerName` TEXT NOT NULL,
                        `recipientName` TEXT,
                        `actionText` TEXT NOT NULL,
                        `dueAtMs` INTEGER,
                        `dueLabel` TEXT,
                        `status` TEXT NOT NULL,
                        `linkedTaskId` TEXT,
                        `sessionId` TEXT NOT NULL,
                        `sourceTranscriptId` TEXT NOT NULL,
                        `confidence` REAL NOT NULL,
                        `verificationStatus` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`commitmentId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_commitments_status` ON `commitments` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_commitments_ownerRole` ON `commitments` (`ownerRole`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_commitments_dueAtMs` ON `commitments` (`dueAtMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_commitments_sessionId` ON `commitments` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_commitments_sourceTranscriptId` ON `commitments` (`sourceTranscriptId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `opportunities` (
                        `opportunityId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `opportunityType` TEXT NOT NULL,
                        `relatedEntityName` TEXT,
                        `potentialValueText` TEXT,
                        `nextStep` TEXT,
                        `stage` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `sourceTranscriptId` TEXT NOT NULL,
                        `confidence` REAL NOT NULL,
                        `verificationStatus` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`opportunityId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_opportunities_opportunityType` ON `opportunities` (`opportunityType`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_opportunities_stage` ON `opportunities` (`stage`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_opportunities_sessionId` ON `opportunities` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_opportunities_sourceTranscriptId` ON `opportunities` (`sourceTranscriptId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `risks` (
                        `riskId` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `relatedEntityName` TEXT,
                        `severity` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `sourceTranscriptId` TEXT NOT NULL,
                        `confidence` REAL NOT NULL,
                        `verificationStatus` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`riskId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_risks_severity` ON `risks` (`severity`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_risks_sessionId` ON `risks` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_risks_sourceTranscriptId` ON `risks` (`sourceTranscriptId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `financial_records` (
                        `financialId` TEXT NOT NULL,
                        `metricType` TEXT NOT NULL,
                        `amountValue` REAL,
                        `currency` TEXT NOT NULL,
                        `rawAmountText` TEXT NOT NULL,
                        `periodLabel` TEXT,
                        `relatedEntityName` TEXT,
                        `statementKind` TEXT NOT NULL,
                        `originalStatement` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `sourceTranscriptId` TEXT NOT NULL,
                        `confidence` REAL NOT NULL,
                        `verificationStatus` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`financialId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_records_metricType` ON `financial_records` (`metricType`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_records_statementKind` ON `financial_records` (`statementKind`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_records_sessionId` ON `financial_records` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_records_sourceTranscriptId` ON `financial_records` (`sourceTranscriptId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `open_questions` (
                        `questionId` TEXT NOT NULL,
                        `questionText` TEXT NOT NULL,
                        `isAnswered` INTEGER NOT NULL,
                        `answerSummary` TEXT,
                        `responsibleName` TEXT,
                        `sessionId` TEXT NOT NULL,
                        `sourceTranscriptId` TEXT NOT NULL,
                        `confidence` REAL NOT NULL,
                        `verificationStatus` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`questionId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_open_questions_isAnswered` ON `open_questions` (`isAnswered`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_open_questions_sessionId` ON `open_questions` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_open_questions_sourceTranscriptId` ON `open_questions` (`sourceTranscriptId`)")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversation_sessions` ADD COLUMN `diarizationStatus` TEXT NOT NULL DEFAULT 'PENDING'")
                db.execSQL("ALTER TABLE `conversation_sessions` ADD COLUMN `diarizationNote` TEXT NOT NULL DEFAULT ''")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `meeting_participants` (
                        `participantId` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `organization` TEXT NOT NULL,
                        `designation` TEXT NOT NULL,
                        `voiceProfileId` TEXT,
                        `isPrincipal` INTEGER NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`participantId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_meeting_participants_sessionId` ON `meeting_participants` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_meeting_participants_voiceProfileId` ON `meeting_participants` (`voiceProfileId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `voice_profiles` (
                        `profileId` TEXT NOT NULL,
                        `personId` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `organization` TEXT NOT NULL,
                        `designation` TEXT NOT NULL,
                        `isPrincipal` INTEGER NOT NULL,
                        `encryptedEmbeddingB64` TEXT NOT NULL,
                        `embeddingModelId` TEXT NOT NULL,
                        `embeddingDim` INTEGER NOT NULL,
                        `sampleCount` INTEGER NOT NULL,
                        `totalEnrollmentAudioMs` INTEGER NOT NULL,
                        `consentStatus` TEXT NOT NULL,
                        `consentRecordedAtMs` INTEGER NOT NULL,
                        `verificationStatus` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`profileId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_voice_profiles_personId` ON `voice_profiles` (`personId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_voice_profiles_displayName` ON `voice_profiles` (`displayName`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `speaker_turns` (
                        `turnId` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `segmentId` TEXT,
                        `transcriptId` TEXT,
                        `clusterSpeakerId` TEXT NOT NULL,
                        `startTimeMs` INTEGER NOT NULL,
                        `endTimeMs` INTEGER NOT NULL,
                        `relativeStartMs` INTEGER NOT NULL,
                        `relativeEndMs` INTEGER NOT NULL,
                        `text` TEXT NOT NULL,
                        `matchedProfileId` TEXT,
                        `matchedDisplayName` TEXT,
                        `matchConfidence` REAL NOT NULL,
                        `matchState` TEXT NOT NULL,
                        `isOverlappingSpeech` INTEGER NOT NULL,
                        `isManuallyCorrected` INTEGER NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`turnId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_speaker_turns_sessionId` ON `speaker_turns` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_speaker_turns_sessionId_startTimeMs` ON `speaker_turns` (`sessionId`, `startTimeMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_speaker_turns_transcriptId` ON `speaker_turns` (`transcriptId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_speaker_turns_matchedProfileId` ON `speaker_turns` (`matchedProfileId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `speaker_correction_audit` (
                        `auditId` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `turnId` TEXT,
                        `clusterSpeakerId` TEXT NOT NULL,
                        `previousDisplayName` TEXT,
                        `previousProfileId` TEXT,
                        `previousMatchState` TEXT NOT NULL,
                        `newDisplayName` TEXT NOT NULL,
                        `newProfileId` TEXT,
                        `appliedToWholeCluster` INTEGER NOT NULL,
                        `note` TEXT NOT NULL,
                        `correctedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`auditId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_speaker_correction_audit_sessionId` ON `speaker_correction_audit` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_speaker_correction_audit_correctedAtMs` ON `speaker_correction_audit` (`correctedAtMs`)")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `people` (
                        `personId` TEXT NOT NULL,
                        `canonicalName` TEXT NOT NULL,
                        `normalizedName` TEXT NOT NULL,
                        `primaryCompanyId` TEXT,
                        `organization` TEXT NOT NULL,
                        `designation` TEXT NOT NULL,
                        `roleLabel` TEXT NOT NULL,
                        `relationshipToPrincipal` TEXT NOT NULL,
                        `contactAssociation` TEXT NOT NULL,
                        `voiceProfileId` TEXT,
                        `isPrincipal` INTEGER NOT NULL,
                        `notes` TEXT NOT NULL,
                        `mentionCount` INTEGER NOT NULL,
                        `firstSeenAtMs` INTEGER NOT NULL,
                        `lastInteractionAtMs` INTEGER NOT NULL,
                        `verificationStatus` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`personId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_people_normalizedName` ON `people` (`normalizedName`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_people_primaryCompanyId` ON `people` (`primaryCompanyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_people_voiceProfileId` ON `people` (`voiceProfileId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_people_lastInteractionAtMs` ON `people` (`lastInteractionAtMs`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `companies` (
                        `companyId` TEXT NOT NULL,
                        `canonicalName` TEXT NOT NULL,
                        `normalizedName` TEXT NOT NULL,
                        `industry` TEXT NOT NULL,
                        `businessModel` TEXT NOT NULL,
                        `productsSummary` TEXT NOT NULL,
                        `revenueSummary` TEXT NOT NULL,
                        `valuationSummary` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `mentionCount` INTEGER NOT NULL,
                        `firstSeenAtMs` INTEGER NOT NULL,
                        `lastMentionedAtMs` INTEGER NOT NULL,
                        `verificationStatus` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`companyId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_companies_normalizedName` ON `companies` (`normalizedName`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_companies_industry` ON `companies` (`industry`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_companies_lastMentionedAtMs` ON `companies` (`lastMentionedAtMs`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `relationships` (
                        `relationshipId` TEXT NOT NULL,
                        `fromEntityType` TEXT NOT NULL,
                        `fromEntityId` TEXT NOT NULL,
                        `fromEntityName` TEXT NOT NULL,
                        `toEntityType` TEXT NOT NULL,
                        `toEntityId` TEXT NOT NULL,
                        `toEntityName` TEXT NOT NULL,
                        `relationshipType` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `sessionId` TEXT,
                        `sourceTranscriptId` TEXT,
                        `confidence` REAL NOT NULL,
                        `verificationStatus` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`relationshipId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_relationships_fromEntityType_fromEntityId` ON `relationships` (`fromEntityType`, `fromEntityId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_relationships_toEntityType_toEntityId` ON `relationships` (`toEntityType`, `toEntityId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_relationships_relationshipType` ON `relationships` (`relationshipType`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_relationships_sourceTranscriptId` ON `relationships` (`sourceTranscriptId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `entity_aliases` (
                        `aliasId` TEXT NOT NULL,
                        `entityType` TEXT NOT NULL,
                        `entityId` TEXT NOT NULL,
                        `aliasText` TEXT NOT NULL,
                        `normalizedAlias` TEXT NOT NULL,
                        `matchType` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`aliasId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_entity_aliases_entityType_normalizedAlias` ON `entity_aliases` (`entityType`, `normalizedAlias`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entity_aliases_entityType_entityId` ON `entity_aliases` (`entityType`, `entityId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `conversation_entity_links` (
                        `linkId` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `transcriptId` TEXT,
                        `entityType` TEXT NOT NULL,
                        `entityId` TEXT NOT NULL,
                        `mentionTimestampMs` INTEGER NOT NULL,
                        `snippet` TEXT NOT NULL,
                        PRIMARY KEY(`linkId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversation_entity_links_entityType_entityId_mentionTimestampMs` ON `conversation_entity_links` (`entityType`, `entityId`, `mentionTimestampMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversation_entity_links_sessionId` ON `conversation_entity_links` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversation_entity_links_transcriptId` ON `conversation_entity_links` (`transcriptId`)")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `synced_segments` ADD COLUMN `captureMode` TEXT NOT NULL DEFAULT 'AMBIENT'")
                db.execSQL("ALTER TABLE `synced_segments` ADD COLUMN `sourceDeviceId` TEXT NOT NULL DEFAULT 'sovereign_local'")
                db.execSQL("ALTER TABLE `synced_segments` ADD COLUMN `transferState` TEXT NOT NULL DEFAULT 'LOCAL'")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_synced_segments_captureMode` ON `synced_segments` (`captureMode`)")

                db.execSQL("ALTER TABLE `conversation_sessions` ADD COLUMN `captureDevice` TEXT NOT NULL DEFAULT 'ANDROID'")
                db.execSQL("ALTER TABLE `conversation_sessions` ADD COLUMN `sourceDeviceId` TEXT NOT NULL DEFAULT 'sovereign_local'")
                db.execSQL("ALTER TABLE `conversation_sessions` ADD COLUMN `recordingState` TEXT NOT NULL DEFAULT 'COMPLETED'")
                db.execSQL("ALTER TABLE `conversation_sessions` ADD COLUMN `transferState` TEXT NOT NULL DEFAULT 'NOT_APPLICABLE'")
                db.execSQL("ALTER TABLE `conversation_sessions` ADD COLUMN `processingState` TEXT NOT NULL DEFAULT 'COMPLETED'")
                db.execSQL("ALTER TABLE `conversation_sessions` ADD COLUMN `startTimestampMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `conversation_sessions` ADD COLUMN `endTimestampMs` INTEGER")
                db.execSQL("ALTER TABLE `conversation_sessions` ADD COLUMN `userContext` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `conversation_sessions` ADD COLUMN `lastSyncedAtMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversation_sessions_captureDevice` ON `conversation_sessions` (`captureDevice`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversation_sessions_recordingState` ON `conversation_sessions` (`recordingState`)")

                // Preserve historical sessions accurately and backfill missing start timestamps and segment capture modes.
                db.execSQL("UPDATE `conversation_sessions` SET `startTimestampMs` = `createdAtMs` WHERE `startTimestampMs` = 0")
                db.execSQL(
                    """
                    UPDATE `synced_segments`
                    SET `captureMode` = COALESCE(
                        (SELECT cs.`captureMode` FROM `conversation_sessions` cs WHERE cs.`sessionId` = `synced_segments`.`sessionId` LIMIT 1),
                        'AMBIENT'
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `summaries` ADD COLUMN `tldr` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `summaries` ADD COLUMN `templateKey` TEXT NOT NULL DEFAULT 'EXECUTIVE_BRIEF'")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `session_bookmarks` (
                        `bookmarkId` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `timestampMs` INTEGER NOT NULL,
                        `relativeMs` INTEGER NOT NULL,
                        `label` TEXT NOT NULL DEFAULT 'Highlight',
                        `note` TEXT NOT NULL DEFAULT '',
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`bookmarkId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_session_bookmarks_sessionId_timestampMs` ON `session_bookmarks` (`sessionId`, `timestampMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_session_bookmarks_createdAtMs` ON `session_bookmarks` (`createdAtMs`)")
            }
        }
    }
}
