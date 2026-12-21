@preconcurrency import CoreBluetooth
import Foundation
import Observation
import SunboProtocol
@preconcurrency import UserNotifications

public enum CompanionActivityPhase: String, Sendable, Equatable {
    case idle = "IDLE"
    case checkingModel = "CHECKING_MODEL"
    case downloadingModel = "DOWNLOADING_MODEL"
    case loadingModel = "LOADING_MODEL"
    case waitingForVault = "WAITING_FOR_VAULT"
    case searchingVault = "SEARCHING_VAULT"
    case executingTool = "EXECUTING_TOOL"
    case thinking = "THINKING"
    case generating = "GENERATING"
    case completed = "COMPLETED"
    case failed = "FAILED"

    public var title: String {
        switch self {
        case .idle: return "Ready"
        case .checkingModel: return "Checking model availability…"
        case .downloadingModel: return "Downloading model on Vault…"
        case .loadingModel: return "Loading model into RAM…"
        case .waitingForVault: return "Waiting for Sovereign Vault…"
        case .searchingVault: return "Searching Vault memory…"
        case .executingTool: return "Running Vault tool…"
        case .thinking: return "Reasoning…"
        case .generating: return "Writing answer…"
        case .completed: return "Done"
        case .failed: return "Action needed"
        }
    }

    public var stepIndex: Int {
        switch self {
        case .idle: return 0
        case .checkingModel, .downloadingModel, .loadingModel: return 0
        case .waitingForVault, .searchingVault: return 1
        case .executingTool, .thinking: return 2
        case .generating, .completed: return 3
        case .failed: return 0
        }
    }

    public var isActive: Bool {
        switch self {
        case .idle, .completed, .failed: return false
        default: return true
        }
    }

    public static func fromStageCode(_ code: String?) -> CompanionActivityPhase? {
        switch code?.uppercased() {
        case "CHECKING_MODEL": return .checkingModel
        case "DOWNLOADING_MODEL": return .downloadingModel
        case "LOADING_MODEL": return .loadingModel
        case "WAITING_FOR_VAULT": return .waitingForVault
        case "SEARCHING_VAULT": return .searchingVault
        case "EXECUTING_TOOL": return .executingTool
        case "THINKING": return .thinking
        case "GENERATING": return .generating
        case "COMPLETED": return .completed
        case "FAILED": return .failed
        default: return nil
        }
    }
}

public struct LiveAskActivityState: Sendable, Equatable {
    public var phase: CompanionActivityPhase = .idle
    public var detail: String = ""
    public var startedAt: Date = Date()
    public var activeModelId: String?
    public var activeToolName: String?
    public var thinkingTokens: Int = 0
    public var thinkingDurationMs: Int64 = 0
    public var elapsedMs: Int64 = 0
    public var errorMessage: String?

    public static let idle = LiveAskActivityState()
}

public struct PendingModelReadinessRequest: Identifiable, Sendable, Equatable {
    public let id: String
    public let sessionId: String?
    public let question: String
    public let extraInstruction: String?
    public let decision: ModelReadinessDecision
    public var isWaitingForDownload: Bool = false
    public let isTimelineAsk: Bool
    public let isGeneralChat: Bool

    public init(
        id: String = UUID().uuidString.lowercased(),
        sessionId: String?,
        question: String,
        extraInstruction: String?,
        decision: ModelReadinessDecision,
        isWaitingForDownload: Bool = false,
        isTimelineAsk: Bool = false,
        isGeneralChat: Bool = false
    ) {
        self.id = id
        self.sessionId = sessionId
        self.question = question
        self.extraInstruction = extraInstruction
        self.decision = decision
        self.isWaitingForDownload = isWaitingForDownload
        self.isTimelineAsk = isTimelineAsk
        self.isGeneralChat = isGeneralChat
    }
}

public struct AskAnswerState: Sendable, Equatable, Identifiable {
    public var id: String { queryId }
    public let queryId: String
    public let question: String
    public let answer: String
    public let citedSources: [SovereignCitedSourceDto]
    public let providerUsed: String
    public let grounded: Bool
    public let followUpSuggestions: [String]
    public let detectedIntentLabel: String?
    public let retrievalChannelsUsed: [String]
    public let activeModelId: String?
    public let thinkingTokens: Int
    public let thinkingDurationMs: Int64
    public let elapsedMs: Int64

    public init(
        queryId: String,
        question: String,
        answer: String,
        citedSources: [SovereignCitedSourceDto],
        providerUsed: String,
        grounded: Bool,
        followUpSuggestions: [String] = [],
        detectedIntentLabel: String? = nil,
        retrievalChannelsUsed: [String] = [],
        activeModelId: String? = nil,
        thinkingTokens: Int = 0,
        thinkingDurationMs: Int64 = 0,
        elapsedMs: Int64 = 0
    ) {
        self.queryId = queryId
        self.question = question
        self.answer = answer
        self.citedSources = citedSources
        self.providerUsed = providerUsed
        self.grounded = grounded
        self.followUpSuggestions = followUpSuggestions
        self.detectedIntentLabel = detectedIntentLabel
        self.retrievalChannelsUsed = retrievalChannelsUsed
        self.activeModelId = activeModelId
        self.thinkingTokens = thinkingTokens
        self.thinkingDurationMs = thinkingDurationMs
        self.elapsedMs = elapsedMs
    }
}

public struct RemoteSyncStatus: Sendable, Equatable {
    public var isSyncing: Bool = false
    public var lastSyncedRevision: Int64 = 0
    public var lastSyncedAt: Date?
    public var lastTransportLabel: String?
    public var lastSyncError: String?
    public var lastIntegrityVerified: Bool = false
    public var protocolVersion: Int = 2
    public var wasDuplicateSkipped: Bool = false
}

public enum VaultLinkHealth: Equatable, Sendable {
    case readyEncrypted
    case connecting
    case reconnecting
    case staleLink
    case disconnected
    case unpaired

    public var label: String {
        switch self {
        case .readyEncrypted: return "AES-256 Vault Ready"
        case .connecting: return "Linking Vault…"
        case .reconnecting: return "Reconnecting…"
        case .staleLink: return "Link Stale — Verifying"
        case .disconnected: return "Vault Disconnected"
        case .unpaired: return "Not Paired"
        }
    }
}

public enum MemoryVaultFilter: String, CaseIterable, Sendable {
    case active = "Active"
    case pinned = "Pinned"
    case archived = "Archived"
}

public struct UndoBannerState: Equatable {
    public let message: String
    public let undoActionLabel: String?
}

public struct JournalAndCaptureEntry: Identifiable, Sendable, Equatable {
    public var id: String { sessionId }
    public let sessionId: String
    public let mode: UnifiedRecordingMode
    public let captureDeviceName: String
    public let title: String
    public let userContext: String
    public let timestampMs: Int64
    public let totalDurationMs: Int64
    public let recordingStateLabel: String
    public let transferStateLabel: String
    public let processingStateLabel: String
    public let isPendingTransfer: Bool
    public let uploadProgressFraction: Float?
    public let stitchedTranscript: String
    public let segments: [MirroredSegmentWithTranscript]
    public let localSegmentCount: Int
    public let commitmentsCount: Int
    public let decisionsCount: Int
    public let relatedTasksCount: Int
}

/// Primary `@Observable` orchestrator for the iOS Sunbo Primary Companion app.
/// Coordinates CoreBluetooth Sovereign Vault link, incremental L2CAP/GATT delta sync into
/// SQLite3+FTS5, real-time BLE Ask Sunbo streaming, offline outbox replay, and on-demand WAV play.
@MainActor
@Observable
public final class RemoteSovereignController {
    // Pairing & Bluetooth State
    public var keyBundle: SunboIosKeyBundle
    public var bluetoothState: CBManagerState = .unknown
    public var bleState: BleConnectionState = .disconnected
    public var isScanning: Bool = false
    public var discoveredVaults: [DiscoveredSovereignVault] = []
    public var pairingVaultStableId: String? = nil
    public var pendingSas: PendingSovereignSas?
    public var lastBleError: String?
    public var lastPingRttMs: Int?

    // Live Sovereign Vault Telemetry & Sync
    public var liveStatus: SovereignLiveStatusPayload?
    public var liveCaption: SovereignLiveCaptionPayload?
    public var modelsState: SovereignModelsStatePayload?
    public var busyModelIds: Set<String> = []
    public var syncStatus = RemoteSyncStatus()

    // Local SQLite Mirror + Computed Insights
    public var snapshot: MirrorDatabaseSnapshot = .empty
    public var insights: SecondMindInsightsSnapshot = .empty

    // Remote Ask Sunbo
    public enum CompanionChatMode: String, CaseIterable, Sendable {
        case vault = "VAULT"
        case general = "GENERAL"
    }

    public var activeChatMode: CompanionChatMode = .vault
    public var streamingAskText: String = ""
    public var isAskingRemote: Bool = false
    public var askStageLabel: String?
    public var askPartialInterrupted: Bool = false
    public var liveAskActivity: LiveAskActivityState = .idle
    public var pendingModelReadiness: PendingModelReadinessRequest?
    public var latestAskAnswer: AskAnswerState?
    public var timelineAskAnswer: AskAnswerState?
    public var askSessionTurns: [AskAnswerState] = []
    public var generalChatTurns: [AskAnswerState] = []
    public var generalAttachedDocuments: [AttachedChatDocument] = []
    private var activeAskIsTimeline: Bool = false
    private var activeAskIsGeneralChat: Bool = false
    public var prefillAskQuestion: String?
    public var activeChatSessionId: String?

    // Model Station
    public private(set) var isTextModelLoaded: Bool = false
    public private(set) var loadedTextModelId: String? = nil
    public var autoLoadAllModelsOnVault: Bool = false
    public var isLoadingAllModels: Bool = false
    public var loadingAllProgressLabel: String?
    public private(set) var cachedModelStation: VaultModelStationSummary?
    public var modelStation: VaultModelStationSummary? {
        cachedModelStation
    }
    public var isVaultTabEnabledOnAndroid: Bool {
        liveStatus?.vaultTabEnabled ?? true
    }

    // Model Advisor & Thinking Preferences
    public var autoLoadDownloadedModel: Bool = UserDefaults.standard.object(forKey: "sunbo.companion.autoLoadModel") as? Bool ?? true {
        didSet { UserDefaults.standard.set(autoLoadDownloadedModel, forKey: "sunbo.companion.autoLoadModel") }
    }
    public var thinkingModePreference: ThinkingModePreference = ThinkingModePreference(rawValue: UserDefaults.standard.string(forKey: "sunbo.companion.thinkingMode") ?? "AUTO") ?? .auto {
        didSet { UserDefaults.standard.set(thinkingModePreference.rawValue, forKey: "sunbo.companion.thinkingMode") }
    }
    private var pendingDownloadWatchModelId: String?
    private var pendingAskRetryArgs: (sessionId: String?, question: String, extraInstruction: String?, isTimelineAsk: Bool, isGeneralChat: Bool)?
    private var receivedStreamEventForActiveAsk: Bool = false

    // Progressive Sync & Resilience
    public var isSyncingTier2Transcripts: Bool = false
    public var interruptedSyncMessage: String?
    public var isLinkStale: Bool = false
    public var isOutboxNearLimit: Bool = false

    // Remote AI Reports (Digests & Productivity Brief)
    public var aiBrief: String?
    public var isGeneratingReport: Bool = false

    // On-Demand Audio Fetch + Player
    public let audioPlayer: RemoteAudioPlayer
    public let iosRecorder: IosRecordingSessionManager
    public let iosTransferManager: IphoneAudioTransferManager
    public var fetchingAudioSegmentId: String?
    public var fetchingAudioProgress: Float = 0

    // Search & Filters
    public var audioSearchQuery: String = "" { didSet { refreshFtsTranscriptFilter() } }
    public var audioLanguageFilter: String = "ALL"
    public var audioModeFilter: String = "ALL"
    public var highlightedTranscriptId: String?
    public var highlightedMemoryId: String?
    public var memorySearchQuery: String = "" { didSet { refreshFtsMemoryFilter() } }
    public var memoryVaultFilter: MemoryVaultFilter = .active
    public var selectedMemoryCategory: String?
    public var selectedEntityFilter: String?
    private var ftsTranscriptIds: Set<String>?
    private var ftsMemoryIds: Set<String>?

    // Toast / Undo Notice
    public var banner: UndoBannerState?
    public var onSnapshotUpdated: ((MirrorDatabaseSnapshot) -> Void)?
    public var onLiveStatusUpdated: ((SovereignLiveStatusPayload) -> Void)?
    private var bannerUndoHandler: (() -> Void)?
    private var bannerDismissTask: Task<Void, Never>?

    // Notification Permission State (shared guidance; actively managed on iOS)
    public var notificationAuthorizationStatus: UNAuthorizationStatus = .notDetermined
    public var notificationBannersDisabled: Bool = false
    public var scheduledLocalReminderCount: Int = 0

    public var notificationPermissionGuidance: NotificationPermissionGuidance {
        let mapped: NotificationPermissionState
        switch notificationAuthorizationStatus {
        case .authorized: mapped = .authorized
        case .provisional: mapped = .provisional
        case .ephemeral: mapped = .ephemeral
        case .denied: mapped = .denied
        case .notDetermined: mapped = .notDetermined
        @unknown default: mapped = .notDetermined
        }
        #if os(macOS)
        return NotificationPermissionAdvisor.evaluate(state: mapped, bannersDisabled: notificationBannersDisabled, isMacOS: true)
        #else
        return NotificationPermissionAdvisor.evaluate(state: mapped, bannersDisabled: notificationBannersDisabled, isMacOS: false)
        #endif
    }

    private let credentialsStore: KeychainCredentialsStore
    private var mirrorStore: SovereignMirrorStore
    private let bleManager: SovereignBleCentralManager
    private var activeAskQueryId: String?
    public private(set) var activeAskQuestion: String = ""
    private var askTimeoutTask: Task<Void, Never>?
    private var watchdogTask: Task<Void, Never>?
    private var syncInFlight = false
    private var outboxFlushInFlight = false
    private var consecutiveWatchdogMisses = 0
    private var hasHydratedStatelessSession = false
    private var hasRequestedNotificationPermission = false
    private var interruptedDeltaBuffer: (cacheKey: String, data: Data)?

    public init(
        credentialsStore: KeychainCredentialsStore,
        mirrorStore: SovereignMirrorStore,
        bleManager: SovereignBleCentralManager,
        audioPlayer: RemoteAudioPlayer,
        iosRecorder: IosRecordingSessionManager,
        iosTransferManager: IphoneAudioTransferManager
    ) {
        self.credentialsStore = credentialsStore
        self.mirrorStore = mirrorStore
        self.bleManager = bleManager
        self.audioPlayer = audioPlayer
        self.iosRecorder = iosRecorder
        self.iosTransferManager = iosTransferManager
        let loadedBundle = credentialsStore.getOrCreateIdentity()
        self.keyBundle = loadedBundle
        self.syncStatus.lastSyncedRevision = loadedBundle.lastVaultRevision
        self.aiBrief = loadedBundle.cachedProductivityBrief

        iosRecorder.onWillActivateMicrophone = { [weak audioPlayer] in
            audioPlayer?.stop()
        }
        iosRecorder.onSessionFinalizedForTransfer = { [weak iosTransferManager] _ in
            iosTransferManager?.triggerUploadDrain()
        }
        wireBleCallbacks()
        iosTransferManager.onTransferCompletedDeltaSyncNeeded = { [weak self] in
            guard let self else { return }
            await self.syncDeltaNow(forceFull: false)
            await self.refreshLiveStatus()
        }
        Task {
            await rehydrateStatelessKeychainOutboxIfNeeded()
            await reloadMirrorSnapshot()
            if keyBundle.isPaired {
                bleManager.connectToPairedVault()
            }
            startForegroundWatchdog()
        }
    }

    public var isPaired: Bool { keyBundle.isPaired }
    public var isReady: Bool { bleState == .ready && !isLinkStale }

    public var linkHealth: VaultLinkHealth {
        if !isPaired { return .unpaired }
        if isLinkStale { return .staleLink }
        switch bleState {
        case .ready, .synchronizing:
            return .readyEncrypted
        case .connecting, .connected, .authenticating:
            return .connecting
        case .syncError, .disconnected:
            return .disconnected
        }
    }

