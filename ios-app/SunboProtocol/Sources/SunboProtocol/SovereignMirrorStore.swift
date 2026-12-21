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
    public let conversationSessions: [RemoteConversationSessionDto]
    public let commitments: [RemoteCommitmentDto]
    public let decisions: [RemoteDecisionDto]
    public let opportunities: [RemoteOpportunityDto]
    public let risks: [RemoteRiskDto]
    public let financials: [RemoteFinancialDto]
    public let openQuestions: [RemoteOpenQuestionDto]
    public let people: [RemotePersonDto]
    public let companies: [RemoteCompanyDto]
    public let relationships: [RemoteRelationshipDto]
    public let dailyBriefing: RemoteDailyBriefingDto?
    public let speakerTurns: [RemoteSpeakerTurnDto]
    public let bookmarks: [RemoteSessionBookmarkDto]

    public init(
        segmentsWithTranscripts: [MirroredSegmentWithTranscript],
        activeMemories: [RemoteMemoryDto],
        archivedMemories: [RemoteMemoryDto],
        topEntities: [RemoteEntityDto],
        tasks: [RemoteTaskDto],
        summaries: [RemoteSummaryDto],
        askHistory: [RemoteAskAuditDto],
        pendingOutboxCount: Int,
        totalClipsCount: Int,
        pendingAsrCount: Int,
        failedAsrCount: Int,
        activeAudioChunkCount: Int,
        activeAudioBytes: Int64,
        conversationSessions: [RemoteConversationSessionDto] = [],
        commitments: [RemoteCommitmentDto] = [],
        decisions: [RemoteDecisionDto] = [],
        opportunities: [RemoteOpportunityDto] = [],
        risks: [RemoteRiskDto] = [],
        financials: [RemoteFinancialDto] = [],
        openQuestions: [RemoteOpenQuestionDto] = [],
        people: [RemotePersonDto] = [],
        companies: [RemoteCompanyDto] = [],
        relationships: [RemoteRelationshipDto] = [],
        dailyBriefing: RemoteDailyBriefingDto? = nil,
        speakerTurns: [RemoteSpeakerTurnDto] = [],
        bookmarks: [RemoteSessionBookmarkDto] = []
    ) {
        self.segmentsWithTranscripts = segmentsWithTranscripts
        self.activeMemories = activeMemories
        self.archivedMemories = archivedMemories
        self.topEntities = topEntities
        self.tasks = tasks
        self.summaries = summaries
        self.askHistory = askHistory
        self.pendingOutboxCount = pendingOutboxCount
        self.totalClipsCount = totalClipsCount
        self.pendingAsrCount = pendingAsrCount
        self.failedAsrCount = failedAsrCount
        self.activeAudioChunkCount = activeAudioChunkCount
        self.activeAudioBytes = activeAudioBytes
        self.conversationSessions = conversationSessions
        self.commitments = commitments
        self.decisions = decisions
        self.opportunities = opportunities
        self.risks = risks
        self.financials = financials
        self.openQuestions = openQuestions
        self.people = people
        self.companies = companies
        self.relationships = relationships
        self.dailyBriefing = dailyBriefing
        self.speakerTurns = speakerTurns
        self.bookmarks = bookmarks
    }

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

public enum DeltaApplyOutcome: Sendable, Equatable {
    case applied
    case skippedDuplicate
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

    @discardableResult
    public func applyDeltaBundle(_ bundle: SovereignSyncDeltaBundle, payloadSha256: String? = nil) throws -> DeltaApplyOutcome {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }

        // Duplicate synchronization prevention: if an identical incremental revision & digest was already committed, skip cleanly.
        let tierRevKey = "last_applied_revision_\(bundle.syncTier.rawValue)"
        let tierDigestKey = "last_applied_digest_\(bundle.syncTier.rawValue)"
        if !bundle.fullSnapshot && bundle.latestRevision > 0 {
            let lastRevStr = try loadSyncMetadataValue(db, key: tierRevKey)
            let lastDigest = try loadSyncMetadataValue(db, key: tierDigestKey)
            if let lastRevStr, Int64(lastRevStr) == bundle.latestRevision {
                if let sha = payloadSha256, !sha.isEmpty {
                    if lastDigest == sha {
                        return .skippedDuplicate
                    }
                } else {
                    return .skippedDuplicate
                }
            }
        }

