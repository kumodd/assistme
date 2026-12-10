import Foundation
import SQLite3

public struct PendingRemoteMutation: Sendable, Equatable, Identifiable {
    public var id: String { mutationId }
    public let mutationId: String
    public let payloadJson: String
    public let createdAtMs: Int64
    public let retryCount: Int
    public let lastError: String?

    public init(
        mutationId: String,
        payloadJson: String,
        createdAtMs: Int64,
        retryCount: Int = 0,
        lastError: String? = nil
    ) {
        self.mutationId = mutationId
        self.payloadJson = payloadJson
        self.createdAtMs = createdAtMs
        self.retryCount = retryCount
        self.lastError = lastError
    }
}

public struct MirrorDatabaseSnapshot: Sendable, Equatable {
    public let segmentsWithTranscripts: [MirroredSegmentWithTranscript]
    public let activeMemories: [RemoteMemoryDto]
    public let archivedMemories: [RemoteMemoryDto]
    public let topEntities: [RemoteEntityDto]
    public let tasks: [RemoteTaskDto]
    public let summaries: [RemoteSummaryDto]
    public let askHistory: [RemoteAskAuditDto]
    public let pendingOutboxCount: Int
    public let totalClipsCount: Int
    public let pendingAsrCount: Int
    public let failedAsrCount: Int
    public let activeAudioChunkCount: Int
    public let activeAudioBytes: Int64

    public static let empty = MirrorDatabaseSnapshot(
        segmentsWithTranscripts: [],
        activeMemories: [],
        archivedMemories: [],
        topEntities: [],
        tasks: [],
        summaries: [],
        askHistory: [],
        pendingOutboxCount: 0,
        totalClipsCount: 0,
        pendingAsrCount: 0,
        failedAsrCount: 0,
        activeAudioChunkCount: 0,
        activeAudioBytes: 0
    )
}

public enum MirrorStoreError: Error, LocalizedError {
    case openFailed(String)
    case sqlError(String)

    public var errorDescription: String? {
        switch self {
        case .openFailed(let m): return "Failed opening mirror SQLite DB: \(m)"
        case .sqlError(let m): return "Mirror SQLite error: \(m)"
        }
    }
}

private let sqliteTransient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)

