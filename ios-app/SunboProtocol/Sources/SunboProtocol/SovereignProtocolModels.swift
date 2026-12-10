import Foundation

public enum SovereignCaptureAction: String, Codable, Sendable {
    case start = "START"
    case pauseStandby = "PAUSE_STANDBY"
    case resumeStandby = "RESUME_STANDBY"
    case stop = "STOP"
}

public struct SovereignCaptureControlPayload: Codable, Sendable, Equatable {
    public let action: SovereignCaptureAction
    public init(action: SovereignCaptureAction) { self.action = action }
}

public enum SovereignPipelineAction: String, Codable, Sendable {
    case runPendingAsr = "RUN_PENDING_ASR"
    case retrySegmentAsr = "RETRY_SEGMENT_ASR"
    case retryAllFailedAsr = "RETRY_ALL_FAILED_ASR"
    case extractMemories = "EXTRACT_MEMORIES"
    case retryFailedExtraction = "RETRY_FAILED_EXTRACTION"
    case purgeExpiredAudio = "PURGE_EXPIRED_AUDIO"
    case deleteSegmentAudio = "DELETE_SEGMENT_AUDIO"
    case refreshLocalAi = "REFRESH_LOCAL_AI"
}

public struct SovereignPipelineTriggerPayload: Codable, Sendable, Equatable {
    public let action: SovereignPipelineAction
    public let segmentId: String?

    public init(action: SovereignPipelineAction, segmentId: String? = nil) {
        self.action = action
        self.segmentId = segmentId
    }
}

public struct SovereignLiveStatusPayload: Codable, Sendable, Equatable {
    public let captureStateName: String
    public let sessionId: String?
    public let sessionClipsCount: Int
    public let inputDeviceName: String
    public let vadBackendLabel: String
    public let interruptionReason: String?
    public let captureError: String?
    public let isTranscribing: Bool
    public let isExtracting: Bool
    public let activeSegmentSequence: Int64?
    public let queuedCount: Int
    public let lastProviderUsed: String?
    public let pipelineBackoffMessage: String?
    public let pipelineError: String?
    public let localAiStatusLabel: String
    public let localAiReady: Bool
    public let activeLlmModelName: String?
    public let asrBackendId: String
    public let asrScriptName: String
    public let asrLanguageName: String
    public let llmProviderName: String
    public let autoTranscribe: Bool
    public let autoExtractMemory: Bool
    public let audioRetentionPolicyName: String
    public let vadThreshold: Float
    public let silenceTimeoutMs: Int
    public let maxSegmentDurationMs: Int
    public let audioSourceName: String
    public let useStreamingAsr: Bool
    public let privacyKillSwitch: Bool
    public let batteryPct: Int
    public let isCharging: Bool
    public let thermalStatus: Int
    public let freeStorageBytes: Int64
    public let totalStorageBytes: Int64
    public let totalClipsCount: Int
    public let pendingAsrCount: Int
    public let failedAsrCount: Int
    public let activeAudioChunkCount: Int
    public let activeAudioBytes: Int64
    public let vaultRevision: Int64
    public let timestampMs: Int64

    public var isListening: Bool {
        ["LISTENING", "SPEECH_DETECTED", "TRAILING_SILENCE", "STARTING"].contains(captureStateName)
    }

    public var isStandby: Bool {
        captureStateName == "PAUSED_STANDBY"
    }

