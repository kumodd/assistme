@preconcurrency import CoreBluetooth
import Foundation
import SunboProtocol

/// Dedicated background-thread blocking I/O bridge for CoreBluetooth `CBL2CAPChannel` streams.
/// Ensures L2CAP CoC reads/writes never block the MainActor or CoreBluetooth delegate queue.
public final class SovereignL2capClient: @unchecked Sendable {

    public enum TransferError: Error, LocalizedError {
        case streamUnavailable
        case writeFailed
        case readTimedOut
        case readFailed(String)

        public var errorDescription: String? {
            switch self {
            case .streamUnavailable: return "L2CAP channel streams unavailable"
            case .writeFailed: return "Failed writing request to L2CAP channel"
            case .readTimedOut: return "L2CAP transfer timed out"
            case .readFailed(let m): return "L2CAP read error: \(m)"
            }
        }
    }

    public static func fetchVaultDelta(
        channel: CBL2CAPChannel,
        sinceRevision: Int64,
        sinceTimestampMs: Int64,
        resumeOffsetBytes: Int64 = 0,
        sessionEncryptionKey: Data,
        sessionHmacKey: Data,
        sessionContext: Data,
        timeoutSeconds: TimeInterval = 35,
        onChunk: (@Sendable (Data) -> Void)? = nil
    ) async throws -> Data {
        try await runOnStreamThread(channel: channel, timeoutSeconds: timeoutSeconds) { input, output, deadline in
            let reqBytes = SovereignL2capFraming.buildAuthenticatedVaultDeltaRequest(
                sinceRevision: sinceRevision,
                sinceTimestampMs: sinceTimestampMs,
                resumeOffsetBytes: resumeOffsetBytes,
                sessionHmacKey: sessionHmacKey,
                sessionContext: sessionContext
            )
            try writeAll(output, data: reqBytes, deadline: deadline)
            let gzipBytes = try SovereignL2capFraming.receiveEncryptedPayload(
                readExact: { count in try readExact(input, count: count, deadline: deadline) },
                aadContext: "sv_delta|\(sinceRevision)",
                resumeOffsetBytes: resumeOffsetBytes,
                sessionEncryptionKey: sessionEncryptionKey,
                onChunk: onChunk
            )
            try? writeAll(output, data: SovereignL2capFraming.buildEndOfSession(), deadline: Date().addingTimeInterval(2))
            return gzipBytes
        }
    }

    public static func fetchAudioClip(
        channel: CBL2CAPChannel,
        segmentId: String,
        resumeOffsetBytes: Int64 = 0,
        sessionEncryptionKey: Data,
        sessionHmacKey: Data,
        sessionContext: Data,
        timeoutSeconds: TimeInterval = 60,
        onChunk: (@Sendable (Data) -> Void)? = nil,
        onProgress: @Sendable @escaping (Float) -> Void
    ) async throws -> Data {
        try await runOnStreamThread(channel: channel, timeoutSeconds: timeoutSeconds) { input, output, deadline in
            let reqBytes = SovereignL2capFraming.buildAuthenticatedAudioClipRequest(
                segmentId: segmentId,
                resumeOffsetBytes: resumeOffsetBytes,
                sessionHmacKey: sessionHmacKey,
                sessionContext: sessionContext
            )
            try writeAll(output, data: reqBytes, deadline: deadline)
            let wavBytes = try SovereignL2capFraming.receiveEncryptedPayload(
                readExact: { count in try readExact(input, count: count, deadline: deadline) },
                aadContext: "sv_audio|\(segmentId)",
                resumeOffsetBytes: resumeOffsetBytes,
                sessionEncryptionKey: sessionEncryptionKey,
                onChunk: onChunk,
                onProgress: { got, total in
                    if total > 0 {
                        onProgress(min(1, max(0, Float(got) / Float(total))))
                    }
                }
            )
            try? writeAll(output, data: SovereignL2capFraming.buildEndOfSession(), deadline: Date().addingTimeInterval(2))
            return wavBytes
        }
    }

    public struct PushAudioItem: Sendable {
        public let segmentId: String
        public let wavData: Data
        public let sha256Hex: String
        public let resumeOffsetHint: Int64

        public init(segmentId: String, wavData: Data, sha256Hex: String, resumeOffsetHint: Int64 = 0) {
            self.segmentId = segmentId
            self.wavData = wavData
            self.sha256Hex = sha256Hex
            self.resumeOffsetHint = resumeOffsetHint
        }
    }

