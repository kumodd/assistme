import CryptoKit
import Foundation

public enum ProtocolEnvelopeError: Error, LocalizedError {
    case tooShort(Int)
    case invalidMagic(UInt16)
    case unknownMessageType(UInt8)
    case invalidUuid(String)
    case invalidPayloadLength(Int)
    case lengthMismatch(expected: Int, actual: Int)
    case encryptedPayloadTooShort(Int)

    public var errorDescription: String? {
        switch self {
        case .tooShort(let n): return "Envelope too short: \(n)"
        case .invalidMagic(let m): return String(format: "Invalid magic: 0x%04X", m)
        case .unknownMessageType(let c): return "Unknown msgType=\(c)"
        case .invalidUuid(let s): return "Invalid commandId UUID: \(s)"
        case .invalidPayloadLength(let n): return "Invalid payload length: \(n)"
        case .lengthMismatch(let e, let a): return "Length mismatch: expected=\(e), actual=\(a)"
        case .encryptedPayloadTooShort(let n): return "Encrypted envelope payload too short: \(n)"
        }
    }
}

/// Binary wire-exact match to Android's `com.personalai.protocol.ProtocolEnvelope` (46B header + payload + 32B HMAC).
public struct ProtocolEnvelope: Sendable, Equatable {
    public static let headerSize = 46
    public static let hmacSize = 32
    public static let flagRequiresAck: UInt8 = 0x01
    public static let flagAuthenticated: UInt8 = 0x02
    public static let flagEncryptedPayload: UInt8 = 0x04
    private static let gcmIvSize = 12
    private static let gcmTagSize = 16

    public let protocolVersion: UInt8
    public let flags: UInt8
    public let msgType: BleMessageType
    public let opCode: UInt8
    /// Always stored in lowercase RFC 4122 form so AAD matches Java's `UUID.toString()` byte-for-byte.
    public let commandId: String
    public let sequenceNumber: Int64
    public let timestampMs: Int64
    public let ttlMs: Int32
    public let payload: Data
    public let hmacTag: Data

    public init(
        protocolVersion: UInt8 = BleProtocolConstants.protocolVersion,
        flags: UInt8 = ProtocolEnvelope.flagRequiresAck,
        msgType: BleMessageType,
        opCode: UInt8,
        commandId: String = UUID().uuidString.lowercased(),
        sequenceNumber: Int64,
        timestampMs: Int64,
        ttlMs: Int32,
        payload: Data,
        hmacTag: Data = Data(repeating: 0, count: ProtocolEnvelope.hmacSize)
    ) {
        self.protocolVersion = protocolVersion
        self.flags = flags
        self.msgType = msgType
        self.opCode = opCode
        self.commandId = commandId.lowercased()
        self.sequenceNumber = sequenceNumber
        self.timestampMs = timestampMs
        self.ttlMs = ttlMs
        self.payload = payload
        self.hmacTag = hmacTag
    }

    public var isPayloadEncrypted: Bool {
        (flags & Self.flagEncryptedPayload) != 0
    }

    public var isAuthenticatedFlagSet: Bool {
        (flags & Self.flagAuthenticated) != 0
    }

    /// Encrypts [payload] with AES-256-GCM (12B random IV + ciphertext + 16B tag) binding envelope
    /// metadata as AAD. Always call `signedWith(...)` AFTER encrypting (Encrypt-then-MAC).
    public func encryptPayload(sessionEncryptionKey: Data, explicitNonce: Data? = nil) throws -> ProtocolEnvelope {
        if isPayloadEncrypted { return self }
        let nonceData = explicitNonce ?? ProtocolCrypto.randomBytes(count: Self.gcmIvSize)
        let nonce = try AES.GCM.Nonce(data: nonceData)
        let sealed = try AES.GCM.seal(
            payload,
            using: SymmetricKey(data: sessionEncryptionKey),
            nonce: nonce,
            authenticating: encryptionAad()
        )
        var combined = Data(capacity: Self.gcmIvSize + sealed.ciphertext.count + Self.gcmTagSize)
        combined.append(nonceData)
        combined.append(sealed.ciphertext)
        combined.append(sealed.tag)

        return ProtocolEnvelope(
            protocolVersion: protocolVersion,
            flags: flags | Self.flagEncryptedPayload,
            msgType: msgType,
            opCode: opCode,
            commandId: commandId,
            sequenceNumber: sequenceNumber,
            timestampMs: timestampMs,
            ttlMs: ttlMs,
            payload: combined,
            hmacTag: hmacTag
        )
    }