    public func isEquivalentIgnoringTimestamp(to other: SovereignLiveStatusPayload) -> Bool {
        captureStateName == other.captureStateName
            && sessionId == other.sessionId
            && sessionClipsCount == other.sessionClipsCount
            && inputDeviceName == other.inputDeviceName
            && vadBackendLabel == other.vadBackendLabel
            && interruptionReason == other.interruptionReason
            && captureError == other.captureError
            && isTranscribing == other.isTranscribing
            && isExtracting == other.isExtracting
            && activeSegmentSequence == other.activeSegmentSequence
            && queuedCount == other.queuedCount
            && lastProviderUsed == other.lastProviderUsed
            && pipelineBackoffMessage == other.pipelineBackoffMessage
            && pipelineError == other.pipelineError
            && localAiStatusLabel == other.localAiStatusLabel
            && localAiReady == other.localAiReady
            && activeLlmModelName == other.activeLlmModelName
            && asrBackendId == other.asrBackendId
            && asrScriptName == other.asrScriptName
            && asrLanguageName == other.asrLanguageName
            && llmProviderName == other.llmProviderName
            && autoTranscribe == other.autoTranscribe
            && autoExtractMemory == other.autoExtractMemory
            && audioRetentionPolicyName == other.audioRetentionPolicyName
            && vadThreshold == other.vadThreshold
            && silenceTimeoutMs == other.silenceTimeoutMs
            && maxSegmentDurationMs == other.maxSegmentDurationMs
            && audioSourceName == other.audioSourceName
            && useStreamingAsr == other.useStreamingAsr
            && privacyKillSwitch == other.privacyKillSwitch
            && batteryPct == other.batteryPct
            && isCharging == other.isCharging
            && thermalStatus == other.thermalStatus
            && freeStorageBytes == other.freeStorageBytes
            && totalStorageBytes == other.totalStorageBytes
            && totalClipsCount == other.totalClipsCount
            && pendingAsrCount == other.pendingAsrCount
            && failedAsrCount == other.failedAsrCount
            && activeAudioChunkCount == other.activeAudioChunkCount
            && activeAudioBytes == other.activeAudioBytes
            && vaultRevision == other.vaultRevision
    }
}

public struct SovereignLiveCaptionPayload: Codable, Sendable, Equatable {
    public let segmentSequence: Int64?
    public let text: String
    public let isFinal: Bool
    public let providerName: String?
    public let timestampMs: Int64

    public func isEquivalentContent(to other: SovereignLiveCaptionPayload) -> Bool {
        segmentSequence == other.segmentSequence
            && text == other.text
            && isFinal == other.isFinal
            && providerName == other.providerName
    }
}

public struct SovereignConfigUpdatePayload: Codable, Sendable, Equatable {
    public var vadThreshold: Float?
    public var silenceTimeoutMs: Int?
    public var maxSegmentDurationMs: Int?
    public var audioSourceName: String?
    public var useStreamingAsr: Bool?
    public var privacyKillSwitch: Bool?
    public var asrLanguageName: String?
    public var asrBackendId: String?
    public var asrScriptName: String?
    public var llmProviderName: String?
    public var autoTranscribe: Bool?
    public var autoExtractMemory: Bool?
    public var audioRetentionPolicyName: String?

    public init(
        vadThreshold: Float? = nil,
        silenceTimeoutMs: Int? = nil,
        maxSegmentDurationMs: Int? = nil,
        audioSourceName: String? = nil,
        useStreamingAsr: Bool? = nil,
        privacyKillSwitch: Bool? = nil,
        asrLanguageName: String? = nil,
        asrBackendId: String? = nil,
        asrScriptName: String? = nil,
        llmProviderName: String? = nil,
        autoTranscribe: Bool? = nil,
        autoExtractMemory: Bool? = nil,
        audioRetentionPolicyName: String? = nil
    ) {
        self.vadThreshold = vadThreshold
        self.silenceTimeoutMs = silenceTimeoutMs
        self.maxSegmentDurationMs = maxSegmentDurationMs
        self.audioSourceName = audioSourceName
        self.useStreamingAsr = useStreamingAsr
        self.privacyKillSwitch = privacyKillSwitch
        self.asrLanguageName = asrLanguageName
        self.asrBackendId = asrBackendId
        self.asrScriptName = asrScriptName
        self.llmProviderName = llmProviderName
        self.autoTranscribe = autoTranscribe
        self.autoExtractMemory = autoExtractMemory
        self.audioRetentionPolicyName = audioRetentionPolicyName
    }
}

public struct AskPriorTurnDto: Codable, Sendable, Equatable {
    public let question: String
    public let answer: String

    public init(question: String, answer: String) {
        self.question = question
        self.answer = answer
    }
}

public struct SovereignAskRequestPayload: Codable, Sendable, Equatable {
    public let queryId: String
    public let question: String
    public let priorTurns: [AskPriorTurnDto]

