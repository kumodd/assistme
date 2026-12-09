import Foundation

public enum BleChunkFraming {
    public static let frameHeaderSize = 6 // msgId(2) + chunkIndex(2) + totalChunks(2)
    public static let defaultAttMtu = 247
    public static let minAttMtu = 23
    /// Matches Android's 500-byte GATT ceiling (Bluetooth Core Spec Vol 3 Part F 3.2.9 caps attribute values at 512B).
    public static let maxGattValueBytes = 500

    public static func split(
        messageBytes: Data,
        maxWriteBytes: Int,
        msgId: UInt16
    ) -> [Data] {
        let clampedWrite = max(minAttMtu - 3, min(maxWriteBytes, maxGattValueBytes))
        let maxSliceSize = max(1, clampedWrite - frameHeaderSize)
        let totalChunks = max(1, (messageBytes.count + maxSliceSize - 1) / maxSliceSize)

        var frames: [Data] = []
        frames.reserveCapacity(totalChunks)
        for chunkIdx in 0..<totalChunks {
            let start = messageBytes.startIndex + chunkIdx * maxSliceSize
            let end = min(messageBytes.endIndex, start + maxSliceSize)
            var frame = Data(capacity: frameHeaderSize + (end - start))
            frame.appendBigEndian(msgId)
            frame.appendBigEndian(UInt16(chunkIdx))
            frame.appendBigEndian(UInt16(totalChunks))
            if start < end {
                frame.append(messageBytes.subdata(in: start..<end))
            }
            frames.append(frame)
        }
        return frames
    }
}

public final class PacketReassembler: @unchecked Sendable {
    private struct AssemblyBuffer {
        let totalChunks: Int
        let createdAtMs: Int64
        var chunks: [Data?]
        var receivedCount: Int
    }

    private let maxInFlightMessages: Int
    private let messageTimeoutMs: Int64
    private var inFlight: [UInt16: AssemblyBuffer] = [:]
    private let lock = NSLock()

    public init(maxInFlightMessages: Int = 16, messageTimeoutMs: Int64 = 15_000) {
        self.maxInFlightMessages = maxInFlightMessages
        self.messageTimeoutMs = messageTimeoutMs
    }

    public func acceptFrame(_ frame: Data, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Data? {
        lock.lock()
        defer { lock.unlock() }

        guard frame.count >= BleChunkFraming.frameHeaderSize else { return nil }
        pruneExpiredLocked(nowMs: nowMs)

        let s = frame.startIndex
        let msgId = (UInt16(frame[s]) << 8) | UInt16(frame[s + 1])
        let chunkIndex = Int((UInt16(frame[s + 2]) << 8) | UInt16(frame[s + 3]))
        let totalChunks = Int((UInt16(frame[s + 4]) << 8) | UInt16(frame[s + 5]))
        guard totalChunks > 0 && chunkIndex < totalChunks else { return nil }

        let slice = frame.subdata(in: (s + BleChunkFraming.frameHeaderSize)..<frame.endIndex)
        if totalChunks == 1 && chunkIndex == 0 {
            return slice
        }

        var entry = inFlight[msgId] ?? {
            if inFlight.count >= maxInFlightMessages, let oldest = inFlight.min(by: { $0.value.createdAtMs < $1.value.createdAtMs })?.key {
                inFlight.removeValue(forKey: oldest)
            }
            return AssemblyBuffer(
                totalChunks: totalChunks,
                createdAtMs: nowMs,
                chunks: Array(repeating: nil, count: totalChunks),
                receivedCount: 0
            )
        }()

        guard entry.totalChunks == totalChunks else {
            inFlight.removeValue(forKey: msgId)
            return nil
        }

        if entry.chunks[chunkIndex] == nil {
            entry.chunks[chunkIndex] = slice
            entry.receivedCount += 1
        }

        if entry.receivedCount == entry.totalChunks {
            inFlight.removeValue(forKey: msgId)
            var out = Data()
            for part in entry.chunks {
                guard let part else { return nil }
                out.append(part)
            }
            return out
        } else {
            inFlight[msgId] = entry
            return nil
        }
    }

    public func clear() {
        lock.lock()
        inFlight.removeAll()
        lock.unlock()
    }

    private func pruneExpiredLocked(nowMs: Int64) {
        inFlight = inFlight.filter { nowMs - $0.value.createdAtMs <= messageTimeoutMs }
    }
}