    public func replaceMirrorStore(_ newStore: SovereignMirrorStore) async {
        self.mirrorStore = newStore
        await rehydrateStatelessKeychainOutboxIfNeeded()
        await reloadMirrorSnapshot()
        if isReady && keyBundle.isStatelessMode && !hasHydratedStatelessSession {
            await syncDeltaNow(forceFull: true)
        }
    }

    public var isAndroidSessionActive: Bool {
        let stateName = liveStatus?.captureStateName.uppercased() ?? ""
        return stateName == "STARTING" ||
            stateName == "LISTENING" ||
            stateName == "SPEECH_DETECTED" ||
            stateName == "TRAILING_SILENCE" ||
            stateName == "PAUSED_STANDBY" ||
            stateName == "AUDIO_SILENCED" ||
            stateName == "PLAYBACK_GATED"
    }

    /// True when native macOS ScreenCaptureKit Meeting Mode capture is active locally.
    public var isLocalMacMeetingActive: Bool = false

    /// Timestamp when the most recent native macOS Meeting capture stopped (used to ignore teardown residue).
    public var lastLocalMacMeetingEndedAt: Date? = nil

    /// True when either native macOS Meeting capture or Sovereign Vault Meeting capture is active.
    public var isAnyMeetingCaptureOngoing: Bool {
        isLocalMacMeetingActive || isAndroidMeetingCaptureOngoing
    }

    /// True strictly when Sovereign Vault is actively capturing a Meeting (not paused/standby or ambient).
    public var isAndroidMeetingCaptureOngoing: Bool {
        let stateName = liveStatus?.captureStateName.uppercased() ?? ""
        let activelyCapturing = stateName == "STARTING" ||
            stateName == "LISTENING" ||
            stateName == "SPEECH_DETECTED" ||
            stateName == "TRAILING_SILENCE" ||
            stateName == "AUDIO_SILENCED" ||
            stateName == "PLAYBACK_GATED"
        guard activelyCapturing else { return false }
        let mode = liveStatus?.activeCaptureModeName?.uppercased() ?? ""
        return mode == "MEETING"
    }

    public var isAndroidWaitingForArm: Bool {
        liveStatus?.captureStateName.uppercased() == "WAITING_FOR_USER_ACTION" ||
            liveStatus?.activeRecordingStateName?.uppercased() == "WAITING_FOR_USER_ACTION"
    }

    public var sessionLookupById: [String: RemoteConversationSessionDto] {
        Dictionary(snapshot.conversationSessions.map { ($0.sessionId, $0) }, uniquingKeysWith: { _, latest in latest })
    }