    /// Streams one or more encrypted iPhone WAV segments sequentially over a single L2CAP CoC channel
    /// with per-segment HMAC auth, resume-offset negotiation, AES-256-GCM chunks, and SHA-256 ACK.
    public static func pushAudioSegments(
        channel: CBL2CAPChannel,
        sessionId: String,
        items: [PushAudioItem],
        sessionEncryptionKey: Data,
        sessionHmacKey: Data,
        sessionContext: Data,
        timeoutSeconds: TimeInterval = 180,
        onSegmentProgress: @Sendable @escaping (_ segmentId: String, _ progress: Float) -> Void,
        onSegmentCommitted: @Sendable @escaping (_ segmentId: String, _ committedBytes: Int64) -> Void
    ) async throws {
        try await runOnStreamThread(channel: channel, timeoutSeconds: timeoutSeconds) { input, output, deadline in
            for item in items {
                let totalBytes = Int64(item.wavData.count)
                let initReq = SovereignL2capFraming.buildAuthenticatedPushAudioRequest(
                    sessionId: sessionId,
                    segmentId: item.segmentId,
                    resumeOffsetBytes: item.resumeOffsetHint,
                    totalBytes: totalBytes,
                    sha256Hex: item.sha256Hex,
                    sessionHmacKey: sessionHmacKey,
                    sessionContext: sessionContext
                )
                try writeAll(output, data: initReq, deadline: deadline)

                let (handshakeStatus, agreedOffset) = try SovereignL2capFraming.readStatusLong { count in
                    try readExact(input, count: count, deadline: deadline)
                }
                if handshakeStatus == SovereignL2capFraming.statusAlreadyCommitted {
                    onSegmentProgress(item.segmentId, 1.0)
                    onSegmentCommitted(item.segmentId, totalBytes)
                    continue
                }
                guard handshakeStatus == SovereignL2capFraming.statusOk else {
                    throw SovereignL2capError.peerReturnedError(handshakeStatus)
                }

                let safeResume = max(0, min(agreedOffset, totalBytes))
                let framedPayload = try SovereignL2capFraming.encodeEncryptedResponse(
                    aadContext: "sv_push|\(sessionId)|\(item.segmentId)",
                    payloadBytes: item.wavData,
                    resumeOffsetBytes: safeResume,
                    sessionEncryptionKey: sessionEncryptionKey
                )

                let sliceSize = 16_384
                var pos = framedPayload.startIndex
                while pos < framedPayload.endIndex {
                    let end = min(framedPayload.endIndex, pos + sliceSize)
                    try writeAll(output, data: framedPayload.subdata(in: pos..<end), deadline: deadline)
                    pos = end
                    let fraction = Double(pos - framedPayload.startIndex) / Double(max(1, framedPayload.count))
                    let approxSent = Double(safeResume) + Double(totalBytes - safeResume) * fraction
                    onSegmentProgress(item.segmentId, min(1.0, max(0.0, Float(approxSent / Double(max(1, totalBytes))))))
                }

                let (commitStatus, committedBytes) = try SovereignL2capFraming.readStatusLong { count in
                    try readExact(input, count: count, deadline: deadline)
                }
                guard commitStatus == SovereignL2capFraming.statusOk || commitStatus == SovereignL2capFraming.statusAlreadyCommitted else {
                    throw SovereignL2capError.peerReturnedError(commitStatus)
                }
                onSegmentProgress(item.segmentId, 1.0)
                onSegmentCommitted(item.segmentId, committedBytes > 0 ? committedBytes : totalBytes)
            }
            try? writeAll(output, data: SovereignL2capFraming.buildEndOfSession(), deadline: Date().addingTimeInterval(2))
        }
    }

    public static func pushAudioSegment(
        channel: CBL2CAPChannel,
        sessionId: String,
        segmentId: String,
        wavData: Data,
        sha256Hex: String,
        resumeOffsetHint: Int64 = 0,
        sessionEncryptionKey: Data,
        sessionHmacKey: Data,
        sessionContext: Data,
        timeoutSeconds: TimeInterval = 90,
        onProgress: @Sendable @escaping (Float) -> Void
    ) async throws -> Int64 {
        let totalBytes = Int64(wavData.count)
        return try await runOnStreamThread(channel: channel, timeoutSeconds: timeoutSeconds) { input, output, deadline in
            let initReq = SovereignL2capFraming.buildAuthenticatedPushAudioRequest(
                sessionId: sessionId,
                segmentId: segmentId,
                resumeOffsetBytes: resumeOffsetHint,
                totalBytes: totalBytes,
                sha256Hex: sha256Hex,
                sessionHmacKey: sessionHmacKey,
                sessionContext: sessionContext
            )
            try writeAll(output, data: initReq, deadline: deadline)

            let (handshakeStatus, agreedOffset) = try SovereignL2capFraming.readStatusLong { count in
                try readExact(input, count: count, deadline: deadline)
            }
            if handshakeStatus == SovereignL2capFraming.statusAlreadyCommitted {
                onProgress(1.0)
                try? writeAll(output, data: SovereignL2capFraming.buildEndOfSession(), deadline: Date().addingTimeInterval(2))
                return totalBytes
            }
            guard handshakeStatus == SovereignL2capFraming.statusOk else {
                throw SovereignL2capError.peerReturnedError(handshakeStatus)
            }

            let safeResume = max(0, min(agreedOffset, totalBytes))
            let framedPayload = try SovereignL2capFraming.encodeEncryptedResponse(
                aadContext: "sv_push|\(sessionId)|\(segmentId)",
                payloadBytes: wavData,
                resumeOffsetBytes: safeResume,
                sessionEncryptionKey: sessionEncryptionKey
            )

            let sliceSize = 16_384
            var pos = framedPayload.startIndex
            while pos < framedPayload.endIndex {
                let end = min(framedPayload.endIndex, pos + sliceSize)
                try writeAll(output, data: framedPayload.subdata(in: pos..<end), deadline: deadline)
                pos = end
                let fraction = Double(pos - framedPayload.startIndex) / Double(max(1, framedPayload.count))
                let approxSent = Double(safeResume) + Double(totalBytes - safeResume) * fraction
                onProgress(min(1.0, max(0.0, Float(approxSent / Double(max(1, totalBytes))))))
            }

            let (commitStatus, committedBytes) = try SovereignL2capFraming.readStatusLong { count in
                try readExact(input, count: count, deadline: deadline)
            }
            guard commitStatus == SovereignL2capFraming.statusOk || commitStatus == SovereignL2capFraming.statusAlreadyCommitted else {
                throw SovereignL2capError.peerReturnedError(commitStatus)
            }
            try? writeAll(output, data: SovereignL2capFraming.buildEndOfSession(), deadline: Date().addingTimeInterval(2))
            onProgress(1.0)
            return committedBytes > 0 ? committedBytes : totalBytes
        }
    }