    /// Decrypts [payload] if `flagEncryptedPayload` is set; returns `self` unchanged otherwise.
    public func decryptPayload(sessionEncryptionKey: Data) throws -> ProtocolEnvelope {
        if !isPayloadEncrypted { return self }
        guard payload.count >= Self.gcmIvSize + Self.gcmTagSize else {
            throw ProtocolEnvelopeError.encryptedPayloadTooShort(payload.count)
        }
        let start = payload.startIndex
        let iv = payload.subdata(in: start..<(start + Self.gcmIvSize))
        let ctEnd = payload.endIndex - Self.gcmTagSize
        let ciphertext = payload.subdata(in: (start + Self.gcmIvSize)..<ctEnd)
        let tag = payload.subdata(in: ctEnd..<payload.endIndex)
        let box = try AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: iv), ciphertext: ciphertext, tag: tag)
        let plaintext = try AES.GCM.open(box, using: SymmetricKey(data: sessionEncryptionKey), authenticating: encryptionAad())

        return ProtocolEnvelope(
            protocolVersion: protocolVersion,
            flags: flags & ~Self.flagEncryptedPayload,
            msgType: msgType,
            opCode: opCode,
            commandId: commandId,
            sequenceNumber: sequenceNumber,
            timestampMs: timestampMs,
            ttlMs: ttlMs,
            payload: plaintext,
            hmacTag: hmacTag
        )
    }

    public func signedWith(hmacKey: Data, sessionContext: Data = Data()) throws -> ProtocolEnvelope {
        let body = try encodeHeaderAndPayload()
        var macInput = Data(capacity: sessionContext.count + body.count)
        macInput.append(sessionContext)
        macInput.append(body)
        let tag = ProtocolCrypto.hmacSha256(key: hmacKey, data: macInput)
        return ProtocolEnvelope(
            protocolVersion: protocolVersion,
            flags: flags,
            msgType: msgType,
            opCode: opCode,
            commandId: commandId,
            sequenceNumber: sequenceNumber,
            timestampMs: timestampMs,
            ttlMs: ttlMs,
            payload: payload,
            hmacTag: tag
        )
    }

    public func verifyHmac(hmacKey: Data, sessionContext: Data = Data()) -> Bool {
        guard hmacTag.count == Self.hmacSize else { return false }
        guard let expected = try? signedWith(hmacKey: hmacKey, sessionContext: sessionContext).hmacTag else {
            return false
        }
        return ProtocolCrypto.constantTimeEquals(expected, hmacTag)
    }

    public func encode() throws -> Data {
        var out = try encodeHeaderAndPayload()
        if hmacTag.count >= Self.hmacSize {
            out.append(hmacTag.prefix(Self.hmacSize))
        } else {
            out.append(hmacTag)
            out.append(Data(repeating: 0, count: Self.hmacSize - hmacTag.count))
        }
        return out
    }

    public static func decode(_ bytes: Data) throws -> ProtocolEnvelope {
        guard bytes.count >= headerSize + hmacSize else {
            throw ProtocolEnvelopeError.tooShort(bytes.count)
        }
        var reader = BigEndianReader(data: bytes)
        let magic = try reader.readUInt16()
        guard magic == BleProtocolConstants.envelopeMagic else {
            throw ProtocolEnvelopeError.invalidMagic(magic)
        }
        let version = try reader.readUInt8()
        let flags = try reader.readUInt8()
        let msgTypeCode = try reader.readUInt8()
        guard let msgType = BleMessageType(rawValue: msgTypeCode) else {
            throw ProtocolEnvelopeError.unknownMessageType(msgTypeCode)
        }
        let opCode = try reader.readUInt8()
        let uuidBytes = try reader.readBytes(count: 16)
        let uuid = uuidBytes.withUnsafeBytes { ptr -> UUID in
            let b = ptr.bindMemory(to: UInt8.self)
            return UUID(uuid: (
                b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7],
                b[8], b[9], b[10], b[11], b[12], b[13], b[14], b[15]
            ))
        }
        let seq = try reader.readInt64()
        let ts = try reader.readInt64()
        let ttl = try reader.readInt32()
        let payloadLen = Int(try reader.readInt32())
        guard payloadLen >= 0 && payloadLen <= 1_048_576 else {
            throw ProtocolEnvelopeError.invalidPayloadLength(payloadLen)
        }
        let expectedTotal = headerSize + payloadLen + hmacSize
        guard bytes.count == expectedTotal else {
            throw ProtocolEnvelopeError.lengthMismatch(expected: expectedTotal, actual: bytes.count)
        }
        let payload = try reader.readBytes(count: payloadLen)
        let hmacTag = try reader.readBytes(count: hmacSize)

        return ProtocolEnvelope(
            protocolVersion: version,
            flags: flags,
            msgType: msgType,
            opCode: opCode,
            commandId: uuid.uuidString.lowercased(),
            sequenceNumber: seq,
            timestampMs: ts,
            ttlMs: ttl,
            payload: payload,
            hmacTag: hmacTag
        )
    }

    private func encryptionAad() -> Data {
        // Matches Kotlin: "$commandId|$sequenceNumber|${msgType.code}|$opCode"
        let signedMsg = Int8(bitPattern: msgType.rawValue)
        let signedOp = Int8(bitPattern: opCode)
        return Data("\(commandId)|\(sequenceNumber)|\(signedMsg)|\(signedOp)".utf8)
    }

    private func encodeHeaderAndPayload() throws -> Data {
        guard let uuid = UUID(uuidString: commandId) else {
            throw ProtocolEnvelopeError.invalidUuid(commandId)
        }
        var out = Data(capacity: Self.headerSize + payload.count + Self.hmacSize)
        out.appendBigEndian(BleProtocolConstants.envelopeMagic)
        out.append(protocolVersion)
        out.append(flags)
        out.append(msgType.rawValue)
        out.append(opCode)
        withUnsafeBytes(of: uuid.uuid) { out.append(contentsOf: $0) }
        out.appendBigEndian(sequenceNumber)
        out.appendBigEndian(timestampMs)
        out.appendBigEndian(ttlMs)
        out.appendBigEndian(Int32(payload.count))
        out.append(payload)
        return out
    }
}

