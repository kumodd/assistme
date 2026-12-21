import Foundation

public enum CaptureDeviceType: String, Codable, Sendable, Equatable {
    case android = "ANDROID"
    case iphone = "IPHONE"
    case macos = "MACOS"
}

public enum UnifiedRecordingMode: String, Codable, Sendable, CaseIterable, Equatable {
    case ambient = "AMBIENT"
    case meeting = "MEETING"
    case voiceJournal = "VOICE_JOURNAL"
    case quickCapture = "QUICK_CAPTURE"

    public var displayName: String {
        switch self {
        case .ambient: return "Ambient"
        case .meeting: return "Meeting"
        case .voiceJournal: return "Voice Journal"
        case .quickCapture: return "Quick Capture"
        }
    }

    public var requiredDevice: CaptureDeviceType {
        switch self {
        case .ambient, .meeting: return .android
        case .voiceJournal, .quickCapture: return .iphone
        }
    }

    public static func fromWire(_ raw: String?) -> UnifiedRecordingMode? {
        guard let clean = raw?.trimmingCharacters(in: .whitespacesAndNewlines).uppercased(), !clean.isEmpty else {
            return nil
        }
        return UnifiedRecordingMode(rawValue: clean)
    }
}

public enum UnifiedSessionState: String, Codable, Sendable, Equatable {
    case idle = "IDLE"
    case requested = "REQUESTED"
    case waitingForUserAction = "WAITING_FOR_USER_ACTION"
    case starting = "STARTING"
    case recording = "RECORDING"
    case paused = "PAUSED"
    case stopping = "STOPPING"
    case finalizing = "FINALIZING"
    case savedLocally = "SAVED_LOCALLY"
    case transferring = "TRANSFERRING"
    case transferred = "TRANSFERRED"
    case processing = "PROCESSING"
    case completed = "COMPLETED"
    case failed = "FAILED"

    public var isTerminalRecordingState: Bool {
        switch self {
        case .savedLocally, .transferring, .transferred, .processing, .completed, .failed:
            return true
        default:
            return false
        }
    }

    public func canResumeRecording() -> Bool { self == .paused }
}

public enum AudioTransferState: String, Codable, Sendable, Equatable {
    case notApplicable = "NOT_APPLICABLE"
    case queued = "QUEUED"
    case transferring = "TRANSFERRING"
    case pausedRetry = "PAUSED_RETRY"
    case transferred = "TRANSFERRED"
    case failed = "FAILED"
}

public enum AudioProcessingState: String, Codable, Sendable, Equatable {
    case none = "NONE"
    case pendingAsr = "PENDING_ASR"
    case processing = "PROCESSING"
    case completed = "COMPLETED"
    case failed = "FAILED"
}

public enum CaptureModePolicy {
    public static func isDeviceAllowedForNewSession(mode: UnifiedRecordingMode, device: CaptureDeviceType) -> Bool {
        mode.requiredDevice == device
    }

    public static func canAndroidCapture(modeName: String?) -> Bool {
        UnifiedRecordingMode.fromWire(modeName)?.requiredDevice == .android
    }

    public static func canIphoneCapture(modeName: String?) -> Bool {
        UnifiedRecordingMode.fromWire(modeName)?.requiredDevice == .iphone
    }

    public static func canMacosCapture(modeName: String?) -> Bool {
        UnifiedRecordingMode.fromWire(modeName) == .meeting
    }

    public static func canCompanionPushAudio(
        modeName: String?,
        captureDeviceName: String? = nil,
        sourceDeviceId: String? = nil
    ) -> Bool {
        if canIphoneCapture(modeName: modeName) { return true }
        guard UnifiedRecordingMode.fromWire(modeName) == .meeting else { return false }
        let isMacDevice = captureDeviceName?.caseInsensitiveCompare(CaptureDeviceType.macos.rawValue) == .orderedSame
        let isMacSource = sourceDeviceId?.lowercased().hasPrefix("mac_") == true
        return isMacDevice || isMacSource
    }
}

public enum SovereignCaptureAction: String, Codable, Sendable {
    case start = "START"
    case pauseStandby = "PAUSE_STANDBY"
    case resumeStandby = "RESUME_STANDBY"
    case stop = "STOP"
    case switchMode = "SWITCH_MODE"
}

public struct SovereignCaptureControlPayload: Codable, Sendable, Equatable {
    public let action: SovereignCaptureAction
    public let captureModeName: String?
    public let meetingTitle: String?
    public let meetingCategory: String?
    public let participantsCsv: String?
    public let sessionIdHint: String?
    public let protocolVersion: Int

    public init(
        action: SovereignCaptureAction,
        captureModeName: String? = nil,
        meetingTitle: String? = nil,
        meetingCategory: String? = nil,
        participantsCsv: String? = nil,
        sessionIdHint: String? = nil,
        protocolVersion: Int = 2
    ) {
        self.action = action
        self.captureModeName = captureModeName
        self.meetingTitle = meetingTitle
        self.meetingCategory = meetingCategory
        self.participantsCsv = participantsCsv
        self.sessionIdHint = sessionIdHint
        self.protocolVersion = protocolVersion
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.action = try c.decode(SovereignCaptureAction.self, forKey: .action)
        self.captureModeName = try c.decodeIfPresent(String.self, forKey: .captureModeName)
        self.meetingTitle = try c.decodeIfPresent(String.self, forKey: .meetingTitle)
        self.meetingCategory = try c.decodeIfPresent(String.self, forKey: .meetingCategory)
        self.participantsCsv = try c.decodeIfPresent(String.self, forKey: .participantsCsv)
        self.sessionIdHint = try c.decodeIfPresent(String.self, forKey: .sessionIdHint)
        self.protocolVersion = try c.decodeIfPresent(Int.self, forKey: .protocolVersion) ?? 1
    }
}

public struct SovereignSwitchCaptureModePayload: Codable, Sendable, Equatable {
    public let targetModeName: String
    public let newSessionId: String?
    public let meetingTitle: String?
    public let meetingCategory: String?
    public let participantsCsv: String?
    public let protocolVersion: Int

    public init(
        targetModeName: String,
        newSessionId: String? = nil,
        meetingTitle: String? = nil,
        meetingCategory: String? = nil,
        participantsCsv: String? = nil,
        protocolVersion: Int = 2
    ) {
        self.targetModeName = targetModeName
        self.newSessionId = newSessionId
        self.meetingTitle = meetingTitle
        self.meetingCategory = meetingCategory
        self.participantsCsv = participantsCsv
        self.protocolVersion = protocolVersion
    }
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

public struct RemotePipelineQueueItemDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { sessionId }
    public let sessionId: String
    public let sessionTitle: String
    public let stageName: String
    public let queuePosition: Int
    public let estimatedSecondsRemaining: Int
    public let progressFraction: Float

    public init(
        sessionId: String,
        sessionTitle: String = "",
        stageName: String = "CAPTURED",
        queuePosition: Int = 1,
        estimatedSecondsRemaining: Int = 0,
        progressFraction: Float = 0
    ) {
        self.sessionId = sessionId
        self.sessionTitle = sessionTitle
        self.stageName = stageName
        self.queuePosition = queuePosition
        self.estimatedSecondsRemaining = estimatedSecondsRemaining
        self.progressFraction = progressFraction
    }
}

public struct RemoteSpeakerTurnDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { turnId }
    public let turnId: String
    public let sessionId: String
    public let segmentId: String?
    public let speakerLabel: String
    public let speakerDisplayName: String
    public let speakerProfileId: String?
    public let text: String
    public let startTimeMs: Int64
    public let endTimeMs: Int64
    public let confidence: Float
    public let sequenceIndex: Int
    public let isUserCorrected: Bool

    public init(
        turnId: String,
        sessionId: String,
        segmentId: String? = nil,
        speakerLabel: String,
        speakerDisplayName: String = "",
        speakerProfileId: String? = nil,
        text: String = "",
        startTimeMs: Int64 = 0,
        endTimeMs: Int64 = 0,
        confidence: Float = 0.8,
        sequenceIndex: Int = 0,
        isUserCorrected: Bool = false
    ) {
        self.turnId = turnId
        self.sessionId = sessionId
        self.segmentId = segmentId
        self.speakerLabel = speakerLabel
        self.speakerDisplayName = speakerDisplayName
        self.speakerProfileId = speakerProfileId
        self.text = text
        self.startTimeMs = startTimeMs
        self.endTimeMs = endTimeMs
        self.confidence = confidence
        self.sequenceIndex = sequenceIndex
        self.isUserCorrected = isUserCorrected
    }
}

public struct RemoteSessionBookmarkDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { bookmarkId }
    public let bookmarkId: String
    public let sessionId: String
    public let timestampMs: Int64
    public let relativeMs: Int64
    public let label: String
    public let note: String
    public let createdAtMs: Int64

    public init(
        bookmarkId: String,
        sessionId: String,
        timestampMs: Int64 = 0,
        relativeMs: Int64 = 0,
        label: String = "Highlight",
        note: String = "",
        createdAtMs: Int64 = 0
    ) {
        self.bookmarkId = bookmarkId
        self.sessionId = sessionId
        self.timestampMs = timestampMs
        self.relativeMs = relativeMs
        self.label = label
        self.note = note
        self.createdAtMs = createdAtMs
    }
}

public enum SovereignSyncTier: String, Codable, Sendable, Equatable {
    case full = "FULL"
    case tier1Exec = "TIER1_EXEC"
    case tier2Transcripts = "TIER2_TRANSCRIPTS"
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
    public let activeCaptureModeName: String?
    public let activeCaptureTitle: String?
    public let activeRecordingStateName: String?
    public let waitingForUserActionReason: String?
    public let waitingForUserActionModeName: String?
    public let waitingForUserActionTitle: String?
    public let activeSessionStartedAtMs: Int64?
    public let micPermissionGranted: Bool
    public let standbyReadyAfterStop: Bool
    public let lastFinalizedSessionId: String?
    public let importedIphonePendingCount: Int
    public let pipelineStageName: String?
    public let estimatedQueueSecondsRemaining: Int
    public let thermalPaused: Bool
    public let activeSessionBookmarkCount: Int
    public let pipelineQueueItems: [RemotePipelineQueueItemDto]
    public let textModelLoaded: Bool
    public let loadedTextModelId: String?
    public let asrModelLoaded: Bool
    public let embeddingModelLoaded: Bool
    public let vaultTabEnabled: Bool

