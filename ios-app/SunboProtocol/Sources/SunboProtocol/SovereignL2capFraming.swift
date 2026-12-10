import CryptoKit
import Foundation
import zlib

public enum SovereignL2capError: Error, LocalizedError {
    case peerReturnedError(UInt8)
    case invalidPayloadLength(Int64)
    case invalidChunkLength(Int)
    case streamClosedPrematurely
    case gzipFailed(Int32)
    case decompressedTooLarge(Int)

    public var errorDescription: String? {
        switch self {
        case .peerReturnedError(let s): return "Sovereign peer returned L2CAP error status=\(s)"
        case .invalidPayloadLength(let n): return "Invalid Sovereign L2CAP payload length=\(n)"
        case .invalidChunkLength(let n): return "Invalid Sovereign L2CAP chunk length=\(n)"
        case .streamClosedPrematurely: return "L2CAP stream closed before payload completed"
        case .gzipFailed(let c): return "GZIP codec error (\(c))"
        case .decompressedTooLarge(let limit): return "Decompressed payload exceeds safety ceiling (\(limit) bytes)"
        }
    }
}

/// Wire-exact Swift counterpart to Android's `com.personalai.protocol.SovereignL2capFraming`
/// plus zero-dependency system `zlib` RFC 1952 GZIP codec.
public enum SovereignL2capFraming {
    public static let reqEnd: UInt8 = 0
    public static let reqVaultDelta: UInt8 = 1
    public static let reqAudioClip: UInt8 = 2
    public static let reqVaultDeltaAuth: UInt8 = 11
    public static let reqAudioClipAuth: UInt8 = 12
    public static let reqPushAudioAuth: UInt8 = 13

    public static let statusOk: UInt8 = 0
    public static let statusNotFound: UInt8 = 1
    public static let statusError: UInt8 = 2
    public static let statusUnauthorized: UInt8 = 3
    public static let statusAlreadyCommitted: UInt8 = 4
    public static let statusChecksumMismatch: UInt8 = 5

    public static let chunkSize = 16_384
    public static let ivSize = 12
    public static let gcmTagSize = 16
    public static let macSize = 32
    public static let sha256HexSize = 64
    public static let maxDecompressedBytes = 16 * 1024 * 1024 // 16 MiB zip-bomb safety ceiling

    public static func computeDeltaRequestMac(
        sinceRevision: Int64,
        sinceTimestampMs: Int64,
        resumeOffsetBytes: Int64,
        sessionHmacKey: Data,
        sessionContext: Data
    ) -> Data {
        var msg = Data("L2CAP-DELTA-V2|".utf8)
        msg.appendBigEndian(max(0, sinceRevision))
        msg.appendBigEndian(max(0, sinceTimestampMs))
        msg.appendBigEndian(max(0, resumeOffsetBytes))
        msg.append(sessionContext)
        return ProtocolCrypto.hmacSha256(key: sessionHmacKey, data: msg)
    }

    public static func computeAudioRequestMac(
        segmentId: String,
        resumeOffsetBytes: Int64,
        sessionHmacKey: Data,
        sessionContext: Data
    ) -> Data {
        let idBytes = Data(segmentId.utf8)
        var msg = Data("L2CAP-AUDIO-V2|".utf8)
        msg.appendBigEndian(UInt16(idBytes.count))
        msg.append(idBytes)
        msg.appendBigEndian(max(0, resumeOffsetBytes))
        msg.append(sessionContext)
        return ProtocolCrypto.hmacSha256(key: sessionHmacKey, data: msg)
    }

    public static func buildVaultDeltaRequest(sinceRevision: Int64, sinceTimestampMs: Int64) -> Data {
        var out = Data(capacity: 17)
        out.append(reqVaultDelta)
        out.appendBigEndian(max(0, sinceRevision))
        out.appendBigEndian(max(0, sinceTimestampMs))
        return out
    }

    public static func buildAuthenticatedVaultDeltaRequest(
        sinceRevision: Int64,
        sinceTimestampMs: Int64,
        resumeOffsetBytes: Int64 = 0,
        sessionHmacKey: Data,
        sessionContext: Data
    ) -> Data {
        let safeRev = max(0, sinceRevision)
        let safeTs = max(0, sinceTimestampMs)
        let safeOff = max(0, resumeOffsetBytes)
        let mac = computeDeltaRequestMac(
            sinceRevision: safeRev,
            sinceTimestampMs: safeTs,
            resumeOffsetBytes: safeOff,
            sessionHmacKey: sessionHmacKey,
            sessionContext: sessionContext
        )
        var out = Data(capacity: 1 + 24 + macSize)
        out.append(reqVaultDeltaAuth)
        out.appendBigEndian(safeRev)
        out.appendBigEndian(safeTs)
        out.appendBigEndian(safeOff)
        out.append(mac)
        return out
    }

