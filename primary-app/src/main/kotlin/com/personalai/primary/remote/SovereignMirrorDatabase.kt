package com.personalai.primary.remote

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverters
import com.personalai.primary.data.db.AskAiAuditEntity
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.CertaintyLevel
import com.personalai.primary.data.db.EntityNodeEntity
import com.personalai.primary.data.db.EntityNodeType
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryEntityCrossRef
import com.personalai.primary.data.db.MemoryExtractionStatus
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.PrimaryTypeConverters
import com.personalai.primary.data.db.SegmentWithTranscript
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.SyncedSessionEntity
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.data.db.TranscriptFtsEntity
import com.personalai.protocol.SovereignSyncDeltaBundle
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "remote_mutation_outbox")
data class PendingRemoteMutationEntity(
    @PrimaryKey val mutationId: String,
    val payloadJson: String,
    val createdAtMs: Long,
    val retryCount: Int = 0,
    val lastError: String? = null
)

@Dao
interface SovereignMirrorDao {
    // --- Sessions & Segments ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSessions(items: List<SyncedSessionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSegments(items: List<SyncedSegmentEntity>)

    @Transaction
    @Query("SELECT * FROM synced_segments ORDER BY startTimestampMs DESC LIMIT :limit")
    fun observeSegmentsWithTranscripts(limit: Int = 300): Flow<List<SegmentWithTranscript>>

    @Query("SELECT COUNT(*) FROM synced_segments")
    fun observeTotalSegmentCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM synced_segments WHERE asrStatus = 'PENDING' OR asrStatus = 'PROCESSING'")
    fun observePendingAsrCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM synced_segments WHERE audioDeleted = 0")
    fun observeActiveAudioChunkCount(): Flow<Int>

    @Query("SELECT COALESCE(SUM(wavSizeBytes), 0) FROM synced_segments WHERE audioDeleted = 0")
    fun observeActiveAudioBytes(): Flow<Long>

    @Query("DELETE FROM synced_segments WHERE segmentId = :segmentId")
    suspend fun deleteSegmentById(segmentId: String)

    // --- Transcripts ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTranscripts(items: List<TranscriptEntity>)

    @Query("SELECT * FROM transcripts WHERE transcriptId = :id LIMIT 1")
    suspend fun getTranscriptById(id: String): TranscriptEntity?

    // --- Memories & Entities ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMemories(items: List<MemoryItemEntity>)

    @Query("SELECT * FROM memory_items WHERE isArchived = 0 ORDER BY isPinned DESC, sourceTimestampMs DESC LIMIT :limit")
    fun observeActiveMemories(limit: Int = 300): Flow<List<MemoryItemEntity>>

    @Query("SELECT * FROM memory_items WHERE isArchived = 1 ORDER BY sourceTimestampMs DESC LIMIT :limit")
    fun observeArchivedMemories(limit: Int = 200): Flow<List<MemoryItemEntity>>

    @Query("SELECT * FROM memory_items WHERE memoryId = :memoryId LIMIT 1")
    suspend fun getMemoryById(memoryId: String): MemoryItemEntity?

    @Query("UPDATE memory_items SET isPinned = :pinned, updatedAtMs = :updatedAtMs WHERE memoryId = :memoryId")
    suspend fun setMemoryPinnedLocal(memoryId: String, pinned: Boolean, updatedAtMs: Long)

    @Query("UPDATE memory_items SET isArchived = :archived, isPinned = CASE WHEN :archived = 1 THEN 0 ELSE isPinned END, updatedAtMs = :updatedAtMs WHERE memoryId = :memoryId")
    suspend fun setMemoryArchivedLocal(memoryId: String, archived: Boolean, updatedAtMs: Long)

    @Query("UPDATE memory_items SET title = :title, content = :content, category = :category, updatedAtMs = :updatedAtMs WHERE memoryId = :memoryId")
    suspend fun updateMemoryLocal(memoryId: String, title: String, content: String, category: MemoryCategory, updatedAtMs: Long)