    public init(
        captureStateName: String,
        sessionId: String? = nil,
        sessionClipsCount: Int = 0,
        inputDeviceName: String = "Built-in Mic",
        vadBackendLabel: String = "Silero ONNX",
        interruptionReason: String? = nil,
        captureError: String? = nil,
        isTranscribing: Bool = false,
        isExtracting: Bool = false,
        activeSegmentSequence: Int64? = nil,
        queuedCount: Int = 0,
        lastProviderUsed: String? = nil,
        pipelineBackoffMessage: String? = nil,
        pipelineError: String? = nil,
        localAiStatusLabel: String = "Initializing Local AI",
        localAiReady: Bool = false,
        activeLlmModelName: String? = nil,
        asrBackendId: String = "maya_transcribe",
        asrScriptName: String = "CANONICAL",
        asrLanguageName: String = "HINGLISH",
        llmProviderName: String = "LOCAL_LITERT_LM",
        autoTranscribe: Bool = true,
        autoExtractMemory: Bool = true,
        audioRetentionPolicyName: String = "DAYS_3",
        vadThreshold: Float = 0.50,
        silenceTimeoutMs: Int = 1_600,
        maxSegmentDurationMs: Int = 45_000,
        audioSourceName: String = "VOICE_RECOGNITION",
        useStreamingAsr: Bool = true,
        privacyKillSwitch: Bool = false,
        batteryPct: Int = -1,
        isCharging: Bool = false,
        thermalStatus: Int = 0,
        freeStorageBytes: Int64 = 0,
        totalStorageBytes: Int64 = 0,
        totalClipsCount: Int = 0,
        pendingAsrCount: Int = 0,
        failedAsrCount: Int = 0,
        activeAudioChunkCount: Int = 0,
        activeAudioBytes: Int64 = 0,
        vaultRevision: Int64 = 0,
        timestampMs: Int64 = 0,
        activeCaptureModeName: String? = nil,
        activeCaptureTitle: String? = nil,
        activeRecordingStateName: String? = nil,
        waitingForUserActionReason: String? = nil,
        waitingForUserActionModeName: String? = nil,
        waitingForUserActionTitle: String? = nil,
        activeSessionStartedAtMs: Int64? = nil,
        micPermissionGranted: Bool = true,
        standbyReadyAfterStop: Bool = false,
        lastFinalizedSessionId: String? = nil,
        importedIphonePendingCount: Int = 0,
        pipelineStageName: String? = nil,
        estimatedQueueSecondsRemaining: Int = 0,
        thermalPaused: Bool = false,
        activeSessionBookmarkCount: Int = 0,
        pipelineQueueItems: [RemotePipelineQueueItemDto] = [],
        textModelLoaded: Bool = false,
        loadedTextModelId: String? = nil,
        asrModelLoaded: Bool = false,
        embeddingModelLoaded: Bool = false,
        vaultTabEnabled: Bool = true
    ) {
        self.captureStateName = captureStateName
        self.sessionId = sessionId
        self.sessionClipsCount = sessionClipsCount
        self.inputDeviceName = inputDeviceName
        self.vadBackendLabel = vadBackendLabel
        self.interruptionReason = interruptionReason
        self.captureError = captureError
        self.isTranscribing = isTranscribing
        self.isExtracting = isExtracting
        self.activeSegmentSequence = activeSegmentSequence
        self.queuedCount = queuedCount
        self.lastProviderUsed = lastProviderUsed
        self.pipelineBackoffMessage = pipelineBackoffMessage
        self.pipelineError = pipelineError
        self.localAiStatusLabel = localAiStatusLabel
        self.localAiReady = localAiReady
        self.activeLlmModelName = activeLlmModelName
        self.asrBackendId = asrBackendId
        self.asrScriptName = asrScriptName
        self.asrLanguageName = asrLanguageName
        self.llmProviderName = llmProviderName
        self.autoTranscribe = autoTranscribe
        self.autoExtractMemory = autoExtractMemory
        self.audioRetentionPolicyName = audioRetentionPolicyName
        self.vadThreshold = vadThreshold
        self.silenceTimeoutMs = silenceTimeoutMs
        self.maxSegmentDurationMs = maxSegmentDurationMs
        self.audioSourceName = audioSourceName
        self.useStreamingAsr = useStreamingAsr
        self.privacyKillSwitch = privacyKillSwitch
        self.batteryPct = batteryPct
        self.isCharging = isCharging
        self.thermalStatus = thermalStatus
        self.freeStorageBytes = freeStorageBytes
        self.totalStorageBytes = totalStorageBytes
        self.totalClipsCount = totalClipsCount
        self.pendingAsrCount = pendingAsrCount
        self.failedAsrCount = failedAsrCount
        self.activeAudioChunkCount = activeAudioChunkCount
        self.activeAudioBytes = activeAudioBytes
        self.vaultRevision = vaultRevision
        self.timestampMs = timestampMs
        self.activeCaptureModeName = activeCaptureModeName
        self.activeCaptureTitle = activeCaptureTitle
        self.activeRecordingStateName = activeRecordingStateName
        self.waitingForUserActionReason = waitingForUserActionReason
        self.waitingForUserActionModeName = waitingForUserActionModeName
        self.waitingForUserActionTitle = waitingForUserActionTitle
        self.activeSessionStartedAtMs = activeSessionStartedAtMs
        self.micPermissionGranted = micPermissionGranted
        self.standbyReadyAfterStop = standbyReadyAfterStop
        self.lastFinalizedSessionId = lastFinalizedSessionId
        self.importedIphonePendingCount = importedIphonePendingCount
        self.pipelineStageName = pipelineStageName
        self.estimatedQueueSecondsRemaining = estimatedQueueSecondsRemaining
        self.thermalPaused = thermalPaused
        self.activeSessionBookmarkCount = activeSessionBookmarkCount
        self.pipelineQueueItems = pipelineQueueItems
        self.textModelLoaded = textModelLoaded
        self.loadedTextModelId = loadedTextModelId
        self.asrModelLoaded = asrModelLoaded
        self.embeddingModelLoaded = embeddingModelLoaded
        self.vaultTabEnabled = vaultTabEnabled
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.captureStateName = try c.decode(String.self, forKey: .captureStateName)
        self.sessionId = try c.decodeIfPresent(String.self, forKey: .sessionId)
        self.sessionClipsCount = try c.decodeIfPresent(Int.self, forKey: .sessionClipsCount) ?? 0
        self.inputDeviceName = try c.decodeIfPresent(String.self, forKey: .inputDeviceName) ?? "Built-in Mic"
        self.vadBackendLabel = try c.decodeIfPresent(String.self, forKey: .vadBackendLabel) ?? "Silero ONNX"
        self.interruptionReason = try c.decodeIfPresent(String.self, forKey: .interruptionReason)
        self.captureError = try c.decodeIfPresent(String.self, forKey: .captureError)
        self.isTranscribing = try c.decodeIfPresent(Bool.self, forKey: .isTranscribing) ?? false
        self.isExtracting = try c.decodeIfPresent(Bool.self, forKey: .isExtracting) ?? false
        self.activeSegmentSequence = try c.decodeIfPresent(Int64.self, forKey: .activeSegmentSequence)
        self.queuedCount = try c.decodeIfPresent(Int.self, forKey: .queuedCount) ?? 0
        self.lastProviderUsed = try c.decodeIfPresent(String.self, forKey: .lastProviderUsed)
        self.pipelineBackoffMessage = try c.decodeIfPresent(String.self, forKey: .pipelineBackoffMessage)
        self.pipelineError = try c.decodeIfPresent(String.self, forKey: .pipelineError)
        self.localAiStatusLabel = try c.decodeIfPresent(String.self, forKey: .localAiStatusLabel) ?? "Initializing Local AI"
        self.localAiReady = try c.decodeIfPresent(Bool.self, forKey: .localAiReady) ?? false
        self.activeLlmModelName = try c.decodeIfPresent(String.self, forKey: .activeLlmModelName)
        self.asrBackendId = try c.decodeIfPresent(String.self, forKey: .asrBackendId) ?? "maya_transcribe"
        self.asrScriptName = try c.decodeIfPresent(String.self, forKey: .asrScriptName) ?? "CANONICAL"
        self.asrLanguageName = try c.decodeIfPresent(String.self, forKey: .asrLanguageName) ?? "HINGLISH"
        self.llmProviderName = try c.decodeIfPresent(String.self, forKey: .llmProviderName) ?? "LOCAL_LITERT_LM"
        self.autoTranscribe = try c.decodeIfPresent(Bool.self, forKey: .autoTranscribe) ?? true
        self.autoExtractMemory = try c.decodeIfPresent(Bool.self, forKey: .autoExtractMemory) ?? true
        self.audioRetentionPolicyName = try c.decodeIfPresent(String.self, forKey: .audioRetentionPolicyName) ?? "DAYS_3"
        self.vadThreshold = try c.decodeIfPresent(Float.self, forKey: .vadThreshold) ?? 0.50
        self.silenceTimeoutMs = try c.decodeIfPresent(Int.self, forKey: .silenceTimeoutMs) ?? 1600
        self.maxSegmentDurationMs = try c.decodeIfPresent(Int.self, forKey: .maxSegmentDurationMs) ?? 45000
        self.audioSourceName = try c.decodeIfPresent(String.self, forKey: .audioSourceName) ?? "VOICE_RECOGNITION"
        self.useStreamingAsr = try c.decodeIfPresent(Bool.self, forKey: .useStreamingAsr) ?? true
        self.privacyKillSwitch = try c.decodeIfPresent(Bool.self, forKey: .privacyKillSwitch) ?? false
        self.batteryPct = try c.decodeIfPresent(Int.self, forKey: .batteryPct) ?? -1
        self.isCharging = try c.decodeIfPresent(Bool.self, forKey: .isCharging) ?? false
        self.thermalStatus = try c.decodeIfPresent(Int.self, forKey: .thermalStatus) ?? 0
        self.freeStorageBytes = try c.decodeIfPresent(Int64.self, forKey: .freeStorageBytes) ?? 0
        self.totalStorageBytes = try c.decodeIfPresent(Int64.self, forKey: .totalStorageBytes) ?? 0
        self.totalClipsCount = try c.decodeIfPresent(Int.self, forKey: .totalClipsCount) ?? 0
        self.pendingAsrCount = try c.decodeIfPresent(Int.self, forKey: .pendingAsrCount) ?? 0
        self.failedAsrCount = try c.decodeIfPresent(Int.self, forKey: .failedAsrCount) ?? 0
        self.activeAudioChunkCount = try c.decodeIfPresent(Int.self, forKey: .activeAudioChunkCount) ?? 0
        self.activeAudioBytes = try c.decodeIfPresent(Int64.self, forKey: .activeAudioBytes) ?? 0
        self.vaultRevision = try c.decodeIfPresent(Int64.self, forKey: .vaultRevision) ?? 0
        self.timestampMs = try c.decodeIfPresent(Int64.self, forKey: .timestampMs) ?? 0
        self.activeCaptureModeName = try c.decodeIfPresent(String.self, forKey: .activeCaptureModeName)
        self.activeCaptureTitle = try c.decodeIfPresent(String.self, forKey: .activeCaptureTitle)
        self.activeRecordingStateName = try c.decodeIfPresent(String.self, forKey: .activeRecordingStateName)
        self.waitingForUserActionReason = try c.decodeIfPresent(String.self, forKey: .waitingForUserActionReason)
        self.waitingForUserActionModeName = try c.decodeIfPresent(String.self, forKey: .waitingForUserActionModeName)
        self.waitingForUserActionTitle = try c.decodeIfPresent(String.self, forKey: .waitingForUserActionTitle)
        self.activeSessionStartedAtMs = try c.decodeIfPresent(Int64.self, forKey: .activeSessionStartedAtMs)
        self.micPermissionGranted = try c.decodeIfPresent(Bool.self, forKey: .micPermissionGranted) ?? true
        self.standbyReadyAfterStop = try c.decodeIfPresent(Bool.self, forKey: .standbyReadyAfterStop) ?? false
        self.lastFinalizedSessionId = try c.decodeIfPresent(String.self, forKey: .lastFinalizedSessionId)
        self.importedIphonePendingCount = try c.decodeIfPresent(Int.self, forKey: .importedIphonePendingCount) ?? 0
        self.pipelineStageName = try c.decodeIfPresent(String.self, forKey: .pipelineStageName)
        self.estimatedQueueSecondsRemaining = try c.decodeIfPresent(Int.self, forKey: .estimatedQueueSecondsRemaining) ?? 0
        self.thermalPaused = try c.decodeIfPresent(Bool.self, forKey: .thermalPaused) ?? false
        self.activeSessionBookmarkCount = try c.decodeIfPresent(Int.self, forKey: .activeSessionBookmarkCount) ?? 0
        self.pipelineQueueItems = try c.decodeIfPresent([RemotePipelineQueueItemDto].self, forKey: .pipelineQueueItems) ?? []
        self.textModelLoaded = try c.decodeIfPresent(Bool.self, forKey: .textModelLoaded) ?? false
        self.loadedTextModelId = try c.decodeIfPresent(String.self, forKey: .loadedTextModelId)
        self.asrModelLoaded = try c.decodeIfPresent(Bool.self, forKey: .asrModelLoaded) ?? false
        self.embeddingModelLoaded = try c.decodeIfPresent(Bool.self, forKey: .embeddingModelLoaded) ?? false
        self.vaultTabEnabled = try c.decodeIfPresent(Bool.self, forKey: .vaultTabEnabled) ?? true
    }

