import CryptoKit
import Foundation
import SQLite3
import SunboProtocol

public enum IosAudioDbError: Error, LocalizedError {
    case forbiddenModeForIphone(String)
    case sqliteOpenFailed(String)
    case sqlitePrepareFailed(String)
    case sqliteStepFailed(String)
    case invalidWavFile(String)

    public var errorDescription: String? {
        switch self {
        case .forbiddenModeForIphone(let mode):
            return "\(mode) records on Android only and cannot originate on iPhone."
        case .sqliteOpenFailed(let m): return "iPhone capture DB open failed: \(m)"
        case .sqlitePrepareFailed(let m): return "iPhone capture DB prepare failed: \(m)"
        case .sqliteStepFailed(let m): return "iPhone capture DB step failed: \(m)"
        case .invalidWavFile(let m): return "Invalid WAV recording: \(m)"
        }
    }
}

public struct IosLocalSessionRecord: Identifiable, Sendable, Equatable {
    public var id: String { sessionId }
    public let sessionId: String
    public let captureMode: UnifiedRecordingMode
    public var title: String
    public var userContext: String
    public var recordingState: UnifiedSessionState
    public var transferState: AudioTransferState
    public var processingState: AudioProcessingState
    public let startTimestampMs: Int64
    public var endTimestampMs: Int64?
    public let createdAtMs: Int64
    public var updatedAtMs: Int64
    public var remoteRegistered: Bool
}

public struct IosLocalSegmentRecord: Identifiable, Sendable, Equatable {
    public var id: String { segmentId }
    public let segmentId: String
    public let sessionId: String
    public let sequenceNumber: Int64
    public let startTimestampMs: Int64
    public var endTimestampMs: Int64
    public var durationMs: Int64
    public let wavRelativePath: String
    public var wavSizeBytes: Int64
    public var sha256Hex: String
    public var transferState: AudioTransferState
    public var uploadedBytes: Int64
    public var retryCount: Int
    public var lastError: String?
    public var committedOnAndroid: Bool
    public var isFinalized: Bool
    public var audioStreamRole: String?
    public let createdAtMs: Int64
    public var updatedAtMs: Int64

    public init(
        segmentId: String,
        sessionId: String,
        sequenceNumber: Int64,
        startTimestampMs: Int64,
        endTimestampMs: Int64,
        durationMs: Int64,
        wavRelativePath: String,
        wavSizeBytes: Int64,
        sha256Hex: String,
        transferState: AudioTransferState,
        uploadedBytes: Int64,
        retryCount: Int,
        lastError: String?,
        committedOnAndroid: Bool,
        isFinalized: Bool,
        audioStreamRole: String? = nil,
        createdAtMs: Int64,
        updatedAtMs: Int64
    ) {
        self.segmentId = segmentId
        self.sessionId = sessionId
        self.sequenceNumber = sequenceNumber
        self.startTimestampMs = startTimestampMs
        self.endTimestampMs = endTimestampMs
        self.durationMs = durationMs
        self.wavRelativePath = wavRelativePath
        self.wavSizeBytes = wavSizeBytes
        self.sha256Hex = sha256Hex
        self.transferState = transferState
        self.uploadedBytes = uploadedBytes
        self.retryCount = retryCount
        self.lastError = lastError
        self.committedOnAndroid = committedOnAndroid
        self.isFinalized = isFinalized
        self.audioStreamRole = audioStreamRole
        self.createdAtMs = createdAtMs
        self.updatedAtMs = updatedAtMs
    }
}

public enum WavFileHelper {
    public static let sampleRate: UInt32 = 16_000
    public static let channels: UInt16 = 1
    public static let bitsPerSample: UInt16 = 16
    public static let byteRate: UInt32 = sampleRate * UInt32(channels) * UInt32(bitsPerSample / 8) // 32_000 B/s
    public static let headerSize = 44