/// Zero-dependency, actor-isolated SQLite3 + FTS5 local mirror database for iOS Primary Companion.
/// Stores mirrored Sovereign Vault transcripts, memories, entities, tasks, summaries, Ask history,
/// and the offline `remote_mutation_outbox` with atomic delta application and tombstone support.
public actor SovereignMirrorStore {
    nonisolated(unsafe) private var db: OpaquePointer?

    public init(path: String) throws {
        var handle: OpaquePointer?
        let flags = SQLITE_OPEN_CREATE | SQLITE_OPEN_READWRITE | SQLITE_OPEN_FULLMUTEX
        if sqlite3_open_v2(path, &handle, flags, nil) != SQLITE_OK {
            let msg = handle.flatMap { String(cString: sqlite3_errmsg($0)) } ?? "unknown"
            if let handle { sqlite3_close(handle) }
            throw MirrorStoreError.openFailed(msg)
        }
        self.db = handle
        try Self.execRaw(handle, "PRAGMA foreign_keys = ON;")
        try Self.execRaw(handle, "PRAGMA journal_mode = WAL;")
        try Self.createSchema(handle)
    }

    deinit {
        if let db {
            sqlite3_close(db)
        }
    }

    public static func defaultDatabasePath() -> String {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let appDir = dir.appendingPathComponent("SunboPrimary", isDirectory: true)
        try? FileManager.default.createDirectory(at: appDir, withIntermediateDirectories: true)
        return appDir.appendingPathComponent("sovereign_mirror.sqlite").path
    }

    // MARK: - Transactional Delta Sync Application

    public func applyDeltaBundle(_ bundle: SovereignSyncDeltaBundle) throws {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        try Self.execRaw(db, "BEGIN IMMEDIATE;")
        do {
            if bundle.fullSnapshot {
                try deleteAllMirroredContentLocked(db)
            }

            for s in bundle.sessions {
                try runStatement(
                    db,
                    """
                    INSERT OR REPLACE INTO synced_sessions
                    (sessionId, deviceId, firstSegmentAtMs, lastSegmentAtMs, segmentCount)
                    VALUES (?, ?, ?, ?, ?);
                    """
                ) { stmt in
                    Self.bindText(stmt, 1, s.sessionId)
                    Self.bindText(stmt, 2, s.deviceId)
                    sqlite3_bind_int64(stmt, 3, s.firstSegmentAtMs)
                    sqlite3_bind_int64(stmt, 4, s.lastSegmentAtMs)
                    sqlite3_bind_int(stmt, 5, Int32(s.segmentCount))
                }
            }

            for seg in bundle.segments {
                try runStatement(
                    db,
                    """
                    INSERT OR REPLACE INTO synced_segments
                    (segmentId, sessionId, sequenceNumber, startTimestampMs, endTimestampMs, durationMs,
                     wavSizeBytes, checksum, syncedAtMs, asrStatusName, asrError, audioDeleted, audioDeletedAtMs)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                    """
                ) { stmt in
                    Self.bindText(stmt, 1, seg.segmentId)
                    Self.bindText(stmt, 2, seg.sessionId)
                    sqlite3_bind_int64(stmt, 3, seg.sequenceNumber)
                    sqlite3_bind_int64(stmt, 4, seg.startTimestampMs)
                    sqlite3_bind_int64(stmt, 5, seg.endTimestampMs)
                    sqlite3_bind_int64(stmt, 6, seg.durationMs)
                    sqlite3_bind_int64(stmt, 7, seg.wavSizeBytes)
                    Self.bindText(stmt, 8, seg.checksum)
                    sqlite3_bind_int64(stmt, 9, seg.syncedAtMs)
                    Self.bindText(stmt, 10, seg.asrStatusName)
                    Self.bindOptionalText(stmt, 11, seg.asrError)
                    sqlite3_bind_int(stmt, 12, seg.audioDeleted ? 1 : 0)
                    Self.bindOptionalInt64(stmt, 13, seg.audioDeletedAtMs)
                }
            }

            for tr in bundle.transcripts {
                try runStatement(
                    db,
                    """
                    INSERT OR REPLACE INTO transcripts
                    (transcriptId, segmentId, sessionId, text, language, startTimeMs, endTimeMs,
                     confidence, speakerLabel, asrProvider, createdAtMs, memoryExtractionStatusName)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                    """
                ) { stmt in
                    Self.bindText(stmt, 1, tr.transcriptId)
                    Self.bindText(stmt, 2, tr.segmentId)
                    Self.bindText(stmt, 3, tr.sessionId)
                    Self.bindText(stmt, 4, tr.text)
                    Self.bindText(stmt, 5, tr.language)
                    sqlite3_bind_int64(stmt, 6, tr.startTimeMs)
                    sqlite3_bind_int64(stmt, 7, tr.endTimeMs)
                    sqlite3_bind_double(stmt, 8, Double(tr.confidence))
                    Self.bindOptionalText(stmt, 9, tr.speakerLabel)
                    Self.bindText(stmt, 10, tr.asrProvider)
                    sqlite3_bind_int64(stmt, 11, tr.createdAtMs)
                    Self.bindText(stmt, 12, tr.memoryExtractionStatusName)
                }
                try syncTranscriptFtsLocked(db, transcriptId: tr.transcriptId, text: tr.text, language: tr.language)
            }

            for m in bundle.memories {
                try runStatement(
                    db,
                    """
                    INSERT OR REPLACE INTO memory_items
                    (memoryId, categoryName, title, content, sourceTranscriptId, sourceSegmentId, sessionId,
                     sourceTimestampMs, confidence, certaintyLevelName, entitiesCsv, extractedAtMs,
                     isArchived, isPinned, updatedAtMs)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                    """
                ) { stmt in
                    Self.bindText(stmt, 1, m.memoryId)
                    Self.bindText(stmt, 2, m.categoryName)
                    Self.bindText(stmt, 3, m.title)
                    Self.bindText(stmt, 4, m.content)
                    Self.bindText(stmt, 5, m.sourceTranscriptId)
                    Self.bindText(stmt, 6, m.sourceSegmentId)
                    Self.bindText(stmt, 7, m.sessionId)
                    sqlite3_bind_int64(stmt, 8, m.sourceTimestampMs)
                    sqlite3_bind_double(stmt, 9, Double(m.confidence))
                    Self.bindText(stmt, 10, m.certaintyLevelName)
                    Self.bindText(stmt, 11, m.entitiesCsv)
                    sqlite3_bind_int64(stmt, 12, m.extractedAtMs)
                    sqlite3_bind_int(stmt, 13, m.isArchived ? 1 : 0)
                    sqlite3_bind_int(stmt, 14, m.isPinned ? 1 : 0)
                    sqlite3_bind_int64(stmt, 15, m.updatedAtMs)
                }
                try syncMemoryFtsLocked(db, memoryId: m.memoryId, title: m.title, content: m.content, entitiesCsv: m.entitiesCsv)
            }

            for e in bundle.entities {
                try runStatement(
                    db,
                    """
                    INSERT OR REPLACE INTO entity_nodes
                    (entityId, name, normalizedName, entityTypeName, mentionCount, lastMentionedMs)
                    VALUES (?, ?, ?, ?, ?, ?);
                    """
                ) { stmt in
                    Self.bindText(stmt, 1, e.entityId)
                    Self.bindText(stmt, 2, e.name)
                    Self.bindText(stmt, 3, e.normalizedName)
                    Self.bindText(stmt, 4, e.entityTypeName)
                    sqlite3_bind_int(stmt, 5, Int32(e.mentionCount))
                    sqlite3_bind_int64(stmt, 6, e.lastMentionedMs)
                }
            }

            for ref in bundle.crossRefs {
                try runStatement(
                    db,
                    "INSERT OR IGNORE INTO memory_entity_cross_ref (memoryId, entityId) VALUES (?, ?);"
                ) { stmt in
                    Self.bindText(stmt, 1, ref.memoryId)
                    Self.bindText(stmt, 2, ref.entityId)
                }
            }

            if !bundle.tasks.isEmpty || bundle.fullSnapshot {
                try Self.execRaw(db, "DELETE FROM task_reminders;")
                for t in bundle.tasks {
                    try runStatement(
                        db,
                        """
                        INSERT OR REPLACE INTO task_reminders
                        (taskId, memoryId, sourceTranscriptId, title, notes, dueAtMs, dueLabel, statusName, createdAtMs, priority)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                        """
                    ) { stmt in
                        Self.bindText(stmt, 1, t.taskId)
                        Self.bindOptionalText(stmt, 2, t.memoryId)
                        Self.bindText(stmt, 3, t.sourceTranscriptId)
                        Self.bindText(stmt, 4, t.title)
                        Self.bindText(stmt, 5, t.notes)
                        Self.bindOptionalInt64(stmt, 6, t.dueAtMs)
                        Self.bindOptionalText(stmt, 7, t.dueLabel)
                        Self.bindText(stmt, 8, t.statusName)
                        sqlite3_bind_int64(stmt, 9, t.createdAtMs)
                        sqlite3_bind_int(stmt, 10, Int32(t.priority))
                    }
                }
            }

            for s in bundle.summaries {
                try runStatement(
                    db,
                    """
                    INSERT OR REPLACE INTO summaries
                    (summaryId, summaryTypeName, title, periodStartMs, periodEndMs, sessionId,
                     markdownBody, keyDecisionsJson, pendingTasksJson, followUpsJson, sourceTranscriptIdsJson, createdAtMs)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                    """
                ) { stmt in
                    Self.bindText(stmt, 1, s.summaryId)
                    Self.bindText(stmt, 2, s.summaryTypeName)
                    Self.bindText(stmt, 3, s.title)
                    sqlite3_bind_int64(stmt, 4, s.periodStartMs)
                    sqlite3_bind_int64(stmt, 5, s.periodEndMs)
                    Self.bindOptionalText(stmt, 6, s.sessionId)
                    Self.bindText(stmt, 7, s.markdownBody)
                    Self.bindText(stmt, 8, s.keyDecisionsJson)
                    Self.bindText(stmt, 9, s.pendingTasksJson)
                    Self.bindText(stmt, 10, s.followUpsJson)
                    Self.bindText(stmt, 11, s.sourceTranscriptIdsJson)
                    sqlite3_bind_int64(stmt, 12, s.createdAtMs)
                }
            }

            for a in bundle.askHistory {
                try runStatement(
                    db,
                    """
                    INSERT OR REPLACE INTO ask_ai_audit
                    (queryId, question, answer, citedTranscriptIdsJson, citedMemoryIdsJson, providerUsed, createdAtMs)
                    VALUES (?, ?, ?, ?, ?, ?, ?);
                    """
                ) { stmt in
                    Self.bindText(stmt, 1, a.queryId)
                    Self.bindText(stmt, 2, a.question)
                    Self.bindText(stmt, 3, a.answer)
                    Self.bindText(stmt, 4, a.citedTranscriptIdsJson)
                    Self.bindText(stmt, 5, a.citedMemoryIdsJson)
                    Self.bindText(stmt, 6, a.providerUsed)
                    sqlite3_bind_int64(stmt, 7, a.createdAtMs)
                }
            }

            for tomb in bundle.tombstones {
                switch tomb.entityType.uppercased() {
                case "MEMORY":
                    try runStatement(db, "DELETE FROM memory_items WHERE memoryId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                    try runStatement(db, "DELETE FROM memory_items_fts WHERE memoryId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "TASK":
                    try runStatement(db, "DELETE FROM task_reminders WHERE taskId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "SUMMARY":
                    try runStatement(db, "DELETE FROM summaries WHERE summaryId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "SEGMENT":
                    try runStatement(db, "DELETE FROM synced_segments WHERE segmentId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "ASK_AUDIT":
                    try runStatement(db, "DELETE FROM ask_ai_audit WHERE queryId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "ASK_AUDIT_ALL":
                    try Self.execRaw(db, "DELETE FROM ask_ai_audit;")
                default:
                    break
                }
            }

            try Self.execRaw(db, "COMMIT;")
        } catch {
            try? Self.execRaw(db, "ROLLBACK;")
            throw error
        }
    }

    // MARK: - Snapshot & FTS5 Search

    public func fetchSnapshot() throws -> MirrorDatabaseSnapshot {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }

        let transcriptsBySeg = try loadTranscriptMap(db)
        let segments = try loadSegments(db, limit: 300)
        let joined = segments.map { MirroredSegmentWithTranscript(segment: $0, transcript: transcriptsBySeg[$0.segmentId]) }
        let activeMemories = try loadMemories(db, archived: false, limit: 300)
        let archivedMemories = try loadMemories(db, archived: true, limit: 200)
        let entities = try loadEntities(db, limit: 50)
        let tasks = try loadTasks(db)
        let summaries = try loadSummaries(db, limit: 60)
        let askHistory = try loadAskHistory(db, limit: 40)
        let outboxCount = try queryScalarInt(db, "SELECT COUNT(*) FROM remote_mutation_outbox;")
        let totalClips = try queryScalarInt(db, "SELECT COUNT(*) FROM synced_segments;")
        let pendingAsr = try queryScalarInt(db, "SELECT COUNT(*) FROM synced_segments WHERE asrStatusName IN ('PENDING', 'PROCESSING');")
        let failedAsr = try queryScalarInt(db, "SELECT COUNT(*) FROM synced_segments WHERE asrStatusName = 'FAILED';")
        let activeChunks = try queryScalarInt(db, "SELECT COUNT(*) FROM synced_segments WHERE audioDeleted = 0;")
        let activeBytes = try queryScalarInt64(db, "SELECT COALESCE(SUM(wavSizeBytes), 0) FROM synced_segments WHERE audioDeleted = 0;")

        return MirrorDatabaseSnapshot(
            segmentsWithTranscripts: joined,
            activeMemories: activeMemories,
            archivedMemories: archivedMemories,
            topEntities: entities,
            tasks: tasks,
            summaries: summaries,
            askHistory: askHistory,
            pendingOutboxCount: outboxCount,
            totalClipsCount: totalClips,
            pendingAsrCount: pendingAsr,
            failedAsrCount: failedAsr,
            activeAudioChunkCount: activeChunks,
            activeAudioBytes: activeBytes
        )
    }

    public func searchMemoryIdsFts(query: String) throws -> Set<String> {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        let matchExpr = Self.buildFts5PrefixQuery(query)
        guard !matchExpr.isEmpty else { return [] }
        var ids = Set<String>()
        try queryRows(db, "SELECT memoryId FROM memory_items_fts WHERE memory_items_fts MATCH ? LIMIT 200;") { stmt in
            Self.bindText(stmt, 1, matchExpr)
        } onRow: { stmt in
            ids.insert(Self.colText(stmt, 0))
        }
        return ids
    }

    public func searchTranscriptIdsFts(query: String) throws -> Set<String> {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        let matchExpr = Self.buildFts5PrefixQuery(query)
        guard !matchExpr.isEmpty else { return [] }
        var ids = Set<String>()
        try queryRows(db, "SELECT transcriptId FROM transcripts_fts WHERE transcripts_fts MATCH ? LIMIT 200;") { stmt in
            Self.bindText(stmt, 1, matchExpr)
        } onRow: { stmt in
            ids.insert(Self.colText(stmt, 0))
        }
        return ids
    }

    // MARK: - Optimistic Local Mutations & Offline Outbox

    public func applyOptimisticMutation(_ payload: SovereignVaultMutationPayload) throws {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        switch payload.type {
        case .togglePinMemory:
            guard let id = payload.memoryId else { return }
            let pinVal: Int32 = (payload.pinned ?? true) ? 1 : 0
            try runStatement(db, "UPDATE memory_items SET isPinned = ?, updatedAtMs = ? WHERE memoryId = ?;") {
                sqlite3_bind_int($0, 1, pinVal)
                sqlite3_bind_int64($0, 2, now)
                Self.bindText($0, 3, id)
            }
        case .archiveMemory:
            guard let id = payload.memoryId else { return }
            try runStatement(db, "UPDATE memory_items SET isArchived = 1, isPinned = 0, updatedAtMs = ? WHERE memoryId = ?;") {
                sqlite3_bind_int64($0, 1, now)
                Self.bindText($0, 2, id)
            }
        case .restoreMemory:
            guard let id = payload.memoryId else { return }
            try runStatement(db, "UPDATE memory_items SET isArchived = 0, updatedAtMs = ? WHERE memoryId = ?;") {
                sqlite3_bind_int64($0, 1, now)
                Self.bindText($0, 2, id)
            }
        case .editMemory:
            guard let id = payload.memoryId else { return }
            let title = payload.title ?? ""
            let content = payload.content ?? ""
            let cat = payload.categoryName ?? "FACT"
            try runStatement(db, "UPDATE memory_items SET title = ?, content = ?, categoryName = ?, updatedAtMs = ? WHERE memoryId = ?;") {
                Self.bindText($0, 1, title)
                Self.bindText($0, 2, content)
                Self.bindText($0, 3, cat)
                sqlite3_bind_int64($0, 4, now)
                Self.bindText($0, 5, id)
            }
            try syncMemoryFtsLocked(db, memoryId: id, title: title, content: content, entitiesCsv: "")
        case .deleteMemoryPermanently:
            guard let id = payload.memoryId else { return }
            try runStatement(db, "DELETE FROM memory_items WHERE memoryId = ?;") { Self.bindText($0, 1, id) }
            try runStatement(db, "DELETE FROM memory_items_fts WHERE memoryId = ?;") { Self.bindText($0, 1, id) }
        case .updateTaskStatus:
            guard let id = payload.taskId else { return }
            try runStatement(db, "UPDATE task_reminders SET statusName = ? WHERE taskId = ?;") {
                Self.bindText($0, 1, payload.taskStatusName ?? "DONE")
                Self.bindText($0, 2, id)
            }
        case .captureManualMemory:
            let memId = "local-\(payload.mutationId)"
            let trId = "local-tr-\(payload.mutationId)"
            let segId = "local-seg-\(payload.mutationId)"
            let content = (payload.content ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let titleRaw = (payload.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let finalContent = content.isEmpty ? titleRaw : content
            guard !finalContent.isEmpty else { return }
            let finalTitle = titleRaw.isEmpty ? String(finalContent.prefix(56)) : titleRaw
            let cat = payload.categoryName ?? "IDEA"
            let pinVal: Int32 = (payload.pinned ?? false) ? 1 : 0
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO memory_items
                (memoryId, categoryName, title, content, sourceTranscriptId, sourceSegmentId, sessionId,
                 sourceTimestampMs, confidence, certaintyLevelName, entitiesCsv, extractedAtMs,
                 isArchived, isPinned, updatedAtMs)
                VALUES (?, ?, ?, ?, ?, ?, 'manual_notes', ?, 1.0, 'EXPLICIT', '', ?, 0, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, memId)
                Self.bindText(stmt, 2, cat)
                Self.bindText(stmt, 3, finalTitle)
                Self.bindText(stmt, 4, finalContent)
                Self.bindText(stmt, 5, trId)
                Self.bindText(stmt, 6, segId)
                sqlite3_bind_int64(stmt, 7, now)
                sqlite3_bind_int64(stmt, 8, now)
                sqlite3_bind_int(stmt, 9, pinVal)
                sqlite3_bind_int64(stmt, 10, now)
            }
            try syncMemoryFtsLocked(db, memoryId: memId, title: finalTitle, content: finalContent, entitiesCsv: "")
            if (payload.createTask ?? false) || ["TASK", "COMMITMENT", "DEADLINE", "FOLLOW_UP"].contains(cat) {
                let taskId = "local-task-\(payload.mutationId)"
                try runStatement(
                    db,
                    """
                    INSERT OR REPLACE INTO task_reminders
                    (taskId, memoryId, sourceTranscriptId, title, notes, dueAtMs, dueLabel, statusName, createdAtMs, priority)
                    VALUES (?, ?, ?, ?, ?, NULL, NULL, 'OPEN', ?, ?);
                    """
                ) { stmt in
                    Self.bindText(stmt, 1, taskId)
                    Self.bindText(stmt, 2, memId)
                    Self.bindText(stmt, 3, trId)
                    Self.bindText(stmt, 4, finalTitle)
                    Self.bindText(stmt, 5, finalContent)
                    sqlite3_bind_int64(stmt, 6, now)
                    sqlite3_bind_int(stmt, 7, Int32(pinVal == 1 ? 2 : 1))
                }
            }
        case .createManualTask:
            let title = (payload.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !title.isEmpty else { return }
            let taskId = "local-task-\(payload.mutationId)"
            let prio = max(0, min(2, payload.priority ?? 1))
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO task_reminders
                (taskId, memoryId, sourceTranscriptId, title, notes, dueAtMs, dueLabel, statusName, createdAtMs, priority)
                VALUES (?, NULL, 'manual_task', ?, ?, NULL, ?, 'OPEN', ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, taskId)
                Self.bindText(stmt, 2, title)
                Self.bindText(stmt, 3, payload.notes ?? "")
                Self.bindOptionalText(stmt, 4, payload.dueLabel)
                sqlite3_bind_int64(stmt, 5, now)
                sqlite3_bind_int(stmt, 6, Int32(prio))
            }
        case .editTask:
            guard let id = payload.taskId else { return }
            let prio = max(0, min(2, payload.priority ?? 1))
            try runStatement(
                db,
                "UPDATE task_reminders SET title = COALESCE(?, title), notes = COALESCE(?, notes), dueLabel = ?, priority = ? WHERE taskId = ?;"
            ) { stmt in
                Self.bindOptionalText(stmt, 1, payload.title)
                Self.bindOptionalText(stmt, 2, payload.notes)
                Self.bindOptionalText(stmt, 3, payload.dueLabel)
                sqlite3_bind_int(stmt, 4, Int32(prio))
                Self.bindText(stmt, 5, id)
            }
        case .updateTaskPriority:
            guard let id = payload.taskId else { return }
            try runStatement(db, "UPDATE task_reminders SET priority = ? WHERE taskId = ?;") {
                sqlite3_bind_int($0, 1, Int32(max(0, min(2, payload.priority ?? 1))))
                Self.bindText($0, 2, id)
            }
        case .deleteSummary:
            guard let id = payload.summaryId else { return }
            try runStatement(db, "DELETE FROM summaries WHERE summaryId = ?;") { Self.bindText($0, 1, id) }
        case .deleteAskHistoryItem:
            guard let id = payload.queryId else { return }
            try runStatement(db, "DELETE FROM ask_ai_audit WHERE queryId = ?;") { Self.bindText($0, 1, id) }
        case .clearAskHistory:
            try Self.execRaw(db, "DELETE FROM ask_ai_audit;")
        default:
            break
        }
    }

    public func enqueueOutbox(_ item: PendingRemoteMutation) throws {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        try runStatement(
            db,
            """
            INSERT OR REPLACE INTO remote_mutation_outbox
            (mutationId, payloadJson, createdAtMs, retryCount, lastError)
            VALUES (?, ?, ?, ?, ?);
            """
        ) { stmt in
            Self.bindText(stmt, 1, item.mutationId)
            Self.bindText(stmt, 2, item.payloadJson)
            sqlite3_bind_int64(stmt, 3, item.createdAtMs)
            sqlite3_bind_int(stmt, 4, Int32(item.retryCount))
            Self.bindOptionalText(stmt, 5, item.lastError)
        }
    }

    public func pendingOutbox() throws -> [PendingRemoteMutation] {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        var rows: [PendingRemoteMutation] = []
        try queryRows(
            db,
            "SELECT mutationId, payloadJson, createdAtMs, retryCount, lastError FROM remote_mutation_outbox ORDER BY createdAtMs ASC;"
        ) { _ in } onRow: { stmt in
            rows.append(
                PendingRemoteMutation(
                    mutationId: Self.colText(stmt, 0),
                    payloadJson: Self.colText(stmt, 1),
                    createdAtMs: sqlite3_column_int64(stmt, 2),
                    retryCount: Int(sqlite3_column_int(stmt, 3)),
                    lastError: Self.colOptionalText(stmt, 4)
                )
            )
        }
        return rows
    }

    public func deleteOutbox(mutationId: String) throws {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        try runStatement(db, "DELETE FROM remote_mutation_outbox WHERE mutationId = ?;") {
            Self.bindText($0, 1, mutationId)
        }
    }

    public func recordOutboxError(mutationId: String, error: String?) throws {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        try runStatement(db, "UPDATE remote_mutation_outbox SET retryCount = retryCount + 1, lastError = ? WHERE mutationId = ?;") {
            Self.bindOptionalText($0, 1, error)
            Self.bindText($0, 2, mutationId)
        }
    }

    public func wipeAll() throws {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        try Self.execRaw(db, "BEGIN IMMEDIATE;")
        do {
            try Self.execRaw(db, "DELETE FROM remote_mutation_outbox;")
            try deleteAllMirroredContentLocked(db)
            try Self.execRaw(db, "COMMIT;")
        } catch {
            try? Self.execRaw(db, "ROLLBACK;")
            throw error
        }
    }

    // MARK: - Private SQLite Helpers

    private func deleteAllMirroredContentLocked(_ db: OpaquePointer) throws {
        try Self.execRaw(db, "DELETE FROM ask_ai_audit;")
        try Self.execRaw(db, "DELETE FROM summaries;")
        try Self.execRaw(db, "DELETE FROM task_reminders;")
        try Self.execRaw(db, "DELETE FROM memory_entity_cross_ref;")
        try Self.execRaw(db, "DELETE FROM memory_items_fts;")
        try Self.execRaw(db, "DELETE FROM memory_items;")
        try Self.execRaw(db, "DELETE FROM entity_nodes;")
        try Self.execRaw(db, "DELETE FROM transcripts_fts;")
        try Self.execRaw(db, "DELETE FROM transcripts;")
        try Self.execRaw(db, "DELETE FROM synced_segments;")
        try Self.execRaw(db, "DELETE FROM synced_sessions;")
    }

    private func syncTranscriptFtsLocked(_ db: OpaquePointer, transcriptId: String, text: String, language: String) throws {
        try runStatement(db, "DELETE FROM transcripts_fts WHERE transcriptId = ?;") { Self.bindText($0, 1, transcriptId) }
        try runStatement(db, "INSERT INTO transcripts_fts (transcriptId, text, language) VALUES (?, ?, ?);") {
            Self.bindText($0, 1, transcriptId)
            Self.bindText($0, 2, text)
            Self.bindText($0, 3, language)
        }
    }

    private func syncMemoryFtsLocked(_ db: OpaquePointer, memoryId: String, title: String, content: String, entitiesCsv: String) throws {
        try runStatement(db, "DELETE FROM memory_items_fts WHERE memoryId = ?;") { Self.bindText($0, 1, memoryId) }
        try runStatement(db, "INSERT INTO memory_items_fts (memoryId, title, content, entitiesCsv) VALUES (?, ?, ?, ?);") {
            Self.bindText($0, 1, memoryId)
            Self.bindText($0, 2, title)
            Self.bindText($0, 3, content)
            Self.bindText($0, 4, entitiesCsv)
        }
    }

    private func loadSegments(_ db: OpaquePointer, limit: Int) throws -> [RemoteSegmentDto] {
        var list: [RemoteSegmentDto] = []
        try queryRows(
            db,
            """
            SELECT segmentId, sessionId, sequenceNumber, startTimestampMs, endTimestampMs, durationMs,
                   wavSizeBytes, checksum, syncedAtMs, asrStatusName, asrError, audioDeleted, audioDeletedAtMs
            FROM synced_segments ORDER BY startTimestampMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteSegmentDto(
                    segmentId: Self.colText(stmt, 0),
                    sessionId: Self.colText(stmt, 1),
                    sequenceNumber: sqlite3_column_int64(stmt, 2),
                    startTimestampMs: sqlite3_column_int64(stmt, 3),
                    endTimestampMs: sqlite3_column_int64(stmt, 4),
                    durationMs: sqlite3_column_int64(stmt, 5),
                    wavSizeBytes: sqlite3_column_int64(stmt, 6),
                    checksum: Self.colText(stmt, 7),
                    syncedAtMs: sqlite3_column_int64(stmt, 8),
                    asrStatusName: Self.colText(stmt, 9),
                    asrError: Self.colOptionalText(stmt, 10),
                    audioDeleted: sqlite3_column_int(stmt, 11) != 0,
                    audioDeletedAtMs: Self.colOptionalInt64(stmt, 12)
                )
            )
        }
        return list
    }

    private func loadTranscriptMap(_ db: OpaquePointer) throws -> [String: RemoteTranscriptDto] {
        var map: [String: RemoteTranscriptDto] = [:]
        try queryRows(
            db,
            """
            SELECT transcriptId, segmentId, sessionId, text, language, startTimeMs, endTimeMs,
                   confidence, speakerLabel, asrProvider, createdAtMs, memoryExtractionStatusName
            FROM transcripts;
            """
        ) { _ in } onRow: { stmt in
            let dto = RemoteTranscriptDto(
                transcriptId: Self.colText(stmt, 0),
                segmentId: Self.colText(stmt, 1),
                sessionId: Self.colText(stmt, 2),
                text: Self.colText(stmt, 3),
                language: Self.colText(stmt, 4),
                startTimeMs: sqlite3_column_int64(stmt, 5),
                endTimeMs: sqlite3_column_int64(stmt, 6),
                confidence: Float(sqlite3_column_double(stmt, 7)),
                speakerLabel: Self.colOptionalText(stmt, 8),
                asrProvider: Self.colText(stmt, 9),
                createdAtMs: sqlite3_column_int64(stmt, 10),
                memoryExtractionStatusName: Self.colText(stmt, 11)
            )
            map[dto.segmentId] = dto
        }
        return map
    }

    private func loadMemories(_ db: OpaquePointer, archived: Bool, limit: Int) throws -> [RemoteMemoryDto] {
        var list: [RemoteMemoryDto] = []
        let sql = archived
            ? "SELECT memoryId, categoryName, title, content, sourceTranscriptId, sourceSegmentId, sessionId, sourceTimestampMs, confidence, certaintyLevelName, entitiesCsv, extractedAtMs, isArchived, isPinned, updatedAtMs FROM memory_items WHERE isArchived = 1 ORDER BY sourceTimestampMs DESC LIMIT ?;"
            : "SELECT memoryId, categoryName, title, content, sourceTranscriptId, sourceSegmentId, sessionId, sourceTimestampMs, confidence, certaintyLevelName, entitiesCsv, extractedAtMs, isArchived, isPinned, updatedAtMs FROM memory_items WHERE isArchived = 0 ORDER BY isPinned DESC, sourceTimestampMs DESC LIMIT ?;"
        try queryRows(db, sql) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteMemoryDto(
                    memoryId: Self.colText(stmt, 0),
                    categoryName: Self.colText(stmt, 1),
                    title: Self.colText(stmt, 2),
                    content: Self.colText(stmt, 3),
                    sourceTranscriptId: Self.colText(stmt, 4),
                    sourceSegmentId: Self.colText(stmt, 5),
                    sessionId: Self.colText(stmt, 6),
                    sourceTimestampMs: sqlite3_column_int64(stmt, 7),
                    confidence: Float(sqlite3_column_double(stmt, 8)),
                    certaintyLevelName: Self.colText(stmt, 9),
                    entitiesCsv: Self.colText(stmt, 10),
                    extractedAtMs: sqlite3_column_int64(stmt, 11),
                    isArchived: sqlite3_column_int(stmt, 12) != 0,
                    isPinned: sqlite3_column_int(stmt, 13) != 0,
                    updatedAtMs: sqlite3_column_int64(stmt, 14)
                )
            )
        }
        return list
    }

    private func loadEntities(_ db: OpaquePointer, limit: Int) throws -> [RemoteEntityDto] {
        var list: [RemoteEntityDto] = []
        try queryRows(
            db,
            "SELECT entityId, name, normalizedName, entityTypeName, mentionCount, lastMentionedMs FROM entity_nodes ORDER BY mentionCount DESC, lastMentionedMs DESC LIMIT ?;"
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteEntityDto(
                    entityId: Self.colText(stmt, 0),
                    name: Self.colText(stmt, 1),
                    normalizedName: Self.colText(stmt, 2),
                    entityTypeName: Self.colText(stmt, 3),
                    mentionCount: Int(sqlite3_column_int(stmt, 4)),
                    lastMentionedMs: sqlite3_column_int64(stmt, 5)
                )
            )
        }
        return list
    }

    private func loadTasks(_ db: OpaquePointer) throws -> [RemoteTaskDto] {
        var list: [RemoteTaskDto] = []
        try queryRows(
            db,
            """
            SELECT taskId, memoryId, sourceTranscriptId, title, notes, dueAtMs, dueLabel, statusName, createdAtMs, priority
            FROM task_reminders
            ORDER BY CASE statusName WHEN 'OPEN' THEN 0 WHEN 'DONE' THEN 1 ELSE 2 END,
                     priority DESC,
                     COALESCE(dueAtMs, 9223372036854775807) ASC,
                     createdAtMs DESC;
            """
        ) { _ in } onRow: { stmt in
            list.append(
                RemoteTaskDto(
                    taskId: Self.colText(stmt, 0),
                    memoryId: Self.colOptionalText(stmt, 1),
                    sourceTranscriptId: Self.colText(stmt, 2),
                    title: Self.colText(stmt, 3),
                    notes: Self.colText(stmt, 4),
                    dueAtMs: Self.colOptionalInt64(stmt, 5),
                    dueLabel: Self.colOptionalText(stmt, 6),
                    statusName: Self.colText(stmt, 7),
                    createdAtMs: sqlite3_column_int64(stmt, 8),
                    priority: Int(sqlite3_column_int(stmt, 9))
                )
            )
        }
        return list
    }

    private func loadSummaries(_ db: OpaquePointer, limit: Int) throws -> [RemoteSummaryDto] {
        var list: [RemoteSummaryDto] = []
        try queryRows(
            db,
            """
            SELECT summaryId, summaryTypeName, title, periodStartMs, periodEndMs, sessionId,
                   markdownBody, keyDecisionsJson, pendingTasksJson, followUpsJson, sourceTranscriptIdsJson, createdAtMs
            FROM summaries ORDER BY periodEndMs DESC, createdAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteSummaryDto(
                    summaryId: Self.colText(stmt, 0),
                    summaryTypeName: Self.colText(stmt, 1),
                    title: Self.colText(stmt, 2),
                    periodStartMs: sqlite3_column_int64(stmt, 3),
                    periodEndMs: sqlite3_column_int64(stmt, 4),
                    sessionId: Self.colOptionalText(stmt, 5),
                    markdownBody: Self.colText(stmt, 6),
                    keyDecisionsJson: Self.colText(stmt, 7),
                    pendingTasksJson: Self.colText(stmt, 8),
                    followUpsJson: Self.colText(stmt, 9),
                    sourceTranscriptIdsJson: Self.colText(stmt, 10),
                    createdAtMs: sqlite3_column_int64(stmt, 11)
                )
            )
        }
        return list
    }

    private func loadAskHistory(_ db: OpaquePointer, limit: Int) throws -> [RemoteAskAuditDto] {
        var list: [RemoteAskAuditDto] = []
        try queryRows(
            db,
            """
            SELECT queryId, question, answer, citedTranscriptIdsJson, citedMemoryIdsJson, providerUsed, createdAtMs
            FROM ask_ai_audit ORDER BY createdAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteAskAuditDto(
                    queryId: Self.colText(stmt, 0),
                    question: Self.colText(stmt, 1),
                    answer: Self.colText(stmt, 2),
                    citedTranscriptIdsJson: Self.colText(stmt, 3),
                    citedMemoryIdsJson: Self.colText(stmt, 4),
                    providerUsed: Self.colText(stmt, 5),
                    createdAtMs: sqlite3_column_int64(stmt, 6)
                )
            )
        }
        return list
    }

    private func queryScalarInt(_ db: OpaquePointer, _ sql: String) throws -> Int {
        Int(try queryScalarInt64(db, sql))
    }

    private func queryScalarInt64(_ db: OpaquePointer, _ sql: String) throws -> Int64 {
        var value: Int64 = 0
        try queryRows(db, sql) { _ in } onRow: { stmt in
            value = sqlite3_column_int64(stmt, 0)
        }
        return value
    }

    private func runStatement(_ db: OpaquePointer, _ sql: String, bind: (OpaquePointer) -> Void) throws {
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK, let stmt else {
            throw MirrorStoreError.sqlError(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(stmt) }
        bind(stmt)
        let rc = sqlite3_step(stmt)
        guard rc == SQLITE_DONE || rc == SQLITE_ROW else {
            throw MirrorStoreError.sqlError(String(cString: sqlite3_errmsg(db)))
        }
    }

    private func queryRows(
        _ db: OpaquePointer,
        _ sql: String,
        bind: (OpaquePointer) -> Void,
        onRow: (OpaquePointer) -> Void
    ) throws {
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK, let stmt else {
            throw MirrorStoreError.sqlError(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(stmt) }
        bind(stmt)
        while true {
            let rc = sqlite3_step(stmt)
            if rc == SQLITE_ROW {
                onRow(stmt)
            } else if rc == SQLITE_DONE {
                break
            } else {
                throw MirrorStoreError.sqlError(String(cString: sqlite3_errmsg(db)))
            }
        }
    }

    private static func execRaw(_ db: OpaquePointer?, _ sql: String) throws {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        var errMsg: UnsafeMutablePointer<CChar>?
        if sqlite3_exec(db, sql, nil, nil, &errMsg) != SQLITE_OK {
            let text = errMsg.map { String(cString: $0) } ?? String(cString: sqlite3_errmsg(db))
            if let errMsg { sqlite3_free(errMsg) }
            throw MirrorStoreError.sqlError(text)
        }
    }

    private static func createSchema(_ db: OpaquePointer?) throws {
        let ddl = """
        CREATE TABLE IF NOT EXISTS synced_sessions (
            sessionId TEXT PRIMARY KEY NOT NULL,
            deviceId TEXT NOT NULL,
            firstSegmentAtMs INTEGER NOT NULL,
            lastSegmentAtMs INTEGER NOT NULL,
            segmentCount INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS synced_segments (
            segmentId TEXT PRIMARY KEY NOT NULL,
            sessionId TEXT NOT NULL,
            sequenceNumber INTEGER NOT NULL,
            startTimestampMs INTEGER NOT NULL,
            endTimestampMs INTEGER NOT NULL,
            durationMs INTEGER NOT NULL,
            wavSizeBytes INTEGER NOT NULL,
            checksum TEXT NOT NULL,
            syncedAtMs INTEGER NOT NULL,
            asrStatusName TEXT NOT NULL,
            asrError TEXT,
            audioDeleted INTEGER NOT NULL DEFAULT 0,
            audioDeletedAtMs INTEGER
        );
        CREATE INDEX IF NOT EXISTS idx_seg_start ON synced_segments(startTimestampMs);
        CREATE TABLE IF NOT EXISTS transcripts (
            transcriptId TEXT PRIMARY KEY NOT NULL,
            segmentId TEXT NOT NULL UNIQUE,
            sessionId TEXT NOT NULL,
            text TEXT NOT NULL,
            language TEXT NOT NULL,
            startTimeMs INTEGER NOT NULL,
            endTimeMs INTEGER NOT NULL,
            confidence REAL NOT NULL,
            speakerLabel TEXT,
            asrProvider TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL,
            memoryExtractionStatusName TEXT NOT NULL,
            FOREIGN KEY(segmentId) REFERENCES synced_segments(segmentId) ON DELETE CASCADE
        );
        CREATE VIRTUAL TABLE IF NOT EXISTS transcripts_fts USING fts5(transcriptId UNINDEXED, text, language);
        CREATE TABLE IF NOT EXISTS memory_items (
            memoryId TEXT PRIMARY KEY NOT NULL,
            categoryName TEXT NOT NULL,
            title TEXT NOT NULL,
            content TEXT NOT NULL,
            sourceTranscriptId TEXT NOT NULL,
            sourceSegmentId TEXT NOT NULL,
            sessionId TEXT NOT NULL,
            sourceTimestampMs INTEGER NOT NULL,
            confidence REAL NOT NULL,
            certaintyLevelName TEXT NOT NULL,
            entitiesCsv TEXT NOT NULL,
            extractedAtMs INTEGER NOT NULL,
            isArchived INTEGER NOT NULL DEFAULT 0,
            isPinned INTEGER NOT NULL DEFAULT 0,
            updatedAtMs INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX IF NOT EXISTS idx_mem_order ON memory_items(isArchived, isPinned, sourceTimestampMs);
        CREATE VIRTUAL TABLE IF NOT EXISTS memory_items_fts USING fts5(memoryId UNINDEXED, title, content, entitiesCsv);
        CREATE TABLE IF NOT EXISTS entity_nodes (
            entityId TEXT PRIMARY KEY NOT NULL,
            name TEXT NOT NULL,
            normalizedName TEXT NOT NULL UNIQUE,
            entityTypeName TEXT NOT NULL,
            mentionCount INTEGER NOT NULL,
            lastMentionedMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS memory_entity_cross_ref (
            memoryId TEXT NOT NULL,
            entityId TEXT NOT NULL,
            PRIMARY KEY(memoryId, entityId)
        );
        CREATE TABLE IF NOT EXISTS task_reminders (
            taskId TEXT PRIMARY KEY NOT NULL,
            memoryId TEXT,
            sourceTranscriptId TEXT NOT NULL,
            title TEXT NOT NULL,
            notes TEXT NOT NULL,
            dueAtMs INTEGER,
            dueLabel TEXT,
            statusName TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL,
            priority INTEGER NOT NULL DEFAULT 1
        );
        CREATE TABLE IF NOT EXISTS summaries (
            summaryId TEXT PRIMARY KEY NOT NULL,
            summaryTypeName TEXT NOT NULL,
            title TEXT NOT NULL,
            periodStartMs INTEGER NOT NULL,
            periodEndMs INTEGER NOT NULL,
            sessionId TEXT,
            markdownBody TEXT NOT NULL,
            keyDecisionsJson TEXT NOT NULL,
            pendingTasksJson TEXT NOT NULL,
            followUpsJson TEXT NOT NULL,
            sourceTranscriptIdsJson TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS ask_ai_audit (
            queryId TEXT PRIMARY KEY NOT NULL,
            question TEXT NOT NULL,
            answer TEXT NOT NULL,
            citedTranscriptIdsJson TEXT NOT NULL,
            citedMemoryIdsJson TEXT NOT NULL,
            providerUsed TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS remote_mutation_outbox (
            mutationId TEXT PRIMARY KEY NOT NULL,
            payloadJson TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL,
            retryCount INTEGER NOT NULL DEFAULT 0,
            lastError TEXT
        );
        """
        try execRaw(db, ddl)
    }

    private static func buildFts5PrefixQuery(_ raw: String) -> String {
        let tokens = raw
            .lowercased()
            .components(separatedBy: CharacterSet.alphanumerics.inverted)
            .filter { $0.count >= 2 }
            .prefix(6)
        return tokens.map { "\"\($0)\"*" }.joined(separator: " AND ")
    }

    private static func bindText(_ stmt: OpaquePointer, _ idx: Int32, _ value: String) {
        sqlite3_bind_text(stmt, idx, (value as NSString).utf8String, -1, sqliteTransient)
    }

    private static func bindOptionalText(_ stmt: OpaquePointer, _ idx: Int32, _ value: String?) {
        if let value {
            bindText(stmt, idx, value)
        } else {
            sqlite3_bind_null(stmt, idx)
        }
    }

    private static func bindOptionalInt64(_ stmt: OpaquePointer, _ idx: Int32, _ value: Int64?) {
        if let value {
            sqlite3_bind_int64(stmt, idx, value)
        } else {
            sqlite3_bind_null(stmt, idx)
        }
    }

    private static func colText(_ stmt: OpaquePointer, _ idx: Int32) -> String {
        sqlite3_column_text(stmt, idx).map { String(cString: $0) } ?? ""
    }

    private static func colOptionalText(_ stmt: OpaquePointer, _ idx: Int32) -> String? {
        sqlite3_column_type(stmt, idx) == SQLITE_NULL ? nil : colText(stmt, idx)
    }

    private static func colOptionalInt64(_ stmt: OpaquePointer, _ idx: Int32) -> Int64? {
        sqlite3_column_type(stmt, idx) == SQLITE_NULL ? nil : sqlite3_column_int64(stmt, idx)
    }
}