    public var isListening: Bool {
        ["LISTENING", "SPEECH_DETECTED", "TRAILING_SILENCE", "STARTING"].contains(captureStateName)
    }

    public var isStandby: Bool {
        captureStateName == "PAUSED_STANDBY"
    }

    public var isWaitingForUserAction: Bool {
        activeRecordingStateName == UnifiedSessionState.waitingForUserAction.rawValue
            || waitingForUserActionReason != nil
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
            && activeCaptureModeName == other.activeCaptureModeName
            && activeCaptureTitle == other.activeCaptureTitle
            && activeRecordingStateName == other.activeRecordingStateName
            && waitingForUserActionReason == other.waitingForUserActionReason
            && waitingForUserActionModeName == other.waitingForUserActionModeName
            && waitingForUserActionTitle == other.waitingForUserActionTitle
            && activeSessionStartedAtMs == other.activeSessionStartedAtMs
            && micPermissionGranted == other.micPermissionGranted
            && standbyReadyAfterStop == other.standbyReadyAfterStop
            && lastFinalizedSessionId == other.lastFinalizedSessionId
            && importedIphonePendingCount == other.importedIphonePendingCount
            && pipelineStageName == other.pipelineStageName
            && estimatedQueueSecondsRemaining == other.estimatedQueueSecondsRemaining
            && thermalPaused == other.thermalPaused
            && activeSessionBookmarkCount == other.activeSessionBookmarkCount
            && pipelineQueueItems == other.pipelineQueueItems
            && textModelLoaded == other.textModelLoaded
            && loadedTextModelId == other.loadedTextModelId
            && asrModelLoaded == other.asrModelLoaded
            && embeddingModelLoaded == other.embeddingModelLoaded
            && vaultTabEnabled == other.vaultTabEnabled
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
    public var vaultTabEnabled: Bool?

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
        audioRetentionPolicyName: String? = nil,
        vaultTabEnabled: Bool? = nil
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
        self.vaultTabEnabled = vaultTabEnabled
    }
}

public struct AskPriorTurnDto: Codable, Sendable, Equatable {
    public let question: String
    public let answer: String
    public let citedTranscriptIds: [String]
    public let citedSessionIds: [String]
    public let temporalLabel: String?

    public init(
        question: String,
        answer: String,
        citedTranscriptIds: [String] = [],
        citedSessionIds: [String] = [],
        temporalLabel: String? = nil
    ) {
        self.question = question
        self.answer = answer
        self.citedTranscriptIds = citedTranscriptIds
        self.citedSessionIds = citedSessionIds
        self.temporalLabel = temporalLabel
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.question = try c.decode(String.self, forKey: .question)
        self.answer = try c.decode(String.self, forKey: .answer)
        self.citedTranscriptIds = try c.decodeIfPresent([String].self, forKey: .citedTranscriptIds) ?? []
        self.citedSessionIds = try c.decodeIfPresent([String].self, forKey: .citedSessionIds) ?? []
        self.temporalLabel = try c.decodeIfPresent(String.self, forKey: .temporalLabel)
    }
}

public struct SovereignAskRequestPayload: Codable, Sendable, Equatable {
    public let queryId: String
    public let question: String
    public let priorTurns: [AskPriorTurnDto]
    public let sessionId: String?
    public let customSystemPrompt: String?
    public let toolPolicyMode: String?
    public let thinkingBudget: Int?
    public let preferredModelId: String?
    public let generalChatMode: Bool
    public let attachedDocumentsContext: String?