    /// Unified, session-grouped Voice Journal & Quick Capture timeline combining:
    ///  1. Offline / uploading local iPhone sessions (`IosAudioSessionDatabase`)
    ///  2. Android-synced `VOICE_JOURNAL` and `QUICK_CAPTURE` sessions with transcripts & executive records
    public var journalAndCaptureEntries: [JournalAndCaptureEntry] {
        let localById = Dictionary(iosRecorder.localSessions.map { ($0.sessionId, $0) }, uniquingKeysWith: { first, _ in first })
        let localSegsBySession = Dictionary(grouping: iosRecorder.localSegments, by: \.sessionId)
        let remoteJournalSessions = snapshot.conversationSessions.filter {
            let m = $0.captureModeName.uppercased()
            return m == "VOICE_JOURNAL" || m == "QUICK_CAPTURE"
        }
        let remoteById = Dictionary(remoteJournalSessions.map { ($0.sessionId, $0) }, uniquingKeysWith: { first, _ in first })

        let allIds = Set(localById.keys).union(remoteById.keys)
        var entries: [JournalAndCaptureEntry] = []
        for sid in allIds {
            let localSess = localById[sid]
            let remoteSess = remoteById[sid]
            let localSegs = (localSegsBySession[sid] ?? []).sorted { $0.sequenceNumber < $1.sequenceNumber }
            let remoteSegs = snapshot.segmentsWithTranscripts
                .filter { $0.segment.sessionId == sid }
                .sorted { $0.segment.sequenceNumber < $1.segment.sequenceNumber }

            let mode: UnifiedRecordingMode = {
                if let m = localSess?.captureMode { return m }
                if let rName = remoteSess?.captureModeName,
                   let parsed = UnifiedRecordingMode.fromWire(rName) {
                    return parsed
                }
                return .quickCapture
            }()
            guard mode == .voiceJournal || mode == .quickCapture else { continue }

            let deviceName = remoteSess?.captureDeviceName.nilIfEmpty
                ?? (localSess != nil ? "IPHONE" : "ANDROID")
            let rawTitle = (remoteSess?.title.nilIfEmpty ?? localSess?.title.nilIfEmpty ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let rawCtx = (remoteSess?.userContext.nilIfEmpty ?? localSess?.userContext.nilIfEmpty ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let displayTitle = rawTitle.isEmpty ? (rawCtx.isEmpty ? mode.displayName : rawCtx) : rawTitle

            let pendingLocal = localSegs.filter { !$0.committedOnAndroid }
            let isPendingTx = !pendingLocal.isEmpty
            let uploadProg: Float? = {
                guard isPendingTx else { return nil }
                let totalB = pendingLocal.reduce(Int64(0)) { $0 + max(1, $1.wavSizeBytes) }
                let sentB = pendingLocal.reduce(Int64(0)) { acc, seg in
                    if let active = iosTransferManager.activeProgressBySegment[seg.segmentId] {
                        return acc + Int64(Float(seg.wavSizeBytes) * active)
                    }
                    return acc + seg.uploadedBytes
                }
                return totalB > 0 ? min(1, max(0, Float(sentB) / Float(totalB))) : 0
            }()

            let stitched = remoteSegs
                .compactMap { $0.transcript?.text.trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty && $0 != "[Inaudible / No Speech Text]" }
                .joined(separator: " ")

            let localDurMs = localSegs.reduce(Int64(0)) { $0 + $1.durationMs }
            let remoteDurMs = remoteSegs.reduce(Int64(0)) { $0 + $1.segment.durationMs }
            let durMs = max(localDurMs, remoteDurMs)

            let txLabel: String = {
                if isPendingTx {
                    if iosTransferManager.isTransferring {
                        let pct = Int(((uploadProg ?? 0) * 100).rounded())
                        return "BLE Uploading \(pct)%"
                    }
                    return pendingLocal.contains(where: { $0.transferState == .pausedRetry }) ? "Queued (Retry)" : "Saved on iPhone"
                }
                if remoteSess != nil { return "Synced via BLE" }
                return localSess?.transferState.rawValue ?? "Saved Locally"
            }()

            let procLabel: String = {
                if isPendingTx { return "Awaiting Transfer" }
                let pendingRemote = remoteSegs.filter { $0.segment.asrStatusName == "PENDING" || $0.segment.asrStatusName == "PROCESSING" }.count
                if pendingRemote > 0 { return "Processing on Android" }
                if !stitched.isEmpty { return "Processed" }
                return remoteSess?.processingStateName ?? "Queued"
            }()

            let transcriptIds = Set(remoteSegs.compactMap { $0.transcript?.transcriptId })
            let commitmentsCount = snapshot.commitments.filter { $0.sessionId == sid }.count
            let decisionsCount = snapshot.decisions.filter { $0.sessionId == sid }.count
            let tasksCount = snapshot.tasks.filter { task in
                !task.sourceTranscriptId.isEmpty && transcriptIds.contains(task.sourceTranscriptId)
            }.count

            let ts = max(remoteSess?.updatedAtMs ?? 0, localSess?.updatedAtMs ?? 0)
            entries.append(JournalAndCaptureEntry(
                sessionId: sid,
                mode: mode,
                captureDeviceName: deviceName,
                title: displayTitle,
                userContext: rawCtx,
                timestampMs: ts,
                totalDurationMs: durMs,
                recordingStateLabel: localSess?.recordingState.rawValue ?? remoteSess?.recordingStateName ?? "COMPLETED",
                transferStateLabel: txLabel,
                processingStateLabel: procLabel,
                isPendingTransfer: isPendingTx,
                uploadProgressFraction: uploadProg,
                stitchedTranscript: stitched,
                segments: remoteSegs,
                localSegmentCount: localSegs.count,
                commitmentsCount: commitmentsCount,
                decisionsCount: decisionsCount,
                relatedTasksCount: tasksCount
            ))
        }
        return entries.sorted { $0.timestampMs > $1.timestampMs }
    }

    public var filteredSegments: [MirroredSegmentWithTranscript] {
        let q = audioSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let sessLookup = sessionLookupById
        let base = snapshot.segmentsWithTranscripts.filter { item in
            let seg = item.segment
            let tr = item.transcript
            let sess = sessLookup[seg.sessionId]
            let segMode = (sess?.captureModeName ?? seg.captureModeName).uppercased()
            let segDevice = (sess?.captureDeviceName ?? (seg.sourceDeviceId.lowercased().hasPrefix("iphone") || seg.sessionId.hasPrefix("ip_") ? "IPHONE" : "ANDROID")).uppercased()

            let langOk: Bool = switch audioLanguageFilter {
            case "EN": tr?.language.lowercased().hasPrefix("en") == true
            case "HI": tr?.language.lowercased().hasPrefix("hi") == true
            case "AUDIO_ONLY": !seg.audioDeleted
            case "FAILED": seg.asrStatusName == "FAILED"
            case "PENDING": seg.asrStatusName == "PENDING" || seg.asrStatusName == "PROCESSING"
            default: true
            }
            guard langOk else { return false }

            let modeOk: Bool = switch audioModeFilter {
            case "AMBIENT": segMode == "AMBIENT"
            case "MEETING": segMode == "MEETING"
            case "VOICE_JOURNAL": segMode == "VOICE_JOURNAL"
            case "QUICK_CAPTURE": segMode == "QUICK_CAPTURE"
            case "IPHONE": segDevice == "IPHONE"
            default: true
            }
            guard modeOk else { return false }

            if q.isEmpty { return true }
            if let ftsIds = ftsTranscriptIds, let tid = tr?.transcriptId, ftsIds.contains(tid) { return true }
            return tr?.text.lowercased().contains(q) == true ||
                sess?.title.lowercased().contains(q) == true ||
                "#\(seg.sequenceNumber)".contains(q)
        }
        if let hi = highlightedTranscriptId {
            return base.sorted { ($0.transcript?.transcriptId == hi ? 0 : 1) < ($1.transcript?.transcriptId == hi ? 0 : 1) }
        }
        return base
    }

    public var filteredMemories: [RemoteMemoryDto] {
        let base: [RemoteMemoryDto] = switch memoryVaultFilter {
        case .active: snapshot.activeMemories
        case .pinned: snapshot.activeMemories.filter(\.isPinned)
        case .archived: snapshot.archivedMemories
        }
        let q = memorySearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let filtered = base.filter { m in
            if let cat = selectedMemoryCategory, m.categoryName != cat { return false }
            if let ent = selectedEntityFilter?.lowercased(), !ent.isEmpty {
                let entMatch = m.entitiesCsv.lowercased().contains(ent)
                    || m.title.lowercased().contains(ent)
                    || m.content.lowercased().contains(ent)
                if !entMatch { return false }
            }
            if q.isEmpty { return true }
            if let ftsIds = ftsMemoryIds, ftsIds.contains(m.memoryId) { return true }
            return m.title.lowercased().contains(q)
                || m.content.lowercased().contains(q)
                || m.entitiesCsv.lowercased().contains(q)
        }
        if let hi = highlightedMemoryId {
            return filtered.sorted { ($0.memoryId == hi ? 0 : 1) < ($1.memoryId == hi ? 0 : 1) }
        }
        return filtered
    }

    // MARK: - Lifecycle & Bluetooth Pairing

    public func onAppBecameActive() {
        keyBundle = credentialsStore.getOrCreateIdentity()
        bleManager.setAppForegroundState(true)
        startForegroundWatchdog()
        #if os(iOS)
        refreshNotificationPermissionStatus(resyncRemindersIfAuthorized: true)
        #endif
        if keyBundle.isPaired {
            if bleState == .disconnected {
                bleManager.connectToPairedVault()
            } else if bleState == .ready {
                Task {
                    await flushOutboxQueue()
                    await syncDeltaNow(forceFull: false)
                    await refreshLiveStatus()
                }
            }
        }
    }

    public func onAppEnteredBackground() {
        // Pause foreground watchdog so iOS app suspension never falsely counts missed pings,
        // and let CoreBluetooth hold a zero-power non-expiring pending connect() if disconnected.
        watchdogTask?.cancel()
        watchdogTask = nil
        consecutiveWatchdogMisses = 0
        bleManager.setAppForegroundState(false)
    }

    public func startScan() {
        lastBleError = nil
        bleManager.startScan()
    }

    public func stopScan() { bleManager.stopScan() }
    public func beginPairing(_ vault: DiscoveredSovereignVault) {
        lastBleError = nil
        bleManager.beginPairing(peripheralUuid: vault.peripheralUuid, deviceTagHex: vault.deviceTagHex)
    }

    public func confirmSasAndSavePairing() {
        bleManager.confirmSasAndSavePairing()
        keyBundle = credentialsStore.getOrCreateIdentity()
    }

    public func cancelPendingPairing() { bleManager.cancelPendingPairing() }
    public func connectNow() { lastBleError = nil; bleManager.connectToPairedVault(forceReset: true) }
    public func disconnect() { bleManager.disconnect(userInitiated: true) }

    public func pingVault() {
        Task {
            let start = Date()
            let ok = await bleManager.watchdogPing()
            if ok {
                let rtt = Int(Date().timeIntervalSince(start) * 1000)
                lastPingRttMs = rtt
                showNotice("Sovereign Vault PONG • \(rtt) ms")
            } else {
                showNotice("Ping failed — check Bluetooth proximity")
            }
        }
    }

    public func unpairVault() {
        stopAskAi()
        audioPlayer.clearCache()
        bleManager.unpair()
        keyBundle = credentialsStore.getOrCreateIdentity()
        liveStatus = nil
        liveCaption = nil
        latestAskAnswer = nil
        askSessionTurns = []
        aiBrief = nil
        hasHydratedStatelessSession = false
        syncStatus = RemoteSyncStatus()
        clearAllLocalTaskReminders()
        Task {
            try? await mirrorStore.wipeAll()
            await reloadMirrorSnapshot()
        }
    }

    // MARK: - Live Capture, Pipeline & Config Controls

    /// Independent device-specific capture routing:
    ///  - ANDROID (`AMBIENT`, `MEETING`) & IPHONE (`VOICE_JOURNAL`, `QUICK_CAPTURE`) own separate
    ///    physical microphones and can record CONCURRENTLY.
    ///  - Starting or stopping iPhone Voice Journal / Quick Capture NEVER stops Android Ambient / Meeting
    ///    (and starting Android NEVER stops an active iPhone capture).
    public func startOrSwitchMode(
        _ targetMode: UnifiedRecordingMode,
        title: String = "",
        category: String = "",
        participantsCsv: String = "",
        userContext: String = ""
    ) async {
        switch targetMode.requiredDevice {
        case .android:
            await startAndroidRecording(
                targetMode,
                title: title,
                category: category,
                participantsCsv: participantsCsv
            )
        case .iphone:
            await startIphoneRecording(
                targetMode,
                title: title,
                userContext: userContext
            )
        case .macos:
            break
        }
    }

    public func startAndroidRecording(
        _ targetMode: UnifiedRecordingMode,
        title: String = "",
        category: String = "",
        participantsCsv: String = ""
    ) async {
        guard CaptureModePolicy.canAndroidCapture(modeName: targetMode.rawValue) else {
            showNotice("\(targetMode.displayName) records on iPhone mic only.")
            return
        }
        if isAndroidSessionActive {
            let currentAndroidMode = UnifiedRecordingMode.fromWire(liveStatus?.activeCaptureModeName)
            if currentAndroidMode == targetMode {
                if liveStatus?.captureStateName.uppercased() == "PAUSED_STANDBY" {
                    controlCapture(.resumeStandby)
                }
                return
            }
            await switchAndroidCaptureMode(
                targetMode: targetMode,
                title: title,
                category: category,
                participantsCsv: participantsCsv
            )
        } else {
            controlCapture(
                .start,
                captureMode: targetMode.rawValue,
                meetingTitle: title.nilIfEmpty,
                meetingCategory: category.nilIfEmpty,
                participantsCsv: participantsCsv.nilIfEmpty
            )
        }
    }

    public func startIphoneRecording(
        _ targetMode: UnifiedRecordingMode,
        title: String = "",
        userContext: String = ""
    ) async {
        guard CaptureModePolicy.canIphoneCapture(modeName: targetMode.rawValue) else {
            showNotice("\(targetMode.displayName) records on Android mic only.")
            return
        }
        do {
            _ = try await iosRecorder.startRecording(
                mode: targetMode,
                title: title,
                userContext: userContext
            )
        } catch {
            showNotice(error.localizedDescription)
        }
    }

    public func switchAndroidCaptureMode(
        targetMode: UnifiedRecordingMode,
        title: String = "",
        category: String = "",
        participantsCsv: String = ""
    ) async {
        guard CaptureModePolicy.canAndroidCapture(modeName: targetMode.rawValue) else {
            showNotice("\(targetMode.displayName) records on iPhone mic only.")
            return
        }
        guard isReady else {
            showNotice("Connect Android to start \(targetMode.displayName).")
            return
        }
        let payload = SovereignSwitchCaptureModePayload(
            targetModeName: targetMode.rawValue,
            meetingTitle: title.nilIfEmpty,
            meetingCategory: category.nilIfEmpty,
            participantsCsv: participantsCsv.nilIfEmpty
        )
        guard let jsonStr = encodeJson(payload) else { return }
        let ack = await bleManager.sendSovereignCommand(type: .svSwitchCaptureMode, payloadJson: jsonStr, timeoutSeconds: 12)
        if ack?.success != true {
            showNotice(ack?.message.nilIfEmpty ?? "Unable to switch Android recording mode.")
        }
        await refreshLiveStatus()
    }

    public func startQuickCaptureOneTap(context: String = "") async {
        await startIphoneRecording(.quickCapture, title: context, userContext: context)
    }

    public func pauseIphoneRecording() async {
        await iosRecorder.pauseRecording()
    }

    public func resumeIphoneRecording() async {
        do {
            try await iosRecorder.resumeRecording()
        } catch {
            showNotice(error.localizedDescription)
        }
    }

    public func stopIphoneRecording() async {
        _ = await iosRecorder.stopRecording()
        iosTransferManager.triggerUploadDrain()
    }

    public func triggerIphoneAudioUploadNow() {
        iosTransferManager.triggerUploadDrain(force: true)
    }

    public func controlCapture(
        _ action: SovereignCaptureAction,
        captureMode: String? = nil,
        meetingTitle: String? = nil,
        meetingCategory: String? = nil,
        participantsCsv: String? = nil
    ) {
        if action == .start || action == .switchMode {
            if let raw = captureMode, !CaptureModePolicy.canAndroidCapture(modeName: raw) {
                showNotice("\(raw) records natively on iPhone mic only.")
                return
            }
        }
        Task { @MainActor [weak self] in
            guard let self else { return }
            let cid = ObjectIdentifier(self)
            guard !ControllerGateState.captureInFlight.contains(cid) else { return }
            ControllerGateState.captureInFlight.insert(cid)
            defer { ControllerGateState.captureInFlight.remove(cid) }

            let payload = SovereignCaptureControlPayload(
                action: action,
                captureModeName: captureMode,
                meetingTitle: meetingTitle,
                meetingCategory: meetingCategory,
                participantsCsv: participantsCsv
            )
            guard let jsonStr = encodeJson(payload) else { return }
            let ack = await bleManager.sendSovereignCommand(type: .svControlCapture, payloadJson: jsonStr, timeoutSeconds: 10)
            if ack?.success == true {
                SunboHaptics.impact(action == .stop ? .rigid : .medium)
            } else {
                SunboHaptics.notification(.warning)
                showNotice(ack?.message.nilIfEmpty ?? "Android status: \(ack?.errorCode.rawValue ?? "Waiting")")
            }
            await refreshLiveStatus()
        }
    }

    public func triggerPipeline(_ action: SovereignPipelineAction, segmentId: String? = nil) {
        Task {
            guard let jsonStr = encodeJson(SovereignPipelineTriggerPayload(action: action, segmentId: segmentId)) else { return }
            let ack = await bleManager.sendSovereignCommand(type: .svTriggerPipeline, payloadJson: jsonStr, timeoutSeconds: 15)
            showNotice(ack?.message.nilIfEmpty ?? "Triggered on Sovereign Vault")
            await refreshLiveStatus()
            if action == .deleteSegmentAudio || action == .purgeExpiredAudio {
                await syncDeltaNow(forceFull: false)
            }
        }
    }

    public func updateRemoteConfig(_ update: SovereignConfigUpdatePayload) {
        Task {
            guard let jsonStr = encodeJson(update) else { return }
            let ack = await bleManager.sendSovereignCommand(type: .svUpdateConfig, payloadJson: jsonStr, timeoutSeconds: 10)
            if let dataJson = ack?.dataJson,
               let parsed = try? JSONDecoder().decode(SovereignLiveStatusPayload.self, from: Data(dataJson.utf8)) {
                liveStatus = parsed
            } else if ack?.success != true {
                showNotice(ack?.message ?? "Failed updating Vault setting")
            }
        }
    }

    public func refreshLiveStatus() async {
        guard isReady else { return }
        let ack = await bleManager.sendSovereignCommand(type: .svGetLiveStatus, payloadJson: "{}", timeoutSeconds: 8)
        if let dataJson = ack?.dataJson,
           let parsed = try? JSONDecoder().decode(SovereignLiveStatusPayload.self, from: Data(dataJson.utf8)) {
            applyLiveStatusIfChanged(parsed)
        }
    }

    // MARK: - Remote Vault AI Model Management (Load / Unload / Download / Delete / Tier)

    public func refreshRemoteModelsState() async {
        guard isReady else { return }
        let ack = await bleManager.sendSovereignCommand(type: .svGetModelsState, payloadJson: "{}", timeoutSeconds: 10)
        if let dataJson = ack?.dataJson,
           let parsed = try? JSONDecoder().decode(SovereignModelsStatePayload.self, from: Data(dataJson.utf8)) {
            modelsState = parsed
            syncLoadedModelFlagsFromModelsState(parsed)
        }
    }

    public func sendModelAction(
        _ request: SovereignModelActionRequestPayload,
        busyId: String? = nil,
        timeoutSeconds: TimeInterval = 45
    ) {
        guard isReady else {
            showNotice("Connect to Sovereign Vault over Bluetooth to manage AI models.")
            return
        }
        if let busyId { busyModelIds.insert(busyId) }
        Task {
            defer {
                if let busyId { self.busyModelIds.remove(busyId) }
            }
            guard let payloadJson = encodeJson(request) else { return }
            let ack = await bleManager.sendSovereignCommand(
                type: .svManageModel,
                payloadJson: payloadJson,
                timeoutSeconds: timeoutSeconds,
                retries: 1
            )
            if let dataJson = ack?.dataJson,
               let updated = try? JSONDecoder().decode(SovereignModelsStatePayload.self, from: Data(dataJson.utf8)) {
                modelsState = updated
                syncLoadedModelFlagsFromModelsState(updated)
            }
            if let msg = ack?.message, !msg.isEmpty {
                showNotice(msg)
            } else if ack?.success != true {
                showNotice("Model management command failed on Sovereign Vault.")
            }
            await refreshLiveStatus()
        }
    }

    public func loadRemoteModel(_ modelId: String, categoryName: String) {
        sendModelAction(SovereignModelActionRequestPayload(action: .loadModel, modelId: modelId, categoryName: categoryName), busyId: modelId, timeoutSeconds: 60)
    }

    public func unloadRemoteModel(_ modelId: String, categoryName: String) {
        sendModelAction(SovereignModelActionRequestPayload(action: .unloadModel, modelId: modelId, categoryName: categoryName), busyId: modelId, timeoutSeconds: 20)
    }

    public func unloadAllTransientRemoteModels() {
        sendModelAction(SovereignModelActionRequestPayload(action: .unloadAllTransient), busyId: "release_all", timeoutSeconds: 20)
    }

    public func downloadRemoteModel(_ modelId: String, customUrl: String? = nil) {
        sendModelAction(SovereignModelActionRequestPayload(action: .downloadModel, modelId: modelId, value: customUrl), busyId: modelId, timeoutSeconds: 20)
    }

    public func downloadRecommendedRemoteModels() {
        sendModelAction(SovereignModelActionRequestPayload(action: .downloadRecommendedPack), busyId: "pack_rec", timeoutSeconds: 20)
    }

    public func downloadAllMissingRemoteModels() {
        sendModelAction(SovereignModelActionRequestPayload(action: .downloadAllMissing), busyId: "pack_all", timeoutSeconds: 20)
    }

    public func cancelRemoteDownload(_ modelId: String? = nil) {
        sendModelAction(SovereignModelActionRequestPayload(action: .cancelDownload, modelId: modelId), busyId: modelId, timeoutSeconds: 15)
    }

    public func deleteRemoteModel(_ modelId: String) {
        sendModelAction(SovereignModelActionRequestPayload(action: .deleteModel, modelId: modelId), busyId: modelId, timeoutSeconds: 25)
    }

    public func setRemotePreferredLlm(_ modelId: String) {
        sendModelAction(SovereignModelActionRequestPayload(action: .setPreferredLlm, value: modelId), busyId: modelId, timeoutSeconds: 15)
    }

    public func setRemoteEmbeddingBackend(_ backendId: String) {
        sendModelAction(SovereignModelActionRequestPayload(action: .setEmbeddingBackend, value: backendId), busyId: backendId, timeoutSeconds: 15)
    }

    public func setRemoteDeviceTierOverride(_ overrideName: String) {
        sendModelAction(SovereignModelActionRequestPayload(action: .setDeviceTierOverride, value: overrideName), busyId: "tier", timeoutSeconds: 15)
    }

    public func setRemoteHfToken(_ token: String) {
        let clean = token.trimmingCharacters(in: .whitespacesAndNewlines)
        sendModelAction(SovereignModelActionRequestPayload(action: .setHfToken, value: clean.isEmpty ? nil : clean), busyId: "hf_token", timeoutSeconds: 15)
    }

    // MARK: - Remote Ask Sunbo (Live Streaming Over BLE)

    public func startNewGeneralChat() {
        generalChatTurns = []
        generalAttachedDocuments = []
        if activeAskIsGeneralChat {
            stopAskAi()
            askPartialInterrupted = false
            liveAskActivity = .idle
        } else if !isAskingRemote {
            askPartialInterrupted = false
            liveAskActivity = .idle
            activeAskQuestion = ""
        }
        showNotice("Started a fresh General & Docs chat.")
    }

    public func attachGeneralDocuments(urls: [URL]) {
        guard !urls.isEmpty else { return }
        var added = 0
        var skipped: [String] = []
        for url in urls {
            do {
                let doc = try AttachedDocumentExtractor.extract(from: url)
                if doc.extractedText.isEmpty {
                    skipped.append(doc.fileName)
                } else {
                    generalAttachedDocuments.removeAll { $0.fileName == doc.fileName && $0.byteSize == doc.byteSize }
                    generalAttachedDocuments.append(doc)
                    added += 1
                }
            } catch {
                skipped.append(url.lastPathComponent)
            }
        }
        if added > 0 {
            showNotice("Attached \(added) document\(added == 1 ? "" : "s") locally (zero cloud upload).")
        } else if !skipped.isEmpty {
            showNotice("Could not extract readable text from: \(skipped.joined(separator: ", ")).")
        }
    }

    public func attachGeneralPastedText(title: String, text: String) {
        guard let doc = AttachedDocumentExtractor.fromPastedText(title: title, text: text) else {
            showNotice("Paste some text first to attach it.")
            return
        }
        generalAttachedDocuments.removeAll { $0.fileName == doc.fileName && $0.byteSize == doc.byteSize }
        generalAttachedDocuments.append(doc)
        showNotice("Attached \"\(doc.fileName)\" locally (zero cloud upload).")
    }

    public func removeGeneralDocument(id: String) {
        generalAttachedDocuments.removeAll { $0.id == id }
    }

    public func clearGeneralDocuments() {
        generalAttachedDocuments = []
    }

    public func setVaultAutoLoadAllModels(_ enabled: Bool) {
        guard isReady else {
            showNotice("Connect to Sovereign Vault to update Auto-Load All Models.")
            return
        }
        autoLoadAllModelsOnVault = enabled
        sendModelAction(
            SovereignModelActionRequestPayload(
                action: .setAutoLoadAllModels,
                value: enabled ? "true" : "false"
            ),
            busyId: "auto_load_all",
            timeoutSeconds: 20
        )
    }

    public func loadAllDownloadedModelsTextFirst() {
        guard isReady, !isLoadingAllModels else { return }
        if let station = modelStation, station.allCoreLoaded {
            showNotice("All core models are already loaded.")
            return
        }
        isLoadingAllModels = true
        loadingAllProgressLabel = "Loading all models…"
        Task {
            defer {
                isLoadingAllModels = false
                loadingAllProgressLabel = nil
            }
            let req = SovereignModelActionRequestPayload(action: .loadAllModels)
            guard let payloadJson = encodeJson(req) else {
                showNotice("Failed encoding Load All command.")
                return
            }
            let ack = await bleManager.sendSovereignCommand(
                type: .svManageModel,
                payloadJson: payloadJson,
                timeoutSeconds: 180,
                retries: 0
            )
            if let dataJson = ack?.dataJson,
               let updated = try? JSONDecoder().decode(SovereignModelsStatePayload.self, from: Data(dataJson.utf8)) {
                modelsState = updated
                syncLoadedModelFlagsFromModelsState(updated)
            }
            await refreshLiveStatus()
            if let msg = ack?.message.nilIfEmpty {
                showNotice(msg)
            } else if ack?.success == true {
                showNotice("Loaded all installed Vault models.")
            } else {
                showNotice("Could not load all Vault models.")
            }
        }
    }

    public func askGeneralQuestion(_ rawQuestion: String) {
        let q = rawQuestion.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        guard isReady else {
            liveAskActivity = LiveAskActivityState(
                phase: .failed,
                detail: "Vault disconnected",
                startedAt: Date(),
                errorMessage: "Connect to Sovereign Vault over Bluetooth to use General & Docs chat."
            )
            showNotice("Connect to Sovereign Vault over Bluetooth to use General & Docs chat.")
            return
        }

        activeAskIsTimeline = false
        activeAskIsGeneralChat = true
        activeAskQuestion = q
        pendingAskRetryArgs = (sessionId: nil, question: q, extraInstruction: nil, isTimelineAsk: false, isGeneralChat: true)
        streamingAskText = ""
        askPartialInterrupted = false
        isAskingRemote = true
        askStageLabel = "Checking Text model…"
        liveAskActivity = LiveAskActivityState(
            phase: .checkingModel,
            detail: "Checking local Text AI model on Sovereign Vault",
            startedAt: Date()
        )

        let docsContext = AttachedDocumentExtractor.buildCombinedContext(from: generalAttachedDocuments)

        // Zero-wait fast path: skip model-status check when the live flag confirms Text model is already loaded.
        if isTextModelLoaded {
            let cachedModel = modelsState?.models.first(where: {
                $0.categoryName.uppercased() == "LLM" && !$0.isVirtualSharedLlm &&
                    ($0.modelId == loadedTextModelId || $0.isLoaded)
            })
            let activeId = loadedTextModelId ?? cachedModel?.modelId
            askStageLabel = "Writing answer…"
            liveAskActivity = LiveAskActivityState(
                phase: .generating,
                detail: activeId.map { "Generating with \($0)…" } ?? "Writing answer…",
                startedAt: Date(),
                activeModelId: activeId
            )
            Task {
                await dispatchAskQuestionOverBle(
                    sessionId: nil,
                    question: q,
                    extraInstruction: nil,
                    selectedModel: cachedModel,
                    generalChatMode: true,
                    attachedDocumentsContext: docsContext
                )
            }
            return
        }

        Task {
            if modelsState == nil {
                await refreshRemoteModelsState()
            }
            guard modelsState != nil else {
                await dispatchAskQuestionOverBle(
                    sessionId: nil,
                    question: q,
                    extraInstruction: nil,
                    selectedModel: nil,
                    generalChatMode: true,
                    attachedDocumentsContext: docsContext
                )
                return
            }

            let decision = VaultModelAdvisor.evaluate(
                prompt: q,
                modelsState: modelsState,
                isBleReady: isReady,
                preferredModelOverrideId: nil
            )
            switch decision {
            case .readyLoaded(let model, _, _, _):
                await dispatchAskQuestionOverBle(
                    sessionId: nil,
                    question: q,
                    extraInstruction: nil,
                    selectedModel: model,
                    generalChatMode: true,
                    attachedDocumentsContext: docsContext
                )
            case .downloadedNotLoaded(let model, _, _, _):
                // Automatically load the Text model first for General & Docs queries.
                liveAskActivity = LiveAskActivityState(
                    phase: .loadingModel,
                    detail: "Auto-loading Text model \(model.displayName)…",
                    startedAt: Date(),
                    activeModelId: model.modelId
                )
                await dispatchAskQuestionOverBle(
                    sessionId: nil,
                    question: q,
                    extraInstruction: nil,
                    selectedModel: model,
                    generalChatMode: true,
                    attachedDocumentsContext: docsContext
                )
            case .downloading(let model, _, let progress, let rationale):
                isAskingRemote = false
                askStageLabel = nil
                activeAskIsGeneralChat = false
                liveAskActivity = LiveAskActivityState(
                    phase: .downloadingModel,
                    detail: "\(rationale) (\(Int((progress * 100).rounded()))%)",
                    startedAt: Date(),
                    activeModelId: model.modelId
                )
                pendingDownloadWatchModelId = model.modelId
                pendingModelReadiness = PendingModelReadinessRequest(
                    sessionId: nil,
                    question: q,
                    extraInstruction: nil,
                    decision: decision,
                    isWaitingForDownload: true,
                    isTimelineAsk: false,
                    isGeneralChat: true
                )
            case .notDownloaded:
                isAskingRemote = false
                askStageLabel = nil
                activeAskIsGeneralChat = false
                liveAskActivity = .idle
                pendingModelReadiness = PendingModelReadinessRequest(
                    sessionId: nil,
                    question: q,
                    extraInstruction: nil,
                    decision: decision,
                    isTimelineAsk: false,
                    isGeneralChat: true
                )
            case .offline(_, let reason):
                isAskingRemote = false
                askStageLabel = nil
                activeAskIsGeneralChat = false
                liveAskActivity = LiveAskActivityState(
                    phase: .failed,
                    detail: reason,
                    startedAt: Date(),
                    errorMessage: reason
                )
                showNotice(reason)
            }
        }
    }

    public func askQuestion(_ rawQuestion: String, extraInstruction: String? = nil) {
        if activeChatMode == .general {
            askGeneralQuestion(rawQuestion)
        } else {
            activeAskIsGeneralChat = false
            askSessionQuestion(sessionId: activeChatSessionId, question: rawQuestion, extraInstruction: extraInstruction)
        }
    }

    public func askTimelineQuestion(sessionId: String?, question rawQuestion: String, extraInstruction: String? = nil) {
        activeAskIsTimeline = true
        askSessionQuestion(
            sessionId: sessionId,
            question: rawQuestion,
            extraInstruction: extraInstruction,
            includeMainChatHistory: false
        )
    }

    public func clearTimelineAskAnswer() {
        timelineAskAnswer = nil
        if activeAskIsTimeline {
            stopAskAi()
        }
    }

    public func askSessionQuestion(
        sessionId: String?,
        question rawQuestion: String,
        extraInstruction: String? = nil,
        includeMainChatHistory: Bool = true
    ) {
        let isTimeline = !includeMainChatHistory
        activeAskIsTimeline = isTimeline
        let q = rawQuestion.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        guard isReady else {
            liveAskActivity = LiveAskActivityState(
                phase: .failed,
                detail: "Vault disconnected",
                startedAt: Date(),
                errorMessage: "Connect to Sovereign Vault over Bluetooth to ask your local AI."
            )
            showNotice("Connect to Sovereign Vault over Bluetooth to ask your local AI.")
            return
        }

        activeAskQuestion = q
        pendingAskRetryArgs = (sessionId: sessionId, question: q, extraInstruction: extraInstruction, isTimelineAsk: isTimeline, isGeneralChat: false)
        streamingAskText = ""
        askPartialInterrupted = false
        isAskingRemote = true
        askStageLabel = "Checking model availability…"
        liveAskActivity = LiveAskActivityState(
            phase: .checkingModel,
            detail: "Inspecting local AI models on Sovereign Vault",
            startedAt: Date()
        )

        // Zero-wait fast path: skip model-status check when the live flag confirms Text model is already loaded.
        if isTextModelLoaded {
            let cachedModel = modelsState?.models.first(where: {
                $0.categoryName.uppercased() == "LLM" && !$0.isVirtualSharedLlm &&
                    ($0.modelId == loadedTextModelId || $0.isLoaded)
            })
            askStageLabel = "Searching Vault…"
            liveAskActivity = LiveAskActivityState(
                phase: .searchingVault,
                detail: "Searching synced meetings, notes & transcripts",
                startedAt: Date(),
                activeModelId: loadedTextModelId ?? cachedModel?.modelId
            )
            Task {
                await dispatchAskQuestionOverBle(
                    sessionId: sessionId,
                    question: q,
                    extraInstruction: extraInstruction,
                    selectedModel: cachedModel
                )
            }
            return
        }

        Task {
            // Fast-path clock/catalog queries bypass model checks & loading completely.
            if VaultModelAdvisor.isLikelyDeterministicFastPath(prompt: q) {
                await dispatchAskQuestionOverBle(
                    sessionId: sessionId,
                    question: q,
                    extraInstruction: extraInstruction,
                    selectedModel: modelsState?.models.first(where: { $0.categoryName.uppercased() == "LLM" && $0.isLoaded })
                )
                return
            }

            if modelsState == nil {
                await refreshRemoteModelsState()
            }

            // If model inventory hasn't synced over BLE yet, still dispatch directly —
            // Android Sovereign Vault handles model checks & loading inside runInteractiveAsk.
            guard modelsState != nil else {
                await dispatchAskQuestionOverBle(
                    sessionId: sessionId,
                    question: q,
                    extraInstruction: extraInstruction,
                    selectedModel: nil
                )
                return
            }

            let decision = VaultModelAdvisor.evaluate(
                prompt: q,
                modelsState: modelsState,
                isBleReady: isReady,
                preferredModelOverrideId: nil
            )

            switch decision {
            case .readyLoaded(let model, _, _, _):
                await dispatchAskQuestionOverBle(
                    sessionId: sessionId,
                    question: q,
                    extraInstruction: extraInstruction,
                    selectedModel: model
                )

            case .downloadedNotLoaded(let model, _, _, _):
                // Always auto-load Text LLM first when a query needs it; Android streams live LOADING_MODEL stages.
                liveAskActivity = LiveAskActivityState(
                    phase: .loadingModel,
                    detail: "Auto-loading Text model \(model.displayName) on Sovereign Vault…",
                    startedAt: Date(),
                    activeModelId: model.modelId
                )
                await dispatchAskQuestionOverBle(
                    sessionId: sessionId,
                    question: q,
                    extraInstruction: extraInstruction,
                    selectedModel: model
                )

            case .downloading(let model, _, let progress, let rationale):
                isAskingRemote = false
                askStageLabel = nil
                liveAskActivity = LiveAskActivityState(
                    phase: .downloadingModel,
                    detail: "\(rationale) (\(Int((progress * 100).rounded()))%)",
                    startedAt: Date(),
                    activeModelId: model.modelId
                )
                pendingDownloadWatchModelId = model.modelId
                pendingModelReadiness = PendingModelReadinessRequest(
                    sessionId: sessionId,
                    question: q,
                    extraInstruction: extraInstruction,
                    decision: decision,
                    isWaitingForDownload: true,
                    isTimelineAsk: isTimeline
                )

            case .notDownloaded:
                isAskingRemote = false
                askStageLabel = nil
                liveAskActivity = .idle
                pendingModelReadiness = PendingModelReadinessRequest(
                    sessionId: sessionId,
                    question: q,
                    extraInstruction: extraInstruction,
                    decision: decision,
                    isTimelineAsk: isTimeline
                )

            case .offline(_, let reason):
                isAskingRemote = false
                askStageLabel = nil
                liveAskActivity = LiveAskActivityState(
                    phase: .failed,
                    detail: reason,
                    startedAt: Date(),
                    errorMessage: reason
                )
                showNotice(reason)
            }
        }
    }

    public func confirmLoadModelForPendingAsk(_ request: PendingModelReadinessRequest, model: RemoteModelItemDto) {
        pendingModelReadiness = nil
        activeAskIsTimeline = request.isTimelineAsk
        activeAskIsGeneralChat = request.isGeneralChat
        isAskingRemote = true
        Task {
            await loadModelAndContinueAsk(
                model: model,
                sessionId: request.sessionId,
                question: request.question,
                extraInstruction: request.extraInstruction,
                isGeneralChat: request.isGeneralChat
            )
        }
    }

    public func confirmDownloadModelForPendingAsk(_ request: PendingModelReadinessRequest, model: RemoteModelItemDto) {
        pendingDownloadWatchModelId = model.modelId
        activeAskIsTimeline = request.isTimelineAsk
        downloadRemoteModel(model.modelId)
        var updated = request
        updated.isWaitingForDownload = true
        pendingModelReadiness = updated
        liveAskActivity = LiveAskActivityState(
            phase: .downloadingModel,
            detail: "Downloading \(model.displayName) on Sovereign Vault…",
            startedAt: Date(),
            activeModelId: model.modelId
        )
    }

    public func retryLastAsk() {
        guard let last = pendingAskRetryArgs else { return }
        if !isReady {
            connectNow()
            showNotice("Reconnecting to Sovereign Vault — tap Retry once linked.")
            return
        }
        if last.isGeneralChat {
            askGeneralQuestion(last.question)
            return
        }
        askSessionQuestion(
            sessionId: last.sessionId,
            question: last.question,
            extraInstruction: last.extraInstruction,
            includeMainChatHistory: !last.isTimelineAsk
        )
    }

    public func loadRemoteModelAndAwait(_ modelId: String, categoryName: String) async -> (Bool, String?) {
        guard isReady else { return (false, "Connect to Sovereign Vault first.") }
        busyModelIds.insert(modelId)
        defer { busyModelIds.remove(modelId) }
        let req = SovereignModelActionRequestPayload(action: .loadModel, modelId: modelId, categoryName: categoryName)
        guard let payloadJson = encodeJson(req) else { return (false, "Failed encoding model load command.") }
        let ack = await bleManager.sendSovereignCommand(
            type: .svManageModel,
            payloadJson: payloadJson,
            timeoutSeconds: 90,
            retries: 0
        )
        if let dataJson = ack?.dataJson,
           let updated = try? JSONDecoder().decode(SovereignModelsStatePayload.self, from: Data(dataJson.utf8)) {
            modelsState = updated
            syncLoadedModelFlagsFromModelsState(updated)
        }
        await refreshLiveStatus()
        if ack?.success == true {
            return (true, nil)
        }
        return (false, ack?.message.nilIfEmpty ?? "Model failed to load on Sovereign Vault.")
    }

    private func loadModelAndContinueAsk(
        model: RemoteModelItemDto,
        sessionId: String?,
        question: String,
        extraInstruction: String?,
        isGeneralChat: Bool = false
    ) async {
        askStageLabel = "Loading \(model.displayName)…"
        liveAskActivity = LiveAskActivityState(
            phase: .loadingModel,
            detail: "Loading \(model.displayName) into Sovereign Vault RAM…",
            startedAt: Date(),
            activeModelId: model.modelId
        )
        let (ok, err) = await loadRemoteModelAndAwait(model.modelId, categoryName: model.categoryName)
        if ok {
            let loadedModel = modelsState?.models.first(where: { $0.modelId == model.modelId }) ?? model
            if isGeneralChat {
                activeAskIsGeneralChat = true
                let docsContext = AttachedDocumentExtractor.buildCombinedContext(from: generalAttachedDocuments)
                await dispatchAskQuestionOverBle(
                    sessionId: nil,
                    question: question,
                    extraInstruction: nil,
                    selectedModel: loadedModel,
                    generalChatMode: true,
                    attachedDocumentsContext: docsContext
                )
            } else {
                await dispatchAskQuestionOverBle(
                    sessionId: sessionId,
                    question: question,
                    extraInstruction: extraInstruction,
                    selectedModel: loadedModel
                )
            }
        } else {
            isAskingRemote = false
            askStageLabel = nil
            activeAskIsGeneralChat = false
            liveAskActivity = LiveAskActivityState(
                phase: .failed,
                detail: "Model load failed",
                startedAt: Date(),
                activeModelId: model.modelId,
                errorMessage: err ?? "Could not load \(model.displayName)."
            )
            pendingModelReadiness = PendingModelReadinessRequest(
                sessionId: isGeneralChat ? nil : sessionId,
                question: question,
                extraInstruction: isGeneralChat ? nil : extraInstruction,
                decision: .downloadedNotLoaded(
                    model: model,
                    taskProfile: AskTaskProfile.classify(prompt: question),
                    rationale: "\(model.displayName) is downloaded, but loading failed. Free RAM or try another model.",
                    loadError: err
                ),
                isGeneralChat: isGeneralChat
            )
        }
    }

    private func dispatchAskQuestionOverBle(
        sessionId: String?,
        question q: String,
        extraInstruction: String?,
        selectedModel: RemoteModelItemDto?,
        generalChatMode: Bool = false,
        attachedDocumentsContext: String? = nil
    ) async {
        let qid = UUID().uuidString.lowercased()
        let startAt = Date()
        activeAskQueryId = qid
        activeAskQuestion = q
        receivedStreamEventForActiveAsk = false
        streamingAskText = ""
        askPartialInterrupted = false
        askStageLabel = "Waiting for Sovereign Vault…"
        liveAskActivity = LiveAskActivityState(
            phase: .waitingForVault,
            detail: selectedModel.map { "Sending request to \($0.displayName)…" } ?? "Sending request to Sovereign Vault…",
            startedAt: startAt,
            activeModelId: selectedModel?.modelId
        )

        askTimeoutTask?.cancel()
        askTimeoutTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(180))
            guard let self, self.activeAskQueryId == qid, self.isAskingRemote else { return }
            self.isAskingRemote = false
            self.askStageLabel = nil
            self.activeAskQueryId = nil
            self.askPartialInterrupted = !self.streamingAskText.isEmpty
            self.liveAskActivity = LiveAskActivityState(
                phase: .failed,
                detail: "Timed out waiting for Vault",
                startedAt: startAt,
                activeModelId: self.liveAskActivity.activeModelId,
                errorMessage: "Ask Sunbo timed out — verify Local AI runtime on Sovereign Vault."
            )
            self.showNotice("Ask Sunbo timed out — verify Local AI runtime on Sovereign Vault.")
        }

        let priorTurns: [AskPriorTurnDto] = if activeAskIsTimeline {
            []
        } else if generalChatMode {
            generalChatTurns.suffix(3).map { turn in
                AskPriorTurnDto(question: turn.question, answer: turn.answer)
            }
        } else {
            askSessionTurns.suffix(3).map { turn in
                AskPriorTurnDto(
                    question: turn.question,
                    answer: turn.answer,
                    citedTranscriptIds: Array(Set(turn.citedSources.map(\.transcriptId))),
                    citedSessionIds: Array(Set(turn.citedSources.compactMap(\.sessionId)))
                )
            }
        }
        let mergedInstructionParts = [
            keyBundle.effectiveCustomPromptInstructions.trimmingCharacters(in: .whitespacesAndNewlines),
            extraInstruction?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        ].filter { !$0.isEmpty }
        let mergedCustomPrompt = mergedInstructionParts.isEmpty ? nil : mergedInstructionParts.joined(separator: "\n")
        let toolPolicy = generalChatMode ? "NO_TOOLS" : keyBundle.effectiveAskToolPolicyMode
        let profile = AskTaskProfile.classify(prompt: q)
        let resolvedBudget = thinkingModePreference.resolvedBudget(for: selectedModel, profile: profile)

        guard let payloadJson = encodeJson(
            SovereignAskRequestPayload(
                queryId: qid,
                question: q,
                priorTurns: priorTurns,
                sessionId: generalChatMode ? nil : sessionId,
                customSystemPrompt: mergedCustomPrompt,
                toolPolicyMode: toolPolicy,
                thinkingBudget: selectedModel?.supportsThinking == true ? resolvedBudget : nil,
                preferredModelId: selectedModel?.modelId,
                generalChatMode: generalChatMode,
                attachedDocumentsContext: attachedDocumentsContext
            )
        ) else { return }

        let ack = await bleManager.sendSovereignCommand(type: .svAskQuestion, payloadJson: payloadJson, timeoutSeconds: 20, retries: 1)
        if ack?.success == false {
            askTimeoutTask?.cancel()
            isAskingRemote = false
            askStageLabel = nil
            activeAskQueryId = nil
            let err = ack?.message.nilIfEmpty ?? "Unable to send Ask Sunbo to Sovereign Vault."
            liveAskActivity = LiveAskActivityState(
                phase: .failed,
                detail: err,
                startedAt: startAt,
                activeModelId: selectedModel?.modelId,
                errorMessage: err
            )
            showNotice(err)
        } else if ack == nil {
            // If stream events already arrived (or the query already finished), Android accepted the ask —
            // do not clobber a healthy in-flight/completed response due to a delayed BLE ACK notification.
            if !receivedStreamEventForActiveAsk && activeAskQueryId == qid && isAskingRemote {
                askTimeoutTask?.cancel()
                isAskingRemote = false
                askStageLabel = nil
                activeAskQueryId = nil
                let err = "Timed out waiting for Sovereign Vault to accept the request. Check Bluetooth proximity and retry."
                liveAskActivity = LiveAskActivityState(
                    phase: .failed,
                    detail: "No response from Vault",
                    startedAt: startAt,
                    activeModelId: selectedModel?.modelId,
                    errorMessage: err
                )
                showNotice(err)
            }
        }
    }