    public static func makeHeader(pcmDataByteCount: UInt32) -> Data {
        var header = Data(capacity: headerSize)
        let blockAlign = UInt16(channels * (bitsPerSample / 8))
        let riffSize = pcmDataByteCount &+ 36

        header.append(contentsOf: Array("RIFF".utf8))
        header.append(contentsOf: withUnsafeBytes(of: riffSize.littleEndian) { Array($0) })
        header.append(contentsOf: Array("WAVE".utf8))
        header.append(contentsOf: Array("fmt ".utf8))
        header.append(contentsOf: withUnsafeBytes(of: UInt32(16).littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: UInt16(1).littleEndian) { Array($0) }) // PCM
        header.append(contentsOf: withUnsafeBytes(of: channels.littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: sampleRate.littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: byteRate.littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: blockAlign.littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: bitsPerSample.littleEndian) { Array($0) })
        header.append(contentsOf: Array("data".utf8))
        header.append(contentsOf: withUnsafeBytes(of: pcmDataByteCount.littleEndian) { Array($0) })
        return header
    }

    @discardableResult
    public static func patchHeaderOnly(at fileURL: URL) throws -> (fileSizeBytes: Int64, durationMs: Int64) {
        let attrs = try FileManager.default.attributesOfItem(atPath: fileURL.path)
        let fileSize = (attrs[.size] as? NSNumber)?.int64Value ?? 0
        guard fileSize >= Int64(headerSize) else {
            throw IosAudioDbError.invalidWavFile("Truncated WAV header (\(fileSize) bytes)")
        }
        let pcmBytes = UInt32(max(0, fileSize - Int64(headerSize)))
        let patchedHeader = makeHeader(pcmDataByteCount: pcmBytes)
        let handle = try FileHandle(forUpdating: fileURL)
        defer { try? handle.close() }
        try handle.seek(toOffset: 0)
        try handle.write(contentsOf: patchedHeader)
        try handle.synchronize()
        let durationMs = max(Int64(500), (Int64(pcmBytes) * 1000) / Int64(byteRate))
        return (fileSize, durationMs)
    }

    public static func finalizeAndHashWavFile(at fileURL: URL) throws -> (fileSizeBytes: Int64, durationMs: Int64, sha256Hex: String) {
        let (size, duration) = try patchHeaderOnly(at: fileURL)
        let sha = try streamingSha256Hex(fileURL: fileURL)
        return (size, duration, sha)
    }

    public static func streamingSha256Hex(fileURL: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: fileURL)
        defer { try? handle.close() }
        var hasher = SHA256()
        while true {
            let chunk = try handle.read(upToCount: 65_536) ?? Data()
            if chunk.isEmpty { break }
            hasher.update(data: chunk)
        }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }
}