    public init(queryId: String, question: String, priorTurns: [AskPriorTurnDto] = []) {
        self.queryId = queryId
        self.question = question
        self.priorTurns = priorTurns
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.queryId = try c.decode(String.self, forKey: .queryId)
        self.question = try c.decode(String.self, forKey: .question)
        self.priorTurns = try c.decodeIfPresent([AskPriorTurnDto].self, forKey: .priorTurns) ?? []
    }
}

public struct SovereignAskCancelPayload: Codable, Sendable, Equatable {
    public let queryId: String
    public init(queryId: String) { self.queryId = queryId }
}

public struct SovereignCitedSourceDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { "\(sourceIndex)-\(transcriptId)-\(memoryId ?? "")" }
    public let sourceIndex: Int
    public let ownerType: String
    public let transcriptId: String
    public let memoryId: String?
    public let title: String
    public let snippet: String
    public let timestampMs: Int64
    public let certainty: String

    public init(
        sourceIndex: Int,
        ownerType: String,
        transcriptId: String,
        memoryId: String? = nil,
        title: String,
        snippet: String,
        timestampMs: Int64,
        certainty: String = "EXPLICIT"
    ) {
        self.sourceIndex = sourceIndex
        self.ownerType = ownerType
        self.transcriptId = transcriptId
        self.memoryId = memoryId
        self.title = title
        self.snippet = snippet
        self.timestampMs = timestampMs
        self.certainty = certainty
    }
}

public struct SovereignAskStreamEventPayload: Codable, Sendable, Equatable {
    public let queryId: String
    public let chunkSeq: Int
    public let deltaText: String
    public let isFinal: Bool
    public let fullAnswer: String?
    public let citedSources: [SovereignCitedSourceDto]
    public let followUpSuggestions: [String]
    public let providerUsed: String?
    public let grounded: Bool
    public let errorMessage: String?
    public let vaultRevision: Int64

    public init(
        queryId: String,
        chunkSeq: Int = 0,
        deltaText: String = "",
        isFinal: Bool = false,
        fullAnswer: String? = nil,
        citedSources: [SovereignCitedSourceDto] = [],
        followUpSuggestions: [String] = [],
        providerUsed: String? = nil,
        grounded: Bool = true,
        errorMessage: String? = nil,
        vaultRevision: Int64 = 0
    ) {
        self.queryId = queryId
        self.chunkSeq = chunkSeq
        self.deltaText = deltaText
        self.isFinal = isFinal
        self.fullAnswer = fullAnswer
        self.citedSources = citedSources
        self.followUpSuggestions = followUpSuggestions
        self.providerUsed = providerUsed
        self.grounded = grounded
        self.errorMessage = errorMessage
        self.vaultRevision = vaultRevision
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.queryId = try c.decode(String.self, forKey: .queryId)
        self.chunkSeq = try c.decodeIfPresent(Int.self, forKey: .chunkSeq) ?? 0
        self.deltaText = try c.decodeIfPresent(String.self, forKey: .deltaText) ?? ""
        self.isFinal = try c.decodeIfPresent(Bool.self, forKey: .isFinal) ?? false
        self.fullAnswer = try c.decodeIfPresent(String.self, forKey: .fullAnswer)
        self.citedSources = try c.decodeIfPresent([SovereignCitedSourceDto].self, forKey: .citedSources) ?? []
        self.followUpSuggestions = try c.decodeIfPresent([String].self, forKey: .followUpSuggestions) ?? []
        self.providerUsed = try c.decodeIfPresent(String.self, forKey: .providerUsed)
        self.grounded = try c.decodeIfPresent(Bool.self, forKey: .grounded) ?? true
        self.errorMessage = try c.decodeIfPresent(String.self, forKey: .errorMessage)
        self.vaultRevision = try c.decodeIfPresent(Int64.self, forKey: .vaultRevision) ?? 0
    }
}

public struct SovereignVaultRevisionPayload: Codable, Sendable, Equatable {
    public let latestRevision: Int64
    public let reason: String
    public let timestampMs: Int64
}