    public func startNewAskSession() {
        stopAskAi()
        latestAskAnswer = nil
        askPartialInterrupted = false
        askStageLabel = nil
        liveAskActivity = .idle
        askSessionTurns = []
        activeAskQuestion = ""
    }

    public func openHistoricalAskItem(_ item: RemoteAskAuditDto) {
        stopAskAi()
        askPartialInterrupted = false
        askStageLabel = nil
        let citedTranscriptIds: [String] = (try? JSONDecoder().decode([String].self, from: Data(item.citedTranscriptIdsJson.utf8))) ?? []
        let citedMemoryIds: [String] = (try? JSONDecoder().decode([String].self, from: Data(item.citedMemoryIdsJson.utf8))) ?? []
        let sessionsById = Dictionary(uniqueKeysWithValues: snapshot.conversationSessions.map { ($0.sessionId, $0) })
        let transcriptsById = Dictionary(
            uniqueKeysWithValues: snapshot.segmentsWithTranscripts.compactMap { row in
                row.transcript.map { ($0.transcriptId, $0) }
            }
        )
        let memoriesById = Dictionary(uniqueKeysWithValues: snapshot.activeMemories.map { ($0.memoryId, $0) })

        var restoredCitations: [SovereignCitedSourceDto] = []
        var idx = 1
        for trId in citedTranscriptIds {
            if let tr = transcriptsById[trId] {
                let sess = sessionsById[tr.sessionId]
                restoredCitations.append(
                    SovereignCitedSourceDto(
                        sourceIndex: idx,
                        ownerType: sess?.captureModeName ?? "TRANSCRIPT",
                        transcriptId: tr.transcriptId,
                        memoryId: nil,
                        title: "S\(idx)",
                        snippet: String(tr.text.prefix(220)),
                        timestampMs: tr.startTimeMs,
                        certainty: "EXPLICIT",
                        sessionId: tr.sessionId,
                        sourceLabel: sess?.title.nilIfEmpty ?? sess?.captureModeName,
                        speakerLabel: tr.speakerLabel,
                        relativeTimestampLabel: nil,
                        recordType: sess?.captureModeName ?? "Transcript",
                        verificationLabel: nil,
                        sourceCaptureMode: sess?.captureModeName
                    )
                )
                idx += 1
            } else if let sess = sessionsById[trId] {
                restoredCitations.append(
                    SovereignCitedSourceDto(
                        sourceIndex: idx,
                        ownerType: sess.captureModeName,
                        transcriptId: sess.sessionId,
                        memoryId: nil,
                        title: "S\(idx)",
                        snippet: sess.title.nilIfEmpty ?? sess.userContext.nilIfEmpty ?? sess.captureModeName,
                        timestampMs: sess.updatedAtMs,
                        certainty: "EXPLICIT",
                        sessionId: sess.sessionId,
                        sourceLabel: sess.title.nilIfEmpty ?? sess.captureModeName,
                        speakerLabel: nil,
                        relativeTimestampLabel: nil,
                        recordType: sess.captureModeName,
                        verificationLabel: nil,
                        sourceCaptureMode: sess.captureModeName
                    )
                )
                idx += 1
            }
        }
        for memId in citedMemoryIds {
            if let mem = memoriesById[memId] {
                let sess = sessionsById[mem.sessionId]
                restoredCitations.append(
                    SovereignCitedSourceDto(
                        sourceIndex: idx,
                        ownerType: mem.categoryName,
                        transcriptId: mem.sourceTranscriptId,
                        memoryId: mem.memoryId,
                        title: "M\(idx)",
                        snippet: String("\(mem.title): \(mem.content)".prefix(220)),
                        timestampMs: mem.sourceTimestampMs,
                        certainty: mem.certaintyLevelName,
                        sessionId: mem.sessionId,
                        sourceLabel: sess?.title.nilIfEmpty ?? mem.categoryName,
                        speakerLabel: nil,
                        relativeTimestampLabel: nil,
                        recordType: mem.categoryName,
                        verificationLabel: nil,
                        sourceCaptureMode: sess?.captureModeName
                    )
                )
                idx += 1
            }
        }

        let restored = AskAnswerState(
            queryId: item.queryId,
            question: item.question,
            answer: item.answer,
            citedSources: restoredCitations,
            providerUsed: item.providerUsed,
            grounded: true
        )
        askSessionTurns = [restored]
        latestAskAnswer = restored
    }