    private struct StreamPairBox: @unchecked Sendable {
        let input: InputStream
        let output: OutputStream
    }

    private static func runOnStreamThread<T: Sendable>(
        channel: CBL2CAPChannel,
        timeoutSeconds: TimeInterval,
        work: @Sendable @escaping (InputStream, OutputStream, Date) throws -> T
    ) async throws -> T {
        guard let input = channel.inputStream, let output = channel.outputStream else {
            throw TransferError.streamUnavailable
        }
        let pair = StreamPairBox(input: input, output: output)
        return try await withCheckedThrowingContinuation { continuation in
            let thread = Thread {
                let runLoop = RunLoop.current
                let inStream = pair.input
                let outStream = pair.output
                inStream.schedule(in: runLoop, forMode: .default)
                outStream.schedule(in: runLoop, forMode: .default)
                inStream.open()
                outStream.open()
                defer {
                    inStream.close()
                    outStream.close()
                    inStream.remove(from: runLoop, forMode: .default)
                    outStream.remove(from: runLoop, forMode: .default)
                }
                let deadline = Date().addingTimeInterval(timeoutSeconds)
                do {
                    let value = try work(inStream, outStream, deadline)
                    continuation.resume(returning: value)
                } catch {
                    continuation.resume(throwing: error)
                }
            }
            thread.name = "SunboL2capTransfer"
            thread.qualityOfService = .userInitiated
            thread.start()
        }
    }

    private static func writeAll(_ output: OutputStream, data: Data, deadline: Date) throws {
        var offset = 0
        try data.withUnsafeBytes { raw in
            guard let base = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return }
            while offset < data.count {
                if Date() > deadline { throw TransferError.readTimedOut }
                if !output.hasSpaceAvailable {
                    RunLoop.current.run(mode: .default, before: Date().addingTimeInterval(0.015))
                    continue
                }
                let written = output.write(base.advanced(by: offset), maxLength: data.count - offset)
                if written < 0 {
                    throw TransferError.writeFailed
                }
                if written == 0 {
                    RunLoop.current.run(mode: .default, before: Date().addingTimeInterval(0.015))
                } else {
                    offset += written
                }
            }
        }
    }

    private static func readExact(_ input: InputStream, count: Int, deadline: Date) throws -> Data {
        guard count > 0 else { return Data() }
        var buffer = Data(count: count)
        var offset = 0
        try buffer.withUnsafeMutableBytes { raw in
            guard let base = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return }
            while offset < count {
                if Date() > deadline { throw TransferError.readTimedOut }
                if !input.hasBytesAvailable {
                    if input.streamStatus == .atEnd || input.streamStatus == .closed || input.streamStatus == .error {
                        throw TransferError.readFailed(input.streamError?.localizedDescription ?? "Stream closed")
                    }
                    RunLoop.current.run(mode: .default, before: Date().addingTimeInterval(0.015))
                    continue
                }
                let n = input.read(base.advanced(by: offset), maxLength: count - offset)
                if n < 0 {
                    throw TransferError.readFailed(input.streamError?.localizedDescription ?? "Read error")
                }
                if n == 0 {
                    if input.streamStatus == .atEnd || input.streamStatus == .closed {
                        throw SovereignL2capError.streamClosedPrematurely
                    }
                    RunLoop.current.run(mode: .default, before: Date().addingTimeInterval(0.015))
                } else {
                    offset += n
                }
            }
        }
        return buffer
    }
}