public enum SovereignMutationType: String, Codable, Sendable {
    case captureManualMemory = "CAPTURE_MANUAL_MEMORY"
    case togglePinMemory = "TOGGLE_PIN_MEMORY"
    case editMemory = "EDIT_MEMORY"
    case archiveMemory = "ARCHIVE_MEMORY"
    case restoreMemory = "RESTORE_MEMORY"
    case deleteMemoryPermanently = "DELETE_MEMORY_PERMANENTLY"
    case promoteMemoryToTask = "PROMOTE_MEMORY_TO_TASK"
    case createManualTask = "CREATE_MANUAL_TASK"
    case editTask = "EDIT_TASK"
    case updateTaskStatus = "UPDATE_TASK_STATUS"
    case updateTaskPriority = "UPDATE_TASK_PRIORITY"
    case deleteSummary = "DELETE_SUMMARY"
    case deleteAskHistoryItem = "DELETE_ASK_HISTORY_ITEM"
    case clearAskHistory = "CLEAR_ASK_HISTORY"
}

public struct SovereignVaultMutationPayload: Codable, Sendable, Equatable {
    public let mutationId: String
    public let type: SovereignMutationType
    public let memoryId: String?
    public let taskId: String?
    public let summaryId: String?
    public let queryId: String?
    public let title: String?
    public let content: String?
    public let categoryName: String?
    public let pinned: Bool?
    public let createTask: Bool?
    public let notes: String?
    public let dueLabel: String?
    public let priority: Int?
    public let taskStatusName: String?
    public let clientTimestampMs: Int64

    public init(
        mutationId: String = UUID().uuidString.lowercased(),
        type: SovereignMutationType,
        memoryId: String? = nil,
        taskId: String? = nil,
        summaryId: String? = nil,
        queryId: String? = nil,
        title: String? = nil,
        content: String? = nil,
        categoryName: String? = nil,
        pinned: Bool? = nil,
        createTask: Bool? = nil,
        notes: String? = nil,
        dueLabel: String? = nil,
        priority: Int? = nil,
        taskStatusName: String? = nil,
        clientTimestampMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) {
        self.mutationId = mutationId
        self.type = type
        self.memoryId = memoryId
        self.taskId = taskId
        self.summaryId = summaryId
        self.queryId = queryId
        self.title = title
        self.content = content
        self.categoryName = categoryName
        self.pinned = pinned
        self.createTask = createTask
        self.notes = notes
        self.dueLabel = dueLabel
        self.priority = priority
        self.taskStatusName = taskStatusName
        self.clientTimestampMs = clientTimestampMs
    }
}

public struct SovereignMutationAckData: Codable, Sendable, Equatable {
    public let mutationId: String
    public let vaultRevision: Int64
    public let message: String
}

public enum SovereignReportType: String, Codable, Sendable {
    case dailyDigest = "DAILY_DIGEST"
    case weeklyDigest = "WEEKLY_DIGEST"
    case conversationDigest = "CONVERSATION_DIGEST"
    case meetingDigest = "MEETING_DIGEST"
    case productivityBrief = "PRODUCTIVITY_BRIEF"
}

public struct SovereignReportRequestPayload: Codable, Sendable, Equatable {
    public let reportType: SovereignReportType
    public init(reportType: SovereignReportType) { self.reportType = reportType }
}

public struct SovereignReportResponsePayload: Codable, Sendable, Equatable {
    public let reportType: SovereignReportType
    public let briefText: String?
    public let summaryId: String?
    public let vaultRevision: Int64
}

public struct SovereignSyncDeltaRequestPayload: Codable, Sendable, Equatable {
    public let sinceRevision: Int64
    public let sinceTimestampMs: Int64
    public let preferL2cap: Bool

    public init(sinceRevision: Int64 = 0, sinceTimestampMs: Int64 = 0, preferL2cap: Bool = true) {
        self.sinceRevision = sinceRevision
        self.sinceTimestampMs = sinceTimestampMs
        self.preferL2cap = preferL2cap
    }
}

public struct SovereignSyncDeltaResponsePayload: Codable, Sendable, Equatable {
    public let latestRevision: Int64
    public let transportMode: SyncTransportMode
    public let l2capPsm: Int?
    public let inlineGzipBase64: String?
    public let totalItemCount: Int
    public let message: String
}

public struct SovereignFetchAudioRequestPayload: Codable, Sendable, Equatable {
    public let segmentId: String
    public let preferL2cap: Bool

