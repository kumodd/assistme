package com.personalai.protocol

import kotlinx.serialization.Serializable

@Serializable
enum class CaptureDeviceType {
    ANDROID,
    IPHONE,
    MACOS
}

@Serializable
enum class UnifiedRecordingMode(val displayName: String, val requiredDevice: CaptureDeviceType) {
    AMBIENT("Ambient", CaptureDeviceType.ANDROID),
    MEETING("Meeting", CaptureDeviceType.ANDROID),
    VOICE_JOURNAL("Voice Journal", CaptureDeviceType.IPHONE),
    QUICK_CAPTURE("Quick Capture", CaptureDeviceType.IPHONE);

    companion object {
        fun fromWire(raw: String?): UnifiedRecordingMode? {
            if (raw.isNullOrBlank()) return null
            return runCatching { valueOf(raw.trim().uppercase()) }.getOrNull()
        }
    }
}

@Serializable
enum class UnifiedSessionState {
    IDLE,
    REQUESTED,
    WAITING_FOR_USER_ACTION,
    STARTING,
    RECORDING,
    PAUSED,
    STOPPING,
    FINALIZING,
    SAVED_LOCALLY,
    TRANSFERRING,
    TRANSFERRED,
    PROCESSING,
    COMPLETED,
    FAILED;

    val isTerminalRecordingState: Boolean
        get() = this == SAVED_LOCALLY || this == TRANSFERRING || this == TRANSFERRED ||
            this == PROCESSING || this == COMPLETED || this == FAILED

    fun canResumeRecording(): Boolean = this == PAUSED
}

@Serializable
enum class AudioTransferState {
    NOT_APPLICABLE,
    QUEUED,
    TRANSFERRING,
    PAUSED_RETRY,
    TRANSFERRED,
    FAILED
}

@Serializable
enum class AudioProcessingState {
    NONE,
    PENDING_ASR,
    PROCESSING,
    COMPLETED,
    FAILED
}

object CaptureModePolicy {
    fun isDeviceAllowedForNewSession(mode: UnifiedRecordingMode, device: CaptureDeviceType): Boolean =
        mode.requiredDevice == device

    fun canAndroidCapture(modeName: String?): Boolean {
        val parsed = UnifiedRecordingMode.fromWire(modeName) ?: return false
        return parsed.requiredDevice == CaptureDeviceType.ANDROID
    }

    fun canIphoneCapture(modeName: String?): Boolean {
        val parsed = UnifiedRecordingMode.fromWire(modeName) ?: return false
        return parsed.requiredDevice == CaptureDeviceType.IPHONE
    }

    fun canMacosCapture(modeName: String?): Boolean {
        val parsed = UnifiedRecordingMode.fromWire(modeName) ?: return false
        return parsed == UnifiedRecordingMode.MEETING
    }

    fun canCompanionPushAudio(
        modeName: String?,
        captureDeviceName: String? = null,
        sourceDeviceId: String? = null
    ): Boolean {
        if (canIphoneCapture(modeName)) return true
        val parsed = UnifiedRecordingMode.fromWire(modeName) ?: return false
        if (parsed != UnifiedRecordingMode.MEETING) return false
        return captureDeviceName.equals(CaptureDeviceType.MACOS.name, ignoreCase = true) ||
            sourceDeviceId?.startsWith("mac_", ignoreCase = true) == true
    }
}

@Serializable
enum class SovereignCaptureAction {
    START,
    PAUSE_STANDBY,
    RESUME_STANDBY,
    STOP,
    SWITCH_MODE
}

@Serializable
data class SovereignCaptureControlPayload(
    val action: SovereignCaptureAction,
    val captureModeName: String? = null,
    val meetingTitle: String? = null,
    val meetingCategory: String? = null,
    val participantsCsv: String? = null,
    val sessionIdHint: String? = null,
    val protocolVersion: Int = 2
)