    public init(
        queryId: String,
        question: String,
        priorTurns: [AskPriorTurnDto] = [],
        sessionId: String? = nil,
        customSystemPrompt: String? = nil,
        toolPolicyMode: String? = nil,
        thinkingBudget: Int? = nil,
        preferredModelId: String? = nil,
        generalChatMode: Bool = false,
        attachedDocumentsContext: String? = nil
    ) {
        self.queryId = queryId
        self.question = question
        self.priorTurns = priorTurns
        self.sessionId = sessionId
        self.customSystemPrompt = customSystemPrompt
        self.toolPolicyMode = toolPolicyMode
        self.thinkingBudget = thinkingBudget
        self.preferredModelId = preferredModelId
        self.generalChatMode = generalChatMode
        self.attachedDocumentsContext = attachedDocumentsContext
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.queryId = try c.decode(String.self, forKey: .queryId)
        self.question = try c.decode(String.self, forKey: .question)
        self.priorTurns = try c.decodeIfPresent([AskPriorTurnDto].self, forKey: .priorTurns) ?? []
        self.sessionId = try c.decodeIfPresent(String.self, forKey: .sessionId)
        self.customSystemPrompt = try c.decodeIfPresent(String.self, forKey: .customSystemPrompt)
        self.toolPolicyMode = try c.decodeIfPresent(String.self, forKey: .toolPolicyMode)
        self.thinkingBudget = try c.decodeIfPresent(Int.self, forKey: .thinkingBudget)
        self.preferredModelId = try c.decodeIfPresent(String.self, forKey: .preferredModelId)
        self.generalChatMode = try c.decodeIfPresent(Bool.self, forKey: .generalChatMode) ?? false
        self.attachedDocumentsContext = try c.decodeIfPresent(String.self, forKey: .attachedDocumentsContext)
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
    public let sessionId: String?
    public let sourceLabel: String?
    public let speakerLabel: String?
    public let relativeTimestampLabel: String?
    public let recordType: String?
    public let verificationLabel: String?
    public let sourceCaptureMode: String?

    public init(
        sourceIndex: Int,
        ownerType: String,
        transcriptId: String,
        memoryId: String? = nil,
        title: String,
        snippet: String,
        timestampMs: Int64,
        certainty: String = "EXPLICIT",
        sessionId: String? = nil,
        sourceLabel: String? = nil,
        speakerLabel: String? = nil,
        relativeTimestampLabel: String? = nil,
        recordType: String? = nil,
        verificationLabel: String? = nil,
        sourceCaptureMode: String? = nil
    ) {
        self.sourceIndex = sourceIndex
        self.ownerType = ownerType
        self.transcriptId = transcriptId
        self.memoryId = memoryId
        self.title = title
        self.snippet = snippet
        self.timestampMs = timestampMs
        self.certainty = certainty
        self.sessionId = sessionId
        self.sourceLabel = sourceLabel
        self.speakerLabel = speakerLabel
        self.relativeTimestampLabel = relativeTimestampLabel
        self.recordType = recordType
        self.verificationLabel = verificationLabel
        self.sourceCaptureMode = sourceCaptureMode
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.sourceIndex = try c.decode(Int.self, forKey: .sourceIndex)
        self.ownerType = try c.decode(String.self, forKey: .ownerType)
        self.transcriptId = try c.decode(String.self, forKey: .transcriptId)
        self.memoryId = try c.decodeIfPresent(String.self, forKey: .memoryId)
        self.title = try c.decode(String.self, forKey: .title)
        self.snippet = try c.decode(String.self, forKey: .snippet)
        self.timestampMs = try c.decode(Int64.self, forKey: .timestampMs)
        self.certainty = try c.decodeIfPresent(String.self, forKey: .certainty) ?? "EXPLICIT"
        self.sessionId = try c.decodeIfPresent(String.self, forKey: .sessionId)
        self.sourceLabel = try c.decodeIfPresent(String.self, forKey: .sourceLabel)
        self.speakerLabel = try c.decodeIfPresent(String.self, forKey: .speakerLabel)
        self.relativeTimestampLabel = try c.decodeIfPresent(String.self, forKey: .relativeTimestampLabel)
        self.recordType = try c.decodeIfPresent(String.self, forKey: .recordType)
        self.verificationLabel = try c.decodeIfPresent(String.self, forKey: .verificationLabel)
        self.sourceCaptureMode = try c.decodeIfPresent(String.self, forKey: .sourceCaptureMode)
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
    public let detectedIntentLabel: String?
    public let retrievalChannelsUsed: [String]
    public let stageLabel: String?
    public let stageCode: String?
    public let activeModelId: String?
    public let activeToolName: String?
    public let thinkingTokens: Int
    public let thinkingDurationMs: Int64
    public let elapsedMs: Int64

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
        vaultRevision: Int64 = 0,
        detectedIntentLabel: String? = nil,
        retrievalChannelsUsed: [String] = [],
        stageLabel: String? = nil,
        stageCode: String? = nil,
        activeModelId: String? = nil,
        activeToolName: String? = nil,
        thinkingTokens: Int = 0,
        thinkingDurationMs: Int64 = 0,
        elapsedMs: Int64 = 0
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
        self.detectedIntentLabel = detectedIntentLabel
        self.retrievalChannelsUsed = retrievalChannelsUsed
        self.stageLabel = stageLabel
        self.stageCode = stageCode
        self.activeModelId = activeModelId
        self.activeToolName = activeToolName
        self.thinkingTokens = thinkingTokens
        self.thinkingDurationMs = thinkingDurationMs
        self.elapsedMs = elapsedMs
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
        self.detectedIntentLabel = try c.decodeIfPresent(String.self, forKey: .detectedIntentLabel)
        self.retrievalChannelsUsed = try c.decodeIfPresent([String].self, forKey: .retrievalChannelsUsed) ?? []
        self.stageLabel = try c.decodeIfPresent(String.self, forKey: .stageLabel)
        self.stageCode = try c.decodeIfPresent(String.self, forKey: .stageCode)
        self.activeModelId = try c.decodeIfPresent(String.self, forKey: .activeModelId)
        self.activeToolName = try c.decodeIfPresent(String.self, forKey: .activeToolName)
        self.thinkingTokens = try c.decodeIfPresent(Int.self, forKey: .thinkingTokens) ?? 0
        self.thinkingDurationMs = try c.decodeIfPresent(Int64.self, forKey: .thinkingDurationMs) ?? 0
        self.elapsedMs = try c.decodeIfPresent(Int64.self, forKey: .elapsedMs) ?? 0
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
    case updateCommitmentStatus = "UPDATE_COMMITMENT_STATUS"
    case updateDecisionStatus = "UPDATE_DECISION_STATUS"
    case updateOpportunityStage = "UPDATE_OPPORTUNITY_STAGE"
    case markQuestionAnswered = "MARK_QUESTION_ANSWERED"
    case backfillExecutiveRecords = "BACKFILL_EXECUTIVE_RECORDS"
    case addSessionBookmark = "ADD_SESSION_BOOKMARK"
    case renameSpeakerCluster = "RENAME_SPEAKER_CLUSTER"
    case editTranscriptText = "EDIT_TRANSCRIPT_TEXT"
    case updateCommitmentOwner = "UPDATE_COMMITMENT_OWNER"
    case renameSession = "RENAME_SESSION"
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
    public let entityId: String?
    public let statusName: String?
    public let attributionName: String?
    public let stageName: String?
    public let verificationStatusName: String?
    public let nextStep: String?
    public let sessionId: String?
    public let segmentId: String?
    public let transcriptId: String?
    public let turnId: String?
    public let timestampMs: Int64?
    public let speakerLabel: String?
    public let ownerName: String?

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
        clientTimestampMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        entityId: String? = nil,
        statusName: String? = nil,
        attributionName: String? = nil,
        stageName: String? = nil,
        verificationStatusName: String? = nil,
        nextStep: String? = nil,
        sessionId: String? = nil,
        segmentId: String? = nil,
        transcriptId: String? = nil,
        turnId: String? = nil,
        timestampMs: Int64? = nil,
        speakerLabel: String? = nil,
        ownerName: String? = nil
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
        self.entityId = entityId
        self.statusName = statusName
        self.attributionName = attributionName
        self.stageName = stageName
        self.verificationStatusName = verificationStatusName
        self.nextStep = nextStep
        self.sessionId = sessionId
        self.segmentId = segmentId
        self.transcriptId = transcriptId
        self.turnId = turnId
        self.timestampMs = timestampMs
        self.speakerLabel = speakerLabel
        self.ownerName = ownerName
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
    case dailyExecutiveBriefing = "DAILY_EXECUTIVE_BRIEFING"
}

public struct SovereignReportRequestPayload: Codable, Sendable, Equatable {
    public let reportType: SovereignReportType
    public let sessionId: String?
    public let templateKey: String?

    public init(reportType: SovereignReportType, sessionId: String? = nil, templateKey: String? = nil) {
        self.reportType = reportType
        self.sessionId = sessionId
        self.templateKey = templateKey
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.reportType = try c.decode(SovereignReportType.self, forKey: .reportType)
        self.sessionId = try c.decodeIfPresent(String.self, forKey: .sessionId)
        self.templateKey = try c.decodeIfPresent(String.self, forKey: .templateKey)
    }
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
    public let syncTier: SovereignSyncTier
    public let targetSessionId: String?

    public init(
        sinceRevision: Int64 = 0,
        sinceTimestampMs: Int64 = 0,
        preferL2cap: Bool = true,
        syncTier: SovereignSyncTier = .full,
        targetSessionId: String? = nil
    ) {
        self.sinceRevision = sinceRevision
        self.sinceTimestampMs = sinceTimestampMs
        self.preferL2cap = preferL2cap
        self.syncTier = syncTier
        self.targetSessionId = targetSessionId
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.sinceRevision = try c.decodeIfPresent(Int64.self, forKey: .sinceRevision) ?? 0
        self.sinceTimestampMs = try c.decodeIfPresent(Int64.self, forKey: .sinceTimestampMs) ?? 0
        self.preferL2cap = try c.decodeIfPresent(Bool.self, forKey: .preferL2cap) ?? true
        self.syncTier = try c.decodeIfPresent(SovereignSyncTier.self, forKey: .syncTier) ?? .full
        self.targetSessionId = try c.decodeIfPresent(String.self, forKey: .targetSessionId)
    }
}

public struct SovereignSyncDeltaResponsePayload: Codable, Sendable, Equatable {
    public let latestRevision: Int64
    public let transportMode: SyncTransportMode
    public let l2capPsm: Int?
    public let inlineGzipBase64: String?
    public let totalItemCount: Int
    public let message: String
    public let protocolVersion: Int
    public let payloadSha256: String?
    public let syncTier: SovereignSyncTier
    public let hasMoreTranscripts: Bool

    public init(
        latestRevision: Int64,
        transportMode: SyncTransportMode = .l2capCoc,
        l2capPsm: Int? = nil,
        inlineGzipBase64: String? = nil,
        totalItemCount: Int = 0,
        message: String = "OK",
        protocolVersion: Int = 2,
        payloadSha256: String? = nil,
        syncTier: SovereignSyncTier = .full,
        hasMoreTranscripts: Bool = false
    ) {
        self.latestRevision = latestRevision
        self.transportMode = transportMode
        self.l2capPsm = l2capPsm
        self.inlineGzipBase64 = inlineGzipBase64
        self.totalItemCount = totalItemCount
        self.message = message
        self.protocolVersion = protocolVersion
        self.payloadSha256 = payloadSha256
        self.syncTier = syncTier
        self.hasMoreTranscripts = hasMoreTranscripts
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.latestRevision = try c.decode(Int64.self, forKey: .latestRevision)
        self.transportMode = try c.decodeIfPresent(SyncTransportMode.self, forKey: .transportMode) ?? .l2capCoc
        self.l2capPsm = try c.decodeIfPresent(Int.self, forKey: .l2capPsm)
        self.inlineGzipBase64 = try c.decodeIfPresent(String.self, forKey: .inlineGzipBase64)
        self.totalItemCount = try c.decodeIfPresent(Int.self, forKey: .totalItemCount) ?? 0
        self.message = try c.decodeIfPresent(String.self, forKey: .message) ?? "OK"
        self.protocolVersion = try c.decodeIfPresent(Int.self, forKey: .protocolVersion) ?? 1
        self.payloadSha256 = try c.decodeIfPresent(String.self, forKey: .payloadSha256)
        self.syncTier = try c.decodeIfPresent(SovereignSyncTier.self, forKey: .syncTier) ?? .full
        self.hasMoreTranscripts = try c.decodeIfPresent(Bool.self, forKey: .hasMoreTranscripts) ?? false
    }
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
    public let captureModeName: String
    public let sourceDeviceId: String
    public let transferStateName: String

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
        audioDeletedAtMs: Int64? = nil,
        captureModeName: String = "AMBIENT",
        sourceDeviceId: String = "sovereign_local",
        transferStateName: String = "LOCAL"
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
        self.captureModeName = captureModeName
        self.sourceDeviceId = sourceDeviceId
        self.transferStateName = transferStateName
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.segmentId = try c.decode(String.self, forKey: .segmentId)
        self.sessionId = try c.decode(String.self, forKey: .sessionId)
        self.sequenceNumber = try c.decode(Int64.self, forKey: .sequenceNumber)
        self.startTimestampMs = try c.decode(Int64.self, forKey: .startTimestampMs)
        self.endTimestampMs = try c.decode(Int64.self, forKey: .endTimestampMs)
        self.durationMs = try c.decode(Int64.self, forKey: .durationMs)
        self.wavSizeBytes = try c.decode(Int64.self, forKey: .wavSizeBytes)
        self.checksum = try c.decode(String.self, forKey: .checksum)
        self.syncedAtMs = try c.decode(Int64.self, forKey: .syncedAtMs)
        self.asrStatusName = try c.decode(String.self, forKey: .asrStatusName)
        self.asrError = try c.decodeIfPresent(String.self, forKey: .asrError)
        self.audioDeleted = try c.decodeIfPresent(Bool.self, forKey: .audioDeleted) ?? false
        self.audioDeletedAtMs = try c.decodeIfPresent(Int64.self, forKey: .audioDeletedAtMs)
        self.captureModeName = try c.decodeIfPresent(String.self, forKey: .captureModeName) ?? "AMBIENT"
        self.sourceDeviceId = try c.decodeIfPresent(String.self, forKey: .sourceDeviceId) ?? "sovereign_local"
        self.transferStateName = try c.decodeIfPresent(String.self, forKey: .transferStateName) ?? "LOCAL"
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
    public let tldr: String
    public let templateKey: String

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
        createdAtMs: Int64,
        tldr: String = "",
        templateKey: String = "EXECUTIVE_BRIEF"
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
        self.tldr = tldr
        self.templateKey = templateKey
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.summaryId = try c.decode(String.self, forKey: .summaryId)
        self.summaryTypeName = try c.decode(String.self, forKey: .summaryTypeName)
        self.title = try c.decode(String.self, forKey: .title)
        self.periodStartMs = try c.decode(Int64.self, forKey: .periodStartMs)
        self.periodEndMs = try c.decode(Int64.self, forKey: .periodEndMs)
        self.sessionId = try c.decodeIfPresent(String.self, forKey: .sessionId)
        self.markdownBody = try c.decode(String.self, forKey: .markdownBody)
        self.keyDecisionsJson = try c.decodeIfPresent(String.self, forKey: .keyDecisionsJson) ?? "[]"
        self.pendingTasksJson = try c.decodeIfPresent(String.self, forKey: .pendingTasksJson) ?? "[]"
        self.followUpsJson = try c.decodeIfPresent(String.self, forKey: .followUpsJson) ?? "[]"
        self.sourceTranscriptIdsJson = try c.decodeIfPresent(String.self, forKey: .sourceTranscriptIdsJson) ?? "[]"
        self.createdAtMs = try c.decode(Int64.self, forKey: .createdAtMs)
        self.tldr = try c.decodeIfPresent(String.self, forKey: .tldr) ?? ""
        self.templateKey = try c.decodeIfPresent(String.self, forKey: .templateKey) ?? "EXECUTIVE_BRIEF"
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

// MARK: - Executive Companion DTOs (Phases 1-6 Sync)

public struct RemoteConversationSessionDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { sessionId }
    public let sessionId: String
    public let captureModeName: String
    public let title: String
    public let category: String
    public let participantsCsv: String
    public let consentConfirmed: Bool
    public let preserveAudio: Bool
    public let summaryId: String?
    public let diarizationStatusName: String
    public let diarizationNote: String
    public let createdAtMs: Int64
    public let updatedAtMs: Int64
    public let captureDeviceName: String
    public let sourceDeviceId: String
    public let recordingStateName: String
    public let transferStateName: String
    public let processingStateName: String
    public let startTimestampMs: Int64
    public let endTimestampMs: Int64?
    public let userContext: String

    public init(
        sessionId: String,
        captureModeName: String = "AMBIENT",
        title: String = "",
        category: String = "",
        participantsCsv: String = "",
        consentConfirmed: Bool = true,
        preserveAudio: Bool = false,
        summaryId: String? = nil,
        diarizationStatusName: String = "PENDING",
        diarizationNote: String = "",
        createdAtMs: Int64 = 0,
        updatedAtMs: Int64 = 0,
        captureDeviceName: String = "ANDROID",
        sourceDeviceId: String = "sovereign_local",
        recordingStateName: String = "COMPLETED",
        transferStateName: String = "NOT_APPLICABLE",
        processingStateName: String = "COMPLETED",
        startTimestampMs: Int64 = 0,
        endTimestampMs: Int64? = nil,
        userContext: String = ""
    ) {
        self.sessionId = sessionId
        self.captureModeName = captureModeName
        self.title = title
        self.category = category
        self.participantsCsv = participantsCsv
        self.consentConfirmed = consentConfirmed
        self.preserveAudio = preserveAudio
        self.summaryId = summaryId
        self.diarizationStatusName = diarizationStatusName
        self.diarizationNote = diarizationNote
        self.createdAtMs = createdAtMs
        self.updatedAtMs = updatedAtMs
        self.captureDeviceName = captureDeviceName
        self.sourceDeviceId = sourceDeviceId
        self.recordingStateName = recordingStateName
        self.transferStateName = transferStateName
        self.processingStateName = processingStateName
        self.startTimestampMs = startTimestampMs
        self.endTimestampMs = endTimestampMs
        self.userContext = userContext
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.sessionId = try c.decode(String.self, forKey: .sessionId)
        self.captureModeName = try c.decodeIfPresent(String.self, forKey: .captureModeName) ?? "AMBIENT"
        self.title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        self.category = try c.decodeIfPresent(String.self, forKey: .category) ?? ""
        self.participantsCsv = try c.decodeIfPresent(String.self, forKey: .participantsCsv) ?? ""
        self.consentConfirmed = try c.decodeIfPresent(Bool.self, forKey: .consentConfirmed) ?? true
        self.preserveAudio = try c.decodeIfPresent(Bool.self, forKey: .preserveAudio) ?? false
        self.summaryId = try c.decodeIfPresent(String.self, forKey: .summaryId)
        self.diarizationStatusName = try c.decodeIfPresent(String.self, forKey: .diarizationStatusName) ?? "PENDING"
        self.diarizationNote = try c.decodeIfPresent(String.self, forKey: .diarizationNote) ?? ""
        self.createdAtMs = try c.decodeIfPresent(Int64.self, forKey: .createdAtMs) ?? 0
        self.updatedAtMs = try c.decodeIfPresent(Int64.self, forKey: .updatedAtMs) ?? 0
        self.captureDeviceName = try c.decodeIfPresent(String.self, forKey: .captureDeviceName) ?? "ANDROID"
        self.sourceDeviceId = try c.decodeIfPresent(String.self, forKey: .sourceDeviceId) ?? "sovereign_local"
        self.recordingStateName = try c.decodeIfPresent(String.self, forKey: .recordingStateName) ?? "COMPLETED"
        self.transferStateName = try c.decodeIfPresent(String.self, forKey: .transferStateName) ?? "NOT_APPLICABLE"
        self.processingStateName = try c.decodeIfPresent(String.self, forKey: .processingStateName) ?? "COMPLETED"
        self.startTimestampMs = try c.decodeIfPresent(Int64.self, forKey: .startTimestampMs) ?? 0
        self.endTimestampMs = try c.decodeIfPresent(Int64.self, forKey: .endTimestampMs)
        self.userContext = try c.decodeIfPresent(String.self, forKey: .userContext) ?? ""
    }
}

public struct IphoneAudioSegmentDescriptor: Codable, Sendable, Equatable {
    public let segmentId: String
    public let sessionId: String
    public let sequenceNumber: Int64
    public let startTimestampMs: Int64
    public let endTimestampMs: Int64
    public let durationMs: Int64
    public let wavSizeBytes: Int64
    public let sha256Checksum: String
    public let audioStreamRole: String?

    public init(
        segmentId: String,
        sessionId: String,
        sequenceNumber: Int64,
        startTimestampMs: Int64,
        endTimestampMs: Int64,
        durationMs: Int64,
        wavSizeBytes: Int64,
        sha256Checksum: String,
        audioStreamRole: String? = nil
    ) {
        self.segmentId = segmentId
        self.sessionId = sessionId
        self.sequenceNumber = sequenceNumber
        self.startTimestampMs = startTimestampMs
        self.endTimestampMs = endTimestampMs
        self.durationMs = durationMs
        self.wavSizeBytes = wavSizeBytes
        self.sha256Checksum = sha256Checksum
        self.audioStreamRole = audioStreamRole
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.segmentId = try c.decode(String.self, forKey: .segmentId)
        self.sessionId = try c.decode(String.self, forKey: .sessionId)
        self.sequenceNumber = try c.decode(Int64.self, forKey: .sequenceNumber)
        self.startTimestampMs = try c.decode(Int64.self, forKey: .startTimestampMs)
        self.endTimestampMs = try c.decode(Int64.self, forKey: .endTimestampMs)
        self.durationMs = try c.decode(Int64.self, forKey: .durationMs)
        self.wavSizeBytes = try c.decode(Int64.self, forKey: .wavSizeBytes)
        self.sha256Checksum = try c.decode(String.self, forKey: .sha256Checksum)
        self.audioStreamRole = try c.decodeIfPresent(String.self, forKey: .audioStreamRole)
    }
}

public struct RegisterIphoneAudioSessionRequestPayload: Codable, Sendable, Equatable {
    public let sessionId: String
    public let captureModeName: String
    public let sourceDeviceId: String
    public let title: String
    public let userContext: String
    public let startTimestampMs: Int64
    public let endTimestampMs: Int64?
    public let segments: [IphoneAudioSegmentDescriptor]
    public let preferL2cap: Bool
    public let protocolVersion: Int
    public let captureDeviceName: String?

    public init(
        sessionId: String,
        captureModeName: String,
        sourceDeviceId: String,
        title: String = "",
        userContext: String = "",
        startTimestampMs: Int64,
        endTimestampMs: Int64? = nil,
        segments: [IphoneAudioSegmentDescriptor] = [],
        preferL2cap: Bool = true,
        protocolVersion: Int = 2,
        captureDeviceName: String? = nil
    ) {
        self.sessionId = sessionId
        self.captureModeName = captureModeName
        self.sourceDeviceId = sourceDeviceId
        self.title = title
        self.userContext = userContext
        self.startTimestampMs = startTimestampMs
        self.endTimestampMs = endTimestampMs
        self.segments = segments
        self.preferL2cap = preferL2cap
        self.protocolVersion = protocolVersion
        self.captureDeviceName = captureDeviceName
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.sessionId = try c.decode(String.self, forKey: .sessionId)
        self.captureModeName = try c.decode(String.self, forKey: .captureModeName)
        self.sourceDeviceId = try c.decode(String.self, forKey: .sourceDeviceId)
        self.title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        self.userContext = try c.decodeIfPresent(String.self, forKey: .userContext) ?? ""
        self.startTimestampMs = try c.decode(Int64.self, forKey: .startTimestampMs)
        self.endTimestampMs = try c.decodeIfPresent(Int64.self, forKey: .endTimestampMs)
        self.segments = try c.decodeIfPresent([IphoneAudioSegmentDescriptor].self, forKey: .segments) ?? []
        self.preferL2cap = try c.decodeIfPresent(Bool.self, forKey: .preferL2cap) ?? true
        self.protocolVersion = try c.decodeIfPresent(Int.self, forKey: .protocolVersion) ?? 2
        self.captureDeviceName = try c.decodeIfPresent(String.self, forKey: .captureDeviceName)
    }
}

public struct RegisterIphoneAudioSessionResponsePayload: Codable, Sendable, Equatable {
    public let sessionId: String
    public let accepted: Bool
    public let transportMode: SyncTransportMode
    public let l2capPsm: Int?
    public let resumeOffsets: [String: Int64]
    public let alreadyCommittedSegmentIds: [String]
    public let message: String

    public init(
        sessionId: String,
        accepted: Bool,
        transportMode: SyncTransportMode = .l2capCoc,
        l2capPsm: Int? = nil,
        resumeOffsets: [String: Int64] = [:],
        alreadyCommittedSegmentIds: [String] = [],
        message: String = "OK"
    ) {
        self.sessionId = sessionId
        self.accepted = accepted
        self.transportMode = transportMode
        self.l2capPsm = l2capPsm
        self.resumeOffsets = resumeOffsets
        self.alreadyCommittedSegmentIds = alreadyCommittedSegmentIds
        self.message = message
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.sessionId = try c.decode(String.self, forKey: .sessionId)
        self.accepted = try c.decode(Bool.self, forKey: .accepted)
        self.transportMode = try c.decodeIfPresent(SyncTransportMode.self, forKey: .transportMode) ?? .l2capCoc
        self.l2capPsm = try c.decodeIfPresent(Int.self, forKey: .l2capPsm)
        self.resumeOffsets = try c.decodeIfPresent([String: Int64].self, forKey: .resumeOffsets) ?? [:]
        self.alreadyCommittedSegmentIds = try c.decodeIfPresent([String].self, forKey: .alreadyCommittedSegmentIds) ?? []
        self.message = try c.decodeIfPresent(String.self, forKey: .message) ?? "OK"
    }
}

public struct PushAudioChunkGattRequestPayload: Codable, Sendable, Equatable {
    public let sessionId: String
    public let segmentId: String
    public let byteOffset: Int64
    public let totalBytes: Int64
    public let sha256Checksum: String
    public let dataBase64: String
    public let isLastChunk: Bool

    public init(
        sessionId: String,
        segmentId: String,
        byteOffset: Int64,
        totalBytes: Int64,
        sha256Checksum: String,
        dataBase64: String,
        isLastChunk: Bool = false
    ) {
        self.sessionId = sessionId
        self.segmentId = segmentId
        self.byteOffset = byteOffset
        self.totalBytes = totalBytes
        self.sha256Checksum = sha256Checksum
        self.dataBase64 = dataBase64
        self.isLastChunk = isLastChunk
    }
}

public struct PushAudioChunkGattResponsePayload: Codable, Sendable, Equatable {
    public let sessionId: String
    public let segmentId: String
    public let acceptedBytes: Int64
    public let committed: Bool
    public let message: String

    public init(sessionId: String, segmentId: String, acceptedBytes: Int64, committed: Bool = false, message: String = "OK") {
        self.sessionId = sessionId
        self.segmentId = segmentId
        self.acceptedBytes = acceptedBytes
        self.committed = committed
        self.message = message
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.sessionId = try c.decode(String.self, forKey: .sessionId)
        self.segmentId = try c.decode(String.self, forKey: .segmentId)
        self.acceptedBytes = try c.decode(Int64.self, forKey: .acceptedBytes)
        self.committed = try c.decodeIfPresent(Bool.self, forKey: .committed) ?? false
        self.message = try c.decodeIfPresent(String.self, forKey: .message) ?? "OK"
    }
}

public struct CommitIphoneSegmentRequestPayload: Codable, Sendable, Equatable {
    public let sessionId: String
    public let segmentId: String
    public let expectedSha256: String

    public init(sessionId: String, segmentId: String, expectedSha256: String) {
        self.sessionId = sessionId
        self.segmentId = segmentId
        self.expectedSha256 = expectedSha256
    }
}

public struct CommitIphoneSegmentResponsePayload: Codable, Sendable, Equatable {
    public let sessionId: String
    public let segmentId: String
    public let verified: Bool
    public let alreadyCommitted: Bool
    public let message: String

    public init(sessionId: String, segmentId: String, verified: Bool, alreadyCommitted: Bool = false, message: String = "OK") {
        self.sessionId = sessionId
        self.segmentId = segmentId
        self.verified = verified
        self.alreadyCommitted = alreadyCommitted
        self.message = message
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.sessionId = try c.decode(String.self, forKey: .sessionId)
        self.segmentId = try c.decode(String.self, forKey: .segmentId)
        self.verified = try c.decode(Bool.self, forKey: .verified)
        self.alreadyCommitted = try c.decodeIfPresent(Bool.self, forKey: .alreadyCommitted) ?? false
        self.message = try c.decodeIfPresent(String.self, forKey: .message) ?? "OK"
    }
}

public struct RemoteCommitmentDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { commitmentId }
    public let commitmentId: String
    public let ownerRoleName: String
    public let ownerName: String
    public let recipientName: String?
    public let actionText: String
    public let dueAtMs: Int64?
    public let dueLabel: String?
    public let statusName: String
    public let linkedTaskId: String?
    public let sessionId: String
    public let sourceTranscriptId: String
    public let confidence: Float
    public let verificationStatusName: String
    public let createdAtMs: Int64
    public let updatedAtMs: Int64

    public init(
        commitmentId: String,
        ownerRoleName: String = "UNKNOWN",
        ownerName: String = "",
        recipientName: String? = nil,
        actionText: String = "",
        dueAtMs: Int64? = nil,
        dueLabel: String? = nil,
        statusName: String = "PENDING",
        linkedTaskId: String? = nil,
        sessionId: String = "",
        sourceTranscriptId: String = "",
        confidence: Float = 0.7,
        verificationStatusName: String = "EXTRACTED",
        createdAtMs: Int64 = 0,
        updatedAtMs: Int64 = 0
    ) {
        self.commitmentId = commitmentId
        self.ownerRoleName = ownerRoleName
        self.ownerName = ownerName
        self.recipientName = recipientName
        self.actionText = actionText
        self.dueAtMs = dueAtMs
        self.dueLabel = dueLabel
        self.statusName = statusName
        self.linkedTaskId = linkedTaskId
        self.sessionId = sessionId
        self.sourceTranscriptId = sourceTranscriptId
        self.confidence = confidence
        self.verificationStatusName = verificationStatusName
        self.createdAtMs = createdAtMs
        self.updatedAtMs = updatedAtMs
    }
}

public struct RemoteDecisionDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { decisionId }
    public let decisionId: String
    public let title: String
    public let description: String
    public let ownerName: String?
    public let participantsCsv: String
    public let supportingContext: String
    public let attributionTypeName: String
    public let statusName: String
    public let sessionId: String
    public let sourceTranscriptId: String
    public let decidedAtMs: Int64
    public let confidence: Float
    public let verificationStatusName: String
    public let createdAtMs: Int64
    public let updatedAtMs: Int64