    public init(segmentId: String, preferL2cap: Bool = true) {
        self.segmentId = segmentId
        self.preferL2cap = preferL2cap
    }
}

public struct SovereignFetchAudioResponsePayload: Codable, Sendable, Equatable {
    public let segmentId: String
    public let transportMode: SyncTransportMode
    public let l2capPsm: Int?
    public let wavSizeBytes: Int64
    public let sha256Checksum: String
    public let message: String
}

// MARK: - Mirror Delta DTOs

public struct RemoteSessionDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { sessionId }
    public let sessionId: String
    public let deviceId: String
    public let firstSegmentAtMs: Int64
    public let lastSegmentAtMs: Int64
    public let segmentCount: Int

    public init(sessionId: String, deviceId: String, firstSegmentAtMs: Int64, lastSegmentAtMs: Int64, segmentCount: Int) {
        self.sessionId = sessionId
        self.deviceId = deviceId
        self.firstSegmentAtMs = firstSegmentAtMs
        self.lastSegmentAtMs = lastSegmentAtMs
        self.segmentCount = segmentCount
    }
}

public struct RemoteSegmentDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { segmentId }
    public let segmentId: String
    public let sessionId: String
    public let sequenceNumber: Int64
    public let startTimestampMs: Int64
    public let endTimestampMs: Int64
    public let durationMs: Int64
    public let wavSizeBytes: Int64
    public let checksum: String
    public let syncedAtMs: Int64
    public let asrStatusName: String
    public let asrError: String?
    public let audioDeleted: Bool
    public let audioDeletedAtMs: Int64?

    public init(
        segmentId: String,
        sessionId: String,
        sequenceNumber: Int64,
        startTimestampMs: Int64,
        endTimestampMs: Int64,
        durationMs: Int64,
        wavSizeBytes: Int64,
        checksum: String,
        syncedAtMs: Int64,
        asrStatusName: String,
        asrError: String? = nil,
        audioDeleted: Bool = false,
        audioDeletedAtMs: Int64? = nil
    ) {
        self.segmentId = segmentId
        self.sessionId = sessionId
        self.sequenceNumber = sequenceNumber
        self.startTimestampMs = startTimestampMs
        self.endTimestampMs = endTimestampMs
        self.durationMs = durationMs
        self.wavSizeBytes = wavSizeBytes
        self.checksum = checksum
        self.syncedAtMs = syncedAtMs
        self.asrStatusName = asrStatusName
        self.asrError = asrError
        self.audioDeleted = audioDeleted
        self.audioDeletedAtMs = audioDeletedAtMs
    }
}

public struct RemoteTranscriptDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { transcriptId }
    public let transcriptId: String
    public let segmentId: String
    public let sessionId: String
    public let text: String
    public let language: String
    public let startTimeMs: Int64
    public let endTimeMs: Int64
    public let confidence: Float
    public let speakerLabel: String?
    public let asrProvider: String
    public let createdAtMs: Int64
    public let memoryExtractionStatusName: String

    public init(
        transcriptId: String,
        segmentId: String,
        sessionId: String,
        text: String,
        language: String,
        startTimeMs: Int64,
        endTimeMs: Int64,
        confidence: Float,
        speakerLabel: String? = nil,
        asrProvider: String,
        createdAtMs: Int64,
        memoryExtractionStatusName: String
    ) {
        self.transcriptId = transcriptId
        self.segmentId = segmentId
        self.sessionId = sessionId
        self.text = text
        self.language = language
        self.startTimeMs = startTimeMs
        self.endTimeMs = endTimeMs
        self.confidence = confidence
        self.speakerLabel = speakerLabel
        self.asrProvider = asrProvider
        self.createdAtMs = createdAtMs
        self.memoryExtractionStatusName = memoryExtractionStatusName
    }
}

