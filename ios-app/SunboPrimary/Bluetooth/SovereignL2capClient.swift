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