    public static func buildAudioClipRequest(segmentId: String, resumeOffsetBytes: Int64 = 0) -> Data {
        let idBytes = Data(segmentId.utf8)
        var out = Data(capacity: 1 + 2 + idBytes.count + 8)
        out.append(reqAudioClip)
        out.appendBigEndian(UInt16(idBytes.count))
        out.append(idBytes)
        out.appendBigEndian(max(0, resumeOffsetBytes))
        return out
    }

    public static func buildAuthenticatedAudioClipRequest(
        segmentId: String,
        resumeOffsetBytes: Int64 = 0,
        sessionHmacKey: Data,
        sessionContext: Data
    ) -> Data {
        let idBytes = Data(segmentId.utf8)
        let safeOff = max(0, resumeOffsetBytes)
        let mac = computeAudioRequestMac(
            segmentId: segmentId,
            resumeOffsetBytes: safeOff,
            sessionHmacKey: sessionHmacKey,
            sessionContext: sessionContext
        )
        var out = Data(capacity: 1 + 2 + idBytes.count + 8 + macSize)
        out.append(reqAudioClipAuth)
        out.appendBigEndian(UInt16(idBytes.count))
        out.append(idBytes)
        out.appendBigEndian(safeOff)
        out.append(mac)
        return out
    }

    public static func computePushAudioRequestMac(
        sessionId: String,
        segmentId: String,
        resumeOffsetBytes: Int64,
        totalBytes: Int64,
        sha256Hex: String,
        sessionHmacKey: Data,
        sessionContext: Data
    ) -> Data {
        let sessBytes = Data(sessionId.utf8)
        let segBytes = Data(segmentId.utf8)
        let cleanSha = sha256Hex.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        var msg = Data("L2CAP-PUSH-AUDIO-V2|".utf8)
        msg.appendBigEndian(UInt16(sessBytes.count))
        msg.append(sessBytes)
        msg.appendBigEndian(UInt16(segBytes.count))
        msg.append(segBytes)
        msg.appendBigEndian(max(0, resumeOffsetBytes))
        msg.appendBigEndian(max(0, totalBytes))
        msg.append(Data(cleanSha.utf8.prefix(sha256HexSize)))
        msg.append(sessionContext)
        return ProtocolCrypto.hmacSha256(key: sessionHmacKey, data: msg)
    }

    public static func buildAuthenticatedPushAudioRequest(
        sessionId: String,
        segmentId: String,
        resumeOffsetBytes: Int64,
        totalBytes: Int64,
        sha256Hex: String,
        sessionHmacKey: Data,
        sessionContext: Data
    ) -> Data {
        let sessBytes = Data(sessionId.utf8)
        let segBytes = Data(segmentId.utf8)
        let cleanSha = sha256Hex.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let safeResume = max(0, resumeOffsetBytes)
        let safeTotal = min(Int64(maxDecompressedBytes), max(0, totalBytes))
        let mac = computePushAudioRequestMac(
            sessionId: sessionId,
            segmentId: segmentId,
            resumeOffsetBytes: safeResume,
            totalBytes: safeTotal,
            sha256Hex: cleanSha,
            sessionHmacKey: sessionHmacKey,
            sessionContext: sessionContext
        )
        var out = Data(capacity: 1 + 4 + sessBytes.count + segBytes.count + 16 + sha256HexSize + macSize)
        out.append(reqPushAudioAuth)
        out.appendBigEndian(UInt16(sessBytes.count))
        out.append(sessBytes)
        out.appendBigEndian(UInt16(segBytes.count))
        out.append(segBytes)
        out.appendBigEndian(safeResume)
        out.appendBigEndian(safeTotal)
        out.append(Data(cleanSha.utf8.prefix(sha256HexSize)))
        out.append(mac)
        return out
    }

    public static func readStatusLong(readExact: (Int) throws -> Data) throws -> (status: UInt8, value: Int64) {
        let status = try readExact(1)[0]
        let value = try readInt64BE(readExact)
        return (status, value)
    }