        try Self.execRaw(db, "BEGIN IMMEDIATE;")
        do {
            if bundle.fullSnapshot && bundle.syncTier == .full {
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

            if !bundle.tasks.isEmpty || (bundle.fullSnapshot && bundle.syncTier != .tier2Transcripts) {
                try Self.execRaw(db, "DELETE FROM task_reminders WHERE taskId NOT LIKE 'local-task-%';")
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

            if !bundle.memories.isEmpty {
                try Self.execRaw(
                    db,
                    """
                    DELETE FROM memory_items_fts
                    WHERE memoryId LIKE 'local-%'
                      AND SUBSTR(memoryId, 7) NOT IN (SELECT mutationId FROM remote_mutation_outbox);
                    """
                )
                try Self.execRaw(
                    db,
                    """
                    DELETE FROM memory_items
                    WHERE memoryId LIKE 'local-%'
                      AND SUBSTR(memoryId, 7) NOT IN (SELECT mutationId FROM remote_mutation_outbox);
                    """
                )
            }
            for s in bundle.summaries {
                try runStatement(
                    db,
                    """
                    INSERT OR REPLACE INTO summaries
                    (summaryId, summaryTypeName, title, periodStartMs, periodEndMs, sessionId,
                     markdownBody, keyDecisionsJson, pendingTasksJson, followUpsJson, sourceTranscriptIdsJson, createdAtMs, tldr, templateKey)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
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
                    Self.bindText(stmt, 13, s.tldr)
                    Self.bindText(stmt, 14, s.templateKey)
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
                case "COMMITMENT":
                    try runStatement(db, "DELETE FROM commitments WHERE commitmentId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "DECISION":
                    try runStatement(db, "DELETE FROM decisions WHERE decisionId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "OPPORTUNITY":
                    try runStatement(db, "DELETE FROM opportunities WHERE opportunityId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "RISK":
                    try runStatement(db, "DELETE FROM risks WHERE riskId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "PERSON":
                    try runStatement(db, "DELETE FROM people WHERE personId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "COMPANY":
                    try runStatement(db, "DELETE FROM companies WHERE companyId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "SPEAKER_TURN":
                    try runStatement(db, "DELETE FROM speaker_turns WHERE turnId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                case "BOOKMARK":
                    try runStatement(db, "DELETE FROM session_bookmarks WHERE bookmarkId = ?;") { Self.bindText($0, 1, tomb.entityId) }
                default:
                    break
                }
            }

            try applyExecutiveBundleLocked(db, bundle: bundle)
            try saveSyncMetadataValue(db, key: tierRevKey, value: String(bundle.latestRevision))
            try saveSyncMetadataValue(db, key: tierDigestKey, value: payloadSha256 ?? "")
            if bundle.syncTier == .full || (bundle.syncTier == .tier2Transcripts && !bundle.hasMoreTranscripts) {
                try saveSyncMetadataValue(db, key: "last_applied_revision", value: String(bundle.latestRevision))
                try saveSyncMetadataValue(db, key: "last_applied_digest", value: payloadSha256 ?? "")
            }
            try saveSyncMetadataValue(db, key: "last_protocol_version", value: String(bundle.protocolVersion))

            try Self.execRaw(db, "COMMIT;")
            return .applied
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
        let conversationSessions = try loadConversationSessions(db, limit: 120)
        let commitments = try loadCommitments(db, limit: 300)
        let decisions = try loadDecisions(db, limit: 300)
        let opportunities = try loadOpportunities(db, limit: 200)
        let risks = try loadRisks(db, limit: 200)
        let financials = try loadFinancials(db, limit: 200)
        let openQuestions = try loadOpenQuestions(db, limit: 200)
        let people = try loadPeople(db, limit: 300)
        let companies = try loadCompanies(db, limit: 200)
        let relationships = try loadRelationships(db, limit: 300)
        let dailyBriefing = try loadDailyBriefing(db)
        let speakerTurns = try loadSpeakerTurns(db, limit: 600)
        let bookmarks = try loadSessionBookmarks(db, limit: 300)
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
            activeAudioBytes: activeBytes,
            conversationSessions: conversationSessions,
            commitments: commitments,
            decisions: decisions,
            opportunities: opportunities,
            risks: risks,
            financials: financials,
            openQuestions: openQuestions,
            people: people,
            companies: companies,
            relationships: relationships,
            dailyBriefing: dailyBriefing,
            speakerTurns: speakerTurns,
            bookmarks: bookmarks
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
        case .updateCommitmentStatus:
            guard let id = payload.entityId ?? payload.taskId else { return }
            let status = payload.statusName ?? "COMPLETED"
            let verification = payload.verificationStatusName ?? "USER_VERIFIED"
            try runStatement(db, "UPDATE commitments SET statusName = ?, verificationStatusName = ?, updatedAtMs = ? WHERE commitmentId = ?;") {
                Self.bindText($0, 1, status)
                Self.bindText($0, 2, verification)
                sqlite3_bind_int64($0, 3, now)
                Self.bindText($0, 4, id)
            }
        case .updateDecisionStatus:
            guard let id = payload.entityId else { return }
            let status = payload.statusName ?? "DECIDED"
            let attr = payload.attributionName ?? "DECISION"
            let verification = payload.verificationStatusName ?? "USER_VERIFIED"
            try runStatement(db, "UPDATE decisions SET statusName = ?, attributionTypeName = ?, verificationStatusName = ?, updatedAtMs = ? WHERE decisionId = ?;") {
                Self.bindText($0, 1, status)
                Self.bindText($0, 2, attr)
                Self.bindText($0, 3, verification)
                sqlite3_bind_int64($0, 4, now)
                Self.bindText($0, 5, id)
            }
        case .updateOpportunityStage:
            guard let id = payload.entityId else { return }
            let stage = payload.stageName ?? "EXPLORING"
            let verification = payload.verificationStatusName ?? "USER_VERIFIED"
            try runStatement(db, "UPDATE opportunities SET stageName = ?, nextStep = COALESCE(?, nextStep), verificationStatusName = ?, updatedAtMs = ? WHERE opportunityId = ?;") {
                Self.bindText($0, 1, stage)
                Self.bindOptionalText($0, 2, payload.nextStep)
                Self.bindText($0, 3, verification)
                sqlite3_bind_int64($0, 4, now)
                Self.bindText($0, 5, id)
            }
        case .markQuestionAnswered:
            guard let id = payload.entityId else { return }
            let answered: Int32 = (payload.statusName?.uppercased() == "OPEN") ? 0 : 1
            try runStatement(db, "UPDATE open_questions SET isAnswered = ?, answerSummary = COALESCE(?, answerSummary), updatedAtMs = ? WHERE questionId = ?;") {
                sqlite3_bind_int($0, 1, answered)
                Self.bindOptionalText($0, 2, payload.content)
                sqlite3_bind_int64($0, 3, now)
                Self.bindText($0, 4, id)
            }
        case .promoteMemoryToTask:
            guard let memId = payload.memoryId else { return }
            let taskId = payload.taskId ?? "local-task-\(payload.mutationId)"
            let prio = max(0, min(2, payload.priority ?? 1))
            var memTitle = payload.title ?? ""
            var memContent = payload.content ?? ""
            var srcTrId = "promoted_\(memId)"
            if memTitle.isEmpty {
                try queryRows(db, "SELECT title, content, sourceTranscriptId FROM memory_items WHERE memoryId = ? LIMIT 1;") {
                    Self.bindText($0, 1, memId)
                } onRow: { stmt in
                    memTitle = Self.colText(stmt, 0)
                    memContent = Self.colText(stmt, 1)
                    srcTrId = Self.colText(stmt, 2)
                }
            }
            guard !memTitle.isEmpty else { return }
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO task_reminders
                (taskId, memoryId, sourceTranscriptId, title, notes, dueAtMs, dueLabel, statusName, createdAtMs, priority)
                VALUES (?, ?, ?, ?, ?, NULL, ?, 'OPEN', ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, taskId)
                Self.bindText(stmt, 2, memId)
                Self.bindText(stmt, 3, srcTrId)
                Self.bindText(stmt, 4, memTitle)
                Self.bindText(stmt, 5, memContent)
                Self.bindOptionalText(stmt, 6, payload.dueLabel)
                sqlite3_bind_int64(stmt, 7, now)
                sqlite3_bind_int(stmt, 8, Int32(prio))
            }
        case .addSessionBookmark:
            guard let sessionId = payload.sessionId else { return }
            let bookmarkId = payload.entityId ?? "local-bm-\(payload.mutationId)"
            let ts = payload.timestampMs ?? now
            let label = (payload.title ?? "Highlight").trimmingCharacters(in: .whitespacesAndNewlines)
            let note = payload.content ?? ""
            var startMs: Int64 = ts
            try queryRows(db, "SELECT COALESCE(NULLIF(startTimestampMs, 0), createdAtMs) FROM conversation_sessions WHERE sessionId = ? LIMIT 1;") {
                Self.bindText($0, 1, sessionId)
            } onRow: { stmt in
                let found = sqlite3_column_int64(stmt, 0)
                if found > 0 { startMs = found }
            }
            let relMs = max(0, ts - startMs)
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO session_bookmarks
                (bookmarkId, sessionId, timestampMs, relativeMs, label, note, createdAtMs)
                VALUES (?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, bookmarkId)
                Self.bindText(stmt, 2, sessionId)
                sqlite3_bind_int64(stmt, 3, ts)
                sqlite3_bind_int64(stmt, 4, relMs)
                Self.bindText(stmt, 5, label.isEmpty ? "Highlight" : label)
                Self.bindText(stmt, 6, note)
                sqlite3_bind_int64(stmt, 7, now)
            }
        case .editTranscriptText:
            guard let transcriptId = payload.transcriptId else { return }
            let newText = (payload.content ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !newText.isEmpty else { return }
            var lang = "en"
            var segId = payload.segmentId ?? ""
            try queryRows(db, "SELECT language, segmentId FROM transcripts WHERE transcriptId = ? LIMIT 1;") {
                Self.bindText($0, 1, transcriptId)
            } onRow: { stmt in
                lang = Self.colText(stmt, 0)
                if segId.isEmpty { segId = Self.colText(stmt, 1) }
            }
            try runStatement(db, "UPDATE transcripts SET text = ? WHERE transcriptId = ?;") {
                Self.bindText($0, 1, newText)
                Self.bindText($0, 2, transcriptId)
            }
            try syncTranscriptFtsLocked(db, transcriptId: transcriptId, text: newText, language: lang)
            if !segId.isEmpty {
                try runStatement(db, "UPDATE speaker_turns SET text = ?, isUserCorrected = 1 WHERE segmentId = ?;") {
                    Self.bindText($0, 1, newText)
                    Self.bindText($0, 2, segId)
                }
            }
        case .updateCommitmentOwner:
            guard let id = payload.entityId else { return }
            let owner = (payload.ownerName ?? payload.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !owner.isEmpty else { return }
            try runStatement(
                db,
                """
                UPDATE commitments
                SET ownerName = ?, ownerRoleName = COALESCE(?, ownerRoleName), verificationStatusName = 'USER_VERIFIED', updatedAtMs = ?
                WHERE commitmentId = ?;
                """
            ) {
                Self.bindText($0, 1, owner)
                Self.bindOptionalText($0, 2, payload.statusName)
                sqlite3_bind_int64($0, 3, now)
                Self.bindText($0, 4, id)
            }
        case .renameSpeakerCluster:
            guard let sessionId = payload.sessionId else { return }
            let newName = (payload.ownerName ?? payload.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !newName.isEmpty else { return }
            var oldLabel = payload.speakerLabel ?? ""
            if oldLabel.isEmpty, let turnId = payload.turnId {
                try queryRows(db, "SELECT speakerLabel FROM speaker_turns WHERE turnId = ? LIMIT 1;") {
                    Self.bindText($0, 1, turnId)
                } onRow: { stmt in
                    oldLabel = Self.colText(stmt, 0)
                }
            }
            guard !oldLabel.isEmpty else { return }
            try runStatement(
                db,
                "UPDATE speaker_turns SET speakerDisplayName = ?, isUserCorrected = 1 WHERE sessionId = ? AND (speakerLabel = ? OR speakerDisplayName = ?);"
            ) {
                Self.bindText($0, 1, newName)
                Self.bindText($0, 2, sessionId)
                Self.bindText($0, 3, oldLabel)
                Self.bindText($0, 4, oldLabel)
            }
            try runStatement(
                db,
                "UPDATE transcripts SET speakerLabel = ? WHERE sessionId = ? AND speakerLabel = ?;"
            ) {
                Self.bindText($0, 1, newName)
                Self.bindText($0, 2, sessionId)
                Self.bindText($0, 3, oldLabel)
            }
            try runStatement(
                db,
                "UPDATE commitments SET ownerName = ?, updatedAtMs = ? WHERE sessionId = ? AND ownerName = ?;"
            ) {
                Self.bindText($0, 1, newName)
                sqlite3_bind_int64($0, 2, now)
                Self.bindText($0, 3, sessionId)
                Self.bindText($0, 4, oldLabel)
            }
            try runStatement(
                db,
                "UPDATE decisions SET ownerName = ?, updatedAtMs = ? WHERE sessionId = ? AND ownerName = ?;"
            ) {
                Self.bindText($0, 1, newName)
                sqlite3_bind_int64($0, 2, now)
                Self.bindText($0, 3, sessionId)
                Self.bindText($0, 4, oldLabel)
            }
            var summariesToPatch: [(String, String, String, String, String, String)] = []
            try queryRows(
                db,
                "SELECT summaryId, markdownBody, keyDecisionsJson, pendingTasksJson, followUpsJson, tldr FROM summaries WHERE sessionId = ?;"
            ) {
                Self.bindText($0, 1, sessionId)
            } onRow: { stmt in
                summariesToPatch.append((
                    Self.colText(stmt, 0),
                    Self.colText(stmt, 1),
                    Self.colText(stmt, 2),
                    Self.colText(stmt, 3),
                    Self.colText(stmt, 4),
                    Self.colText(stmt, 5)
                ))
            }
            for row in summariesToPatch {
                try runStatement(
                    db,
                    "UPDATE summaries SET markdownBody = ?, keyDecisionsJson = ?, pendingTasksJson = ?, followUpsJson = ?, tldr = ? WHERE summaryId = ?;"
                ) {
                    Self.bindText($0, 1, row.1.replacingOccurrences(of: oldLabel, with: newName))
                    Self.bindText($0, 2, row.2.replacingOccurrences(of: oldLabel, with: newName))
                    Self.bindText($0, 3, row.3.replacingOccurrences(of: oldLabel, with: newName))
                    Self.bindText($0, 4, row.4.replacingOccurrences(of: oldLabel, with: newName))
                    Self.bindText($0, 5, row.5.replacingOccurrences(of: oldLabel, with: newName))
                    Self.bindText($0, 6, row.0)
                }
            }
        case .renameSession:
            guard let sessionId = payload.sessionId, !sessionId.isEmpty else { return }
            let newTitle = String((payload.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines).prefix(120))
            guard !newTitle.isEmpty else { return }
            try runStatement(
                db,
                "UPDATE conversation_sessions SET title = ?, updatedAtMs = ? WHERE sessionId = ?;"
            ) {
                Self.bindText($0, 1, newTitle)
                sqlite3_bind_int64($0, 2, now)
                Self.bindText($0, 3, sessionId)
            }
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

    public func purgeLocalOptimisticRecords(mutationId: String) throws {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        let memId = "local-\(mutationId)"
        let taskId = "local-task-\(mutationId)"
        let bmId = "local-bm-\(mutationId)"
        try runStatement(db, "DELETE FROM memory_items_fts WHERE memoryId = ?;") { Self.bindText($0, 1, memId) }
        try runStatement(db, "DELETE FROM memory_items WHERE memoryId = ?;") { Self.bindText($0, 1, memId) }
        try runStatement(db, "DELETE FROM task_reminders WHERE taskId = ?;") { Self.bindText($0, 1, taskId) }
        try runStatement(db, "DELETE FROM session_bookmarks WHERE bookmarkId = ?;") { Self.bindText($0, 1, bmId) }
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
        try Self.execRaw(db, "DELETE FROM conversation_sessions;")
        try Self.execRaw(db, "DELETE FROM commitments;")
        try Self.execRaw(db, "DELETE FROM decisions;")
        try Self.execRaw(db, "DELETE FROM opportunities;")
        try Self.execRaw(db, "DELETE FROM risks;")
        try Self.execRaw(db, "DELETE FROM financial_records;")
        try Self.execRaw(db, "DELETE FROM open_questions;")
        try Self.execRaw(db, "DELETE FROM people;")
        try Self.execRaw(db, "DELETE FROM companies;")
        try Self.execRaw(db, "DELETE FROM relationships;")
        try Self.execRaw(db, "DELETE FROM daily_briefing_cache;")
        try Self.execRaw(db, "DELETE FROM speaker_turns;")
        try Self.execRaw(db, "DELETE FROM session_bookmarks;")
        try Self.execRaw(db, "DELETE FROM sync_metadata;")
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
                   markdownBody, keyDecisionsJson, pendingTasksJson, followUpsJson, sourceTranscriptIdsJson, createdAtMs,
                   tldr, templateKey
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
                    createdAtMs: sqlite3_column_int64(stmt, 11),
                    tldr: Self.colText(stmt, 12),
                    templateKey: Self.colText(stmt, 13)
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
            createdAtMs INTEGER NOT NULL,
            tldr TEXT NOT NULL DEFAULT '',
            templateKey TEXT NOT NULL DEFAULT 'EXECUTIVE_BRIEF'
        );
        CREATE TABLE IF NOT EXISTS speaker_turns (
            turnId TEXT PRIMARY KEY NOT NULL,
            sessionId TEXT NOT NULL,
            segmentId TEXT,
            speakerLabel TEXT NOT NULL,
            speakerDisplayName TEXT NOT NULL,
            speakerProfileId TEXT,
            text TEXT NOT NULL,
            startTimeMs INTEGER NOT NULL,
            endTimeMs INTEGER NOT NULL,
            confidence REAL NOT NULL,
            sequenceIndex INTEGER NOT NULL,
            isUserCorrected INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX IF NOT EXISTS idx_turn_session_seq ON speaker_turns(sessionId, sequenceIndex);
        CREATE TABLE IF NOT EXISTS session_bookmarks (
            bookmarkId TEXT PRIMARY KEY NOT NULL,
            sessionId TEXT NOT NULL,
            timestampMs INTEGER NOT NULL,
            relativeMs INTEGER NOT NULL,
            label TEXT NOT NULL,
            note TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_bm_session ON session_bookmarks(sessionId, timestampMs);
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
        CREATE TABLE IF NOT EXISTS conversation_sessions (
            sessionId TEXT PRIMARY KEY NOT NULL,
            captureModeName TEXT NOT NULL,
            title TEXT NOT NULL,
            category TEXT NOT NULL,
            participantsCsv TEXT NOT NULL,
            consentConfirmed INTEGER NOT NULL DEFAULT 1,
            preserveAudio INTEGER NOT NULL DEFAULT 0,
            summaryId TEXT,
            diarizationStatusName TEXT NOT NULL,
            diarizationNote TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL,
            captureDeviceName TEXT NOT NULL DEFAULT 'ANDROID',
            sourceDeviceId TEXT NOT NULL DEFAULT 'sovereign_local',
            recordingStateName TEXT NOT NULL DEFAULT 'COMPLETED',
            transferStateName TEXT NOT NULL DEFAULT 'NOT_APPLICABLE',
            processingStateName TEXT NOT NULL DEFAULT 'COMPLETED',
            startTimestampMs INTEGER NOT NULL DEFAULT 0,
            endTimestampMs INTEGER,
            userContext TEXT NOT NULL DEFAULT ''
        );
        CREATE TABLE IF NOT EXISTS commitments (
            commitmentId TEXT PRIMARY KEY NOT NULL,
            ownerRoleName TEXT NOT NULL,
            ownerName TEXT NOT NULL,
            recipientName TEXT,
            actionText TEXT NOT NULL,
            dueAtMs INTEGER,
            dueLabel TEXT,
            statusName TEXT NOT NULL,
            linkedTaskId TEXT,
            sessionId TEXT NOT NULL,
            sourceTranscriptId TEXT NOT NULL,
            confidence REAL NOT NULL,
            verificationStatusName TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS decisions (
            decisionId TEXT PRIMARY KEY NOT NULL,
            title TEXT NOT NULL,
            description TEXT NOT NULL,
            ownerName TEXT,
            participantsCsv TEXT NOT NULL,
            supportingContext TEXT NOT NULL,
            attributionTypeName TEXT NOT NULL,
            statusName TEXT NOT NULL,
            sessionId TEXT NOT NULL,
            sourceTranscriptId TEXT NOT NULL,
            decidedAtMs INTEGER NOT NULL,
            confidence REAL NOT NULL,
            verificationStatusName TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS opportunities (
            opportunityId TEXT PRIMARY KEY NOT NULL,
            title TEXT NOT NULL,
            description TEXT NOT NULL,
            opportunityTypeName TEXT NOT NULL,
            relatedEntityName TEXT,
            potentialValueText TEXT,
            nextStep TEXT,
            stageName TEXT NOT NULL,
            sessionId TEXT NOT NULL,
            sourceTranscriptId TEXT NOT NULL,
            confidence REAL NOT NULL,
            verificationStatusName TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS risks (
            riskId TEXT PRIMARY KEY NOT NULL,
            description TEXT NOT NULL,
            relatedEntityName TEXT,
            severityName TEXT NOT NULL,
            sessionId TEXT NOT NULL,
            sourceTranscriptId TEXT NOT NULL,
            confidence REAL NOT NULL,
            verificationStatusName TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS financial_records (
            financialId TEXT PRIMARY KEY NOT NULL,
            metricTypeName TEXT NOT NULL,
            amountValue REAL,
            currency TEXT NOT NULL,
            rawAmountText TEXT NOT NULL,
            periodLabel TEXT,
            relatedEntityName TEXT,
            statementKindName TEXT NOT NULL,
            originalStatement TEXT NOT NULL,
            sessionId TEXT NOT NULL,
            sourceTranscriptId TEXT NOT NULL,
            confidence REAL NOT NULL,
            verificationStatusName TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS open_questions (
            questionId TEXT PRIMARY KEY NOT NULL,
            questionText TEXT NOT NULL,
            isAnswered INTEGER NOT NULL DEFAULT 0,
            answerSummary TEXT,
            responsibleName TEXT,
            sessionId TEXT NOT NULL,
            sourceTranscriptId TEXT NOT NULL,
            confidence REAL NOT NULL,
            verificationStatusName TEXT NOT NULL,
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS people (
            personId TEXT PRIMARY KEY NOT NULL,
            canonicalName TEXT NOT NULL,
            organization TEXT NOT NULL,
            designation TEXT NOT NULL,
            roleLabel TEXT NOT NULL,
            relationshipToPrincipal TEXT NOT NULL,
            isPrincipal INTEGER NOT NULL DEFAULT 0,
            hasEnrolledVoice INTEGER NOT NULL DEFAULT 0,
            mentionCount INTEGER NOT NULL,
            lastInteractionAtMs INTEGER NOT NULL,
            verificationStatusName TEXT NOT NULL,
            updatedAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS companies (
            companyId TEXT PRIMARY KEY NOT NULL,
            canonicalName TEXT NOT NULL,
            industry TEXT NOT NULL,
            businessModel TEXT NOT NULL,
            revenueSummary TEXT NOT NULL,
            valuationSummary TEXT NOT NULL,
            mentionCount INTEGER NOT NULL,
            lastMentionedAtMs INTEGER NOT NULL,
            verificationStatusName TEXT NOT NULL,
            updatedAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS relationships (
            relationshipId TEXT PRIMARY KEY NOT NULL,
            fromEntityTypeName TEXT NOT NULL,
            fromEntityId TEXT NOT NULL,
            fromEntityName TEXT NOT NULL,
            toEntityTypeName TEXT NOT NULL,
            toEntityId TEXT NOT NULL,
            toEntityName TEXT NOT NULL,
            relationshipTypeName TEXT NOT NULL,
            description TEXT NOT NULL,
            confidence REAL NOT NULL,
            updatedAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS daily_briefing_cache (
            id TEXT PRIMARY KEY NOT NULL,
            payloadJson TEXT NOT NULL,
            generatedAtMs INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS sync_metadata (
            metaKey TEXT PRIMARY KEY NOT NULL,
            metaValue TEXT NOT NULL
        );
        """
        try execRaw(db, ddl)
        try addColumnIfMissing(db, table: "summaries", column: "tldr", definition: "TEXT NOT NULL DEFAULT ''")
        try addColumnIfMissing(db, table: "summaries", column: "templateKey", definition: "TEXT NOT NULL DEFAULT 'EXECUTIVE_BRIEF'")
        try addColumnIfMissing(db, table: "conversation_sessions", column: "captureDeviceName", definition: "TEXT NOT NULL DEFAULT 'ANDROID'")
        try addColumnIfMissing(db, table: "conversation_sessions", column: "sourceDeviceId", definition: "TEXT NOT NULL DEFAULT 'sovereign_local'")
        try addColumnIfMissing(db, table: "conversation_sessions", column: "recordingStateName", definition: "TEXT NOT NULL DEFAULT 'COMPLETED'")
        try addColumnIfMissing(db, table: "conversation_sessions", column: "transferStateName", definition: "TEXT NOT NULL DEFAULT 'NOT_APPLICABLE'")
        try addColumnIfMissing(db, table: "conversation_sessions", column: "processingStateName", definition: "TEXT NOT NULL DEFAULT 'COMPLETED'")
        try addColumnIfMissing(db, table: "conversation_sessions", column: "startTimestampMs", definition: "INTEGER NOT NULL DEFAULT 0")
        try addColumnIfMissing(db, table: "conversation_sessions", column: "endTimestampMs", definition: "INTEGER")
        try addColumnIfMissing(db, table: "conversation_sessions", column: "userContext", definition: "TEXT NOT NULL DEFAULT ''")
    }

    private static func addColumnIfMissing(_ db: OpaquePointer?, table: String, column: String, definition: String) throws {
        guard let db else { return }
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, "PRAGMA table_info(\(table));", -1, &stmt, nil) == SQLITE_OK, let stmt else { return }
        var existing = false
        while sqlite3_step(stmt) == SQLITE_ROW {
            if let cName = sqlite3_column_text(stmt, 1), String(cString: cName) == column {
                existing = true
                break
            }
        }
        sqlite3_finalize(stmt)
        if !existing {
            try execRaw(db, "ALTER TABLE \(table) ADD COLUMN \(column) \(definition);")
        }
    }

    // MARK: - Executive Intelligence Mirror Helpers

    private func loadSyncMetadataValue(_ db: OpaquePointer, key: String) throws -> String? {
        var val: String?
        try queryRows(db, "SELECT metaValue FROM sync_metadata WHERE metaKey = ? LIMIT 1;") {
            Self.bindText($0, 1, key)
        } onRow: { stmt in
            val = Self.colText(stmt, 0)
        }
        return val
    }

    private func saveSyncMetadataValue(_ db: OpaquePointer, key: String, value: String) throws {
        try runStatement(db, "INSERT OR REPLACE INTO sync_metadata (metaKey, metaValue) VALUES (?, ?);") {
            Self.bindText($0, 1, key)
            Self.bindText($0, 2, value)
        }
    }

    private func applyExecutiveBundleLocked(_ db: OpaquePointer, bundle: SovereignSyncDeltaBundle) throws {
        for cs in bundle.conversationSessions {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO conversation_sessions
                (sessionId, captureModeName, title, category, participantsCsv, consentConfirmed,
                 preserveAudio, summaryId, diarizationStatusName, diarizationNote, createdAtMs, updatedAtMs,
                 captureDeviceName, sourceDeviceId, recordingStateName, transferStateName, processingStateName,
                 startTimestampMs, endTimestampMs, userContext)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, cs.sessionId)
                Self.bindText(stmt, 2, cs.captureModeName)
                Self.bindText(stmt, 3, cs.title)
                Self.bindText(stmt, 4, cs.category)
                Self.bindText(stmt, 5, cs.participantsCsv)
                sqlite3_bind_int(stmt, 6, cs.consentConfirmed ? 1 : 0)
                sqlite3_bind_int(stmt, 7, cs.preserveAudio ? 1 : 0)
                Self.bindOptionalText(stmt, 8, cs.summaryId)
                Self.bindText(stmt, 9, cs.diarizationStatusName)
                Self.bindText(stmt, 10, cs.diarizationNote)
                sqlite3_bind_int64(stmt, 11, cs.createdAtMs)
                sqlite3_bind_int64(stmt, 12, cs.updatedAtMs)
                Self.bindText(stmt, 13, cs.captureDeviceName)
                Self.bindText(stmt, 14, cs.sourceDeviceId)
                Self.bindText(stmt, 15, cs.recordingStateName)
                Self.bindText(stmt, 16, cs.transferStateName)
                Self.bindText(stmt, 17, cs.processingStateName)
                sqlite3_bind_int64(stmt, 18, cs.startTimestampMs)
                Self.bindOptionalInt64(stmt, 19, cs.endTimestampMs)
                Self.bindText(stmt, 20, cs.userContext)
            }
        }
        for c in bundle.commitments {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO commitments
                (commitmentId, ownerRoleName, ownerName, recipientName, actionText, dueAtMs, dueLabel,
                 statusName, linkedTaskId, sessionId, sourceTranscriptId, confidence, verificationStatusName, createdAtMs, updatedAtMs)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, c.commitmentId)
                Self.bindText(stmt, 2, c.ownerRoleName)
                Self.bindText(stmt, 3, c.ownerName)
                Self.bindOptionalText(stmt, 4, c.recipientName)
                Self.bindText(stmt, 5, c.actionText)
                Self.bindOptionalInt64(stmt, 6, c.dueAtMs)
                Self.bindOptionalText(stmt, 7, c.dueLabel)
                Self.bindText(stmt, 8, c.statusName)
                Self.bindOptionalText(stmt, 9, c.linkedTaskId)
                Self.bindText(stmt, 10, c.sessionId)
                Self.bindText(stmt, 11, c.sourceTranscriptId)
                sqlite3_bind_double(stmt, 12, Double(c.confidence))
                Self.bindText(stmt, 13, c.verificationStatusName)
                sqlite3_bind_int64(stmt, 14, c.createdAtMs)
                sqlite3_bind_int64(stmt, 15, c.updatedAtMs)
            }
        }
        for d in bundle.decisions {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO decisions
                (decisionId, title, description, ownerName, participantsCsv, supportingContext, attributionTypeName,
                 statusName, sessionId, sourceTranscriptId, decidedAtMs, confidence, verificationStatusName, createdAtMs, updatedAtMs)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, d.decisionId)
                Self.bindText(stmt, 2, d.title)
                Self.bindText(stmt, 3, d.description)
                Self.bindOptionalText(stmt, 4, d.ownerName)
                Self.bindText(stmt, 5, d.participantsCsv)
                Self.bindText(stmt, 6, d.supportingContext)
                Self.bindText(stmt, 7, d.attributionTypeName)
                Self.bindText(stmt, 8, d.statusName)
                Self.bindText(stmt, 9, d.sessionId)
                Self.bindText(stmt, 10, d.sourceTranscriptId)
                sqlite3_bind_int64(stmt, 11, d.decidedAtMs)
                sqlite3_bind_double(stmt, 12, Double(d.confidence))
                Self.bindText(stmt, 13, d.verificationStatusName)
                sqlite3_bind_int64(stmt, 14, d.createdAtMs)
                sqlite3_bind_int64(stmt, 15, d.updatedAtMs)
            }
        }
        for o in bundle.opportunities {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO opportunities
                (opportunityId, title, description, opportunityTypeName, relatedEntityName, potentialValueText,
                 nextStep, stageName, sessionId, sourceTranscriptId, confidence, verificationStatusName, createdAtMs, updatedAtMs)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, o.opportunityId)
                Self.bindText(stmt, 2, o.title)
                Self.bindText(stmt, 3, o.description)
                Self.bindText(stmt, 4, o.opportunityTypeName)
                Self.bindOptionalText(stmt, 5, o.relatedEntityName)
                Self.bindOptionalText(stmt, 6, o.potentialValueText)
                Self.bindOptionalText(stmt, 7, o.nextStep)
                Self.bindText(stmt, 8, o.stageName)
                Self.bindText(stmt, 9, o.sessionId)
                Self.bindText(stmt, 10, o.sourceTranscriptId)
                sqlite3_bind_double(stmt, 11, Double(o.confidence))
                Self.bindText(stmt, 12, o.verificationStatusName)
                sqlite3_bind_int64(stmt, 13, o.createdAtMs)
                sqlite3_bind_int64(stmt, 14, o.updatedAtMs)
            }
        }
        for r in bundle.risks {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO risks
                (riskId, description, relatedEntityName, severityName, sessionId, sourceTranscriptId,
                 confidence, verificationStatusName, createdAtMs, updatedAtMs)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, r.riskId)
                Self.bindText(stmt, 2, r.description)
                Self.bindOptionalText(stmt, 3, r.relatedEntityName)
                Self.bindText(stmt, 4, r.severityName)
                Self.bindText(stmt, 5, r.sessionId)
                Self.bindText(stmt, 6, r.sourceTranscriptId)
                sqlite3_bind_double(stmt, 7, Double(r.confidence))
                Self.bindText(stmt, 8, r.verificationStatusName)
                sqlite3_bind_int64(stmt, 9, r.createdAtMs)
                sqlite3_bind_int64(stmt, 10, r.updatedAtMs)
            }
        }
        for f in bundle.financials {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO financial_records
                (financialId, metricTypeName, amountValue, currency, rawAmountText, periodLabel, relatedEntityName,
                 statementKindName, originalStatement, sessionId, sourceTranscriptId, confidence, verificationStatusName, createdAtMs, updatedAtMs)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, f.financialId)
                Self.bindText(stmt, 2, f.metricTypeName)
                if let av = f.amountValue { sqlite3_bind_double(stmt, 3, av) } else { sqlite3_bind_null(stmt, 3) }
                Self.bindText(stmt, 4, f.currency)
                Self.bindText(stmt, 5, f.rawAmountText)
                Self.bindOptionalText(stmt, 6, f.periodLabel)
                Self.bindOptionalText(stmt, 7, f.relatedEntityName)
                Self.bindText(stmt, 8, f.statementKindName)
                Self.bindText(stmt, 9, f.originalStatement)
                Self.bindText(stmt, 10, f.sessionId)
                Self.bindText(stmt, 11, f.sourceTranscriptId)
                sqlite3_bind_double(stmt, 12, Double(f.confidence))
                Self.bindText(stmt, 13, f.verificationStatusName)
                sqlite3_bind_int64(stmt, 14, f.createdAtMs)
                sqlite3_bind_int64(stmt, 15, f.updatedAtMs)
            }
        }
        for q in bundle.openQuestions {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO open_questions
                (questionId, questionText, isAnswered, answerSummary, responsibleName, sessionId,
                 sourceTranscriptId, confidence, verificationStatusName, createdAtMs, updatedAtMs)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, q.questionId)
                Self.bindText(stmt, 2, q.questionText)
                sqlite3_bind_int(stmt, 3, q.isAnswered ? 1 : 0)
                Self.bindOptionalText(stmt, 4, q.answerSummary)
                Self.bindOptionalText(stmt, 5, q.responsibleName)
                Self.bindText(stmt, 6, q.sessionId)
                Self.bindText(stmt, 7, q.sourceTranscriptId)
                sqlite3_bind_double(stmt, 8, Double(q.confidence))
                Self.bindText(stmt, 9, q.verificationStatusName)
                sqlite3_bind_int64(stmt, 10, q.createdAtMs)
                sqlite3_bind_int64(stmt, 11, q.updatedAtMs)
            }
        }
        for p in bundle.people {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO people
                (personId, canonicalName, organization, designation, roleLabel, relationshipToPrincipal,
                 isPrincipal, hasEnrolledVoice, mentionCount, lastInteractionAtMs, verificationStatusName, updatedAtMs)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, p.personId)
                Self.bindText(stmt, 2, p.canonicalName)
                Self.bindText(stmt, 3, p.organization)
                Self.bindText(stmt, 4, p.designation)
                Self.bindText(stmt, 5, p.roleLabel)
                Self.bindText(stmt, 6, p.relationshipToPrincipal)
                sqlite3_bind_int(stmt, 7, p.isPrincipal ? 1 : 0)
                sqlite3_bind_int(stmt, 8, p.hasEnrolledVoice ? 1 : 0)
                sqlite3_bind_int(stmt, 9, Int32(p.mentionCount))
                sqlite3_bind_int64(stmt, 10, p.lastInteractionAtMs)
                Self.bindText(stmt, 11, p.verificationStatusName)
                sqlite3_bind_int64(stmt, 12, p.updatedAtMs)
            }
        }
        for c in bundle.companies {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO companies
                (companyId, canonicalName, industry, businessModel, revenueSummary, valuationSummary,
                 mentionCount, lastMentionedAtMs, verificationStatusName, updatedAtMs)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, c.companyId)
                Self.bindText(stmt, 2, c.canonicalName)
                Self.bindText(stmt, 3, c.industry)
                Self.bindText(stmt, 4, c.businessModel)
                Self.bindText(stmt, 5, c.revenueSummary)
                Self.bindText(stmt, 6, c.valuationSummary)
                sqlite3_bind_int(stmt, 7, Int32(c.mentionCount))
                sqlite3_bind_int64(stmt, 8, c.lastMentionedAtMs)
                Self.bindText(stmt, 9, c.verificationStatusName)
                sqlite3_bind_int64(stmt, 10, c.updatedAtMs)
            }
        }
        for r in bundle.relationships {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO relationships
                (relationshipId, fromEntityTypeName, fromEntityId, fromEntityName, toEntityTypeName,
                 toEntityId, toEntityName, relationshipTypeName, description, confidence, updatedAtMs)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, r.relationshipId)
                Self.bindText(stmt, 2, r.fromEntityTypeName)
                Self.bindText(stmt, 3, r.fromEntityId)
                Self.bindText(stmt, 4, r.fromEntityName)
                Self.bindText(stmt, 5, r.toEntityTypeName)
                Self.bindText(stmt, 6, r.toEntityId)
                Self.bindText(stmt, 7, r.toEntityName)
                Self.bindText(stmt, 8, r.relationshipTypeName)
                Self.bindText(stmt, 9, r.description)
                sqlite3_bind_double(stmt, 10, Double(r.confidence))
                sqlite3_bind_int64(stmt, 11, r.updatedAtMs)
            }
        }
        if let brief = bundle.dailyBriefing, let data = try? JSONEncoder().encode(brief),
           let jsonStr = String(data: data, encoding: .utf8) {
            try runStatement(
                db,
                "INSERT OR REPLACE INTO daily_briefing_cache (id, payloadJson, generatedAtMs) VALUES ('latest', ?, ?);"
            ) { stmt in
                Self.bindText(stmt, 1, jsonStr)
                sqlite3_bind_int64(stmt, 2, brief.generatedAtMs)
            }
        }
        for t in bundle.speakerTurns {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO speaker_turns
                (turnId, sessionId, segmentId, speakerLabel, speakerDisplayName, speakerProfileId, text,
                 startTimeMs, endTimeMs, confidence, sequenceIndex, isUserCorrected)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, t.turnId)
                Self.bindText(stmt, 2, t.sessionId)
                Self.bindOptionalText(stmt, 3, t.segmentId)
                Self.bindText(stmt, 4, t.speakerLabel)
                Self.bindText(stmt, 5, t.speakerDisplayName)
                Self.bindOptionalText(stmt, 6, t.speakerProfileId)
                Self.bindText(stmt, 7, t.text)
                sqlite3_bind_int64(stmt, 8, t.startTimeMs)
                sqlite3_bind_int64(stmt, 9, t.endTimeMs)
                sqlite3_bind_double(stmt, 10, Double(t.confidence))
                sqlite3_bind_int(stmt, 11, Int32(t.sequenceIndex))
                sqlite3_bind_int(stmt, 12, t.isUserCorrected ? 1 : 0)
            }
        }
        for bm in bundle.bookmarks {
            try runStatement(
                db,
                """
                INSERT OR REPLACE INTO session_bookmarks
                (bookmarkId, sessionId, timestampMs, relativeMs, label, note, createdAtMs)
                VALUES (?, ?, ?, ?, ?, ?, ?);
                """
            ) { stmt in
                Self.bindText(stmt, 1, bm.bookmarkId)
                Self.bindText(stmt, 2, bm.sessionId)
                sqlite3_bind_int64(stmt, 3, bm.timestampMs)
                sqlite3_bind_int64(stmt, 4, bm.relativeMs)
                Self.bindText(stmt, 5, bm.label)
                Self.bindText(stmt, 6, bm.note)
                sqlite3_bind_int64(stmt, 7, bm.createdAtMs)
            }
        }
    }

    private func loadConversationSessions(_ db: OpaquePointer, limit: Int) throws -> [RemoteConversationSessionDto] {
        var list: [RemoteConversationSessionDto] = []
        try queryRows(
            db,
            """
            SELECT sessionId, captureModeName, title, category, participantsCsv, consentConfirmed,
                   preserveAudio, summaryId, diarizationStatusName, diarizationNote, createdAtMs, updatedAtMs,
                   captureDeviceName, sourceDeviceId, recordingStateName, transferStateName, processingStateName,
                   startTimestampMs, endTimestampMs, userContext
            FROM conversation_sessions ORDER BY updatedAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteConversationSessionDto(
                    sessionId: Self.colText(stmt, 0),
                    captureModeName: Self.colText(stmt, 1),
                    title: Self.colText(stmt, 2),
                    category: Self.colText(stmt, 3),
                    participantsCsv: Self.colText(stmt, 4),
                    consentConfirmed: sqlite3_column_int(stmt, 5) != 0,
                    preserveAudio: sqlite3_column_int(stmt, 6) != 0,
                    summaryId: Self.colOptionalText(stmt, 7),
                    diarizationStatusName: Self.colText(stmt, 8),
                    diarizationNote: Self.colText(stmt, 9),
                    createdAtMs: sqlite3_column_int64(stmt, 10),
                    updatedAtMs: sqlite3_column_int64(stmt, 11),
                    captureDeviceName: Self.colText(stmt, 12),
                    sourceDeviceId: Self.colText(stmt, 13),
                    recordingStateName: Self.colText(stmt, 14),
                    transferStateName: Self.colText(stmt, 15),
                    processingStateName: Self.colText(stmt, 16),
                    startTimestampMs: sqlite3_column_int64(stmt, 17),
                    endTimestampMs: Self.colOptionalInt64(stmt, 18),
                    userContext: Self.colText(stmt, 19)
                )
            )
        }
        return list
    }

    private func loadCommitments(_ db: OpaquePointer, limit: Int) throws -> [RemoteCommitmentDto] {
        var list: [RemoteCommitmentDto] = []
        try queryRows(
            db,
            """
            SELECT commitmentId, ownerRoleName, ownerName, recipientName, actionText, dueAtMs, dueLabel,
                   statusName, linkedTaskId, sessionId, sourceTranscriptId, confidence, verificationStatusName, createdAtMs, updatedAtMs
            FROM commitments ORDER BY CASE statusName WHEN 'OVERDUE' THEN 0 WHEN 'PENDING' THEN 1 ELSE 2 END, COALESCE(dueAtMs, 9223372036854775807) ASC, updatedAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteCommitmentDto(
                    commitmentId: Self.colText(stmt, 0),
                    ownerRoleName: Self.colText(stmt, 1),
                    ownerName: Self.colText(stmt, 2),
                    recipientName: Self.colOptionalText(stmt, 3),
                    actionText: Self.colText(stmt, 4),
                    dueAtMs: Self.colOptionalInt64(stmt, 5),
                    dueLabel: Self.colOptionalText(stmt, 6),
                    statusName: Self.colText(stmt, 7),
                    linkedTaskId: Self.colOptionalText(stmt, 8),
                    sessionId: Self.colText(stmt, 9),
                    sourceTranscriptId: Self.colText(stmt, 10),
                    confidence: Float(sqlite3_column_double(stmt, 11)),
                    verificationStatusName: Self.colText(stmt, 12),
                    createdAtMs: sqlite3_column_int64(stmt, 13),
                    updatedAtMs: sqlite3_column_int64(stmt, 14)
                )
            )
        }
        return list
    }

    private func loadDecisions(_ db: OpaquePointer, limit: Int) throws -> [RemoteDecisionDto] {
        var list: [RemoteDecisionDto] = []
        try queryRows(
            db,
            """
            SELECT decisionId, title, description, ownerName, participantsCsv, supportingContext, attributionTypeName,
                   statusName, sessionId, sourceTranscriptId, decidedAtMs, confidence, verificationStatusName, createdAtMs, updatedAtMs
            FROM decisions ORDER BY decidedAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteDecisionDto(
                    decisionId: Self.colText(stmt, 0),
                    title: Self.colText(stmt, 1),
                    description: Self.colText(stmt, 2),
                    ownerName: Self.colOptionalText(stmt, 3),
                    participantsCsv: Self.colText(stmt, 4),
                    supportingContext: Self.colText(stmt, 5),
                    attributionTypeName: Self.colText(stmt, 6),
                    statusName: Self.colText(stmt, 7),
                    sessionId: Self.colText(stmt, 8),
                    sourceTranscriptId: Self.colText(stmt, 9),
                    decidedAtMs: sqlite3_column_int64(stmt, 10),
                    confidence: Float(sqlite3_column_double(stmt, 11)),
                    verificationStatusName: Self.colText(stmt, 12),
                    createdAtMs: sqlite3_column_int64(stmt, 13),
                    updatedAtMs: sqlite3_column_int64(stmt, 14)
                )
            )
        }
        return list
    }

    private func loadOpportunities(_ db: OpaquePointer, limit: Int) throws -> [RemoteOpportunityDto] {
        var list: [RemoteOpportunityDto] = []
        try queryRows(
            db,
            """
            SELECT opportunityId, title, description, opportunityTypeName, relatedEntityName, potentialValueText,
                   nextStep, stageName, sessionId, sourceTranscriptId, confidence, verificationStatusName, createdAtMs, updatedAtMs
            FROM opportunities ORDER BY updatedAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteOpportunityDto(
                    opportunityId: Self.colText(stmt, 0),
                    title: Self.colText(stmt, 1),
                    description: Self.colText(stmt, 2),
                    opportunityTypeName: Self.colText(stmt, 3),
                    relatedEntityName: Self.colOptionalText(stmt, 4),
                    potentialValueText: Self.colOptionalText(stmt, 5),
                    nextStep: Self.colOptionalText(stmt, 6),
                    stageName: Self.colText(stmt, 7),
                    sessionId: Self.colText(stmt, 8),
                    sourceTranscriptId: Self.colText(stmt, 9),
                    confidence: Float(sqlite3_column_double(stmt, 10)),
                    verificationStatusName: Self.colText(stmt, 11),
                    createdAtMs: sqlite3_column_int64(stmt, 12),
                    updatedAtMs: sqlite3_column_int64(stmt, 13)
                )
            )
        }
        return list
    }

    private func loadRisks(_ db: OpaquePointer, limit: Int) throws -> [RemoteRiskDto] {
        var list: [RemoteRiskDto] = []
        try queryRows(
            db,
            """
            SELECT riskId, description, relatedEntityName, severityName, sessionId, sourceTranscriptId,
                   confidence, verificationStatusName, createdAtMs, updatedAtMs
            FROM risks ORDER BY updatedAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteRiskDto(
                    riskId: Self.colText(stmt, 0),
                    description: Self.colText(stmt, 1),
                    relatedEntityName: Self.colOptionalText(stmt, 2),
                    severityName: Self.colText(stmt, 3),
                    sessionId: Self.colText(stmt, 4),
                    sourceTranscriptId: Self.colText(stmt, 5),
                    confidence: Float(sqlite3_column_double(stmt, 6)),
                    verificationStatusName: Self.colText(stmt, 7),
                    createdAtMs: sqlite3_column_int64(stmt, 8),
                    updatedAtMs: sqlite3_column_int64(stmt, 9)
                )
            )
        }
        return list
    }

    private func loadFinancials(_ db: OpaquePointer, limit: Int) throws -> [RemoteFinancialDto] {
        var list: [RemoteFinancialDto] = []
        try queryRows(
            db,
            """
            SELECT financialId, metricTypeName, amountValue, currency, rawAmountText, periodLabel, relatedEntityName,
                   statementKindName, originalStatement, sessionId, sourceTranscriptId, confidence, verificationStatusName, createdAtMs, updatedAtMs
            FROM financial_records ORDER BY updatedAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteFinancialDto(
                    financialId: Self.colText(stmt, 0),
                    metricTypeName: Self.colText(stmt, 1),
                    amountValue: sqlite3_column_type(stmt, 2) == SQLITE_NULL ? nil : sqlite3_column_double(stmt, 2),
                    currency: Self.colText(stmt, 3),
                    rawAmountText: Self.colText(stmt, 4),
                    periodLabel: Self.colOptionalText(stmt, 5),
                    relatedEntityName: Self.colOptionalText(stmt, 6),
                    statementKindName: Self.colText(stmt, 7),
                    originalStatement: Self.colText(stmt, 8),
                    sessionId: Self.colText(stmt, 9),
                    sourceTranscriptId: Self.colText(stmt, 10),
                    confidence: Float(sqlite3_column_double(stmt, 11)),
                    verificationStatusName: Self.colText(stmt, 12),
                    createdAtMs: sqlite3_column_int64(stmt, 13),
                    updatedAtMs: sqlite3_column_int64(stmt, 14)
                )
            )
        }
        return list
    }

    private func loadOpenQuestions(_ db: OpaquePointer, limit: Int) throws -> [RemoteOpenQuestionDto] {
        var list: [RemoteOpenQuestionDto] = []
        try queryRows(
            db,
            """
            SELECT questionId, questionText, isAnswered, answerSummary, responsibleName, sessionId,
                   sourceTranscriptId, confidence, verificationStatusName, createdAtMs, updatedAtMs
            FROM open_questions ORDER BY isAnswered ASC, updatedAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteOpenQuestionDto(
                    questionId: Self.colText(stmt, 0),
                    questionText: Self.colText(stmt, 1),
                    isAnswered: sqlite3_column_int(stmt, 2) != 0,
                    answerSummary: Self.colOptionalText(stmt, 3),
                    responsibleName: Self.colOptionalText(stmt, 4),
                    sessionId: Self.colText(stmt, 5),
                    sourceTranscriptId: Self.colText(stmt, 6),
                    confidence: Float(sqlite3_column_double(stmt, 7)),
                    verificationStatusName: Self.colText(stmt, 8),
                    createdAtMs: sqlite3_column_int64(stmt, 9),
                    updatedAtMs: sqlite3_column_int64(stmt, 10)
                )
            )
        }
        return list
    }

    private func loadPeople(_ db: OpaquePointer, limit: Int) throws -> [RemotePersonDto] {
        var list: [RemotePersonDto] = []
        try queryRows(
            db,
            """
            SELECT personId, canonicalName, organization, designation, roleLabel, relationshipToPrincipal,
                   isPrincipal, hasEnrolledVoice, mentionCount, lastInteractionAtMs, verificationStatusName, updatedAtMs
            FROM people ORDER BY isPrincipal DESC, mentionCount DESC, lastInteractionAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemotePersonDto(
                    personId: Self.colText(stmt, 0),
                    canonicalName: Self.colText(stmt, 1),
                    organization: Self.colText(stmt, 2),
                    designation: Self.colText(stmt, 3),
                    roleLabel: Self.colText(stmt, 4),
                    relationshipToPrincipal: Self.colText(stmt, 5),
                    isPrincipal: sqlite3_column_int(stmt, 6) != 0,
                    hasEnrolledVoice: sqlite3_column_int(stmt, 7) != 0,
                    mentionCount: Int(sqlite3_column_int(stmt, 8)),
                    lastInteractionAtMs: sqlite3_column_int64(stmt, 9),
                    verificationStatusName: Self.colText(stmt, 10),
                    updatedAtMs: sqlite3_column_int64(stmt, 11)
                )
            )
        }
        return list
    }

    private func loadCompanies(_ db: OpaquePointer, limit: Int) throws -> [RemoteCompanyDto] {
        var list: [RemoteCompanyDto] = []
        try queryRows(
            db,
            """
            SELECT companyId, canonicalName, industry, businessModel, revenueSummary, valuationSummary,
                   mentionCount, lastMentionedAtMs, verificationStatusName, updatedAtMs
            FROM companies ORDER BY mentionCount DESC, lastMentionedAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteCompanyDto(
                    companyId: Self.colText(stmt, 0),
                    canonicalName: Self.colText(stmt, 1),
                    industry: Self.colText(stmt, 2),
                    businessModel: Self.colText(stmt, 3),
                    revenueSummary: Self.colText(stmt, 4),
                    valuationSummary: Self.colText(stmt, 5),
                    mentionCount: Int(sqlite3_column_int(stmt, 6)),
                    lastMentionedAtMs: sqlite3_column_int64(stmt, 7),
                    verificationStatusName: Self.colText(stmt, 8),
                    updatedAtMs: sqlite3_column_int64(stmt, 9)
                )
            )
        }
        return list
    }

    private func loadRelationships(_ db: OpaquePointer, limit: Int) throws -> [RemoteRelationshipDto] {
        var list: [RemoteRelationshipDto] = []
        try queryRows(
            db,
            """
            SELECT relationshipId, fromEntityTypeName, fromEntityId, fromEntityName, toEntityTypeName,
                   toEntityId, toEntityName, relationshipTypeName, description, confidence, updatedAtMs
            FROM relationships ORDER BY updatedAtMs DESC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteRelationshipDto(
                    relationshipId: Self.colText(stmt, 0),
                    fromEntityTypeName: Self.colText(stmt, 1),
                    fromEntityId: Self.colText(stmt, 2),
                    fromEntityName: Self.colText(stmt, 3),
                    toEntityTypeName: Self.colText(stmt, 4),
                    toEntityId: Self.colText(stmt, 5),
                    toEntityName: Self.colText(stmt, 6),
                    relationshipTypeName: Self.colText(stmt, 7),
                    description: Self.colText(stmt, 8),
                    confidence: Float(sqlite3_column_double(stmt, 9)),
                    updatedAtMs: sqlite3_column_int64(stmt, 10)
                )
            )
        }
        return list
    }

    private func loadDailyBriefing(_ db: OpaquePointer) throws -> RemoteDailyBriefingDto? {
        var rawJson: String?
        try queryRows(db, "SELECT payloadJson FROM daily_briefing_cache WHERE id = 'latest' LIMIT 1;") { _ in } onRow: { stmt in
            rawJson = Self.colText(stmt, 0)
        }
        guard let rawJson, let data = rawJson.data(using: .utf8) else { return nil }
        return try? JSONDecoder().decode(RemoteDailyBriefingDto.self, from: data)
    }

    private func loadSpeakerTurns(_ db: OpaquePointer, limit: Int) throws -> [RemoteSpeakerTurnDto] {
        var list: [RemoteSpeakerTurnDto] = []
        try queryRows(
            db,
            """
            SELECT turnId, sessionId, segmentId, speakerLabel, speakerDisplayName, speakerProfileId,
                   text, startTimeMs, endTimeMs, confidence, sequenceIndex, isUserCorrected
            FROM speaker_turns ORDER BY startTimeMs ASC, sequenceIndex ASC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteSpeakerTurnDto(
                    turnId: Self.colText(stmt, 0),
                    sessionId: Self.colText(stmt, 1),
                    segmentId: Self.colOptionalText(stmt, 2),
                    speakerLabel: Self.colText(stmt, 3),
                    speakerDisplayName: Self.colText(stmt, 4),
                    speakerProfileId: Self.colOptionalText(stmt, 5),
                    text: Self.colText(stmt, 6),
                    startTimeMs: sqlite3_column_int64(stmt, 7),
                    endTimeMs: sqlite3_column_int64(stmt, 8),
                    confidence: Float(sqlite3_column_double(stmt, 9)),
                    sequenceIndex: Int(sqlite3_column_int(stmt, 10)),
                    isUserCorrected: sqlite3_column_int(stmt, 11) != 0
                )
            )
        }
        return list
    }

    private func loadSessionBookmarks(_ db: OpaquePointer, limit: Int) throws -> [RemoteSessionBookmarkDto] {
        var list: [RemoteSessionBookmarkDto] = []
        try queryRows(
            db,
            """
            SELECT bookmarkId, sessionId, timestampMs, relativeMs, label, note, createdAtMs
            FROM session_bookmarks ORDER BY timestampMs ASC LIMIT ?;
            """
        ) { sqlite3_bind_int($0, 1, Int32(limit)) } onRow: { stmt in
            list.append(
                RemoteSessionBookmarkDto(
                    bookmarkId: Self.colText(stmt, 0),
                    sessionId: Self.colText(stmt, 1),
                    timestampMs: sqlite3_column_int64(stmt, 2),
                    relativeMs: sqlite3_column_int64(stmt, 3),
                    label: Self.colText(stmt, 4),
                    note: Self.colText(stmt, 5),
                    createdAtMs: sqlite3_column_int64(stmt, 6)
                )
            )
        }
        return list
    }

    public func transcriptSnippet(transcriptId: String, timestampMs: Int64? = nil, windowRadius: Int = 2) throws -> [RemoteTranscriptDto] {
        guard let db else { throw MirrorStoreError.sqlError("DB closed") }
        var anchorSessionId: String?
        var anchorStartMs: Int64 = timestampMs ?? 0
        try queryRows(db, "SELECT sessionId, startTimeMs FROM transcripts WHERE transcriptId = ? LIMIT 1;") {
            Self.bindText($0, 1, transcriptId)
        } onRow: { stmt in
            anchorSessionId = Self.colText(stmt, 0)
            if timestampMs == nil { anchorStartMs = sqlite3_column_int64(stmt, 1) }
        }
        guard let sessionId = anchorSessionId else { return [] }
        var allForSession: [RemoteTranscriptDto] = []
        try queryRows(
            db,
            """
            SELECT transcriptId, segmentId, sessionId, text, language, startTimeMs, endTimeMs,
                   confidence, speakerLabel, asrProvider, createdAtMs, memoryExtractionStatusName
            FROM transcripts WHERE sessionId = ? ORDER BY startTimeMs ASC;
            """
        ) {
            Self.bindText($0, 1, sessionId)
        } onRow: { stmt in
            allForSession.append(
                RemoteTranscriptDto(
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
            )
        }
        guard let idx = allForSession.firstIndex(where: { $0.transcriptId == transcriptId })
            ?? allForSession.firstIndex(where: { $0.startTimeMs >= anchorStartMs }) else {
            return Array(allForSession.prefix(max(1, windowRadius * 2 + 1)))
        }
        let lower = max(0, idx - windowRadius)
        let upper = min(allForSession.count, idx + windowRadius + 1)
        return Array(allForSession[lower..<upper])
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