    public init(
        decisionId: String,
        title: String = "",
        description: String = "",
        ownerName: String? = nil,
        participantsCsv: String = "",
        supportingContext: String = "",
        attributionTypeName: String = "DECISION",
        statusName: String = "DECIDED",
        sessionId: String = "",
        sourceTranscriptId: String = "",
        decidedAtMs: Int64 = 0,
        confidence: Float = 0.7,
        verificationStatusName: String = "EXTRACTED",
        createdAtMs: Int64 = 0,
        updatedAtMs: Int64 = 0
    ) {
        self.decisionId = decisionId
        self.title = title
        self.description = description
        self.ownerName = ownerName
        self.participantsCsv = participantsCsv
        self.supportingContext = supportingContext
        self.attributionTypeName = attributionTypeName
        self.statusName = statusName
        self.sessionId = sessionId
        self.sourceTranscriptId = sourceTranscriptId
        self.decidedAtMs = decidedAtMs
        self.confidence = confidence
        self.verificationStatusName = verificationStatusName
        self.createdAtMs = createdAtMs
        self.updatedAtMs = updatedAtMs
    }
}

public struct RemoteOpportunityDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { opportunityId }
    public let opportunityId: String
    public let title: String
    public let description: String
    public let opportunityTypeName: String
    public let relatedEntityName: String?
    public let potentialValueText: String?
    public let nextStep: String?
    public let stageName: String
    public let sessionId: String
    public let sourceTranscriptId: String
    public let confidence: Float
    public let verificationStatusName: String
    public let createdAtMs: Int64
    public let updatedAtMs: Int64

    public init(
        opportunityId: String,
        title: String = "",
        description: String = "",
        opportunityTypeName: String = "INVESTMENT",
        relatedEntityName: String? = nil,
        potentialValueText: String? = nil,
        nextStep: String? = nil,
        stageName: String = "MENTIONED",
        sessionId: String = "",
        sourceTranscriptId: String = "",
        confidence: Float = 0.7,
        verificationStatusName: String = "UNVERIFIED",
        createdAtMs: Int64 = 0,
        updatedAtMs: Int64 = 0
    ) {
        self.opportunityId = opportunityId
        self.title = title
        self.description = description
        self.opportunityTypeName = opportunityTypeName
        self.relatedEntityName = relatedEntityName
        self.potentialValueText = potentialValueText
        self.nextStep = nextStep
        self.stageName = stageName
        self.sessionId = sessionId
        self.sourceTranscriptId = sourceTranscriptId
        self.confidence = confidence
        self.verificationStatusName = verificationStatusName
        self.createdAtMs = createdAtMs
        self.updatedAtMs = updatedAtMs
    }
}