    public static func buildEndOfSession() -> Data {
        Data([reqEnd])
    }

    public static func verifyDeltaBundleSha256(plainJsonData: Data, expectedSha256Hex: String) -> Bool {
        let cleanExpected = expectedSha256Hex.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard cleanExpected.count == 64 else { return false }
        let actual = ProtocolCrypto.sha256Hex(plainJsonData)
        return ProtocolCrypto.constantTimeEquals(Data(actual.utf8), Data(cleanExpected.utf8))
    }

    /// Encodes an AES-256-GCM chunked L2CAP response (matching Android's `streamEncryptedPayload`).
    public static func encodeEncryptedResponse(
        aadContext: String,
        payloadBytes: Data,
        resumeOffsetBytes: Int64 = 0,
        sessionEncryptionKey: Data
    ) throws -> Data {
        var out = Data(capacity: payloadBytes.count + 256)
        out.append(statusOk)
        out.appendBigEndian(Int64(payloadBytes.count))

        let symKey = SymmetricKey(data: sessionEncryptionKey)
        var offset = max(0, min(Int(resumeOffsetBytes), payloadBytes.count))
        while offset < payloadBytes.count {
            let plainLen = min(chunkSize, payloadBytes.count - offset)
            let slice = payloadBytes.subdata(in: (payloadBytes.startIndex + offset)..<(payloadBytes.startIndex + offset + plainLen))
            let iv = ProtocolCrypto.randomBytes(count: ivSize)
            let aad = Data("\(aadContext)|\(offset)".utf8)
            let sealed = try AES.GCM.seal(slice, using: symKey, nonce: AES.GCM.Nonce(data: iv), authenticating: aad)
            var encrypted = Data(capacity: sealed.ciphertext.count + gcmTagSize)
            encrypted.append(sealed.ciphertext)
            encrypted.append(sealed.tag)

            out.appendBigEndian(Int32(plainLen))
            out.append(iv)
            out.appendBigEndian(Int32(encrypted.count))
            out.append(encrypted)
            offset += plainLen
        }
        out.appendBigEndian(Int32(0)) // EOF marker
        return out
    }