    public func stopAskAi() {
        let qid = activeAskQueryId
        askTimeoutTask?.cancel()
        askTimeoutTask = nil
        activeAskQueryId = nil
        activeAskQuestion = ""
        isAskingRemote = false
        askStageLabel = nil
        askPartialInterrupted = false
        liveAskActivity = .idle
        let hadPartial = !streamingAskText.isEmpty
        streamingAskText = ""
        if hadPartial { showNotice("Generation stopped.") }
        guard let qid else { return }
        Task {
            guard let payloadJson = encodeJson(SovereignAskCancelPayload(queryId: qid)) else { return }
            _ = await bleManager.sendSovereignCommand(type: .svAskCancel, payloadJson: payloadJson, timeoutSeconds: 5, retries: 1)
        }
    }

    // MARK: - 2nd Mind Authoritative Mutations + Offline Outbox

    public func captureManualMemory(title: String, content: String, category: String, pinned: Bool, createTask: Bool) {
        submitMutation(
            SovereignVaultMutationPayload(
                type: .captureManualMemory,
                title: title,
                content: content,
                categoryName: category,
                pinned: pinned,
                createTask: createTask
            )
        )
    }

    public func togglePinMemory(_ memory: RemoteMemoryDto) {
        submitMutation(
            SovereignVaultMutationPayload(
                type: .togglePinMemory,
                memoryId: memory.memoryId,
                pinned: !memory.isPinned
            )
        )
    }

    public func editMemory(memoryId: String, title: String, content: String, category: String) {
        submitMutation(
            SovereignVaultMutationPayload(
                type: .editMemory,
                memoryId: memoryId,
                title: title,
                content: content,
                categoryName: category
            )
        )
    }

    public func archiveMemory(_ memoryId: String) {
        submitMutation(SovereignVaultMutationPayload(type: .archiveMemory, memoryId: memoryId))
        showNotice("Memory archived", undoLabel: "Undo") { [weak self] in
            self?.restoreMemory(memoryId)
        }
    }

    public func restoreMemory(_ memoryId: String) {
        submitMutation(SovereignVaultMutationPayload(type: .restoreMemory, memoryId: memoryId))
    }

    public func deleteMemoryPermanently(_ memoryId: String) {
        submitMutation(SovereignVaultMutationPayload(type: .deleteMemoryPermanently, memoryId: memoryId))
    }

    public func promoteMemoryToTask(_ memory: RemoteMemoryDto) {
        submitMutation(
            SovereignVaultMutationPayload(
                type: .promoteMemoryToTask,
                memoryId: memory.memoryId,
                priority: memory.isPinned ? 2 : 1
            )
        )
    }

    public func deleteSummary(_ summaryId: String) {
        submitMutation(SovereignVaultMutationPayload(type: .deleteSummary, summaryId: summaryId))
        showNotice("Digest deleted.")
    }

    public func deleteAskHistoryItem(_ queryId: String) {
        if latestAskAnswer?.queryId == queryId {
            latestAskAnswer = nil
        }
        askSessionTurns.removeAll { $0.queryId == queryId }
        submitMutation(SovereignVaultMutationPayload(type: .deleteAskHistoryItem, queryId: queryId))
    }

    public func clearAskHistory() {
        startNewAskSession()
        submitMutation(SovereignVaultMutationPayload(type: .clearAskHistory))
        showNotice("Cleared Ask history.")
    }

    public func createManualTask(title: String, notes: String, dueLabel: String?, priority: Int) {
        submitMutation(
            SovereignVaultMutationPayload(
                type: .createManualTask,
                title: title,
                notes: notes,
                dueLabel: dueLabel,
                priority: priority
            )
        )
    }

    public func editTask(_ task: RemoteTaskDto, title: String, notes: String, dueLabel: String?, priority: Int) {
        submitMutation(
            SovereignVaultMutationPayload(
                type: .editTask,
                taskId: task.taskId,
                title: title,
                notes: notes,
                dueLabel: dueLabel,
                priority: priority
            )
        )
    }

    public func updateTaskStatus(taskId: String, status: String, offerUndo: Bool = false) {
        submitMutation(SovereignVaultMutationPayload(type: .updateTaskStatus, taskId: taskId, taskStatusName: status))
        if offerUndo && status == "DONE" {
            showNotice("Task marked complete", undoLabel: "Undo") { [weak self] in
                self?.updateTaskStatus(taskId: taskId, status: "OPEN", offerUndo: false)
            }
        }
    }

    public func updateTaskPriority(taskId: String, priority: Int) {
        submitMutation(SovereignVaultMutationPayload(type: .updateTaskPriority, taskId: taskId, priority: priority))
    }

    // --- Executive Chief of Staff Authoritative Mutations (Offline Outbox Safe) ---

    public func updateCommitmentStatus(commitmentId: String, status: String, verification: String = "USER_VERIFIED") {
        submitMutation(
            SovereignVaultMutationPayload(
                type: .updateCommitmentStatus,
                entityId: commitmentId,
                statusName: status,
                verificationStatusName: verification
            )
        )
    }

    public func updateDecisionStatus(
        decisionId: String,
        status: String,
        attribution: String = "DECISION",
        verification: String = "USER_VERIFIED"
    ) {
        submitMutation(
            SovereignVaultMutationPayload(
                type: .updateDecisionStatus,
                entityId: decisionId,
                statusName: status,
                attributionName: attribution,
                verificationStatusName: verification
            )
        )
    }

    public func updateOpportunityStage(
        opportunityId: String,
        stage: String,
        nextStep: String? = nil,
        verification: String = "USER_VERIFIED"
    ) {
        submitMutation(
            SovereignVaultMutationPayload(
                type: .updateOpportunityStage,
                entityId: opportunityId,
                stageName: stage,
                verificationStatusName: verification,
                nextStep: nextStep
            )
        )
    }

    public func markQuestionAnswered(questionId: String, answered: Bool, answerSummary: String? = nil) {
        submitMutation(
            SovereignVaultMutationPayload(
                type: .markQuestionAnswered,
                content: answerSummary,
                entityId: questionId,
                statusName: answered ? "ANSWERED" : "OPEN"
            )
        )
    }

    public func addActiveBookmark(label: String = "Highlight", note: String = "") {
        guard let sid = liveStatus?.sessionId, !sid.isEmpty else {
            showNotice("Start capture before bookmarking a moment.")
            return
        }
        SunboHaptics.impact(.light)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        submitMutation(
            SovereignVaultMutationPayload(
                type: .addSessionBookmark,
                title: label,
                content: note,
                sessionId: sid,
                timestampMs: nowMs
            )
        )
        showNotice("Moment bookmarked")
    }

    public func setAndroidVaultTabEnabled(_ enabled: Bool) {
        updateRemoteConfig(SovereignConfigUpdatePayload(vaultTabEnabled: enabled))
    }

    public func renameSession(sessionId: String, newTitle: String) {
        let clean = String(newTitle.trimmingCharacters(in: .whitespacesAndNewlines).prefix(120))
        guard !sessionId.isEmpty, !clean.isEmpty else { return }
        SunboHaptics.impact(.light)
        try? iosRecorder.database.updateSessionTitle(sessionId: sessionId, title: clean)
        iosRecorder.refreshSnapshot()
        submitMutation(
            SovereignVaultMutationPayload(
                type: .renameSession,
                title: clean,
                sessionId: sessionId
            )
        )
        showNotice("Renamed session to \"\(clean)\"")
    }

    public func renameSpeakerCluster(sessionId: String, turnId: String?, oldLabel: String, newName: String) {
        let clean = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        SunboHaptics.impact(.medium)
        submitMutation(
            SovereignVaultMutationPayload(
                type: .renameSpeakerCluster,
                sessionId: sessionId,
                turnId: turnId,
                speakerLabel: oldLabel,
                ownerName: clean
            )
        )
        showNotice("Renamed \(oldLabel) -> \(clean)")
    }

    public func editTranscriptText(transcriptId: String, segmentId: String?, newText: String) {
        let clean = newText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        submitMutation(
            SovereignVaultMutationPayload(
                type: .editTranscriptText,
                content: clean,
                segmentId: segmentId,
                transcriptId: transcriptId
            )
        )
        showNotice("Transcript updated & synced")
    }

    public func reassignCommitmentOwner(commitmentId: String, newOwner: String, isSelf: Bool? = nil) {
        let clean = newOwner.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        let roleName: String = if let isSelf {
            isSelf ? "PRINCIPAL" : "OTHER"
        } else if clean.caseInsensitiveCompare("Self") == .orderedSame
            || clean.caseInsensitiveCompare("Principal") == .orderedSame
            || clean.caseInsensitiveCompare("Me") == .orderedSame {
            "PRINCIPAL"
        } else {
            "OTHER"
        }
        SunboHaptics.impact(.light)
        submitMutation(
            SovereignVaultMutationPayload(
                type: .updateCommitmentOwner,
                entityId: commitmentId,
                statusName: roleName,
                ownerName: clean
            )
        )
    }

    public func generateSessionView(sessionId: String, templateKey: String) {
        guard !isGeneratingReport else { return }
        guard isReady else {
            showNotice("Connect to Sovereign Vault over Bluetooth to generate a \(templateKey.replacingOccurrences(of: "_", with: " ").lowercased()) view.")
            return
        }
        isGeneratingReport = true
        Task {
            defer { isGeneratingReport = false }
            let req = SovereignReportRequestPayload(reportType: .meetingDigest, sessionId: sessionId, templateKey: templateKey)
            guard let payloadJson = encodeJson(req) else { return }
            let ack = await bleManager.sendSovereignCommand(
                type: .svGenerateAiReport,
                payloadJson: payloadJson,
                timeoutSeconds: 120,
                retries: 1
            )
            if ack?.success == true {
                showNotice("Generated \(SunboFormatters.formatHumanEnum(templateKey)) view.")
                await syncDeltaNow(forceFull: false)
            } else {
                showNotice(ack?.message ?? "Failed generating alternate summary view.")
            }
        }
    }