@Serializable
data class SovereignSwitchCaptureModePayload(
    val targetModeName: String,
    val newSessionId: String? = null,
    val meetingTitle: String? = null,
    val meetingCategory: String? = null,
    val participantsCsv: String? = null,
    val protocolVersion: Int = 2
)

@Serializable
enum class SovereignPipelineAction {
    RUN_PENDING_ASR,
    RETRY_SEGMENT_ASR,
    RETRY_ALL_FAILED_ASR,
    EXTRACT_MEMORIES,
    RETRY_FAILED_EXTRACTION,
    PURGE_EXPIRED_AUDIO,
    DELETE_SEGMENT_AUDIO,
    REFRESH_LOCAL_AI
}

@Serializable
data class RemotePipelineQueueItemDto(
    val sessionId: String,
    val sessionTitle: String = "",
    val stageName: String = "CAPTURED",
    val queuePosition: Int = 1,
    val estimatedSecondsRemaining: Int = 0,
    val progressFraction: Float = 0f
)

@Serializable
data class RemoteSpeakerTurnDto(
    val turnId: String,
    val sessionId: String,
    val segmentId: String? = null,
    val speakerLabel: String,
    val speakerDisplayName: String = "",
    val speakerProfileId: String? = null,
    val text: String = "",
    val startTimeMs: Long = 0L,
    val endTimeMs: Long = 0L,
    val confidence: Float = 0.8f,
    val sequenceIndex: Int = 0,
    val isUserCorrected: Boolean = false
)

@Serializable
data class RemoteSessionBookmarkDto(
    val bookmarkId: String,
    val sessionId: String,
    val timestampMs: Long = 0L,
    val relativeMs: Long = 0L,
    val label: String = "Highlight",
    val note: String = "",
    val createdAtMs: Long = 0L
)

@Serializable
enum class SovereignSyncTier {
    FULL,
    TIER1_EXEC,
    TIER2_TRANSCRIPTS
}

@Serializable
data class SovereignPipelineTriggerPayload(
    val action: SovereignPipelineAction,
    val segmentId: String? = null
)

@Serializable
data class SovereignLiveStatusPayload(
    val captureStateName: String,
    val sessionId: String? = null,
    val sessionClipsCount: Int = 0,
    val inputDeviceName: String = "Built-in Mic",
    val vadBackendLabel: String = "Silero ONNX",
    val interruptionReason: String? = null,
    val captureError: String? = null,
    val isTranscribing: Boolean = false,
    val isExtracting: Boolean = false,
    val activeSegmentSequence: Long? = null,
    val queuedCount: Int = 0,
    val lastProviderUsed: String? = null,
    val pipelineBackoffMessage: String? = null,
    val pipelineError: String? = null,
    val localAiStatusLabel: String = "Initializing Local AI",
    val localAiReady: Boolean = false,
    val activeLlmModelName: String? = null,
    val asrBackendId: String = "maya_transcribe",
    val asrScriptName: String = "CANONICAL",
    val asrLanguageName: String = "HINGLISH",
    val llmProviderName: String = "LOCAL_LITERT_LM",
    val autoTranscribe: Boolean = true,
    val autoExtractMemory: Boolean = true,
    val audioRetentionPolicyName: String = "DAYS_3",
    val vadThreshold: Float = 0.50f,
    val silenceTimeoutMs: Int = 1_600,
    val maxSegmentDurationMs: Int = 45_000,
    val audioSourceName: String = "VOICE_RECOGNITION",
    val useStreamingAsr: Boolean = true,
    val privacyKillSwitch: Boolean = false,
    val batteryPct: Int = -1,
    val isCharging: Boolean = false,
    val thermalStatus: Int = 0,
    val freeStorageBytes: Long = 0L,
    val totalStorageBytes: Long = 0L,
    val totalClipsCount: Int = 0,
    val pendingAsrCount: Int = 0,
    val failedAsrCount: Int = 0,
    val activeAudioChunkCount: Int = 0,
    val activeAudioBytes: Long = 0L,
    val vaultRevision: Long = 0L,
    val timestampMs: Long = 0L,
    val activeCaptureModeName: String? = null,
    val activeCaptureTitle: String? = null,
    val activeRecordingStateName: String? = null,
    val waitingForUserActionReason: String? = null,
    val waitingForUserActionModeName: String? = null,
    val waitingForUserActionTitle: String? = null,
    val activeSessionStartedAtMs: Long? = null,
    val micPermissionGranted: Boolean = true,
    val standbyReadyAfterStop: Boolean = false,
    val lastFinalizedSessionId: String? = null,
    val importedIphonePendingCount: Int = 0,
    val pipelineStageName: String? = null,
    val estimatedQueueSecondsRemaining: Int = 0,
    val thermalPaused: Boolean = false,
    val activeSessionBookmarkCount: Int = 0,
    val pipelineQueueItems: List<RemotePipelineQueueItemDto> = emptyList(),
    val textModelLoaded: Boolean = false,
    val loadedTextModelId: String? = null,
    val asrModelLoaded: Boolean = false,
    val embeddingModelLoaded: Boolean = false,
    val vaultTabEnabled: Boolean = true
)