    /// Decodes an AES-256-GCM chunked L2CAP response from an exact-read closure (works over
    /// both `CBL2CAPChannel.inputStream` and in-memory unit test buffers).
    public static func receiveEncryptedPayload(
        readExact: (Int) throws -> Data,
        aadContext: String,
        resumeOffsetBytes: Int64 = 0,
        sessionEncryptionKey: Data,
        onChunk: ((Data) -> Void)? = nil,
        onProgress: ((_ received: Int64, _ total: Int64) -> Void)? = nil
    ) throws -> Data {
        let status = try readExact(1)[0]
        let totalLen = try readInt64BE(readExact)
        guard status == statusOk else {
            throw SovereignL2capError.peerReturnedError(status)
        }
        guard totalLen >= 0 && totalLen <= Int64(maxDecompressedBytes) else {
            throw SovereignL2capError.invalidPayloadLength(totalLen)
        }

        let symKey = SymmetricKey(data: sessionEncryptionKey)
        var result = Data(capacity: Int(min(totalLen, 262_144)))
        var currentOffset = resumeOffsetBytes

        while true {
            let plainLen = Int(try readInt32BE(readExact))
            if plainLen == 0 { break }
            guard plainLen > 0 && plainLen <= chunkSize * 2 else {
                throw SovereignL2capError.invalidChunkLength(plainLen)
            }
            let iv = try readExact(ivSize)
            let cipherLen = Int(try readInt32BE(readExact))
            guard cipherLen >= gcmTagSize && cipherLen <= plainLen + 64 else {
                throw SovereignL2capError.invalidChunkLength(cipherLen)
            }
            let encrypted = try readExact(cipherLen)
            let ct = encrypted.prefix(cipherLen - gcmTagSize)
            let tag = encrypted.suffix(gcmTagSize)
            let aad = Data("\(aadContext)|\(currentOffset)".utf8)
            let box = try AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: iv), ciphertext: ct, tag: tag)
            let plain = try AES.GCM.open(box, using: symKey, authenticating: aad)
            result.append(plain)
            onChunk?(plain)
            currentOffset += Int64(plain.count)
            onProgress?(currentOffset, totalLen)
        }
        return result
    }

    private static func readInt32BE(_ readExact: (Int) throws -> Data) throws -> Int32 {
        let b = try readExact(4)
        let u =
            (UInt32(b[b.startIndex]) << 24) |
            (UInt32(b[b.startIndex + 1]) << 16) |
            (UInt32(b[b.startIndex + 2]) << 8) |
            UInt32(b[b.startIndex + 3])
        return Int32(bitPattern: u)
    }

    private static func readInt64BE(_ readExact: (Int) throws -> Data) throws -> Int64 {
        let b = try readExact(8)
        var u: UInt64 = 0
        for i in 0..<8 {
            u = (u << 8) | UInt64(b[b.startIndex + i])
        }
        return Int64(bitPattern: u)
    }

    // MARK: - System zlib RFC 1952 GZIP Codec (Zero External Dependencies)

    public static func gzipCompress(_ plain: Data) throws -> Data {
        if plain.isEmpty {
            // Valid empty GZIP stream
            return try runDeflateGzip(Data())
        }
        return try runDeflateGzip(plain)
    }

    private static func runDeflateGzip(_ input: Data) throws -> Data {
        var stream = z_stream()
        let initRes = deflateInit2_(
            &stream,
            Z_DEFAULT_COMPRESSION,
            Z_DEFLATED,
            MAX_WBITS + 16, // RFC 1952 GZIP wrapper
            8,
            Z_DEFAULT_STRATEGY,
            ZLIB_VERSION,
            Int32(MemoryLayout<z_stream>.size)
        )
        guard initRes == Z_OK else { throw SovereignL2capError.gzipFailed(initRes) }
        defer { deflateEnd(&stream) }

        var output = Data()
        let outChunkSize = 16_384
        var outBuf = [UInt8](repeating: 0, count: outChunkSize)

        let status: Int32 = input.withUnsafeBytes { rawIn in
            stream.next_in = rawIn.baseAddress.map { UnsafeMutablePointer<Bytef>(mutating: $0.assumingMemoryBound(to: Bytef.self)) }
            stream.avail_in = uInt(input.count)

            var res: Int32 = Z_OK
            repeat {
                res = outBuf.withUnsafeMutableBufferPointer { rawOut in
                    stream.next_out = rawOut.baseAddress
                    stream.avail_out = uInt(outChunkSize)
                    return deflate(&stream, Z_FINISH)
                }
                let produced = outChunkSize - Int(stream.avail_out)
                if produced > 0 {
                    output.append(outBuf, count: produced)
                }
            } while res == Z_OK
            return res
        }

        guard status == Z_STREAM_END else {
            throw SovereignL2capError.gzipFailed(status)
        }
        return output
    }

    public static func gzipDecompress(_ compressed: Data, maxBytes: Int = maxDecompressedBytes) throws -> Data {
        guard !compressed.isEmpty else { return Data() }
        var stream = z_stream()
        // MAX_WBITS + 32 enables automatic GZIP / zlib header detection (RFC 1952 compatible with Java GZIPOutputStream)
        let initRes = inflateInit2_(
            &stream,
            MAX_WBITS + 32,
            ZLIB_VERSION,
            Int32(MemoryLayout<z_stream>.size)
        )
        guard initRes == Z_OK else { throw SovereignL2capError.gzipFailed(initRes) }
        defer { inflateEnd(&stream) }

        var output = Data()
        let outChunkSize = 16_384
        var outBuf = [UInt8](repeating: 0, count: outChunkSize)

        var errThrown: Error?
        let status: Int32 = compressed.withUnsafeBytes { rawIn in
            stream.next_in = rawIn.baseAddress.map { UnsafeMutablePointer<Bytef>(mutating: $0.assumingMemoryBound(to: Bytef.self)) }
            stream.avail_in = uInt(compressed.count)

            var res: Int32 = Z_OK
            repeat {
                res = outBuf.withUnsafeMutableBufferPointer { rawOut in
                    stream.next_out = rawOut.baseAddress
                    stream.avail_out = uInt(outChunkSize)
                    return inflate(&stream, Z_NO_FLUSH)
                }
                let produced = outChunkSize - Int(stream.avail_out)
                if produced > 0 {
                    if output.count + produced > maxBytes {
                        errThrown = SovereignL2capError.decompressedTooLarge(maxBytes)
                        return Z_BUF_ERROR
                    }
                    output.append(outBuf, count: produced)
                }
            } while res == Z_OK
            return res
        }

        if let errThrown { throw errThrown }
        guard status == Z_STREAM_END else {
            throw SovereignL2capError.gzipFailed(status)
        }
        return output
    }
}