public struct RemoteMemoryDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { memoryId }
    public let memoryId: String
    public let categoryName: String
    public let title: String
    public let content: String
    public let sourceTranscriptId: String
    public let sourceSegmentId: String
    public let sessionId: String
    public let sourceTimestampMs: Int64
    public let confidence: Float
    public let certaintyLevelName: String
    public let entitiesCsv: String
    public let extractedAtMs: Int64
    public let isArchived: Bool
    public let isPinned: Bool
    public let updatedAtMs: Int64

    public init(
        memoryId: String,
        categoryName: String,
        title: String,
        content: String,
        sourceTranscriptId: String,
        sourceSegmentId: String,
        sessionId: String,
        sourceTimestampMs: Int64,
        confidence: Float,
        certaintyLevelName: String,
        entitiesCsv: String = "",
        extractedAtMs: Int64,
        isArchived: Bool = false,
        isPinned: Bool = false,
        updatedAtMs: Int64 = 0
    ) {
        self.memoryId = memoryId
        self.categoryName = categoryName
        self.title = title
        self.content = content
        self.sourceTranscriptId = sourceTranscriptId
        self.sourceSegmentId = sourceSegmentId
        self.sessionId = sessionId
        self.sourceTimestampMs = sourceTimestampMs
        self.confidence = confidence
        self.certaintyLevelName = certaintyLevelName
        self.entitiesCsv = entitiesCsv
        self.extractedAtMs = extractedAtMs
        self.isArchived = isArchived
        self.isPinned = isPinned
        self.updatedAtMs = updatedAtMs
    }
}

public struct RemoteEntityDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { entityId }
    public let entityId: String
    public let name: String
    public let normalizedName: String
    public let entityTypeName: String
    public let mentionCount: Int
    public let lastMentionedMs: Int64

    public init(entityId: String, name: String, normalizedName: String, entityTypeName: String, mentionCount: Int, lastMentionedMs: Int64) {
        self.entityId = entityId
        self.name = name
        self.normalizedName = normalizedName
        self.entityTypeName = entityTypeName
        self.mentionCount = mentionCount
        self.lastMentionedMs = lastMentionedMs
    }
}

public struct RemoteCrossRefDto: Codable, Sendable, Equatable {
    public let memoryId: String
    public let entityId: String

    public init(memoryId: String, entityId: String) {
        self.memoryId = memoryId
        self.entityId = entityId
    }
}

public struct RemoteTaskDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { taskId }
    public let taskId: String
    public let memoryId: String?
    public let sourceTranscriptId: String
    public let title: String
    public let notes: String
    public let dueAtMs: Int64?
    public let dueLabel: String?
    public let statusName: String
    public let createdAtMs: Int64
    public let priority: Int

    public init(
        taskId: String,
        memoryId: String? = nil,
        sourceTranscriptId: String,
        title: String,
        notes: String,
        dueAtMs: Int64? = nil,
        dueLabel: String? = nil,
        statusName: String,
        createdAtMs: Int64,
        priority: Int = 1
    ) {
        self.taskId = taskId
        self.memoryId = memoryId
        self.sourceTranscriptId = sourceTranscriptId
        self.title = title
        self.notes = notes
        self.dueAtMs = dueAtMs
        self.dueLabel = dueLabel
        self.statusName = statusName
        self.createdAtMs = createdAtMs
        self.priority = priority
    }
}

public struct RemoteSummaryDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { summaryId }
    public let summaryId: String
    public let summaryTypeName: String
    public let title: String
    public let periodStartMs: Int64
    public let periodEndMs: Int64
    public let sessionId: String?
    public let markdownBody: String
    public let keyDecisionsJson: String
    public let pendingTasksJson: String
    public let followUpsJson: String
    public let sourceTranscriptIdsJson: String
    public let createdAtMs: Int64

    public init(
        summaryId: String,
        summaryTypeName: String,
        title: String,
        periodStartMs: Int64,
        periodEndMs: Int64,
        sessionId: String? = nil,
        markdownBody: String,
        keyDecisionsJson: String = "[]",
        pendingTasksJson: String = "[]",
        followUpsJson: String = "[]",
        sourceTranscriptIdsJson: String = "[]",
        createdAtMs: Int64
    ) {
        self.summaryId = summaryId
        self.summaryTypeName = summaryTypeName
        self.title = title
        self.periodStartMs = periodStartMs
        self.periodEndMs = periodEndMs
        self.sessionId = sessionId
        self.markdownBody = markdownBody
        self.keyDecisionsJson = keyDecisionsJson
        self.pendingTasksJson = pendingTasksJson
        self.followUpsJson = followUpsJson
        self.sourceTranscriptIdsJson = sourceTranscriptIdsJson
        self.createdAtMs = createdAtMs
    }
}