/// Persistent SQLite3 queue & local WAV file directory for iPhone-native Voice Journal and Quick Capture.
///
/// Stored strictly under `Application Support/SunboRecordings` (protected with
/// `.completeUntilFirstUserAuthentication` so locked-screen recording writes never lose samples and
/// `isStatelessMode` mirror resets never wipe queued iPhone audio prior to Android confirmation).
public final class IosAudioSessionDatabase: @unchecked Sendable {
    private static let sqliteTransient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)

    public let recordingsRootURL: URL
    private let queue = DispatchQueue(label: "com.personalai.sunbo.ios.audio.db")
    private var db: OpaquePointer?

    private static var directoryAttributes: [FileAttributeKey: Any] {
        #if os(iOS)
        [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication]
        #else
        [.posixPermissions: NSNumber(value: 0o700)]
        #endif
    }

    private static var fileAttributes: [FileAttributeKey: Any] {
        #if os(iOS)
        [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication]
        #else
        [.posixPermissions: NSNumber(value: 0o600)]
        #endif
    }

    public static func defaultRootURL() -> URL {
        let fm = FileManager.default
        let base = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first ?? fm.temporaryDirectory
        let dir = base.appendingPathComponent("SunboRecordings", isDirectory: true)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true, attributes: Self.directoryAttributes)
        return dir
    }

    public init(rootURL: URL? = nil, inMemory: Bool = false) throws {
        let resolvedRoot = rootURL ?? Self.defaultRootURL()
        self.recordingsRootURL = resolvedRoot
        if !inMemory {
            try FileManager.default.createDirectory(at: resolvedRoot, withIntermediateDirectories: true, attributes: Self.directoryAttributes)
        }
        let dbPath = inMemory ? ":memory:" : resolvedRoot.appendingPathComponent("iphone_capture_queue.sqlite").path
        var handle: OpaquePointer?
        let rc = sqlite3_open_v2(dbPath, &handle, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_FULLMUTEX, nil)
        guard rc == SQLITE_OK, let handle else {
            let err = handle.flatMap { String(cString: sqlite3_errmsg($0)) } ?? "rc=\(rc)"
            if let handle { sqlite3_close(handle) }
            throw IosAudioDbError.sqliteOpenFailed(err)
        }
        self.db = handle
        if !inMemory {
            try? FileManager.default.setAttributes(Self.fileAttributes, ofItemAtPath: dbPath)
        }
        try exec("""
        PRAGMA journal_mode=WAL;
        PRAGMA synchronous=NORMAL;
        CREATE TABLE IF NOT EXISTS ios_seq_counter (
            id INTEGER PRIMARY KEY CHECK (id = 1),
            nextSeq INTEGER NOT NULL
        );
        INSERT OR IGNORE INTO ios_seq_counter(id, nextSeq) VALUES (1, 1);

        CREATE TABLE IF NOT EXISTS ios_capture_sessions (
            sessionId TEXT PRIMARY KEY,
            captureMode TEXT NOT NULL,
            title TEXT NOT NULL,
            userContext TEXT NOT NULL,
            recordingState TEXT NOT NULL,
            transferState TEXT NOT NULL,
            processingState TEXT NOT NULL,
            startTimestampMs INTEGER NOT NULL,
            endTimestampMs INTEGER,
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL,
            remoteRegistered INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX IF NOT EXISTS idx_ios_sessions_updated ON ios_capture_sessions(updatedAtMs DESC);

        CREATE TABLE IF NOT EXISTS ios_audio_segments (
            segmentId TEXT PRIMARY KEY,
            sessionId TEXT NOT NULL,
            sequenceNumber INTEGER NOT NULL,
            startTimestampMs INTEGER NOT NULL,
            endTimestampMs INTEGER NOT NULL,
            durationMs INTEGER NOT NULL,
            wavRelativePath TEXT NOT NULL,
            wavSizeBytes INTEGER NOT NULL,
            sha256Hex TEXT NOT NULL,
            transferState TEXT NOT NULL,
            uploadedBytes INTEGER NOT NULL DEFAULT 0,
            retryCount INTEGER NOT NULL DEFAULT 0,
            lastError TEXT,
            committedOnAndroid INTEGER NOT NULL DEFAULT 0,
            isFinalized INTEGER NOT NULL DEFAULT 0,
            audioStreamRole TEXT,
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_ios_seg_session ON ios_audio_segments(sessionId, sequenceNumber);
        CREATE INDEX IF NOT EXISTS idx_ios_seg_transfer ON ios_audio_segments(transferState, committedOnAndroid);
        """)
        // Idempotent migration for existing databases created before dual-stream macOS Meeting Mode.
        try? exec("ALTER TABLE ios_audio_segments ADD COLUMN audioStreamRole TEXT")
    }

    deinit {
        if let db { sqlite3_close(db) }
    }

    public func wavFileURL(relativePath: String) -> URL {
        recordingsRootURL.appendingPathComponent(relativePath, isDirectory: false)
    }

    public func prepareSegmentFileURL(sessionId: String, segmentId: String) throws -> (url: URL, relativePath: String) {
        let relDir = "segments/\(sessionId)"
        let relPath = "\(relDir)/\(segmentId).wav"
        let fullDir = recordingsRootURL.appendingPathComponent(relDir, isDirectory: true)
        try FileManager.default.createDirectory(at: fullDir, withIntermediateDirectories: true, attributes: Self.directoryAttributes)
        let fileURL = recordingsRootURL.appendingPathComponent(relPath, isDirectory: false)
        FileManager.default.createFile(atPath: fileURL.path, contents: WavFileHelper.makeHeader(pcmDataByteCount: 0), attributes: Self.fileAttributes)
        return (fileURL, relPath)
    }

    public func nextSequenceNumber() throws -> Int64 {
        try queue.sync {
            let cur = try querySingleInt64("SELECT nextSeq FROM ios_seq_counter WHERE id = 1") ?? 1
            try exec("UPDATE ios_seq_counter SET nextSeq = ? WHERE id = 1", params: [cur + 1])
            return cur
        }
    }

    public func createSession(
        sessionId: String,
        captureMode: UnifiedRecordingMode,
        title: String,
        userContext: String,
        startTimestampMs: Int64
    ) throws -> IosLocalSessionRecord {
        guard CaptureModePolicy.canCompanionPushAudio(
            modeName: captureMode.rawValue,
            captureDeviceName: sessionId.hasPrefix("mac_") ? "MACOS" : "IPHONE",
            sourceDeviceId: sessionId
        ) else {
            throw IosAudioDbError.forbiddenModeForIphone(captureMode.displayName)
        }
        let rec = IosLocalSessionRecord(
            sessionId: sessionId,
            captureMode: captureMode,
            title: title,
            userContext: userContext,
            recordingState: .recording,
            transferState: .queued,
            processingState: .none,
            startTimestampMs: startTimestampMs,
            endTimestampMs: nil,
            createdAtMs: startTimestampMs,
            updatedAtMs: startTimestampMs,
            remoteRegistered: false
        )
        try upsertSession(rec)
        return rec
    }

    public func upsertSession(_ s: IosLocalSessionRecord) throws {
        guard CaptureModePolicy.canCompanionPushAudio(
            modeName: s.captureMode.rawValue,
            captureDeviceName: s.sessionId.hasPrefix("mac_") ? "MACOS" : "IPHONE",
            sourceDeviceId: s.sessionId
        ) else {
            throw IosAudioDbError.forbiddenModeForIphone(s.captureMode.displayName)
        }
        try queue.sync {
            try exec("""
            INSERT OR REPLACE INTO ios_capture_sessions(
                sessionId, captureMode, title, userContext, recordingState, transferState,
                processingState, startTimestampMs, endTimestampMs, createdAtMs, updatedAtMs, remoteRegistered
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, params: [
                s.sessionId,
                s.captureMode.rawValue,
                s.title,
                s.userContext,
                s.recordingState.rawValue,
                s.transferState.rawValue,
                s.processingState.rawValue,
                s.startTimestampMs,
                s.endTimestampMs as Any?,
                s.createdAtMs,
                s.updatedAtMs,
                s.remoteRegistered ? 1 : 0
            ])
        }
    }

    public func updateSessionState(
        sessionId: String,
        recordingState: UnifiedSessionState,
        transferState: AudioTransferState? = nil,
        processingState: AudioProcessingState? = nil,
        endTimestampMs: Int64? = nil,
        remoteRegistered: Bool? = nil,
        updatedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) throws {
        try queue.sync {
            guard var cur = try fetchSessionLocked(sessionId: sessionId) else { return }
            cur.recordingState = recordingState
            if let transferState { cur.transferState = transferState }
            if let processingState { cur.processingState = processingState }
            if let endTimestampMs { cur.endTimestampMs = endTimestampMs }
            if let remoteRegistered { cur.remoteRegistered = remoteRegistered }
            cur.updatedAtMs = updatedAtMs
            try exec("""
            UPDATE ios_capture_sessions
            SET recordingState = ?, transferState = ?, processingState = ?,
                endTimestampMs = ?, remoteRegistered = ?, updatedAtMs = ?
            WHERE sessionId = ?
            """, params: [
                cur.recordingState.rawValue,
                cur.transferState.rawValue,
                cur.processingState.rawValue,
                cur.endTimestampMs as Any?,
                cur.remoteRegistered ? 1 : 0,
                cur.updatedAtMs,
                sessionId
            ])
        }
    }

    public func updateSessionTitle(
        sessionId: String,
        title: String,
        updatedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) throws {
        let clean = String(title.trimmingCharacters(in: .whitespacesAndNewlines).prefix(120))
        guard !sessionId.isEmpty, !clean.isEmpty else { return }
        try queue.sync {
            try exec("""
            UPDATE ios_capture_sessions
            SET title = ?, updatedAtMs = ?
            WHERE sessionId = ?
            """, params: [clean, updatedAtMs, sessionId])
        }
    }

    public func upsertSegment(_ seg: IosLocalSegmentRecord) throws {
        try queue.sync {
            try exec("""
            INSERT OR REPLACE INTO ios_audio_segments(
                segmentId, sessionId, sequenceNumber, startTimestampMs, endTimestampMs, durationMs,
                wavRelativePath, wavSizeBytes, sha256Hex, transferState, uploadedBytes, retryCount,
                lastError, committedOnAndroid, isFinalized, audioStreamRole, createdAtMs, updatedAtMs
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, params: [
                seg.segmentId,
                seg.sessionId,
                seg.sequenceNumber,
                seg.startTimestampMs,
                seg.endTimestampMs,
                seg.durationMs,
                seg.wavRelativePath,
                seg.wavSizeBytes,
                seg.sha256Hex,
                seg.transferState.rawValue,
                seg.uploadedBytes,
                seg.retryCount,
                seg.lastError as Any?,
                seg.committedOnAndroid ? 1 : 0,
                seg.isFinalized ? 1 : 0,
                seg.audioStreamRole as Any?,
                seg.createdAtMs,
                seg.updatedAtMs
            ])
        }
    }

    public func markSegmentFinalized(
        segmentId: String,
        endTimestampMs: Int64,
        durationMs: Int64,
        wavSizeBytes: Int64,
        sha256Hex: String
    ) throws {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        try queue.sync {
            try exec("""
            UPDATE ios_audio_segments
            SET endTimestampMs = ?, durationMs = ?, wavSizeBytes = ?, sha256Hex = ?,
                isFinalized = 1, transferState = 'QUEUED', updatedAtMs = ?
            WHERE segmentId = ?
            """, params: [endTimestampMs, durationMs, wavSizeBytes, sha256Hex, now, segmentId])
        }
    }

    public func updateSegmentTransferProgress(segmentId: String, uploadedBytes: Int64, state: AudioTransferState = .transferring) throws {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        try queue.sync {
            try exec("""
            UPDATE ios_audio_segments
            SET uploadedBytes = ?, transferState = ?, updatedAtMs = ?, lastError = NULL
            WHERE segmentId = ? AND committedOnAndroid = 0
            """, params: [uploadedBytes, state.rawValue, now, segmentId])
        }
    }

    public func markSegmentTransferFailure(segmentId: String, error: String, uploadedBytes: Int64? = nil) throws {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        try queue.sync {
            if let uploadedBytes {
                try exec("""
                UPDATE ios_audio_segments
                SET uploadedBytes = ?, transferState = 'PAUSED_RETRY', retryCount = retryCount + 1,
                    lastError = ?, updatedAtMs = ?
                WHERE segmentId = ? AND committedOnAndroid = 0
                """, params: [uploadedBytes, error, now, segmentId])
            } else {
                try exec("""
                UPDATE ios_audio_segments
                SET transferState = 'PAUSED_RETRY', retryCount = retryCount + 1,
                    lastError = ?, updatedAtMs = ?
                WHERE segmentId = ? AND committedOnAndroid = 0
                """, params: [error, now, segmentId])
            }
        }
    }

    public func markSegmentCommittedOnAndroid(segmentId: String, wavSizeBytes: Int64? = nil) throws {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        try queue.sync {
            if let wavSizeBytes {
                try exec("""
                UPDATE ios_audio_segments
                SET committedOnAndroid = 1, transferState = 'TRANSFERRED',
                    uploadedBytes = ?, lastError = NULL, updatedAtMs = ?
                WHERE segmentId = ?
                """, params: [wavSizeBytes, now, segmentId])
            } else {
                try exec("""
                UPDATE ios_audio_segments
                SET committedOnAndroid = 1, transferState = 'TRANSFERRED',
                    uploadedBytes = wavSizeBytes, lastError = NULL, updatedAtMs = ?
                WHERE segmentId = ?
                """, params: [now, segmentId])
            }
        }
    }

    /// Critical audio preservation guarantee: deletes the local iPhone WAV copy ONLY if Android
    /// has already acknowledged SHA-256 verified commit (`committedOnAndroid == 1`).
    @discardableResult
    public func deleteLocalWavIfCommitted(segmentId: String) throws -> Bool {
        try queue.sync {
            let segs = try fetchSegmentsLocked(whereClause: "segmentId = ? LIMIT 1", params: [segmentId])
            guard let seg = segs.first, seg.committedOnAndroid else {
                return false
            }
            let url = wavFileURL(relativePath: seg.wavRelativePath)
            if FileManager.default.fileExists(atPath: url.path) {
                try? FileManager.default.removeItem(at: url)
            }
            return true
        }
    }

    public func fetchSession(sessionId: String) throws -> IosLocalSessionRecord? {
        try queue.sync { try fetchSessionLocked(sessionId: sessionId) }
    }

    public func fetchRecentSessions(limit: Int = 50) throws -> [IosLocalSessionRecord] {
        try queue.sync {
            try fetchSessionsLocked(whereClause: "1=1 ORDER BY updatedAtMs DESC LIMIT ?", params: [limit])
        }
    }

    public func fetchAllSegments(limit: Int = 200) throws -> [IosLocalSegmentRecord] {
        try queue.sync {
            try fetchSegmentsLocked(whereClause: "1=1 ORDER BY createdAtMs DESC LIMIT ?", params: [limit])
        }
    }

    public func fetchSegments(sessionId: String) throws -> [IosLocalSegmentRecord] {
        try queue.sync {
            try fetchSegmentsLocked(whereClause: "sessionId = ? ORDER BY sequenceNumber ASC", params: [sessionId])
        }
    }

    public func fetchPendingUploadSegments() throws -> [IosLocalSegmentRecord] {
        try queue.sync {
            try fetchSegmentsLocked(
                whereClause: "isFinalized = 1 AND committedOnAndroid = 0 AND transferState != 'FAILED' ORDER BY sequenceNumber ASC",
                params: []
            )
        }
    }

    /// Recovers incomplete WAV files and interrupted recording sessions after crash, phone call termination,
    /// or iOS background suspension so zero recorded audio is ever lost.
    @discardableResult
    public func recoverInterruptedCaptureOnLaunch() throws -> Int {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        return try queue.sync {
            var recoveredCount = 0
            let unfinalized = try fetchSegmentsLocked(whereClause: "isFinalized = 0", params: [])
            for seg in unfinalized {
                let fileURL = wavFileURL(relativePath: seg.wavRelativePath)
                if FileManager.default.fileExists(atPath: fileURL.path),
                   let rawData = try? Data(contentsOf: fileURL),
                   SpeechAudioCodec.isImaAdpcmWav(rawData),
                   let sha = try? WavFileHelper.streamingSha256Hex(fileURL: fileURL) {
                    let durMs = SpeechAudioCodec.durationMs(forWavData: rawData)
                    try exec("""
                    UPDATE ios_audio_segments
                    SET wavSizeBytes = ?, durationMs = ?, endTimestampMs = ?, sha256Hex = ?,
                        isFinalized = 1, transferState = 'QUEUED', updatedAtMs = ?
                    WHERE segmentId = ?
                    """, params: [Int64(rawData.count), durMs, seg.startTimestampMs + durMs, sha, now, seg.segmentId])
                    recoveredCount += 1
                } else if FileManager.default.fileExists(atPath: fileURL.path),
                   let res = try? WavFileHelper.finalizeAndHashWavFile(at: fileURL),
                   res.fileSizeBytes > Int64(WavFileHelper.headerSize) {
                    try exec("""
                    UPDATE ios_audio_segments
                    SET wavSizeBytes = ?, durationMs = ?, endTimestampMs = ?, sha256Hex = ?,
                        isFinalized = 1, transferState = 'QUEUED', updatedAtMs = ?
                    WHERE segmentId = ?
                    """, params: [
                        res.fileSizeBytes,
                        res.durationMs,
                        seg.startTimestampMs + res.durationMs,
                        res.sha256Hex,
                        now,
                        seg.segmentId
                    ])
                    recoveredCount += 1
                } else {
                    try exec("""
                    UPDATE ios_audio_segments
                    SET isFinalized = 1, transferState = 'FAILED', lastError = 'Empty audio before interruption', updatedAtMs = ?
                    WHERE segmentId = ?
                    """, params: [now, seg.segmentId])
                }
            }

            // Reset any finalized uncommitted segments left stuck in TRANSFERRING or PAUSED_RETRY
            // from an interrupted link/crash so they resume automatically over fast L2CAP on launch.
            try exec("""
            UPDATE ios_audio_segments
            SET transferState = 'QUEUED', lastError = NULL, updatedAtMs = ?
            WHERE isFinalized = 1 AND committedOnAndroid = 0 AND transferState IN ('TRANSFERRING', 'PAUSED_RETRY')
            """, params: [now])

            let openSessions = try fetchSessionsLocked(
                whereClause: "recordingState IN ('STARTING', 'RECORDING', 'PAUSED', 'STOPPING')",
                params: []
            )
            for sess in openSessions {
                let segs = try fetchSegmentsLocked(whereClause: "sessionId = ?", params: [sess.sessionId])
                let hasQueued = segs.contains { $0.isFinalized && !$0.committedOnAndroid && $0.transferState != .failed }
                let allDone = !segs.isEmpty && segs.allSatisfy { $0.committedOnAndroid }
                let nextTransfer: AudioTransferState = hasQueued ? .queued : (allDone ? .transferred : .notApplicable)
                let endMs = segs.map(\.endTimestampMs).max() ?? sess.updatedAtMs
                try exec("""
                UPDATE ios_capture_sessions
                SET recordingState = 'SAVED_LOCALLY', transferState = ?, endTimestampMs = ?, updatedAtMs = ?
                WHERE sessionId = ?
                """, params: [nextTransfer.rawValue, endMs, now, sess.sessionId])
            }
            return recoveredCount
        }
    }

    // MARK: - Private SQLite helpers

    private func fetchSessionLocked(sessionId: String) throws -> IosLocalSessionRecord? {
        try fetchSessionsLocked(whereClause: "sessionId = ? LIMIT 1", params: [sessionId]).first
    }

    private func fetchSessionsLocked(whereClause: String, params: [Any?]) throws -> [IosLocalSessionRecord] {
        let sql = """
        SELECT sessionId, captureMode, title, userContext, recordingState, transferState,
               processingState, startTimestampMs, endTimestampMs, createdAtMs, updatedAtMs, remoteRegistered
        FROM ios_capture_sessions
        WHERE \(whereClause)
        """
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK, let stmt else {
            throw IosAudioDbError.sqlitePrepareFailed(lastErr())
        }
        defer { sqlite3_finalize(stmt) }
        bind(stmt: stmt, params: params)

        var out: [IosLocalSessionRecord] = []
        while sqlite3_step(stmt) == SQLITE_ROW {
            let mode = UnifiedRecordingMode.fromWire(colText(stmt, 1)) ?? .quickCapture
            let recState = UnifiedSessionState(rawValue: colText(stmt, 4)) ?? .savedLocally
            let txState = AudioTransferState(rawValue: colText(stmt, 5)) ?? .queued
            let procState = AudioProcessingState(rawValue: colText(stmt, 6)) ?? .none
            out.append(IosLocalSessionRecord(
                sessionId: colText(stmt, 0),
                captureMode: mode,
                title: colText(stmt, 2),
                userContext: colText(stmt, 3),
                recordingState: recState,
                transferState: txState,
                processingState: procState,
                startTimestampMs: sqlite3_column_int64(stmt, 7),
                endTimestampMs: sqlite3_column_type(stmt, 8) == SQLITE_NULL ? nil : sqlite3_column_int64(stmt, 8),
                createdAtMs: sqlite3_column_int64(stmt, 9),
                updatedAtMs: sqlite3_column_int64(stmt, 10),
                remoteRegistered: sqlite3_column_int(stmt, 11) != 0
            ))
        }
        return out
    }

    private func fetchSegmentsLocked(whereClause: String, params: [Any?]) throws -> [IosLocalSegmentRecord] {
        let sql = """
        SELECT segmentId, sessionId, sequenceNumber, startTimestampMs, endTimestampMs, durationMs,
               wavRelativePath, wavSizeBytes, sha256Hex, transferState, uploadedBytes, retryCount,
               lastError, committedOnAndroid, isFinalized, audioStreamRole, createdAtMs, updatedAtMs
        FROM ios_audio_segments
        WHERE \(whereClause)
        """
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK, let stmt else {
            throw IosAudioDbError.sqlitePrepareFailed(lastErr())
        }
        defer { sqlite3_finalize(stmt) }
        bind(stmt: stmt, params: params)

        var out: [IosLocalSegmentRecord] = []
        while sqlite3_step(stmt) == SQLITE_ROW {
            let txState = AudioTransferState(rawValue: colText(stmt, 9)) ?? .queued
            out.append(IosLocalSegmentRecord(
                segmentId: colText(stmt, 0),
                sessionId: colText(stmt, 1),
                sequenceNumber: sqlite3_column_int64(stmt, 2),
                startTimestampMs: sqlite3_column_int64(stmt, 3),
                endTimestampMs: sqlite3_column_int64(stmt, 4),
                durationMs: sqlite3_column_int64(stmt, 5),
                wavRelativePath: colText(stmt, 6),
                wavSizeBytes: sqlite3_column_int64(stmt, 7),
                sha256Hex: colText(stmt, 8),
                transferState: txState,
                uploadedBytes: sqlite3_column_int64(stmt, 10),
                retryCount: Int(sqlite3_column_int(stmt, 11)),
                lastError: sqlite3_column_type(stmt, 12) == SQLITE_NULL ? nil : colText(stmt, 12),
                committedOnAndroid: sqlite3_column_int(stmt, 13) != 0,
                isFinalized: sqlite3_column_int(stmt, 14) != 0,
                audioStreamRole: sqlite3_column_type(stmt, 15) == SQLITE_NULL ? nil : colText(stmt, 15),
                createdAtMs: sqlite3_column_int64(stmt, 16),
                updatedAtMs: sqlite3_column_int64(stmt, 17)
            ))
        }
        return out
    }

    private func querySingleInt64(_ sql: String) throws -> Int64? {
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK, let stmt else {
            throw IosAudioDbError.sqlitePrepareFailed(lastErr())
        }
        defer { sqlite3_finalize(stmt) }
        if sqlite3_step(stmt) == SQLITE_ROW {
            return sqlite3_column_int64(stmt, 0)
        }
        return nil
    }

    private func exec(_ sql: String) throws {
        var errMsg: UnsafeMutablePointer<CChar>?
        if sqlite3_exec(db, sql, nil, nil, &errMsg) != SQLITE_OK {
            let msg = errMsg.map { String(cString: $0) } ?? lastErr()
            if let errMsg { sqlite3_free(errMsg) }
            throw IosAudioDbError.sqliteStepFailed(msg)
        }
    }

    private func exec(_ sql: String, params: [Any?]) throws {
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK, let stmt else {
            throw IosAudioDbError.sqlitePrepareFailed(lastErr())
        }
        defer { sqlite3_finalize(stmt) }
        bind(stmt: stmt, params: params)
        let rc = sqlite3_step(stmt)
        guard rc == SQLITE_DONE || rc == SQLITE_ROW else {
            throw IosAudioDbError.sqliteStepFailed(lastErr())
        }
    }

    private func bind(stmt: OpaquePointer, params: [Any?]) {
        for (idx, val) in params.enumerated() {
            let pos = Int32(idx + 1)
            switch val {
            case nil:
                sqlite3_bind_null(stmt, pos)
            case let s as String:
                sqlite3_bind_text(stmt, pos, s, -1, Self.sqliteTransient)
            case let i as Int:
                sqlite3_bind_int64(stmt, pos, Int64(i))
            case let i64 as Int64:
                sqlite3_bind_int64(stmt, pos, i64)
            case let b as Bool:
                sqlite3_bind_int(stmt, pos, b ? 1 : 0)
            default:
                sqlite3_bind_text(stmt, pos, String(describing: val!), -1, Self.sqliteTransient)
            }
        }
    }

    private func colText(_ stmt: OpaquePointer, _ idx: Int32) -> String {
        guard let cStr = sqlite3_column_text(stmt, idx) else { return "" }
        return String(cString: cStr)
    }

    private func lastErr() -> String {
        db.flatMap { String(cString: sqlite3_errmsg($0)) } ?? "Unknown SQLite error"
    }
}