@Serializable
data class SovereignLiveCaptionPayload(
    val segmentSequence: Long? = null,
    val text: String,
    val isFinal: Boolean = false,
    val providerName: String? = null,
    val timestampMs: Long = 0L
)

@Serializable
data class SovereignConfigUpdatePayload(
    val vadThreshold: Float? = null,
    val silenceTimeoutMs: Int? = null,
    val maxSegmentDurationMs: Int? = null,
    val audioSourceName: String? = null,
    val useStreamingAsr: Boolean? = null,
    val privacyKillSwitch: Boolean? = null,
    val asrLanguageName: String? = null,
    val asrBackendId: String? = null,
    val asrScriptName: String? = null,
    val llmProviderName: String? = null,
    val autoTranscribe: Boolean? = null,
    val autoExtractMemory: Boolean? = null,
    val audioRetentionPolicyName: String? = null,
    val vaultTabEnabled: Boolean? = null
)

@Serializable
data class AskPriorTurnDto(
    val question: String,
    val answer: String,
    val citedTranscriptIds: List<String> = emptyList(),
    val citedSessionIds: List<String> = emptyList(),
    val temporalLabel: String? = null
)

@Serializable
data class SovereignAskRequestPayload(
    val queryId: String,
    val question: String,
    val priorTurns: List<AskPriorTurnDto> = emptyList(),
    val sessionId: String? = null,
    val customSystemPrompt: String? = null,
    val toolPolicyMode: String? = null,
    val thinkingBudget: Int? = null,
    val preferredModelId: String? = null,
    val generalChatMode: Boolean = false,
    val attachedDocumentsContext: String? = null
)

@Serializable
data class SovereignAskCancelPayload(
    val queryId: String
)

@Serializable
data class SovereignCitedSourceDto(
    val sourceIndex: Int,
    val ownerType: String,
    val transcriptId: String,
    val memoryId: String? = null,
    val title: String,
    val snippet: String,
    val timestampMs: Long,
    val certainty: String = "EXPLICIT",
    val sessionId: String? = null,
    val sourceLabel: String? = null,
    val speakerLabel: String? = null,
    val relativeTimestampLabel: String? = null,
    val recordType: String? = null,
    val verificationLabel: String? = null,
    val sourceCaptureMode: String? = null
)

@Serializable
data class SovereignAskStreamEventPayload(
    val queryId: String,
    val chunkSeq: Int = 0,
    val deltaText: String = "",
    val isFinal: Boolean = false,
    val fullAnswer: String? = null,
    val citedSources: List<SovereignCitedSourceDto> = emptyList(),
    val followUpSuggestions: List<String> = emptyList(),
    val providerUsed: String? = null,
    val grounded: Boolean = true,
    val errorMessage: String? = null,
    val vaultRevision: Long = 0L,
    val detectedIntentLabel: String? = null,
    val retrievalChannelsUsed: List<String> = emptyList(),
    val stageLabel: String? = null,
    val stageCode: String? = null,
    val activeModelId: String? = null,
    val activeToolName: String? = null,
    val thinkingTokens: Int = 0,
    val thinkingDurationMs: Long = 0L,
    val elapsedMs: Long = 0L
)