public struct RemoteRiskDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { riskId }
    public let riskId: String
    public let description: String
    public let relatedEntityName: String?
    public let severityName: String
    public let sessionId: String
    public let sourceTranscriptId: String
    public let confidence: Float
    public let verificationStatusName: String
    public let createdAtMs: Int64
    public let updatedAtMs: Int64

    public init(
        riskId: String,
        description: String = "",
        relatedEntityName: String? = nil,
        severityName: String = "MEDIUM",
        sessionId: String = "",
        sourceTranscriptId: String = "",
        confidence: Float = 0.7,
        verificationStatusName: String = "UNVERIFIED",
        createdAtMs: Int64 = 0,
        updatedAtMs: Int64 = 0
    ) {
        self.riskId = riskId
        self.description = description
        self.relatedEntityName = relatedEntityName
        self.severityName = severityName
        self.sessionId = sessionId
        self.sourceTranscriptId = sourceTranscriptId
        self.confidence = confidence
        self.verificationStatusName = verificationStatusName
        self.createdAtMs = createdAtMs
        self.updatedAtMs = updatedAtMs
    }
}

public struct RemoteFinancialDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { financialId }
    public let financialId: String
    public let metricTypeName: String
    public let amountValue: Double?
    public let currency: String
    public let rawAmountText: String
    public let periodLabel: String?
    public let relatedEntityName: String?
    public let statementKindName: String
    public let originalStatement: String
    public let sessionId: String
    public let sourceTranscriptId: String
    public let confidence: Float
    public let verificationStatusName: String
    public let createdAtMs: Int64
    public let updatedAtMs: Int64

    public init(
        financialId: String,
        metricTypeName: String = "OTHER",
        amountValue: Double? = nil,
        currency: String = "",
        rawAmountText: String = "",
        periodLabel: String? = nil,
        relatedEntityName: String? = nil,
        statementKindName: String = "TENTATIVE",
        originalStatement: String = "",
        sessionId: String = "",
        sourceTranscriptId: String = "",
        confidence: Float = 0.7,
        verificationStatusName: String = "UNVERIFIED",
        createdAtMs: Int64 = 0,
        updatedAtMs: Int64 = 0
    ) {
        self.financialId = financialId
        self.metricTypeName = metricTypeName
        self.amountValue = amountValue
        self.currency = currency
        self.rawAmountText = rawAmountText
        self.periodLabel = periodLabel
        self.relatedEntityName = relatedEntityName
        self.statementKindName = statementKindName
        self.originalStatement = originalStatement
        self.sessionId = sessionId
        self.sourceTranscriptId = sourceTranscriptId
        self.confidence = confidence
        self.verificationStatusName = verificationStatusName
        self.createdAtMs = createdAtMs
        self.updatedAtMs = updatedAtMs
    }
}