public struct RemoteAskAuditDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { queryId }
    public let queryId: String
    public let question: String
    public let answer: String
    public let citedTranscriptIdsJson: String
    public let citedMemoryIdsJson: String
    public let providerUsed: String
    public let createdAtMs: Int64

    public init(
        queryId: String,
        question: String,
        answer: String,
        citedTranscriptIdsJson: String,
        citedMemoryIdsJson: String,
        providerUsed: String,
        createdAtMs: Int64
    ) {
        self.queryId = queryId
        self.question = question
        self.answer = answer
        self.citedTranscriptIdsJson = citedTranscriptIdsJson
        self.citedMemoryIdsJson = citedMemoryIdsJson
        self.providerUsed = providerUsed
        self.createdAtMs = createdAtMs
    }
}

public struct RemoteTombstoneDto: Codable, Sendable, Equatable {
    public let entityType: String
    public let entityId: String
    public let revision: Int64
    public let deletedAtMs: Int64

    public init(entityType: String, entityId: String, revision: Int64, deletedAtMs: Int64) {
        self.entityType = entityType
        self.entityId = entityId
        self.revision = revision
        self.deletedAtMs = deletedAtMs
    }
}

public struct SovereignSyncDeltaBundle: Codable, Sendable, Equatable {
    public let latestRevision: Int64
    public let fullSnapshot: Bool
    public let serverTimeMs: Int64
    public let sessions: [RemoteSessionDto]
    public let segments: [RemoteSegmentDto]
    public let transcripts: [RemoteTranscriptDto]
    public let memories: [RemoteMemoryDto]
    public let entities: [RemoteEntityDto]
    public let crossRefs: [RemoteCrossRefDto]
    public let tasks: [RemoteTaskDto]
    public let summaries: [RemoteSummaryDto]
    public let askHistory: [RemoteAskAuditDto]
    public let tombstones: [RemoteTombstoneDto]

    public init(
        latestRevision: Int64,
        fullSnapshot: Bool = false,
        serverTimeMs: Int64 = 0,
        sessions: [RemoteSessionDto] = [],
        segments: [RemoteSegmentDto] = [],
        transcripts: [RemoteTranscriptDto] = [],
        memories: [RemoteMemoryDto] = [],
        entities: [RemoteEntityDto] = [],
        crossRefs: [RemoteCrossRefDto] = [],
        tasks: [RemoteTaskDto] = [],
        summaries: [RemoteSummaryDto] = [],
        askHistory: [RemoteAskAuditDto] = [],
        tombstones: [RemoteTombstoneDto] = []
    ) {
        self.latestRevision = latestRevision
        self.fullSnapshot = fullSnapshot
        self.serverTimeMs = serverTimeMs
        self.sessions = sessions
        self.segments = segments
        self.transcripts = transcripts
        self.memories = memories
        self.entities = entities
        self.crossRefs = crossRefs
        self.tasks = tasks
        self.summaries = summaries
        self.askHistory = askHistory
        self.tombstones = tombstones
    }
}

public struct MirroredSegmentWithTranscript: Sendable, Equatable, Identifiable {
    public var id: String { segment.segmentId }
    public let segment: RemoteSegmentDto
    public let transcript: RemoteTranscriptDto?

    public init(segment: RemoteSegmentDto, transcript: RemoteTranscriptDto?) {
        self.segment = segment
        self.transcript = transcript
    }
}

public enum SovereignModelAction: String, Codable, Sendable {
    case loadModel = "LOAD_MODEL"
    case unloadModel = "UNLOAD_MODEL"
    case unloadAllTransient = "UNLOAD_ALL_TRANSIENT"
    case downloadModel = "DOWNLOAD_MODEL"
    case downloadAllMissing = "DOWNLOAD_ALL_MISSING"
    case downloadRecommendedPack = "DOWNLOAD_RECOMMENDED_PACK"
    case cancelDownload = "CANCEL_DOWNLOAD"
    case deleteModel = "DELETE_MODEL"
    case setPreferredLlm = "SET_PREFERRED_LLM"
    case setEmbeddingBackend = "SET_EMBEDDING_BACKEND"
    case setDeviceTierOverride = "SET_DEVICE_TIER_OVERRIDE"
    case setHfToken = "SET_HF_TOKEN"
}

