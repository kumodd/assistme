import Foundation

public enum PeerRoleType: String, Codable, Sendable, Equatable {
    case secondaryRecorder = "SECONDARY_RECORDER"
    case sovereignVault = "SOVEREIGN_VAULT"
}

public enum BleConnectionState: String, Codable, Sendable, Equatable {
    case disconnected = "DISCONNECTED"
    case connecting = "CONNECTING"
    case connected = "CONNECTED"
    case authenticating = "AUTHENTICATING"
    case ready = "READY"
    case synchronizing = "SYNCHRONIZING"
    case syncError = "SYNC_ERROR"
}

public enum BleMessageType: UInt8, Sendable, Equatable {
    case command = 0x01
    case ack = 0x02
    case statusEvent = 0x03
    case config = 0x04
    case syncCtrl = 0x05
    case syncData = 0x06
}

public enum CommandType: String, Codable, Sendable, Equatable, CaseIterable {
    case startRecording = "START_RECORDING"
    case stopRecording = "STOP_RECORDING"
    case getStatus = "GET_STATUS"
    case getBattery = "GET_BATTERY"
    case getStorage = "GET_STORAGE"
    case getDeviceInfo = "GET_DEVICE_INFO"
    case syncData = "SYNC_DATA"
    case setConfig = "SET_CONFIG"
    case ping = "PING"
    case syncAck = "SYNC_ACK"
    case fetchSegmentChunk = "FETCH_SEGMENT_CHUNK"
    case authVerify = "AUTH_VERIFY"
    case pairExchange = "PAIR_EXCHANGE"
    // Sovereign Vault Remote Control opcodes
    case svGetLiveStatus = "SV_GET_LIVE_STATUS"
    case svControlCapture = "SV_CONTROL_CAPTURE"
    case svUpdateConfig = "SV_UPDATE_CONFIG"
    case svTriggerPipeline = "SV_TRIGGER_PIPELINE"
    case svAskQuestion = "SV_ASK_QUESTION"
    case svAskCancel = "SV_ASK_CANCEL"
    case svMutateVault = "SV_MUTATE_VAULT"
    case svGenerateAiReport = "SV_GENERATE_AI_REPORT"
    case svSyncDelta = "SV_SYNC_DELTA"
    case svFetchAudioClip = "SV_FETCH_AUDIO_CLIP"
    case svGetModelsState = "SV_GET_MODELS_STATE"
    case svManageModel = "SV_MANAGE_MODEL"
    case svSwitchCaptureMode = "SV_SWITCH_CAPTURE_MODE"
    case svRegisterIphoneAudio = "SV_REGISTER_IPHONE_AUDIO"
    case svPushAudioChunkGatt = "SV_PUSH_AUDIO_CHUNK_GATT"
    case svCommitIphoneSegment = "SV_COMMIT_IPHONE_SEGMENT"

    public var opCode: UInt8 {
        switch self {
        case .startRecording: return 0x01
        case .stopRecording: return 0x02
        case .getStatus: return 0x03
        case .getBattery: return 0x04
        case .getStorage: return 0x05
        case .getDeviceInfo: return 0x06
        case .syncData: return 0x07
        case .setConfig: return 0x08
        case .ping: return 0x09
        case .syncAck: return 0x0A
        case .fetchSegmentChunk: return 0x0B
        case .authVerify: return 0x10
        case .pairExchange: return 0x11
        case .svGetLiveStatus: return 0x30
        case .svControlCapture: return 0x31
        case .svUpdateConfig: return 0x32
        case .svTriggerPipeline: return 0x33
        case .svAskQuestion: return 0x34
        case .svAskCancel: return 0x35
        case .svMutateVault: return 0x36
        case .svGenerateAiReport: return 0x37
        case .svSyncDelta: return 0x38
        case .svFetchAudioClip: return 0x39
        case .svGetModelsState: return 0x3A
        case .svManageModel: return 0x3B
        case .svSwitchCaptureMode: return 0x3C
        case .svRegisterIphoneAudio: return 0x3D
        case .svPushAudioChunkGatt: return 0x3E
        case .svCommitIphoneSegment: return 0x3F
        }
    }

    public var isSovereignCommand: Bool {
        opCode >= 0x30 && opCode <= 0x3F
    }

    public static func fromOpCode(_ code: UInt8) -> CommandType? {
        allCases.first { $0.opCode == code }
    }
}

public enum StatusEventType: UInt8, Sendable, Equatable, CaseIterable {
    case recorderStatus = 0x21
    case authChallenge = 0x22
    case batteryInfo = 0x23
    case storageInfo = 0x24
    case syncManifest = 0x25
    case svLiveStatusPush = 0x40
    case svLiveCaptionPush = 0x41
    case svAskStreamEvent = 0x42
    case svVaultRevisionPush = 0x43
    case svModelsStatePush = 0x44
}