public struct BigEndianReader {
    private let data: Data
    private var offset: Int

    public init(data: Data) {
        self.data = data
        self.offset = data.startIndex
    }

    public mutating func readUInt8() throws -> UInt8 {
        guard offset + 1 <= data.endIndex else { throw ProtocolEnvelopeError.tooShort(data.count) }
        let v = data[offset]
        offset += 1
        return v
    }

    public mutating func readUInt16() throws -> UInt16 {
        let b = try readBytes(count: 2)
        return (UInt16(b[b.startIndex]) << 8) | UInt16(b[b.startIndex + 1])
    }

    public mutating func readInt32() throws -> Int32 {
        let b = try readBytes(count: 4)
        let u =
            (UInt32(b[b.startIndex]) << 24) |
            (UInt32(b[b.startIndex + 1]) << 16) |
            (UInt32(b[b.startIndex + 2]) << 8) |
            UInt32(b[b.startIndex + 3])
        return Int32(bitPattern: u)
    }

    public mutating func readInt64() throws -> Int64 {
        let b = try readBytes(count: 8)
        var u: UInt64 = 0
        for i in 0..<8 {
            u = (u << 8) | UInt64(b[b.startIndex + i])
        }
        return Int64(bitPattern: u)
    }

    public mutating func readBytes(count: Int) throws -> Data {
        guard count >= 0 && offset + count <= data.endIndex else {
            throw ProtocolEnvelopeError.tooShort(data.count)
        }
        let slice = data.subdata(in: offset..<(offset + count))
        offset += count
        return slice
    }
}

public extension Data {
    mutating func appendBigEndian<T: FixedWidthInteger>(_ value: T) {
        var be = value.bigEndian
        Swift.withUnsafeBytes(of: &be) { append(contentsOf: $0) }
    }
}