    @Query("DELETE FROM memory_items WHERE memoryId = :memoryId")
    suspend fun deleteMemoryById(memoryId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEntities(items: List<EntityNodeEntity>)

    @Query("SELECT * FROM entity_nodes ORDER BY mentionCount DESC, lastMentionedMs DESC LIMIT :limit")
    fun observeTopEntities(limit: Int = 50): Flow<List<EntityNodeEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun upsertCrossRefs(refs: List<MemoryEntityCrossRef>)

    // --- Tasks ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTasks(items: List<TaskReminderEntity>)

    @Query("SELECT * FROM task_reminders ORDER BY CASE status WHEN 'OPEN' THEN 0 WHEN 'DONE' THEN 1 ELSE 2 END, priority DESC, COALESCE(dueAtMs, 9223372036854775807) ASC, createdAtMs DESC")
    fun observeTasks(): Flow<List<TaskReminderEntity>>

    @Query("UPDATE task_reminders SET status = :status WHERE taskId = :taskId")
    suspend fun updateTaskStatusLocal(taskId: String, status: TaskReminderStatus)

    @Query("UPDATE task_reminders SET priority = :priority WHERE taskId = :taskId")
    suspend fun updateTaskPriorityLocal(taskId: String, priority: Int)

    @Query("DELETE FROM task_reminders WHERE taskId = :taskId")
    suspend fun deleteTaskById(taskId: String)

    // --- Summaries & Ask History ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSummaries(items: List<SummaryEntity>)

    @Query("SELECT * FROM summaries ORDER BY periodEndMs DESC, createdAtMs DESC LIMIT :limit")
    fun observeSummaries(limit: Int = 60): Flow<List<SummaryEntity>>

    @Query("DELETE FROM summaries WHERE summaryId = :summaryId")
    suspend fun deleteSummaryById(summaryId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAskHistory(items: List<AskAiAuditEntity>)

    @Query("SELECT * FROM ask_ai_audit ORDER BY createdAtMs DESC LIMIT :limit")
    fun observeAskHistory(limit: Int = 40): Flow<List<AskAiAuditEntity>>

    @Query("DELETE FROM ask_ai_audit WHERE queryId = :queryId")
    suspend fun deleteAskHistoryById(queryId: String)

    // --- Offline Mutation Outbox ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueueMutation(item: PendingRemoteMutationEntity)

    @Query("SELECT * FROM remote_mutation_outbox ORDER BY createdAtMs ASC")
    suspend fun getPendingMutations(): List<PendingRemoteMutationEntity>

    @Query("SELECT COUNT(*) FROM remote_mutation_outbox")
    fun observePendingMutationCount(): Flow<Int>

    @Query("DELETE FROM remote_mutation_outbox WHERE mutationId = :mutationId")
    suspend fun deleteMutation(mutationId: String)

    @Query("UPDATE remote_mutation_outbox SET retryCount = retryCount + 1, lastError = :error WHERE mutationId = :mutationId")
    suspend fun recordMutationError(mutationId: String, error: String?)

    // --- Full Wipe (Unpair / Full Snapshot Reset) ---
    @Query("DELETE FROM ask_ai_audit")
    suspend fun deleteAllAskHistory()

    @Query("DELETE FROM summaries")
    suspend fun deleteAllSummaries()

    @Query("DELETE FROM task_reminders")
    suspend fun deleteAllTasks()

    @Query("DELETE FROM memory_entity_cross_ref")
    suspend fun deleteAllCrossRefs()

    @Query("DELETE FROM memory_items")
    suspend fun deleteAllMemories()

    @Query("DELETE FROM entity_nodes")
    suspend fun deleteAllEntities()

    @Query("DELETE FROM transcripts")
    suspend fun deleteAllTranscripts()

    @Query("DELETE FROM synced_segments")
    suspend fun deleteAllSegments()

    @Query("DELETE FROM synced_sessions")
    suspend fun deleteAllSessions()

    @Query("DELETE FROM remote_mutation_outbox")
    suspend fun deleteAllOutbox()

    @Transaction
    suspend fun wipeAllMirrorData() {
        deleteAllOutbox()
        deleteAllAskHistory()
        deleteAllSummaries()
        deleteAllTasks()
        deleteAllCrossRefs()
        deleteAllMemories()
        deleteAllEntities()
        deleteAllTranscripts()
        deleteAllSegments()
        deleteAllSessions()
    }

    /**
     * Atomically applies an incoming [SovereignSyncDeltaBundle] from the paired Sovereign Vault
     * in strict foreign-key order (sessions -> segments -> transcripts -> memories -> entities ->
     * crossRefs -> tasks -> summaries -> askHistory -> tombstones).
     */
    @Transaction
    suspend fun applyDeltaBundle(bundle: SovereignSyncDeltaBundle) {
        if (bundle.fullSnapshot) {
            deleteAllAskHistory()
            deleteAllSummaries()
            deleteAllTasks()
            deleteAllCrossRefs()
            deleteAllMemories()
            deleteAllEntities()
            deleteAllTranscripts()
            deleteAllSegments()
            deleteAllSessions()
        }

        if (bundle.sessions.isNotEmpty()) {
            upsertSessions(
                bundle.sessions.map {
                    SyncedSessionEntity(
                        sessionId = it.sessionId,
                        deviceId = it.deviceId,
                        firstSegmentAtMs = it.firstSegmentAtMs,
                        lastSegmentAtMs = it.lastSegmentAtMs,
                        segmentCount = it.segmentCount
                    )
                }
            )
        }
        if (bundle.segments.isNotEmpty()) {
            upsertSegments(
                bundle.segments.map {
                    SyncedSegmentEntity(
                        segmentId = it.segmentId,
                        sessionId = it.sessionId,
                        sequenceNumber = it.sequenceNumber,
                        startTimestampMs = it.startTimestampMs,
                        endTimestampMs = it.endTimestampMs,
                        durationMs = it.durationMs,
                        localEncryptedAudioPath = "",
                        wavSizeBytes = it.wavSizeBytes,
                        checksum = it.checksum,
                        syncedAtMs = it.syncedAtMs,
                        asrStatus = runCatching { AsrProcessingStatus.valueOf(it.asrStatusName) }
                            .getOrDefault(AsrProcessingStatus.PENDING),
                        asrError = it.asrError,
                        audioDeleted = it.audioDeleted,
                        audioDeletedAtMs = it.audioDeletedAtMs
                    )
                }
            )
        }
        if (bundle.transcripts.isNotEmpty()) {
            upsertTranscripts(
                bundle.transcripts.map {
                    TranscriptEntity(
                        transcriptId = it.transcriptId,
                        segmentId = it.segmentId,
                        sessionId = it.sessionId,
                        text = it.text,
                        language = it.language,
                        startTimeMs = it.startTimeMs,
                        endTimeMs = it.endTimeMs,
                        confidence = it.confidence,
                        speakerLabel = it.speakerLabel,
                        asrProvider = it.asrProvider,
                        createdAtMs = it.createdAtMs,
                        memoryExtractionStatus = runCatching { MemoryExtractionStatus.valueOf(it.memoryExtractionStatusName) }
                            .getOrDefault(MemoryExtractionStatus.PENDING)
                    )
                }
            )
        }
        if (bundle.memories.isNotEmpty()) {
            upsertMemories(
                bundle.memories.map {
                    MemoryItemEntity(
                        memoryId = it.memoryId,
                        category = runCatching { MemoryCategory.valueOf(it.categoryName) }
                            .getOrDefault(MemoryCategory.FACT),
                        title = it.title,
                        content = it.content,
                        sourceTranscriptId = it.sourceTranscriptId,
                        sourceSegmentId = it.sourceSegmentId,
                        sessionId = it.sessionId,
                        sourceTimestampMs = it.sourceTimestampMs,
                        confidence = it.confidence,
                        certaintyLevel = runCatching { CertaintyLevel.valueOf(it.certaintyLevelName) }
                            .getOrDefault(CertaintyLevel.EXPLICIT),
                        entitiesCsv = it.entitiesCsv,
                        extractedAtMs = it.extractedAtMs,
                        isArchived = it.isArchived,
                        isPinned = it.isPinned,
                        updatedAtMs = it.updatedAtMs
                    )
                }
            )
        }
        if (bundle.entities.isNotEmpty()) {
            upsertEntities(
                bundle.entities.map {
                    EntityNodeEntity(
                        entityId = it.entityId,
                        name = it.name,
                        normalizedName = it.normalizedName,
                        entityType = runCatching { EntityNodeType.valueOf(it.entityTypeName) }
                            .getOrDefault(EntityNodeType.TOPIC),
                        mentionCount = it.mentionCount,
                        lastMentionedMs = it.lastMentionedMs
                    )
                }
            )
        }
        if (bundle.crossRefs.isNotEmpty()) {
            upsertCrossRefs(bundle.crossRefs.map { MemoryEntityCrossRef(it.memoryId, it.entityId) })
        }
        if (bundle.tasks.isNotEmpty()) {
            // Tasks are always exported in full so deleted/stale tasks cannot linger
            deleteAllTasks()
            upsertTasks(
                bundle.tasks.map {
                    TaskReminderEntity(
                        taskId = it.taskId,
                        memoryId = it.memoryId,
                        sourceTranscriptId = it.sourceTranscriptId,
                        title = it.title,
                        notes = it.notes,
                        dueAtMs = it.dueAtMs,
                        dueLabel = it.dueLabel,
                        status = runCatching { TaskReminderStatus.valueOf(it.statusName) }
                            .getOrDefault(TaskReminderStatus.OPEN),
                        notificationScheduled = false,
                        createdAtMs = it.createdAtMs,
                        priority = it.priority
                    )
                }
            )
        }
        if (bundle.summaries.isNotEmpty()) {
            upsertSummaries(
                bundle.summaries.map {
                    SummaryEntity(
                        summaryId = it.summaryId,
                        summaryType = runCatching { SummaryType.valueOf(it.summaryTypeName) }
                            .getOrDefault(SummaryType.DAILY),
                        title = it.title,
                        periodStartMs = it.periodStartMs,
                        periodEndMs = it.periodEndMs,
                        sessionId = it.sessionId,
                        markdownBody = it.markdownBody,
                        keyDecisionsJson = it.keyDecisionsJson,
                        pendingTasksJson = it.pendingTasksJson,
                        followUpsJson = it.followUpsJson,
                        sourceTranscriptIdsJson = it.sourceTranscriptIdsJson,
                        createdAtMs = it.createdAtMs
                    )
                }
            )
        }
        if (bundle.askHistory.isNotEmpty()) {
            upsertAskHistory(
                bundle.askHistory.map {
                    AskAiAuditEntity(
                        queryId = it.queryId,
                        question = it.question,
                        answer = it.answer,
                        citedTranscriptIdsJson = it.citedTranscriptIdsJson,
                        citedMemoryIdsJson = it.citedMemoryIdsJson,
                        providerUsed = it.providerUsed,
                        createdAtMs = it.createdAtMs
                    )
                }
            )
        }
        for (tomb in bundle.tombstones) {
            when (tomb.entityType.uppercase()) {
                "MEMORY" -> deleteMemoryById(tomb.entityId)
                "TASK" -> deleteTaskById(tomb.entityId)
                "SUMMARY" -> deleteSummaryById(tomb.entityId)
                "SEGMENT" -> deleteSegmentById(tomb.entityId)
                "ASK_AUDIT" -> deleteAskHistoryById(tomb.entityId)
                "ASK_AUDIT_ALL" -> deleteAllAskHistory()
            }
        }
    }
}

/**
 * Dedicated local mirror database on the Primary phone (`sovereign_mirror_db`), completely isolated
 * from Primary's own `primary_db` so pairing/unpairing a Sovereign Vault never touches local data.
 */
@Database(
    entities = [
        SyncedSessionEntity::class,
        SyncedSegmentEntity::class,
        TranscriptEntity::class,
        TranscriptFtsEntity::class,
        MemoryItemEntity::class,
        EntityNodeEntity::class,
        MemoryEntityCrossRef::class,
        TaskReminderEntity::class,
        SummaryEntity::class,
        AskAiAuditEntity::class,
        PendingRemoteMutationEntity::class
    ],
    version = 1,
    exportSchema = false
)
@TypeConverters(PrimaryTypeConverters::class)
abstract class SovereignMirrorDatabase : RoomDatabase() {
    abstract fun mirrorDao(): SovereignMirrorDao
}