@Serializable
data class SovereignVaultRevisionPayload(
    val latestRevision: Long,
    val reason: String = "update",
    val timestampMs: Long = 0L
)

@Serializable
enum class SovereignMutationType {
    CAPTURE_MANUAL_MEMORY,
    TOGGLE_PIN_MEMORY,
    EDIT_MEMORY,
    ARCHIVE_MEMORY,
    RESTORE_MEMORY,
    DELETE_MEMORY_PERMANENTLY,
    PROMOTE_MEMORY_TO_TASK,
    CREATE_MANUAL_TASK,
    EDIT_TASK,
    UPDATE_TASK_STATUS,
    UPDATE_TASK_PRIORITY,
    DELETE_SUMMARY,
    DELETE_ASK_HISTORY_ITEM,
    CLEAR_ASK_HISTORY,
    UPDATE_COMMITMENT_STATUS,
    UPDATE_DECISION_STATUS,
    UPDATE_OPPORTUNITY_STAGE,
    MARK_QUESTION_ANSWERED,
    BACKFILL_EXECUTIVE_RECORDS,
    ADD_SESSION_BOOKMARK,
    RENAME_SPEAKER_CLUSTER,
    EDIT_TRANSCRIPT_TEXT,
    UPDATE_COMMITMENT_OWNER,
    RENAME_SESSION
}

@Serializable
data class SovereignVaultMutationPayload(
    val mutationId: String,
    val type: SovereignMutationType,
    val memoryId: String? = null,
    val taskId: String? = null,
    val summaryId: String? = null,
    val queryId: String? = null,
    val title: String? = null,
    val content: String? = null,
    val categoryName: String? = null,
    val pinned: Boolean? = null,
    val createTask: Boolean? = null,
    val notes: String? = null,
    val dueLabel: String? = null,
    val priority: Int? = null,
    val taskStatusName: String? = null,
    val clientTimestampMs: Long = 0L,
    val entityId: String? = null,
    val statusName: String? = null,
    val attributionName: String? = null,
    val stageName: String? = null,
    val verificationStatusName: String? = null,
    val nextStep: String? = null,
    val sessionId: String? = null,
    val segmentId: String? = null,
    val transcriptId: String? = null,
    val turnId: String? = null,
    val timestampMs: Long? = null,
    val speakerLabel: String? = null,
    val ownerName: String? = null
)

@Serializable
data class SovereignMutationAckData(
    val mutationId: String,
    val vaultRevision: Long,
    val message: String = "OK"
)

@Serializable
enum class SovereignReportType {
    DAILY_DIGEST,
    WEEKLY_DIGEST,
    CONVERSATION_DIGEST,
    MEETING_DIGEST,
    PRODUCTIVITY_BRIEF,
    DAILY_EXECUTIVE_BRIEFING
}

@Serializable
data class SovereignReportRequestPayload(
    val reportType: SovereignReportType,
    val sessionId: String? = null,
    val templateKey: String? = null
)

@Serializable
data class SovereignReportResponsePayload(
    val reportType: SovereignReportType,
    val briefText: String? = null,
    val summaryId: String? = null,
    val vaultRevision: Long = 0L
)

@Serializable
data class SovereignSyncDeltaRequestPayload(
    val sinceRevision: Long = 0L,
    val sinceTimestampMs: Long = 0L,
    val preferL2cap: Boolean = true,
    val syncTier: SovereignSyncTier = SovereignSyncTier.FULL,
    val targetSessionId: String? = null
)