public struct RemoteOpenQuestionDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { questionId }
    public let questionId: String
    public let questionText: String
    public let isAnswered: Bool
    public let answerSummary: String?
    public let responsibleName: String?
    public let sessionId: String
    public let sourceTranscriptId: String
    public let confidence: Float
    public let verificationStatusName: String
    public let createdAtMs: Int64
    public let updatedAtMs: Int64

    public init(
        questionId: String,
        questionText: String = "",
        isAnswered: Bool = false,
        answerSummary: String? = nil,
        responsibleName: String? = nil,
        sessionId: String = "",
        sourceTranscriptId: String = "",
        confidence: Float = 0.7,
        verificationStatusName: String = "EXTRACTED",
        createdAtMs: Int64 = 0,
        updatedAtMs: Int64 = 0
    ) {
        self.questionId = questionId
        self.questionText = questionText
        self.isAnswered = isAnswered
        self.answerSummary = answerSummary
        self.responsibleName = responsibleName
        self.sessionId = sessionId
        self.sourceTranscriptId = sourceTranscriptId
        self.confidence = confidence
        self.verificationStatusName = verificationStatusName
        self.createdAtMs = createdAtMs
        self.updatedAtMs = updatedAtMs
    }
}

public struct RemotePersonDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { personId }
    public let personId: String
    public let canonicalName: String
    public let organization: String
    public let designation: String
    public let roleLabel: String
    public let relationshipToPrincipal: String
    public let isPrincipal: Bool
    public let hasEnrolledVoice: Bool
    public let mentionCount: Int
    public let lastInteractionAtMs: Int64
    public let verificationStatusName: String
    public let updatedAtMs: Int64

    public init(
        personId: String,
        canonicalName: String = "",
        organization: String = "",
        designation: String = "",
        roleLabel: String = "",
        relationshipToPrincipal: String = "",
        isPrincipal: Bool = false,
        hasEnrolledVoice: Bool = false,
        mentionCount: Int = 1,
        lastInteractionAtMs: Int64 = 0,
        verificationStatusName: String = "EXTRACTED",
        updatedAtMs: Int64 = 0
    ) {
        self.personId = personId
        self.canonicalName = canonicalName
        self.organization = organization
        self.designation = designation
        self.roleLabel = roleLabel
        self.relationshipToPrincipal = relationshipToPrincipal
        self.isPrincipal = isPrincipal
        self.hasEnrolledVoice = hasEnrolledVoice
        self.mentionCount = mentionCount
        self.lastInteractionAtMs = lastInteractionAtMs
        self.verificationStatusName = verificationStatusName
        self.updatedAtMs = updatedAtMs
    }
}

public struct RemoteCompanyDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { companyId }
    public let companyId: String
    public let canonicalName: String
    public let industry: String
    public let businessModel: String
    public let revenueSummary: String
    public let valuationSummary: String
    public let mentionCount: Int
    public let lastMentionedAtMs: Int64
    public let verificationStatusName: String
    public let updatedAtMs: Int64

    public init(
        companyId: String,
        canonicalName: String = "",
        industry: String = "",
        businessModel: String = "",
        revenueSummary: String = "",
        valuationSummary: String = "",
        mentionCount: Int = 1,
        lastMentionedAtMs: Int64 = 0,
        verificationStatusName: String = "EXTRACTED",
        updatedAtMs: Int64 = 0
    ) {
        self.companyId = companyId
        self.canonicalName = canonicalName
        self.industry = industry
        self.businessModel = businessModel
        self.revenueSummary = revenueSummary
        self.valuationSummary = valuationSummary
        self.mentionCount = mentionCount
        self.lastMentionedAtMs = lastMentionedAtMs
        self.verificationStatusName = verificationStatusName
        self.updatedAtMs = updatedAtMs
    }
}

public struct RemoteRelationshipDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { relationshipId }
    public let relationshipId: String
    public let fromEntityTypeName: String
    public let fromEntityId: String
    public let fromEntityName: String
    public let toEntityTypeName: String
    public let toEntityId: String
    public let toEntityName: String
    public let relationshipTypeName: String
    public let description: String
    public let confidence: Float
    public let updatedAtMs: Int64

    public init(
        relationshipId: String,
        fromEntityTypeName: String = "PERSON",
        fromEntityId: String = "",
        fromEntityName: String = "",
        toEntityTypeName: String = "COMPANY",
        toEntityId: String = "",
        toEntityName: String = "",
        relationshipTypeName: String = "OTHER",
        description: String = "",
        confidence: Float = 0.75,
        updatedAtMs: Int64 = 0
    ) {
        self.relationshipId = relationshipId
        self.fromEntityTypeName = fromEntityTypeName
        self.fromEntityId = fromEntityId
        self.fromEntityName = fromEntityName
        self.toEntityTypeName = toEntityTypeName
        self.toEntityId = toEntityId
        self.toEntityName = toEntityName
        self.relationshipTypeName = relationshipTypeName
        self.description = description
        self.confidence = confidence
        self.updatedAtMs = updatedAtMs
    }
}

public struct RemoteDailyBriefingPriorityDto: Codable, Sendable, Equatable, Identifiable {
    public var id: String { "\(categoryLabel)-\(title)" }
    public let title: String
    public let detail: String
    public let categoryLabel: String
    public let sessionId: String?
    public let isUrgent: Bool

    public init(
        title: String,
        detail: String,
        categoryLabel: String,
        sessionId: String? = nil,
        isUrgent: Bool = false
    ) {
        self.title = title
        self.detail = detail
        self.categoryLabel = categoryLabel
        self.sessionId = sessionId
        self.isUrgent = isUrgent
    }
}