    public func transcriptEvidenceWindow(transcriptId: String, timestampMs: Int64? = nil, windowRadius: Int = 2) async -> [RemoteTranscriptDto] {
        (try? await mirrorStore.transcriptSnippet(transcriptId: transcriptId, timestampMs: timestampMs, windowRadius: windowRadius)) ?? []
    }

    public func triggerPanicWipe(includeVaultUnpair: Bool = true) {
        SunboHaptics.notification(.warning)
        audioPlayer.stop()
        RemoteAudioPlayer.shredLegacyDiskCache()
        AppEnvironment.shredOnDiskMirrorFiles()
        clearAllLocalTaskReminders()
        latestAskAnswer = nil
        askSessionTurns = []
        streamingAskText = ""
        aiBrief = nil
        Task {
            try? await mirrorStore.wipeAll()
            if includeVaultUnpair {
                bleManager.unpair()
            } else {
                credentialsStore.resetVaultRevision()
            }
            keyBundle = credentialsStore.getOrCreateIdentity()
            syncStatus = RemoteSyncStatus()
            await reloadMirrorSnapshot()
            showNotice("Companion cache and credentials wiped cleanly.")
        }
    }

    public func updatePrivacyPreferences(stealthDark: Bool? = nil, faceIdLock: Bool? = nil, autoLockSeconds: Int? = nil) {
        keyBundle = credentialsStore.setPrivacyPreferences(
            stealthDark: stealthDark,
            faceIdLock: faceIdLock,
            autoLockTimeoutSeconds: autoLockSeconds
        )
        AppEnvironment.shared.privacyLockManager.refreshPreferenceLockState()
    }

    public func setChatScopeSession(_ sessionId: String?) {
        activeChatSessionId = sessionId?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty
    }

    public func runCustomToolPrompt(_ preset: SunboCustomToolPrompt) {
        let extra = preset.systemHint.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty
        askQuestion(preset.prompt, extraInstruction: extra)
    }

    public func updateAiCustomization(customInstructions: String? = nil, toolPolicyMode: String? = nil) {
        keyBundle = credentialsStore.setAiCustomization(
            customPromptInstructions: customInstructions,
            askToolPolicyMode: toolPolicyMode
        )
    }

    public func upsertCustomToolPrompt(_ preset: SunboCustomToolPrompt) {
        var list = keyBundle.effectiveCustomToolPrompts
        if let idx = list.firstIndex(where: { $0.id == preset.id }) {
            list[idx] = preset
        } else {
            list.append(preset)
        }
        keyBundle = credentialsStore.setAiCustomization(customToolPrompts: list)
    }

    public func deleteCustomToolPrompt(id: String) {
        var list = keyBundle.effectiveCustomToolPrompts
        list.removeAll { $0.id == id }
        keyBundle = credentialsStore.setAiCustomization(customToolPrompts: list)
    }

    public func resetCustomToolPrompts() {
        keyBundle = credentialsStore.setAiCustomization(
            customToolPrompts: SunboCustomToolPrompt.defaultPresets
        )
    }

    public func requestExecutiveBackfill() {
        submitMutation(SovereignVaultMutationPayload(type: .backfillExecutiveRecords))
        showNotice("Scanning transcripts for executive intelligence on Sovereign Vault…")
    }

    public func refreshDailyExecutiveBriefing() {
        generateReport(.dailyExecutiveBriefing)
    }

    public func generateReport(_ type: SovereignReportType) {
        guard !isGeneratingReport else { return }
        guard isReady else {
            showNotice("Connect to Sovereign Vault over Bluetooth to generate AI reports.")
            return
        }
        isGeneratingReport = true
        Task {
            defer { isGeneratingReport = false }
            guard let payloadJson = encodeJson(SovereignReportRequestPayload(reportType: type)) else { return }
            let ack = await bleManager.sendSovereignCommand(
                type: .svGenerateAiReport,
                payloadJson: payloadJson,
                timeoutSeconds: 120,
                retries: 1
            )
            if let ack, ack.success {
                if type == .productivityBrief,
                   let dj = ack.dataJson,
                   let resp = try? JSONDecoder().decode(SovereignReportResponsePayload.self, from: Data(dj.utf8)),
                   let brief = resp.briefText, !brief.isEmpty {
                    aiBrief = brief
                    credentialsStore.setCachedProductivityBrief(brief)
                } else {
                    showNotice("Generated report on Sovereign Vault.")
                    await syncDeltaNow(forceFull: false)
                }
            } else {
                showNotice(ack?.message ?? "Report generation failed on Sovereign Vault.")
            }
        }
    }

    // MARK: - Progressive 2-Tier Delta Sync & On-Demand Audio Fetch

    public func syncDeltaNow(forceFull: Bool = false) async {
        guard isReady, !syncInFlight else { return }
        syncInFlight = true
        syncStatus.isSyncing = true
        syncStatus.lastSyncError = nil
        interruptedSyncMessage = nil
        defer {
            syncInFlight = false
            syncStatus.isSyncing = false
            isSyncingTier2Transcripts = false
        }

        let sinceRev: Int64 = forceFull ? 0 : keyBundle.lastVaultRevision
        let sinceTs: Int64 = forceFull ? 0 : (keyBundle.lastSyncTimestampMs ?? 0)

        do {
            // Tier 1: Executive Briefs, Decisions, Commitments, Metadata (<2s render)
            let tier1Outcome = try await executeSyncRequest(
                sinceRev: sinceRev,
                sinceTs: sinceTs,
                syncTier: .tier1Exec,
                targetSessionId: nil
            )
            await reloadMirrorSnapshot()

            // Tier 2: Background Transcripts & Speaker Turns (non-blocking)
            if tier1Outcome.hasMoreTranscripts || forceFull {
                isSyncingTier2Transcripts = true
                let tier2Outcome = try await executeSyncRequest(
                    sinceRev: sinceRev,
                    sinceTs: sinceTs,
                    syncTier: .tier2Transcripts,
                    targetSessionId: nil
                )
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                credentialsStore.updateVaultRevision(tier2Outcome.latestRevision, syncedAtMs: nowMs)
                keyBundle = credentialsStore.getOrCreateIdentity()
                syncStatus.lastSyncedRevision = tier2Outcome.latestRevision
                syncStatus.lastSyncedAt = Date()
                await reloadMirrorSnapshot()
            } else {
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                credentialsStore.updateVaultRevision(tier1Outcome.latestRevision, syncedAtMs: nowMs)
                keyBundle = credentialsStore.getOrCreateIdentity()
                syncStatus.lastSyncedRevision = tier1Outcome.latestRevision
                syncStatus.lastSyncedAt = Date()
            }
        } catch {
            syncStatus.lastSyncError = error.localizedDescription
            interruptedSyncMessage = "Sync interrupted — tap to resume"
        }
    }

    public func fetchSessionTranscriptTier2(sessionId: String) async {
        guard isReady else { return }
        isSyncingTier2Transcripts = true
        defer { isSyncingTier2Transcripts = false }
        do {
            _ = try await executeSyncRequest(
                sinceRev: 0,
                sinceTs: 0,
                syncTier: .tier2Transcripts,
                targetSessionId: sessionId
            )
            await reloadMirrorSnapshot()
        } catch {
            showNotice("Transcript sync interrupted — tap Retry.")
        }
    }

    private func executeSyncRequest(
        sinceRev: Int64,
        sinceTs: Int64,
        syncTier: SovereignSyncTier,
        targetSessionId: String?
    ) async throws -> (latestRevision: Int64, hasMoreTranscripts: Bool) {
        let reqPayload = SovereignSyncDeltaRequestPayload(
            sinceRevision: sinceRev,
            sinceTimestampMs: sinceTs,
            preferL2cap: true,
            syncTier: syncTier,
            targetSessionId: targetSessionId
        )
        guard let reqJson = encodeJson(reqPayload) else {
            throw MirrorStoreError.sqlError("Failed encoding sync request")
        }
        guard let ack = await bleManager.sendSovereignCommand(type: .svSyncDelta, payloadJson: reqJson, timeoutSeconds: 18),
              ack.success, let dataJson = ack.dataJson else {
            throw MirrorStoreError.sqlError("Vault delta sync timed out")
        }
        let resp = try JSONDecoder().decode(SovereignSyncDeltaResponsePayload.self, from: Data(dataJson.utf8))
        let cacheKey = "delta:\(sinceRev):\(syncTier.rawValue):\(targetSessionId ?? "")"
        let gzipData: Data
        let transport: String

        if let inlineB64 = resp.inlineGzipBase64, !inlineB64.isEmpty, let decoded = Data(base64Encoded: inlineB64) {
            gzipData = decoded
            transport = "BLE Inline"
            interruptedDeltaBuffer = nil
        } else if resp.transportMode == .l2capCoc,
                  let psm = resp.l2capPsm,
                  let encKey = bleManager.getSessionEncryptionKey(),
                  let hmacKey = bleManager.getSessionHmacKey() {
            let partialAccumulator = ByteAccumulator()
            let sessCtx = bleManager.getSessionContext()
            do {
                let chBox = try await bleManager.openL2capChannel(psm: psm)
                gzipData = try await SovereignL2capClient.fetchVaultDelta(
                    channel: chBox.channel,
                    sinceRevision: sinceRev,
                    sinceTimestampMs: sinceTs,
                    resumeOffsetBytes: 0,
                    sessionEncryptionKey: encKey,
                    sessionHmacKey: hmacKey,
                    sessionContext: sessCtx
                ) { chunk in
                    partialAccumulator.append(chunk)
                }
                transport = "L2CAP CoC"
                interruptedDeltaBuffer = nil
            } catch {
                let partialPrefix = partialAccumulator.snapshot()
                if !partialPrefix.isEmpty {
                    do {
                        let tail = try await fetchGattFallbackPayload(
                            cacheKey: cacheKey,
                            startingAtOffset: Int64(partialPrefix.count)
                        )
                        gzipData = partialPrefix + tail
                        transport = "L2CAP -> GATT Resume"
                        interruptedDeltaBuffer = nil
                    } catch {
                        interruptedDeltaBuffer = (cacheKey: cacheKey, data: partialPrefix)
                        throw error
                    }
                } else {
                    gzipData = try await fetchGattFallbackPayloadResumable(cacheKey: cacheKey)
                    transport = "GATT Fallback"
                }
            }
        } else {
            gzipData = try await fetchGattFallbackPayloadResumable(cacheKey: cacheKey)
            transport = "GATT Chunked"
        }

        let rawJson = try SovereignL2capFraming.gzipDecompress(gzipData)
        if let expectedSha = resp.payloadSha256, !expectedSha.isEmpty {
            guard SovereignL2capFraming.verifyDeltaBundleSha256(plainJsonData: rawJson, expectedSha256Hex: expectedSha) else {
                syncStatus.lastIntegrityVerified = false
                throw MirrorStoreError.sqlError("Delta bundle SHA-256 integrity check failed")
            }
        }
        let bundle = try JSONDecoder().decode(SovereignSyncDeltaBundle.self, from: rawJson)
        let applyOutcome = try await mirrorStore.applyDeltaBundle(bundle, payloadSha256: resp.payloadSha256)
        if bundle.fullSnapshot && syncTier != .tier2Transcripts {
            hasHydratedStatelessSession = true
            if let pending = try? await mirrorStore.pendingOutbox() {
                for item in pending {
                    if let mut = try? JSONDecoder().decode(SovereignVaultMutationPayload.self, from: Data(item.payloadJson.utf8)) {
                        try? await mirrorStore.applyOptimisticMutation(mut)
                    }
                }
            }
        }
        syncStatus.lastTransportLabel = transport
        syncStatus.lastIntegrityVerified = true
        syncStatus.protocolVersion = bundle.protocolVersion
        syncStatus.wasDuplicateSkipped = (applyOutcome == .skippedDuplicate)
        return (bundle.latestRevision, resp.hasMoreTranscripts || bundle.hasMoreTranscripts)
    }

    private func fetchGattFallbackPayloadResumable(cacheKey: String) async throws -> Data {
        let resumePrefix: Data
        let startOffset: Int64
        if let saved = interruptedDeltaBuffer, saved.cacheKey == cacheKey {
            resumePrefix = saved.data
            startOffset = Int64(saved.data.count)
        } else {
            resumePrefix = Data()
            startOffset = 0
        }
        do {
            let tail = try await fetchGattFallbackPayload(cacheKey: cacheKey, startingAtOffset: startOffset) { [weak self] partial in
                self?.interruptedDeltaBuffer = (cacheKey: cacheKey, data: resumePrefix + partial)
            }
            interruptedDeltaBuffer = nil
            return resumePrefix + tail
        } catch {
            throw error
        }
    }

    public func togglePlayClip(_ segment: RemoteSegmentDto) {
        if audioPlayer.playingSegmentId == segment.segmentId {
            audioPlayer.stop()
            return
        }
        if segment.audioDeleted {
            showNotice("Raw audio for clip #\(segment.sequenceNumber) was auto-shredded on Sovereign Vault.")
            return
        }
        guard isReady else {
            showNotice("Connect to Sovereign Vault over Bluetooth to stream clip #\(segment.sequenceNumber).")
            return
        }
        guard fetchingAudioSegmentId == nil else { return }

        fetchingAudioSegmentId = segment.segmentId
        fetchingAudioProgress = 0
        Task {
            defer {
                fetchingAudioSegmentId = nil
                fetchingAudioProgress = 0
            }
            guard let reqJson = encodeJson(SovereignFetchAudioRequestPayload(segmentId: segment.segmentId, preferL2cap: true)) else { return }
            do {
                guard let ack = await bleManager.sendSovereignCommand(type: .svFetchAudioClip, payloadJson: reqJson, timeoutSeconds: 15) else {
                    showNotice("Could not fetch audio clip from Sovereign Vault.")
                    return
                }
                if !ack.success {
                    if ack.errorCode == .audioAlreadyShredded {
                        showNotice("Raw audio for clip #\(segment.sequenceNumber) was already shredded on Sovereign Vault.")
                        await syncDeltaNow(forceFull: false)
                    } else {
                        showNotice(ack.message.nilIfEmpty ?? "Could not fetch audio clip from Sovereign Vault.")
                    }
                    return
                }
                guard let dataJson = ack.dataJson else {
                    showNotice("Could not fetch audio clip from Sovereign Vault.")
                    return
                }
                let resp = try JSONDecoder().decode(SovereignFetchAudioResponsePayload.self, from: Data(dataJson.utf8))
                let wavBytes: Data
                if resp.transportMode == .l2capCoc,
                   let psm = resp.l2capPsm,
                   let encKey = bleManager.getSessionEncryptionKey(),
                   let hmacKey = bleManager.getSessionHmacKey() {
                    let partialAccumulator = ByteAccumulator()
                    let sessCtx = bleManager.getSessionContext()
                    do {
                        let chBox = try await bleManager.openL2capChannel(psm: psm)
                        wavBytes = try await SovereignL2capClient.fetchAudioClip(
                            channel: chBox.channel,
                            segmentId: segment.segmentId,
                            resumeOffsetBytes: 0,
                            sessionEncryptionKey: encKey,
                            sessionHmacKey: hmacKey,
                            sessionContext: sessCtx,
                            onChunk: { chunk in partialAccumulator.append(chunk) }
                        ) { [weak self] prog in
                            Task { @MainActor in self?.fetchingAudioProgress = prog }
                        }
                    } catch {
                        let partialPrefix = partialAccumulator.snapshot()
                        if !partialPrefix.isEmpty {
                            let tail = try await fetchGattFallbackPayload(
                                cacheKey: "audio:\(segment.segmentId)",
                                startingAtOffset: Int64(partialPrefix.count),
                                onProgress: { [weak self] prog in
                                    Task { @MainActor in self?.fetchingAudioProgress = prog }
                                }
                            )
                            wavBytes = partialPrefix + tail
                        } else {
                            wavBytes = try await fetchGattFallbackPayload(
                                cacheKey: "audio:\(segment.segmentId)",
                                onProgress: { [weak self] prog in
                                    Task { @MainActor in self?.fetchingAudioProgress = prog }
                                }
                            )
                        }
                    }
                } else {
                    wavBytes = try await fetchGattFallbackPayload(
                        cacheKey: "audio:\(segment.segmentId)",
                        onProgress: { [weak self] prog in
                            Task { @MainActor in self?.fetchingAudioProgress = prog }
                        }
                    )
                }

                // Play directly from RAM — zero temporary WAV bytes ever touch iPhone flash.
                audioPlayer.playInMemory(segmentId: segment.segmentId, wavData: wavBytes)
            } catch {
                showNotice("Audio fetch failed: \(error.localizedDescription)")
            }
        }
    }