@Serializable
data class SovereignSyncDeltaResponsePayload(
    val latestRevision: Long,
    val transportMode: SyncTransportMode = SyncTransportMode.L2CAP_COC,
    val l2capPsm: Int? = null,
    val inlineGzipBase64: String? = null,
    val totalItemCount: Int = 0,
    val message: String = "OK",
    val protocolVersion: Int = 2,
    val payloadSha256: String? = null,
    val syncTier: SovereignSyncTier = SovereignSyncTier.FULL,
    val hasMoreTranscripts: Boolean = false
)

@Serializable
data class SovereignFetchAudioRequestPayload(
    val segmentId: String,
    val preferL2cap: Boolean = true
)

@Serializable
data class SovereignFetchAudioResponsePayload(
    val segmentId: String,
    val transportMode: SyncTransportMode = SyncTransportMode.L2CAP_COC,
    val l2capPsm: Int? = null,
    val wavSizeBytes: Long = 0L,
    val sha256Checksum: String = "",
    val message: String = "OK"
)

@Serializable
data class RemoteSessionDto(
    val sessionId: String,
    val deviceId: String,
    val firstSegmentAtMs: Long,
    val lastSegmentAtMs: Long,
    val segmentCount: Int
)

@Serializable
data class RemoteSegmentDto(
    val segmentId: String,
    val sessionId: String,
    val sequenceNumber: Long,
    val startTimestampMs: Long,
    val endTimestampMs: Long,
    val durationMs: Long,
    val wavSizeBytes: Long,
    val checksum: String,
    val syncedAtMs: Long,
    val asrStatusName: String,
    val asrError: String? = null,
    val audioDeleted: Boolean = false,
    val audioDeletedAtMs: Long? = null,
    val captureModeName: String = "AMBIENT",
    val sourceDeviceId: String = "sovereign_local",
    val transferStateName: String = "LOCAL"
)

@Serializable
data class RemoteTranscriptDto(
    val transcriptId: String,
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
    val memoryExtractionStatusName: String
)

@Serializable
data class RemoteMemoryDto(
    val memoryId: String,
    val categoryName: String,
    val title: String,
    val content: String,
    val sourceTranscriptId: String,
    val sourceSegmentId: String,
    val sessionId: String,
    val sourceTimestampMs: Long,
    val confidence: Float,
    val certaintyLevelName: String,
    val entitiesCsv: String = "",
    val extractedAtMs: Long,
    val isArchived: Boolean = false,
    val isPinned: Boolean = false,
    val updatedAtMs: Long = 0L
)

@Serializable
data class RemoteEntityDto(
    val entityId: String,
    val name: String,
    val normalizedName: String,
    val entityTypeName: String,
    val mentionCount: Int = 1,
    val lastMentionedMs: Long
)

@Serializable
data class RemoteCrossRefDto(
    val memoryId: String,
    val entityId: String
)

@Serializable
data class RemoteTaskDto(
    val taskId: String,
    val memoryId: String? = null,
    val sourceTranscriptId: String,
    val title: String,
    val notes: String,
    val dueAtMs: Long? = null,
    val dueLabel: String? = null,
    val statusName: String,
    val createdAtMs: Long,
    val priority: Int = 1
)

@Serializable
data class RemoteSummaryDto(
    val summaryId: String,
    val summaryTypeName: String,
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
    val tldr: String = "",
    val templateKey: String = "EXECUTIVE_BRIEF"
)

@Serializable
data class RemoteAskAuditDto(
    val queryId: String,
    val question: String,
    val answer: String,
    val citedTranscriptIdsJson: String,
    val citedMemoryIdsJson: String,
    val providerUsed: String,
    val createdAtMs: Long
)

@Serializable
data class RemoteTombstoneDto(
    val entityType: String,
    val entityId: String,
    val revision: Long,
    val deletedAtMs: Long
)