public struct SovereignModelActionRequestPayload: Codable, Sendable, Equatable {
    public let action: SovereignModelAction
    public let modelId: String?
    public let categoryName: String?
    public let value: String?

    public init(
        action: SovereignModelAction,
        modelId: String? = nil,
        categoryName: String? = nil,
        value: String? = nil
    ) {
        self.action = action
        self.modelId = modelId
        self.categoryName = categoryName
        self.value = value
    }
}

public struct RemoteModelItemDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { modelId }
    public let modelId: String
    public let categoryName: String
    public let displayName: String
    public let recommendedTier: String
    public let isPresent: Bool
    public let isLoaded: Bool
    public let sizeBytes: Int64
    public let approxDownloadMb: Int
    public let requiresHfToken: Bool
    public let isVirtualSharedLlm: Bool
    public let downloadState: String
    public let downloadProgress: Float
    public let bytesDownloaded: Int64
    public let totalBytes: Int64
    public let errorMessage: String?

    public init(
        modelId: String,
        categoryName: String,
        displayName: String,
        recommendedTier: String,
        isPresent: Bool,
        isLoaded: Bool,
        sizeBytes: Int64,
        approxDownloadMb: Int,
        requiresHfToken: Bool = false,
        isVirtualSharedLlm: Bool = false,
        downloadState: String = "IDLE",
        downloadProgress: Float = 0,
        bytesDownloaded: Int64 = 0,
        totalBytes: Int64 = 0,
        errorMessage: String? = nil
    ) {
        self.modelId = modelId
        self.categoryName = categoryName
        self.displayName = displayName
        self.recommendedTier = recommendedTier
        self.isPresent = isPresent
        self.isLoaded = isLoaded
        self.sizeBytes = sizeBytes
        self.approxDownloadMb = approxDownloadMb
        self.requiresHfToken = requiresHfToken
        self.isVirtualSharedLlm = isVirtualSharedLlm
        self.downloadState = downloadState
        self.downloadProgress = downloadProgress
        self.bytesDownloaded = bytesDownloaded
        self.totalBytes = totalBytes
        self.errorMessage = errorMessage
    }
}

public struct SovereignModelsStatePayload: Codable, Sendable, Equatable {
    public let activeProfileLabel: String
    public let tierOverrideName: String
    public let detectedRamGb: Float
    public let totalPssMb: Int
    public let hardPssLimitMb: Int
    public let freeStorageBytes: Int64
    public let preferredLlmModelId: String
    public let activeAsrBackendId: String
    public let activeEmbeddingBackendId: String
    public let hasHfToken: Bool
    public let activeDownloadCount: Int
    public let models: [RemoteModelItemDto]
    public let timestampMs: Int64

    public init(
        activeProfileLabel: String,
        tierOverrideName: String,
        detectedRamGb: Float,
        totalPssMb: Int,
        hardPssLimitMb: Int,
        freeStorageBytes: Int64,
        preferredLlmModelId: String,
        activeAsrBackendId: String,
        activeEmbeddingBackendId: String,
        hasHfToken: Bool = false,
        activeDownloadCount: Int = 0,
        models: [RemoteModelItemDto] = [],
        timestampMs: Int64 = 0
    ) {
        self.activeProfileLabel = activeProfileLabel
        self.tierOverrideName = tierOverrideName
        self.detectedRamGb = detectedRamGb
        self.totalPssMb = totalPssMb
        self.hardPssLimitMb = hardPssLimitMb
        self.freeStorageBytes = freeStorageBytes
        self.preferredLlmModelId = preferredLlmModelId
        self.activeAsrBackendId = activeAsrBackendId
        self.activeEmbeddingBackendId = activeEmbeddingBackendId
        self.hasHfToken = hasHfToken
        self.activeDownloadCount = activeDownloadCount
        self.models = models
        self.timestampMs = timestampMs
    }
}