    public func setStatelessMode(_ enabled: Bool) {
        keyBundle = credentialsStore.setStatelessMode(enabled)
        if enabled {
            audioPlayer.clearCache()
        }
        Task {
            await AppEnvironment.shared.hotSwapMirrorStore(stateless: enabled)
            showNotice(
                enabled
                    ? "RAM-Only Burn Mode active — on-disk mirror shredded live."
                    : "Encrypted Local Cache active (zero-iCloud, FileProtectionComplete)."
            )
        }
    }

    public func performBannerUndo() {
        let handler = bannerUndoHandler
        bannerUndoHandler = nil
        banner = nil
        handler?()
    }

    public func dismissBanner() {
        bannerUndoHandler = nil
        banner = nil
    }

    // MARK: - Private Helpers

    private func submitMutation(_ payload: SovereignVaultMutationPayload) {
        Task {
            try? await mirrorStore.applyOptimisticMutation(payload)
            await reloadMirrorSnapshot()

            guard let jsonStr = encodeJson(payload) else { return }
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            if isReady {
                let ack = await bleManager.sendSovereignCommand(type: .svMutateVault, payloadJson: jsonStr, timeoutSeconds: 12)
                if ack?.success == true {
                    credentialsStore.removeStatelessOutbox(mutationId: payload.mutationId)
                    try? await mirrorStore.purgeLocalOptimisticRecords(mutationId: payload.mutationId)
                    keyBundle = credentialsStore.getOrCreateIdentity()
                    if payload.type == .captureManualMemory || payload.type == .promoteMemoryToTask {
                        showNotice(ack?.message.nilIfEmpty ?? "Saved on Sovereign Vault")
                    }
                    await syncDeltaNow(forceFull: false)
                    return
                }
            }
            // Persist pending mutation in hardware Keychain so Stateless RAM-only mode never loses offline thoughts on app close!
            let queueMeta = credentialsStore.enqueueStatelessOutbox(
                KeychainOutboxRecord(
                    mutationId: payload.mutationId,
                    payloadJson: jsonStr,
                    createdAtMs: nowMs
                )
            )
            isOutboxNearLimit = queueMeta.isNearLimit
            keyBundle = credentialsStore.getOrCreateIdentity()
            try? await mirrorStore.enqueueOutbox(
                PendingRemoteMutation(
                    mutationId: payload.mutationId,
                    payloadJson: jsonStr,
                    createdAtMs: nowMs
                )
            )
            await reloadMirrorSnapshot()
            if queueMeta.evictedOldest {
                showNotice("Offline queue full (64 max) — sync with Vault soon.")
            } else {
                showNotice("Saved offline — securely queued for Sovereign Vault sync.")
            }
        }
    }

    public func flushOutboxQueue() async {
        guard isReady, !outboxFlushInFlight else { return }
        outboxFlushInFlight = true
        defer { outboxFlushInFlight = false }
        guard let items = try? await mirrorStore.pendingOutbox(), !items.isEmpty else { return }
        var flushed = 0
        for item in items {
            guard isReady else { break }
            let ack = await bleManager.sendSovereignCommand(type: .svMutateVault, payloadJson: item.payloadJson, timeoutSeconds: 12)
            if ack?.success == true {
                try? await mirrorStore.deleteOutbox(mutationId: item.mutationId)
                credentialsStore.removeStatelessOutbox(mutationId: item.mutationId)
                flushed += 1
            } else {
                try? await mirrorStore.recordOutboxError(mutationId: item.mutationId, error: ack?.message ?? "Deferred")
                break
            }
        }
        if flushed > 0 {
            keyBundle = credentialsStore.getOrCreateIdentity()
            showNotice("Synced \(flushed) offline edit(s) to Sovereign Vault.")
            await reloadMirrorSnapshot()
        }
    }

    private func rehydrateStatelessKeychainOutboxIfNeeded() async {
        let records = credentialsStore.getStatelessOutbox()
        guard !records.isEmpty else { return }
        for rec in records {
            try? await mirrorStore.enqueueOutbox(
                PendingRemoteMutation(
                    mutationId: rec.mutationId,
                    payloadJson: rec.payloadJson,
                    createdAtMs: rec.createdAtMs
                )
            )
            if let decoded = try? JSONDecoder().decode(SovereignVaultMutationPayload.self, from: Data(rec.payloadJson.utf8)) {
                try? await mirrorStore.applyOptimisticMutation(decoded)
            }
        }
    }

    private func fetchGattFallbackPayload(
        cacheKey: String,
        startingAtOffset: Int64 = 0,
        onPartialData: (@MainActor (Data) -> Void)? = nil,
        onProgress: (@Sendable (Float) -> Void)? = nil
    ) async throws -> Data {
        var result = Data()
        var offset: Int64 = max(0, startingAtOffset)
        while true {
            guard let reqJson = encodeJson(FetchSegmentChunkRequestPayload(segmentId: cacheKey, byteOffset: offset, maxBytes: 2_048)) else {
                throw SovereignL2capClient.TransferError.writeFailed
            }
            guard let ack = await bleManager.sendSovereignCommand(type: .fetchSegmentChunk, payloadJson: reqJson, timeoutSeconds: 10),
                  ack.success, let dataJson = ack.dataJson else {
                throw SovereignL2capClient.TransferError.readTimedOut
            }
            let chunk = try JSONDecoder().decode(FetchSegmentChunkResponsePayload.self, from: Data(dataJson.utf8))
            guard let slice = Data(base64Encoded: chunk.dataBase64) else {
                throw ProtocolCryptoError.invalidBase64
            }
            result.append(slice)
            onPartialData?(result)
            offset += Int64(slice.count)
            if chunk.totalBytes > 0 {
                onProgress?(min(1, max(0, Float(offset) / Float(chunk.totalBytes))))
            }
            if chunk.eof || slice.isEmpty { break }
        }
        return result
    }

    private func reloadMirrorSnapshot() async {
        if let snap = try? await mirrorStore.fetchSnapshot() {
            let tasksChanged = snapshot.tasks != snap.tasks
            if snapshot != snap {
                snapshot = snap
            }
            let newInsights = SecondMindInsightsEngine.compute(
                segments: snap.segmentsWithTranscripts,
                memories: snap.activeMemories,
                tasks: snap.tasks,
                entities: snap.topEntities
            )
            if insights != newInsights {
                insights = newInsights
            }
            if tasksChanged {
                syncLocalTaskReminders(tasks: snap.tasks)
            }
        }
    }

    private func applyLiveStatusIfChanged(_ next: SovereignLiveStatusPayload) {
        syncLoadedModelFlagsFromLiveStatus(next)
        if let current = liveStatus, current.isEquivalentIgnoringTimestamp(to: next) {
            return
        }
        liveStatus = next
        onLiveStatusUpdated?(next)
    }

    private func syncLoadedModelFlagsFromModelsState(_ state: SovereignModelsStatePayload) {
        let loadedLlm = state.models.first(where: {
            $0.categoryName.uppercased() == "LLM" && !$0.isVirtualSharedLlm && $0.isLoaded
        })
        let nextLoaded = (loadedLlm != nil)
        if isTextModelLoaded != nextLoaded { isTextModelLoaded = nextLoaded }
        if loadedTextModelId != loadedLlm?.modelId { loadedTextModelId = loadedLlm?.modelId }
        if autoLoadAllModelsOnVault != state.autoLoadAllModels { autoLoadAllModelsOnVault = state.autoLoadAllModels }
        let nextStation = VaultModelAdvisor.summarizeStation(modelsState: state)
        if cachedModelStation != nextStation {
            cachedModelStation = nextStation
        }
    }

    private func syncLoadedModelFlagsFromLiveStatus(_ status: SovereignLiveStatusPayload) {
        let nextLoaded = status.textModelLoaded
        let nextId = status.textModelLoaded ? status.loadedTextModelId : nil
        if isTextModelLoaded != nextLoaded { isTextModelLoaded = nextLoaded }
        if loadedTextModelId != nextId { loadedTextModelId = nextId }

        // Avoid overwriting local model pills mid-load/unload to prevent Ready <-> Loaded flicker.
        guard !isLoadingAllModels && busyModelIds.isEmpty else { return }
        guard let current = modelsState else { return }
        let patchedModels = current.models.map { item -> RemoteModelItemDto in
            let cat = item.categoryName.uppercased()
            let nextLoaded: Bool
            switch cat {
            case "LLM":
                if item.isVirtualSharedLlm {
                    nextLoaded = item.isLoaded
                } else {
                    nextLoaded = status.textModelLoaded && (
                        status.loadedTextModelId.map { $0.caseInsensitiveCompare(item.modelId) == .orderedSame } ?? item.isLoaded
                    )
                }
            case "ASR":
                nextLoaded = status.asrModelLoaded && (
                    current.activeAsrBackendId.caseInsensitiveCompare(item.modelId) == .orderedSame || item.isLoaded
                )
            case "EMBEDDINGS":
                nextLoaded = status.embeddingModelLoaded && (
                    current.activeEmbeddingBackendId.caseInsensitiveCompare(item.modelId) == .orderedSame || item.isLoaded
                )
            default:
                nextLoaded = item.isLoaded
            }
            guard nextLoaded != item.isLoaded else { return item }
            return RemoteModelItemDto(
                modelId: item.modelId,
                categoryName: item.categoryName,
                displayName: item.displayName,
                recommendedTier: item.recommendedTier,
                isPresent: item.isPresent,
                isLoaded: nextLoaded,
                sizeBytes: item.sizeBytes,
                approxDownloadMb: item.approxDownloadMb,
                requiresHfToken: item.requiresHfToken,
                isVirtualSharedLlm: item.isVirtualSharedLlm,
                downloadState: item.downloadState,
                downloadProgress: item.downloadProgress,
                bytesDownloaded: item.bytesDownloaded,
                totalBytes: item.totalBytes,
                errorMessage: item.errorMessage,
                supportsThinking: item.supportsThinking
            )
        }
        if patchedModels != current.models {
            let updated = SovereignModelsStatePayload(
                activeProfileLabel: current.activeProfileLabel,
                tierOverrideName: current.tierOverrideName,
                detectedRamGb: current.detectedRamGb,
                totalPssMb: current.totalPssMb,
                hardPssLimitMb: current.hardPssLimitMb,
                freeStorageBytes: current.freeStorageBytes,
                preferredLlmModelId: current.preferredLlmModelId,
                activeAsrBackendId: current.activeAsrBackendId,
                activeEmbeddingBackendId: current.activeEmbeddingBackendId,
                hasHfToken: current.hasHfToken,
                activeDownloadCount: current.activeDownloadCount,
                autoLoadAllModels: current.autoLoadAllModels,
                models: patchedModels,
                timestampMs: current.timestampMs
            )
            modelsState = updated
            let nextStation = VaultModelAdvisor.summarizeStation(modelsState: updated)
            if cachedModelStation != nextStation {
                cachedModelStation = nextStation
            }
        }
    }

    private func applyLiveCaptionIfChanged(_ next: SovereignLiveCaptionPayload) {
        if let current = liveCaption, current.isEquivalentContent(to: next) {
            return
        }
        liveCaption = next
    }

    private func scheduleCoalescedDeltaSync(targetRevision: Int64) {
        guard targetRevision > keyBundle.lastVaultRevision else { return }
        let cid = ObjectIdentifier(self)
        let mergedTarget = max(ControllerGateState.pendingTargetRevision[cid] ?? 0, targetRevision)
        ControllerGateState.pendingTargetRevision[cid] = mergedTarget
        ControllerGateState.revisionDebounceTasks[cid]?.cancel()
        ControllerGateState.revisionDebounceTasks[cid] = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .milliseconds(220))
            guard !Task.isCancelled, let self else { return }