@Serializable
data class RemoteConversationSessionDto(
    val sessionId: String,
    val captureModeName: String,
    val title: String = "",
    val category: String = "",
    val participantsCsv: String = "",
    val consentConfirmed: Boolean = true,
    val preserveAudio: Boolean = false,
    val summaryId: String? = null,
    val diarizationStatusName: String = "PENDING",
    val diarizationNote: String = "",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val captureDeviceName: String = "ANDROID",
    val sourceDeviceId: String = "sovereign_local",
    val recordingStateName: String = "COMPLETED",
    val transferStateName: String = "NOT_APPLICABLE",
    val processingStateName: String = "COMPLETED",
    val startTimestampMs: Long = 0L,
    val endTimestampMs: Long? = null,
    val userContext: String = ""
)

@Serializable
data class IphoneAudioSegmentDescriptor(
    val segmentId: String,
    val sessionId: String,
    val sequenceNumber: Long,
    val startTimestampMs: Long,
    val endTimestampMs: Long,
    val durationMs: Long,
    val wavSizeBytes: Long,
    val sha256Checksum: String,
    val audioStreamRole: String? = null
)

@Serializable
data class RegisterIphoneAudioSessionRequestPayload(
    val sessionId: String,
    val captureModeName: String,
    val sourceDeviceId: String,
    val title: String = "",
    val userContext: String = "",
    val startTimestampMs: Long,
    val endTimestampMs: Long? = null,
    val segments: List<IphoneAudioSegmentDescriptor> = emptyList(),
    val preferL2cap: Boolean = true,
    val protocolVersion: Int = 2,
    val captureDeviceName: String? = null
)

@Serializable
data class RegisterIphoneAudioSessionResponsePayload(
    val sessionId: String,
    val accepted: Boolean,
    val transportMode: SyncTransportMode = SyncTransportMode.L2CAP_COC,
    val l2capPsm: Int? = null,
    val resumeOffsets: Map<String, Long> = emptyMap(),
    val alreadyCommittedSegmentIds: List<String> = emptyList(),
    val message: String = "OK"
)

@Serializable
data class PushAudioChunkGattRequestPayload(
    val sessionId: String,
    val segmentId: String,
    val byteOffset: Long,
    val totalBytes: Long,
    val sha256Checksum: String,
    val dataBase64: String,
    val isLastChunk: Boolean = false
)

@Serializable
data class PushAudioChunkGattResponsePayload(
    val sessionId: String,
    val segmentId: String,
    val acceptedBytes: Long,
    val committed: Boolean = false,
    val message: String = "OK"
)

@Serializable
data class CommitIphoneSegmentRequestPayload(
    val sessionId: String,
    val segmentId: String,
    val expectedSha256: String
)

@Serializable
data class CommitIphoneSegmentResponsePayload(
    val sessionId: String,
    val segmentId: String,
    val verified: Boolean,
    val alreadyCommitted: Boolean = false,
    val message: String = "OK"
)