public enum ProtocolErrorCode: String, Codable, Sendable, Equatable {
    case none = "NONE"
    case serviceNotRunning = "SERVICE_NOT_RUNNING"
    case userInteractionRequired = "USER_INTERACTION_REQUIRED"
    case permissionMissing = "PERMISSION_MISSING"
    case authFailed = "AUTH_FAILED"
    case replayDetected = "REPLAY_DETECTED"
    case expired = "EXPIRED"
    case storageFull = "STORAGE_FULL"
    case busy = "BUSY"
    case invalidArgument = "INVALID_ARGUMENT"
    case unsupportedVersion = "UNSUPPORTED_VERSION"
    case internalError = "INTERNAL_ERROR"
    case audioAlreadyShredded = "AUDIO_ALREADY_SHREDDED"
}

public enum SyncTransportMode: String, Codable, Sendable, Equatable {
    case l2capCoc = "L2CAP_COC"
    case gattChunked = "GATT_CHUNKED"
}

public struct DeviceInfoPayload: Codable, Sendable, Equatable {
    public let deviceId: String
    public let deviceName: String
    public let firmwareVersion: String
    public let protocolVersion: Int
    public let pairedDeviceId: String?
    public let l2capSupported: Bool
    public let maxMtuHint: Int
    public let manufacturer: String
    public let model: String
    public let androidSdk: Int
    public let peerRole: PeerRoleType?
}

public struct PingPayload: Codable, Sendable, Equatable {
    public let clientTimeMs: Int64
    public init(clientTimeMs: Int64) { self.clientTimeMs = clientTimeMs }
}

public struct PingResponsePayload: Codable, Sendable, Equatable {
    public let clientTimeMs: Int64
    public let serverTimeMs: Int64
    public let recorderState: String
    public let uptimeMs: Int64
}

public struct AuthChallengePayload: Codable, Sendable, Equatable {
    public let serverNonceBase64: String
    public let serverTimeMs: Int64
    public let deviceId: String
    public let pairedDeviceId: String?
}

public struct AuthVerifyPayload: Codable, Sendable, Equatable {
    public let clientDeviceId: String
    public let clientNonceBase64: String
    public let challengeResponseBase64: String
    public let clientTimeMs: Int64

    public init(
        clientDeviceId: String,
        clientNonceBase64: String,
        challengeResponseBase64: String,
        clientTimeMs: Int64
    ) {
        self.clientDeviceId = clientDeviceId
        self.clientNonceBase64 = clientNonceBase64
        self.challengeResponseBase64 = challengeResponseBase64
        self.clientTimeMs = clientTimeMs
    }
}

public struct PairingExchangeRequestPayload: Codable, Sendable, Equatable {
    public let clientDeviceId: String
    public let clientDeviceName: String
    public let clientPublicKeyBase64: String

    public init(clientDeviceId: String, clientDeviceName: String, clientPublicKeyBase64: String) {
        self.clientDeviceId = clientDeviceId
        self.clientDeviceName = clientDeviceName
        self.clientPublicKeyBase64 = clientPublicKeyBase64
    }
}

public struct PairingExchangeResponsePayload: Codable, Sendable, Equatable {
    public let serverDeviceId: String
    public let serverDeviceName: String
    public let serverPublicKeyBase64: String
    public let sasCode: String
    public let accepted: Bool
    public let peerRole: PeerRoleType?
}

public struct FetchSegmentChunkRequestPayload: Codable, Sendable, Equatable {
    public let segmentId: String
    public let byteOffset: Int64
    public let maxBytes: Int

    public init(segmentId: String, byteOffset: Int64, maxBytes: Int = 2_048) {
        self.segmentId = segmentId
        self.byteOffset = byteOffset
        self.maxBytes = maxBytes
    }
}

public struct FetchSegmentChunkResponsePayload: Codable, Sendable, Equatable {
    public let segmentId: String
    public let byteOffset: Int64
    public let totalBytes: Int64
    public let eof: Bool
    public let dataBase64: String
}

public struct AcknowledgementPayload: Codable, Sendable, Equatable {
    public let commandId: String
    public let commandType: CommandType
    public let success: Bool
    public let errorCode: ProtocolErrorCode
    public let message: String
    public let serverTimeMs: Int64
    public let dataJson: String?

    public init(
        commandId: String,
        commandType: CommandType,
        success: Bool,
        errorCode: ProtocolErrorCode = .none,
        message: String = "",
        serverTimeMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        dataJson: String? = nil
    ) {
        self.commandId = commandId
        self.commandType = commandType
        self.success = success
        self.errorCode = errorCode
        self.message = message
        self.serverTimeMs = serverTimeMs
        self.dataJson = dataJson
    }
}