            // If a delta sync is already running, wait briefly so trailing updates aren't dropped.
            var waitIterations = 0
            while self.syncStatus.isSyncing && waitIterations < 60 && !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(80))
                waitIterations += 1
            }
            guard !Task.isCancelled else { return }

            let finalTarget = ControllerGateState.pendingTargetRevision.removeValue(forKey: cid) ?? targetRevision
            ControllerGateState.revisionDebounceTasks.removeValue(forKey: cid)
            if self.isReady && self.keyBundle.lastVaultRevision < finalTarget {
                await self.syncDeltaNow(forceFull: false)
            }
        }
    }

    public func refreshNotificationPermissionStatus(resyncRemindersIfAuthorized: Bool = false) {
        #if os(iOS)
        Task {
            let settings = await UNUserNotificationCenter.current().notificationSettings()
            notificationAuthorizationStatus = settings.authorizationStatus
            notificationBannersDisabled = (settings.authorizationStatus == .authorized && settings.alertSetting == .disabled)
            if resyncRemindersIfAuthorized && notificationPermissionGuidance.canDeliverSystemAlerts {
                syncLocalTaskReminders(tasks: snapshot.tasks)
            } else if !notificationPermissionGuidance.canDeliverSystemAlerts {
                scheduledLocalReminderCount = 0
            }
        }
        #endif
    }

    public func requestOrOpenNotificationSettings() {
        #if os(iOS)
        Task {
            let center = UNUserNotificationCenter.current()
            let settings = await center.notificationSettings()
            notificationAuthorizationStatus = settings.authorizationStatus
            notificationBannersDisabled = (settings.authorizationStatus == .authorized && settings.alertSetting == .disabled)
            switch notificationPermissionGuidance.primaryAction {
            case .requestSystemPrompt:
                let granted = (try? await center.requestAuthorization(options: [.alert, .sound, .badge])) ?? false
                let updated = await center.notificationSettings()
                notificationAuthorizationStatus = updated.authorizationStatus
                notificationBannersDisabled = (updated.authorizationStatus == .authorized && updated.alertSetting == .disabled)
                if granted && notificationPermissionGuidance.canDeliverSystemAlerts {
                    syncLocalTaskReminders(tasks: snapshot.tasks)
                    showNotice("Notifications enabled for meeting task reminders.")
                } else {
                    scheduledLocalReminderCount = 0
                    showNotice("Notifications are off — enable anytime in iOS Settings.")
                }
            case .openSystemSettings:
                SunboSystemSettings.openNotificationSettings()
                showNotice("Enable notifications for Sunbo in iOS Settings, then return here.")
            case .none:
                syncLocalTaskReminders(tasks: snapshot.tasks)
            }
        }
        #endif
    }

    public func sendTestLocalNotification() {
        #if os(iOS)
        Task {
            let center = UNUserNotificationCenter.current()
            var settings = await center.notificationSettings()
            if settings.authorizationStatus == .notDetermined {
                _ = try? await center.requestAuthorization(options: [.alert, .sound, .badge])
                settings = await center.notificationSettings()
            }
            notificationAuthorizationStatus = settings.authorizationStatus
            notificationBannersDisabled = (settings.authorizationStatus == .authorized && settings.alertSetting == .disabled)
            guard notificationPermissionGuidance.canDeliverSystemAlerts else {
                showNotice(
                    notificationPermissionGuidance.bannersDisabled
                        ? "Alert banners are off in iOS Settings — enable Banners to receive alerts."
                        : "Notifications are disabled in iOS Settings."
                )
                return
            }
            let content = UNMutableNotificationContent()
            content.title = "Sunbo Reminders Active"
            content.body = "On-device meeting task & commitment alerts are working."
            content.sound = .default
            let req = UNNotificationRequest(
                identifier: "sunbo-test-\(Int(Date().timeIntervalSince1970))",
                content: content,
                trigger: UNTimeIntervalNotificationTrigger(timeInterval: 1.5, repeats: false)
            )
            do {
                try await center.add(req)
                showNotice("Test notification scheduled (1.5s).")
            } catch {
                showNotice("Could not schedule test alert: \(error.localizedDescription)")
            }
        }
        #endif
    }

    private func syncLocalTaskReminders(tasks: [RemoteTaskDto]) {
        onSnapshotUpdated?(snapshot)
        #if os(macOS)
        // macOS schedules rich task + commitment reminders via MacNotificationManager.
        return
        #else
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let scheduledOpen = tasks.filter { task in
            task.statusName == "OPEN" && (task.dueAtMs ?? 0) > nowMs + 5_000
        }
        let center = UNUserNotificationCenter.current()
        Task {
            let settings = await center.notificationSettings()
            notificationAuthorizationStatus = settings.authorizationStatus
            notificationBannersDisabled = (settings.authorizationStatus == .authorized && settings.alertSetting == .disabled)
            let canDeliver = (settings.authorizationStatus == .authorized && settings.alertSetting != .disabled)
                || settings.authorizationStatus == .provisional
                || settings.authorizationStatus == .ephemeral

            guard canDeliver else {
                scheduledLocalReminderCount = 0
                return
            }

            let pending = await center.pendingNotificationRequests()
            let existingTaskNotifIds = pending
                .map(\.identifier)
                .filter { $0.hasPrefix("sunbo-task-") }
            let desiredTasks = Array(scheduledOpen.prefix(32))
            let desiredIds = Set(desiredTasks.map { "sunbo-task-\($0.taskId)" })
            let staleIds = existingTaskNotifIds.filter { !desiredIds.contains($0) }
            if !staleIds.isEmpty {
                center.removePendingNotificationRequests(withIdentifiers: staleIds)
            }
            var addedCount = 0
            for task in desiredTasks {
                guard let dueMs = task.dueAtMs else { continue }
                let identifier = "sunbo-task-\(task.taskId)"
                let dueDate = Date(timeIntervalSince1970: Double(dueMs) / 1000.0)
                let comps = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: dueDate)
                let content = UNMutableNotificationContent()
                content.title = task.priority >= 2 ? "High Priority Commitment" : "Sunbo Commitment"
                content.body = "You have an upcoming Sunbo commitment. Open Sunbo to review."
                content.sound = .default
                let trigger = UNCalendarNotificationTrigger(dateMatching: comps, repeats: false)
                let req = UNNotificationRequest(identifier: identifier, content: content, trigger: trigger)
                if (try? await center.add(req)) != nil {
                    addedCount += 1
                }
            }
            scheduledLocalReminderCount = addedCount
        }
        #endif
    }

    private func clearAllLocalTaskReminders() {
        let center = UNUserNotificationCenter.current()
        Task {
            let pending = await center.pendingNotificationRequests()
            let ids = pending.map(\.identifier).filter { $0.hasPrefix("sunbo-task-") || $0.hasPrefix("sunbo-mac-task-") }
            if !ids.isEmpty {
                center.removePendingNotificationRequests(withIdentifiers: ids)
            }
        }
    }

    private func refreshFtsTranscriptFilter() {
        let q = audioSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        if q.count < 2 {
            ftsTranscriptIds = nil
            return
        }
        Task {
            ftsTranscriptIds = try? await mirrorStore.searchTranscriptIdsFts(query: q)
        }
    }

    private func refreshFtsMemoryFilter() {
        let q = memorySearchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        if q.count < 2 {
            ftsMemoryIds = nil
            return
        }
        Task {
            ftsMemoryIds = try? await mirrorStore.searchMemoryIdsFts(query: q)
        }
    }

    private func wireBleCallbacks() {
        bleManager.onBluetoothStateChanged = { [weak self] st in
            Task { @MainActor in
                guard let self, self.bluetoothState != st else { return }
                self.bluetoothState = st
            }
        }
        bleManager.onBleStateChanged = { [weak self] st in
            Task { @MainActor in
                guard let self else { return }
                if self.bleState != st {
                    self.bleState = st
                }
                if st != .ready && st != .synchronizing {
                    self.iosTransferManager.onBleConnectionStateChanged(st)
                }
                if st == .disconnected {
                    self.isTextModelLoaded = false
                    self.loadedTextModelId = nil
                }
                if st == .disconnected && self.isAskingRemote {
                    self.askTimeoutTask?.cancel()
                    self.askTimeoutTask = nil
                    self.isAskingRemote = false
                    self.askStageLabel = nil
                    let hasPartial = !self.streamingAskText.isEmpty
                    if hasPartial {
                        self.askPartialInterrupted = true
                    }
                    let msg = hasPartial
                        ? "Bluetooth link dropped mid-answer — partial response preserved. Tap Retry to complete."
                        : "Bluetooth link dropped while waiting for Sovereign Vault. Reconnect and tap Retry."
                    self.liveAskActivity = LiveAskActivityState(
                        phase: .failed,
                        detail: "Bluetooth disconnected",
                        startedAt: self.liveAskActivity.startedAt,
                        activeModelId: self.liveAskActivity.activeModelId,
                        errorMessage: msg
                    )
                    self.showNotice(msg)
                }
                if st == .ready {
                    self.isLinkStale = false
                    self.lastBleError = nil
                }
            }
        }
        bleManager.onScanningChanged = { [weak self] scanning in
            Task { @MainActor in
                guard let self, self.isScanning != scanning else { return }
                self.isScanning = scanning
            }
        }
        bleManager.onDiscoveredChanged = { [weak self] list in
            Task { @MainActor in
                guard let self, self.discoveredVaults != list else { return }
                self.discoveredVaults = list
            }
        }
        bleManager.onPairingBusyChanged = { [weak self] stableId in
            Task { @MainActor in
                guard let self, self.pairingVaultStableId != stableId else { return }
                self.pairingVaultStableId = stableId
            }
        }
        bleManager.onPendingSasChanged = { [weak self] sas in
            Task { @MainActor in
                guard let self, self.pendingSas != sas else { return }
                self.pendingSas = sas
            }
        }
        bleManager.onError = { [weak self] msg in
            Task { @MainActor in
                guard let self, self.lastBleError != msg else { return }
                self.lastBleError = msg
            }
        }
        bleManager.onLiveStatusPush = { [weak self] status in
            Task { @MainActor in self?.applyLiveStatusIfChanged(status) }
        }
        bleManager.onLiveCaptionPush = { [weak self] cap in
            Task { @MainActor in self?.applyLiveCaptionIfChanged(cap) }
        }
        bleManager.onVaultRevisionPush = { [weak self] push in
            Task { @MainActor in
                self?.scheduleCoalescedDeltaSync(targetRevision: push.latestRevision)
            }
        }
        bleManager.onModelsStatePush = { [weak self] state in
            Task { @MainActor in
                guard let self else { return }
                if let existing = self.modelsState, existing.isEquivalentIgnoringTelemetryNoise(to: state) {
                    return
                }
                self.modelsState = state
                self.syncLoadedModelFlagsFromModelsState(state)
                self.checkPendingModelDownloadCompletion(state)
            }
        }
        bleManager.onAskStreamEvent = { [weak self] ev in
            Task { @MainActor in self?.handleAskStreamEvent(ev) }
        }
        bleManager.onSessionAuthenticated = { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                self.keyBundle = self.credentialsStore.getOrCreateIdentity()
                await self.flushOutboxQueue()
                let needsFull = self.keyBundle.lastVaultRevision <= 0
                    || (self.keyBundle.isStatelessMode && !self.hasHydratedStatelessSession)
                await self.syncDeltaNow(forceFull: needsFull)
                await self.refreshLiveStatus()
                await self.refreshRemoteModelsState()
                self.iosTransferManager.onBleConnectionStateChanged(.ready)
            }
        }
    }

    private func checkPendingModelDownloadCompletion(_ state: SovereignModelsStatePayload) {
        guard let watchId = pendingDownloadWatchModelId,
              let model = state.models.first(where: { $0.modelId == watchId }) else { return }
        let dlState = model.downloadState.uppercased()
        if dlState == "DOWNLOADING" || dlState == "QUEUED" || dlState == "PREPARING" || dlState == "VERIFYING" {
            let pct = Int((model.downloadProgress * 100).rounded())
            liveAskActivity.phase = .downloadingModel
            liveAskActivity.detail = "Downloading \(model.displayName) (\(pct)%)"
            liveAskActivity.activeModelId = model.modelId
            return
        }
        if model.isPresent {
            pendingDownloadWatchModelId = nil
            if let req = pendingModelReadiness, req.isWaitingForDownload {
                pendingModelReadiness = nil
                activeAskIsTimeline = req.isTimelineAsk
                activeAskIsGeneralChat = req.isGeneralChat
                isAskingRemote = true
                Task {
                    await loadModelAndContinueAsk(
                        model: model,
                        sessionId: req.sessionId,
                        question: req.question,
                        extraInstruction: req.extraInstruction,
                        isGeneralChat: req.isGeneralChat
                    )
                }
            }
        } else if dlState == "FAILED" || dlState == "CANCELLED" {
            pendingDownloadWatchModelId = nil
            let errMsg = model.errorMessage ?? "Download \(dlState.lowercased()) on Sovereign Vault."
            liveAskActivity = LiveAskActivityState(
                phase: .failed,
                detail: errMsg,
                startedAt: liveAskActivity.startedAt,
                activeModelId: model.modelId,
                errorMessage: errMsg
            )
            if var req = pendingModelReadiness {
                req.isWaitingForDownload = false
                pendingModelReadiness = req
            }
        }
    }

    private func handleAskStreamEvent(_ ev: SovereignAskStreamEventPayload) {
        if let active = activeAskQueryId, ev.queryId != active { return }
        if activeAskQueryId == ev.queryId {
            receivedStreamEventForActiveAsk = true
        }
        if !ev.isFinal {
            if let mappedPhase = CompanionActivityPhase.fromStageCode(ev.stageCode) {
                liveAskActivity.phase = mappedPhase
            }
            if let stage = ev.stageLabel, !stage.isEmpty {
                askStageLabel = stage
                liveAskActivity.detail = stage
            }
            if let modelId = ev.activeModelId, !modelId.isEmpty {
                liveAskActivity.activeModelId = modelId
            }
            if let stageCode = ev.stageCode?.uppercased(), stageCode == "GENERATING" || stageCode == "THINKING" {
                isTextModelLoaded = true
                if let modelId = ev.activeModelId, !modelId.isEmpty {
                    loadedTextModelId = modelId
                }
            }
            if let tool = ev.activeToolName, !tool.isEmpty {
                liveAskActivity.activeToolName = tool
            }
            if ev.thinkingTokens > 0 {
                liveAskActivity.thinkingTokens = ev.thinkingTokens
            }
            if ev.thinkingDurationMs > 0 {
                liveAskActivity.thinkingDurationMs = ev.thinkingDurationMs
            }
            if ev.elapsedMs > 0 {
                liveAskActivity.elapsedMs = ev.elapsedMs
            }
            if !ev.deltaText.isEmpty {
                askStageLabel = nil
                liveAskActivity.phase = .generating
                liveAskActivity.detail = "Writing answer…"
                streamingAskText += ev.deltaText
            }
            return
        }
        askTimeoutTask?.cancel()
        askTimeoutTask = nil
        isAskingRemote = false
        askStageLabel = nil
        askPartialInterrupted = false

        if let err = ev.errorMessage, !err.isEmpty {
            streamingAskText = ""
            activeAskQueryId = nil
            liveAskActivity = LiveAskActivityState(
                phase: .failed,
                detail: err,
                startedAt: liveAskActivity.startedAt,
                activeModelId: ev.activeModelId ?? liveAskActivity.activeModelId,
                errorMessage: err
            )
            showNotice(err)
            return
        }

        isTextModelLoaded = true
        if let modelId = ev.activeModelId, !modelId.isEmpty {
            loadedTextModelId = modelId
        }

        let finalAns = (ev.fullAnswer?.isEmpty == false ? ev.fullAnswer! : streamingAskText).trimmingCharacters(in: .whitespacesAndNewlines)
        let finalElapsedMs: Int64 = ev.elapsedMs > 0
            ? ev.elapsedMs
            : Int64(max(0, Date().timeIntervalSince(liveAskActivity.startedAt) * 1000))
        let completed = AskAnswerState(
            queryId: ev.queryId,
            question: activeAskQuestion,
            answer: finalAns,
            citedSources: ev.citedSources,
            providerUsed: ev.providerUsed ?? "Sovereign Vault • \(liveStatus?.activeLlmModelName ?? "Local AI")",
            grounded: ev.grounded,
            followUpSuggestions: ev.followUpSuggestions,
            detectedIntentLabel: ev.detectedIntentLabel,
            retrievalChannelsUsed: ev.retrievalChannelsUsed,
            activeModelId: ev.activeModelId ?? liveAskActivity.activeModelId,
            thinkingTokens: ev.thinkingTokens > 0 ? ev.thinkingTokens : liveAskActivity.thinkingTokens,
            thinkingDurationMs: ev.thinkingDurationMs > 0 ? ev.thinkingDurationMs : liveAskActivity.thinkingDurationMs,
            elapsedMs: finalElapsedMs
        )
        if activeAskIsTimeline {
            timelineAskAnswer = completed
            activeAskIsTimeline = false
        } else if activeAskIsGeneralChat {
            generalChatTurns = Array((generalChatTurns + [completed]).suffix(12))
            activeAskIsGeneralChat = false
        } else {
            latestAskAnswer = completed
            askSessionTurns = Array((askSessionTurns + [completed]).suffix(6))
        }
        streamingAskText = ""
        activeAskQueryId = nil
        activeAskQuestion = ""
        liveAskActivity = .idle
        if ev.vaultRevision > 0 {
            Task { await self.syncDeltaNow(forceFull: false) }
        }
    }

    private func startForegroundWatchdog() {
        watchdogTask?.cancel()
        watchdogTask = Task { [weak self] in
            while !Task.isCancelled {
                let intervalSeconds: Int = (self?.liveStatus?.isListening == true) ? 10 : 15
                try? await Task.sleep(for: .seconds(intervalSeconds))
                guard let self, self.isPaired else { continue }
                if self.bleState == .ready {
                    // Never send watchdog pings or force-reset BLE during active AI generation, model loads, or sync.
                    if self.isAskingRemote || !self.busyModelIds.isEmpty || self.syncStatus.isSyncing {
                        continue
                    }
                    let ok = await self.bleManager.watchdogPing()
                    if ok {
                        self.isLinkStale = false
                        self.consecutiveWatchdogMisses = 0
                        await self.flushOutboxQueue()
                        self.iosTransferManager.triggerUploadDrain()
                    } else {
                        self.consecutiveWatchdogMisses += 1
                        if self.consecutiveWatchdogMisses >= 2 {
                            self.isLinkStale = true
                            self.consecutiveWatchdogMisses = 0
                            self.bleManager.connectToPairedVault(forceReset: true)
                        }
                    }
                } else if self.bleState == .disconnected && self.bluetoothState == .poweredOn {
                    // Extra foreground safety net so neither Mac nor iPhone stays stuck offline after a Vault restart.
                    self.bleManager.connectToPairedVault()
                }
            }
        }
    }

    public func showNotice(_ message: String, undoLabel: String? = nil, onUndo: (() -> Void)? = nil) {
        bannerDismissTask?.cancel()
        banner = UndoBannerState(message: message, undoActionLabel: undoLabel)
        bannerUndoHandler = onUndo
        bannerDismissTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(undoLabel != nil ? 4.5 : 3.0))
            guard !Task.isCancelled else { return }
            self?.dismissBanner()
        }
    }

    private func encodeJson<T: Encodable>(_ value: T) -> String? {
        guard let data = try? JSONEncoder().encode(value) else { return nil }
        return String(data: data, encoding: .utf8)
    }
}

@MainActor
private enum ControllerGateState {
    static var captureInFlight = Set<ObjectIdentifier>()
    static var pendingTargetRevision: [ObjectIdentifier: Int64] = [:]
    static var revisionDebounceTasks: [ObjectIdentifier: Task<Void, Never>] = [:]
}

private final class ByteAccumulator: @unchecked Sendable {
    private let lock = NSLock()
    private var data = Data()

    func append(_ chunk: Data) {
        lock.lock()
        data.append(chunk)
        lock.unlock()
    }

    func snapshot() -> Data {
        lock.lock()
        defer { lock.unlock() }
        return data
    }
}

private extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}