public struct RemoteDailyBriefingDto: Codable, Sendable, Equatable {
    public let generatedAtMs: Int64
    public let dateLabel: String
    public let topPriorities: [RemoteDailyBriefingPriorityDto]
    public let overdueCount: Int
    public let pendingCommitmentsCount: Int
    public let upcomingDeadlinesCount: Int
    public let unresolvedDecisionsCount: Int
    public let followUpPeopleCount: Int
    public let activeOpportunitiesCount: Int
    public let emergingRisksCount: Int
    public let recentMeetingsCount: Int
    public let markdownBody: String

    public init(
        generatedAtMs: Int64 = 0,
        dateLabel: String = "",
        topPriorities: [RemoteDailyBriefingPriorityDto] = [],
        overdueCount: Int = 0,
        pendingCommitmentsCount: Int = 0,
        upcomingDeadlinesCount: Int = 0,
        unresolvedDecisionsCount: Int = 0,
        followUpPeopleCount: Int = 0,
        activeOpportunitiesCount: Int = 0,
        emergingRisksCount: Int = 0,
        recentMeetingsCount: Int = 0,
        markdownBody: String = ""
    ) {
        self.generatedAtMs = generatedAtMs
        self.dateLabel = dateLabel
        self.topPriorities = topPriorities
        self.overdueCount = overdueCount
        self.pendingCommitmentsCount = pendingCommitmentsCount
        self.upcomingDeadlinesCount = upcomingDeadlinesCount
        self.unresolvedDecisionsCount = unresolvedDecisionsCount
        self.followUpPeopleCount = followUpPeopleCount
        self.activeOpportunitiesCount = activeOpportunitiesCount
        self.emergingRisksCount = emergingRisksCount
        self.recentMeetingsCount = recentMeetingsCount
        self.markdownBody = markdownBody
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
    public let protocolVersion: Int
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
    public let syncTier: SovereignSyncTier
    public let hasMoreTranscripts: Bool
    public let speakerTurns: [RemoteSpeakerTurnDto]
    public let bookmarks: [RemoteSessionBookmarkDto]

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
        tombstones: [RemoteTombstoneDto] = [],
        protocolVersion: Int = 2,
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
        syncTier: SovereignSyncTier = .full,
        hasMoreTranscripts: Bool = false,
        speakerTurns: [RemoteSpeakerTurnDto] = [],
        bookmarks: [RemoteSessionBookmarkDto] = []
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
        self.protocolVersion = protocolVersion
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
        self.syncTier = syncTier
        self.hasMoreTranscripts = hasMoreTranscripts
        self.speakerTurns = speakerTurns
        self.bookmarks = bookmarks
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.latestRevision = try c.decode(Int64.self, forKey: .latestRevision)
        self.fullSnapshot = try c.decodeIfPresent(Bool.self, forKey: .fullSnapshot) ?? false
        self.serverTimeMs = try c.decodeIfPresent(Int64.self, forKey: .serverTimeMs) ?? 0
        self.sessions = try c.decodeIfPresent([RemoteSessionDto].self, forKey: .sessions) ?? []
        self.segments = try c.decodeIfPresent([RemoteSegmentDto].self, forKey: .segments) ?? []
        self.transcripts = try c.decodeIfPresent([RemoteTranscriptDto].self, forKey: .transcripts) ?? []
        self.memories = try c.decodeIfPresent([RemoteMemoryDto].self, forKey: .memories) ?? []
        self.entities = try c.decodeIfPresent([RemoteEntityDto].self, forKey: .entities) ?? []
        self.crossRefs = try c.decodeIfPresent([RemoteCrossRefDto].self, forKey: .crossRefs) ?? []
        self.tasks = try c.decodeIfPresent([RemoteTaskDto].self, forKey: .tasks) ?? []
        self.summaries = try c.decodeIfPresent([RemoteSummaryDto].self, forKey: .summaries) ?? []
        self.askHistory = try c.decodeIfPresent([RemoteAskAuditDto].self, forKey: .askHistory) ?? []
        self.tombstones = try c.decodeIfPresent([RemoteTombstoneDto].self, forKey: .tombstones) ?? []
        self.protocolVersion = try c.decodeIfPresent(Int.self, forKey: .protocolVersion) ?? 1
        self.conversationSessions = try c.decodeIfPresent([RemoteConversationSessionDto].self, forKey: .conversationSessions) ?? []
        self.commitments = try c.decodeIfPresent([RemoteCommitmentDto].self, forKey: .commitments) ?? []
        self.decisions = try c.decodeIfPresent([RemoteDecisionDto].self, forKey: .decisions) ?? []
        self.opportunities = try c.decodeIfPresent([RemoteOpportunityDto].self, forKey: .opportunities) ?? []
        self.risks = try c.decodeIfPresent([RemoteRiskDto].self, forKey: .risks) ?? []
        self.financials = try c.decodeIfPresent([RemoteFinancialDto].self, forKey: .financials) ?? []
        self.openQuestions = try c.decodeIfPresent([RemoteOpenQuestionDto].self, forKey: .openQuestions) ?? []
        self.people = try c.decodeIfPresent([RemotePersonDto].self, forKey: .people) ?? []
        self.companies = try c.decodeIfPresent([RemoteCompanyDto].self, forKey: .companies) ?? []
        self.relationships = try c.decodeIfPresent([RemoteRelationshipDto].self, forKey: .relationships) ?? []
        self.dailyBriefing = try c.decodeIfPresent(RemoteDailyBriefingDto.self, forKey: .dailyBriefing)
        self.syncTier = try c.decodeIfPresent(SovereignSyncTier.self, forKey: .syncTier) ?? .full
        self.hasMoreTranscripts = try c.decodeIfPresent(Bool.self, forKey: .hasMoreTranscripts) ?? false
        self.speakerTurns = try c.decodeIfPresent([RemoteSpeakerTurnDto].self, forKey: .speakerTurns) ?? []
        self.bookmarks = try c.decodeIfPresent([RemoteSessionBookmarkDto].self, forKey: .bookmarks) ?? []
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
    case loadAllModels = "LOAD_ALL_MODELS"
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
    case setAutoLoadAllModels = "SET_AUTO_LOAD_ALL_MODELS"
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
    public let supportsThinking: Bool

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
        errorMessage: String? = nil,
        supportsThinking: Bool = false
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
        self.supportsThinking = supportsThinking
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.modelId = try c.decode(String.self, forKey: .modelId)
        self.categoryName = try c.decode(String.self, forKey: .categoryName)
        self.displayName = try c.decode(String.self, forKey: .displayName)
        self.recommendedTier = try c.decode(String.self, forKey: .recommendedTier)
        self.isPresent = try c.decode(Bool.self, forKey: .isPresent)
        self.isLoaded = try c.decode(Bool.self, forKey: .isLoaded)
        self.sizeBytes = try c.decode(Int64.self, forKey: .sizeBytes)
        self.approxDownloadMb = try c.decode(Int.self, forKey: .approxDownloadMb)
        self.requiresHfToken = try c.decodeIfPresent(Bool.self, forKey: .requiresHfToken) ?? false
        self.isVirtualSharedLlm = try c.decodeIfPresent(Bool.self, forKey: .isVirtualSharedLlm) ?? false
        self.downloadState = try c.decodeIfPresent(String.self, forKey: .downloadState) ?? "IDLE"
        self.downloadProgress = try c.decodeIfPresent(Float.self, forKey: .downloadProgress) ?? 0
        self.bytesDownloaded = try c.decodeIfPresent(Int64.self, forKey: .bytesDownloaded) ?? 0
        self.totalBytes = try c.decodeIfPresent(Int64.self, forKey: .totalBytes) ?? 0
        self.errorMessage = try c.decodeIfPresent(String.self, forKey: .errorMessage)
        self.supportsThinking = try c.decodeIfPresent(Bool.self, forKey: .supportsThinking) ?? false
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
    public let autoLoadAllModels: Bool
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
        autoLoadAllModels: Bool = false,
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
        self.autoLoadAllModels = autoLoadAllModels
        self.models = models
        self.timestampMs = timestampMs
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.activeProfileLabel = try c.decode(String.self, forKey: .activeProfileLabel)
        self.tierOverrideName = try c.decode(String.self, forKey: .tierOverrideName)
        self.detectedRamGb = try c.decode(Float.self, forKey: .detectedRamGb)
        self.totalPssMb = try c.decode(Int.self, forKey: .totalPssMb)
        self.hardPssLimitMb = try c.decode(Int.self, forKey: .hardPssLimitMb)
        self.freeStorageBytes = try c.decode(Int64.self, forKey: .freeStorageBytes)
        self.preferredLlmModelId = try c.decode(String.self, forKey: .preferredLlmModelId)
        self.activeAsrBackendId = try c.decode(String.self, forKey: .activeAsrBackendId)
        self.activeEmbeddingBackendId = try c.decode(String.self, forKey: .activeEmbeddingBackendId)
        self.hasHfToken = try c.decodeIfPresent(Bool.self, forKey: .hasHfToken) ?? false
        self.activeDownloadCount = try c.decodeIfPresent(Int.self, forKey: .activeDownloadCount) ?? 0
        self.autoLoadAllModels = try c.decodeIfPresent(Bool.self, forKey: .autoLoadAllModels) ?? false
        self.models = try c.decodeIfPresent([RemoteModelItemDto].self, forKey: .models) ?? []
        self.timestampMs = try c.decodeIfPresent(Int64.self, forKey: .timestampMs) ?? 0
    }

    public func isEquivalentIgnoringTelemetryNoise(to other: SovereignModelsStatePayload) -> Bool {
        activeProfileLabel == other.activeProfileLabel
            && tierOverrideName == other.tierOverrideName
            && hardPssLimitMb == other.hardPssLimitMb
            && preferredLlmModelId == other.preferredLlmModelId
            && activeAsrBackendId == other.activeAsrBackendId
            && activeEmbeddingBackendId == other.activeEmbeddingBackendId
            && hasHfToken == other.hasHfToken
            && activeDownloadCount == other.activeDownloadCount
            && autoLoadAllModels == other.autoLoadAllModels
            && models == other.models
            && abs(totalPssMb - other.totalPssMb) < 32
    }
}