@Serializable
data class RemoteCommitmentDto(
    val commitmentId: String,
    val ownerRoleName: String = "UNKNOWN",
    val ownerName: String = "",
    val recipientName: String? = null,
    val actionText: String = "",
    val dueAtMs: Long? = null,
    val dueLabel: String? = null,
    val statusName: String = "PENDING",
    val linkedTaskId: String? = null,
    val sessionId: String = "",
    val sourceTranscriptId: String = "",
    val confidence: Float = 0.7f,
    val verificationStatusName: String = "EXTRACTED",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

@Serializable
data class RemoteDecisionDto(
    val decisionId: String,
    val title: String = "",
    val description: String = "",
    val ownerName: String? = null,
    val participantsCsv: String = "",
    val supportingContext: String = "",
    val attributionTypeName: String = "DECISION",
    val statusName: String = "DECIDED",
    val sessionId: String = "",
    val sourceTranscriptId: String = "",
    val decidedAtMs: Long = 0L,
    val confidence: Float = 0.7f,
    val verificationStatusName: String = "EXTRACTED",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

@Serializable
data class RemoteOpportunityDto(
    val opportunityId: String,
    val title: String = "",
    val description: String = "",
    val opportunityTypeName: String = "INVESTMENT",
    val relatedEntityName: String? = null,
    val potentialValueText: String? = null,
    val nextStep: String? = null,
    val stageName: String = "MENTIONED",
    val sessionId: String = "",
    val sourceTranscriptId: String = "",
    val confidence: Float = 0.7f,
    val verificationStatusName: String = "UNVERIFIED",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

@Serializable
data class RemoteRiskDto(
    val riskId: String,
    val description: String = "",
    val relatedEntityName: String? = null,
    val severityName: String = "MEDIUM",
    val sessionId: String = "",
    val sourceTranscriptId: String = "",
    val confidence: Float = 0.7f,
    val verificationStatusName: String = "UNVERIFIED",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

@Serializable
data class RemoteFinancialDto(
    val financialId: String,
    val metricTypeName: String = "OTHER",
    val amountValue: Double? = null,
    val currency: String = "",
    val rawAmountText: String = "",
    val periodLabel: String? = null,
    val relatedEntityName: String? = null,
    val statementKindName: String = "TENTATIVE",
    val originalStatement: String = "",
    val sessionId: String = "",
    val sourceTranscriptId: String = "",
    val confidence: Float = 0.7f,
    val verificationStatusName: String = "UNVERIFIED",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

@Serializable
data class RemoteOpenQuestionDto(
    val questionId: String,
    val questionText: String = "",
    val isAnswered: Boolean = false,
    val answerSummary: String? = null,
    val responsibleName: String? = null,
    val sessionId: String = "",
    val sourceTranscriptId: String = "",
    val confidence: Float = 0.7f,
    val verificationStatusName: String = "EXTRACTED",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

@Serializable
data class RemotePersonDto(
    val personId: String,
    val canonicalName: String = "",
    val organization: String = "",
    val designation: String = "",
    val roleLabel: String = "",
    val relationshipToPrincipal: String = "",
    val isPrincipal: Boolean = false,
    val hasEnrolledVoice: Boolean = false,
    val mentionCount: Int = 1,
    val lastInteractionAtMs: Long = 0L,
    val verificationStatusName: String = "EXTRACTED",
    val updatedAtMs: Long = 0L
)

@Serializable
data class RemoteCompanyDto(
    val companyId: String,
    val canonicalName: String = "",
    val industry: String = "",
    val businessModel: String = "",
    val revenueSummary: String = "",
    val valuationSummary: String = "",
    val mentionCount: Int = 1,
    val lastMentionedAtMs: Long = 0L,
    val verificationStatusName: String = "EXTRACTED",
    val updatedAtMs: Long = 0L
)

@Serializable
data class RemoteRelationshipDto(
    val relationshipId: String,
    val fromEntityTypeName: String = "PERSON",
    val fromEntityId: String = "",
    val fromEntityName: String = "",
    val toEntityTypeName: String = "COMPANY",
    val toEntityId: String = "",
    val toEntityName: String = "",
    val relationshipTypeName: String = "OTHER",
    val description: String = "",
    val confidence: Float = 0.75f,
    val updatedAtMs: Long = 0L
)

@Serializable
data class RemoteDailyBriefingPriorityDto(
    val title: String,
    val detail: String,
    val categoryLabel: String,
    val sessionId: String? = null,
    val isUrgent: Boolean = false
)

@Serializable
data class RemoteDailyBriefingDto(
    val generatedAtMs: Long = 0L,
    val dateLabel: String = "",
    val topPriorities: List<RemoteDailyBriefingPriorityDto> = emptyList(),
    val overdueCount: Int = 0,
    val pendingCommitmentsCount: Int = 0,
    val upcomingDeadlinesCount: Int = 0,
    val unresolvedDecisionsCount: Int = 0,
    val followUpPeopleCount: Int = 0,
    val activeOpportunitiesCount: Int = 0,
    val emergingRisksCount: Int = 0,
    val recentMeetingsCount: Int = 0,
    val markdownBody: String = ""
)

@Serializable
data class SovereignSyncDeltaBundle(
    val latestRevision: Long,
    val fullSnapshot: Boolean = false,
    val serverTimeMs: Long = 0L,
    val sessions: List<RemoteSessionDto> = emptyList(),
    val segments: List<RemoteSegmentDto> = emptyList(),
    val transcripts: List<RemoteTranscriptDto> = emptyList(),
    val memories: List<RemoteMemoryDto> = emptyList(),
    val entities: List<RemoteEntityDto> = emptyList(),
    val crossRefs: List<RemoteCrossRefDto> = emptyList(),
    val tasks: List<RemoteTaskDto> = emptyList(),
    val summaries: List<RemoteSummaryDto> = emptyList(),
    val askHistory: List<RemoteAskAuditDto> = emptyList(),
    val tombstones: List<RemoteTombstoneDto> = emptyList(),
    val protocolVersion: Int = 2,
    val conversationSessions: List<RemoteConversationSessionDto> = emptyList(),
    val commitments: List<RemoteCommitmentDto> = emptyList(),
    val decisions: List<RemoteDecisionDto> = emptyList(),
    val opportunities: List<RemoteOpportunityDto> = emptyList(),
    val risks: List<RemoteRiskDto> = emptyList(),
    val financials: List<RemoteFinancialDto> = emptyList(),
    val openQuestions: List<RemoteOpenQuestionDto> = emptyList(),
    val people: List<RemotePersonDto> = emptyList(),
    val companies: List<RemoteCompanyDto> = emptyList(),
    val relationships: List<RemoteRelationshipDto> = emptyList(),
    val dailyBriefing: RemoteDailyBriefingDto? = null,
    val syncTier: SovereignSyncTier = SovereignSyncTier.FULL,
    val hasMoreTranscripts: Boolean = false,
    val speakerTurns: List<RemoteSpeakerTurnDto> = emptyList(),
    val bookmarks: List<RemoteSessionBookmarkDto> = emptyList()
)

@Serializable
enum class SovereignModelAction {
    LOAD_MODEL,
    LOAD_ALL_MODELS,
    UNLOAD_MODEL,
    UNLOAD_ALL_TRANSIENT,
    DOWNLOAD_MODEL,
    DOWNLOAD_ALL_MISSING,
    DOWNLOAD_RECOMMENDED_PACK,
    CANCEL_DOWNLOAD,
    DELETE_MODEL,
    SET_PREFERRED_LLM,
    SET_EMBEDDING_BACKEND,
    SET_DEVICE_TIER_OVERRIDE,
    SET_HF_TOKEN,
    SET_AUTO_LOAD_ALL_MODELS
}

@Serializable
data class SovereignModelActionRequestPayload(
    val action: SovereignModelAction,
    val modelId: String? = null,
    val categoryName: String? = null,
    val value: String? = null
)

@Serializable
data class RemoteModelItemDto(
    val modelId: String,
    val categoryName: String,
    val displayName: String,
    val recommendedTier: String,
    val isPresent: Boolean,
    val isLoaded: Boolean,
    val sizeBytes: Long,
    val approxDownloadMb: Int,
    val requiresHfToken: Boolean = false,
    val isVirtualSharedLlm: Boolean = false,
    val downloadState: String = "IDLE",
    val downloadProgress: Float = 0f,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val errorMessage: String? = null,
    val supportsThinking: Boolean = false
)

@Serializable
data class SovereignModelsStatePayload(
    val activeProfileLabel: String,
    val tierOverrideName: String,
    val detectedRamGb: Float,
    val totalPssMb: Int,
    val hardPssLimitMb: Int,
    val freeStorageBytes: Long,
    val preferredLlmModelId: String,
    val activeAsrBackendId: String,
    val activeEmbeddingBackendId: String,
    val hasHfToken: Boolean = false,
    val activeDownloadCount: Int = 0,
    val autoLoadAllModels: Boolean = false,
    val models: List<RemoteModelItemDto> = emptyList(),
    val timestampMs: Long = 0L
)
