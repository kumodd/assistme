import CryptoKit
import Foundation

public struct SessionKeys: Sendable, Equatable {
    public let hmacKey: Data
    public let encryptionKey: Data

    public init(hmacKey: Data, encryptionKey: Data) {
        self.hmacKey = hmacKey
        self.encryptionKey = encryptionKey
    }
}

public enum ProtocolCryptoError: Error, LocalizedError {
    case invalidBase64
    case invalidPublicKey
    case invalidCiphertext

    public var errorDescription: String? {
        switch self {
        case .invalidBase64: return "Invalid Base64 encoded cryptographic data"
        case .invalidPublicKey: return "Invalid P-256 X.509 SPKI public key"
        case .invalidCiphertext: return "Invalid or tampered AES-256-GCM ciphertext"
        }
    }
}

/// Byte-exact Apple CryptoKit implementation of Android's `com.personalai.protocol.ProtocolCrypto`.
public enum ProtocolCrypto {
    public static func generateEcKeyPair() -> P256.KeyAgreement.PrivateKey {
        P256.KeyAgreement.PrivateKey()
    }

    /// Encodes the P-256 public key in 91-byte X.509 SubjectPublicKeyInfo (SPKI) DER format,
    /// matching Java/Android `PublicKey.getEncoded()` byte-for-byte.
    public static func encodePublicKeyBase64(_ publicKey: P256.KeyAgreement.PublicKey) -> String {
        publicKey.derRepresentation.base64EncodedString()
    }

    /// Decodes a Base64-encoded 91-byte X.509 SPKI DER public key from Android.
    public static func decodePublicKeyBase64(_ encoded: String) throws -> P256.KeyAgreement.PublicKey {
        guard let data = Data(base64Encoded: encoded) else {
            throw ProtocolCryptoError.invalidBase64
        }
        do {
            return try P256.KeyAgreement.PublicKey(derRepresentation: data)
        } catch {
            throw ProtocolCryptoError.invalidPublicKey
        }
    }

    /// Computes raw 32-byte ECDH P-256 shared secret matching Java `KeyAgreement.generateSecret()`.
    public static func computeEcdhSharedSecret(
        privateKey: P256.KeyAgreement.PrivateKey,
        peerPublicKey: P256.KeyAgreement.PublicKey
    ) throws -> Data {
        let shared = try privateKey.sharedSecretFromKeyAgreement(with: peerPublicKey)
        return shared.withUnsafeBytes { Data($0) }
    }

    public static func deriveMasterKey(
        sharedSecret: Data,
        clientDeviceId: String,
        serverDeviceId: String
    ) -> Data {
        let salt = Data("\(clientDeviceId)|\(serverDeviceId)".utf8)
        let info = Data("PersonalAiMemory-MasterPairingKey-v1".utf8)
        return hkdfSha256(ikm: sharedSecret, salt: salt, info: info, length: 32)
    }

    public static func computeSixDigitSas(
        sharedSecret: Data,
        clientPubDer: Data,
        serverPubDer: Data,
        serverDeviceId: String
    ) -> String {
        var hasher = SHA256()
        hasher.update(data: sharedSecret)
        hasher.update(data: clientPubDer)
        hasher.update(data: serverPubDer)
        hasher.update(data: Data(serverDeviceId.utf8))
        let digest = Data(hasher.finalize())
        let rawInt: UInt32 =
            (UInt32(digest[0]) << 24) |
            (UInt32(digest[1]) << 16) |
            (UInt32(digest[2]) << 8) |
            UInt32(digest[3])
        let positive = Int(rawInt & 0x7FFF_FFFF)
        let code = positive % 1_000_000
        return String(format: "%06d", code)
    }

    public static func deriveSessionKeys(
        masterKey: Data,
        serverNonce: Data,
        clientNonce: Data
    ) -> SessionKeys {
        var salt = Data(capacity: serverNonce.count + clientNonce.count)
        salt.append(serverNonce)
        salt.append(clientNonce)
        let okm = hkdfSha256(
            ikm: masterKey,
            salt: salt,
            info: Data("PersonalAiMemory-SessionKeys-v1".utf8),
            length: 64
        )
        return SessionKeys(
            hmacKey: Data(okm.prefix(32)),
            encryptionKey: Data(okm.suffix(32))
        )
    }

    public static func computeChallengeResponse(
        masterKey: Data,
        serverNonce: Data,
        clientNonce: Data,
        clientDeviceId: String
    ) -> Data {
        var payload = Data(capacity: serverNonce.count + clientNonce.count + clientDeviceId.utf8.count)
        payload.append(serverNonce)
        payload.append(clientNonce)
        payload.append(Data(clientDeviceId.utf8))
        return hmacSha256(key: masterKey, data: payload)
    }

    public static func hmacSha256(key: Data, data: Data) -> Data {
        let mac = HMAC<SHA256>.authenticationCode(for: data, using: SymmetricKey(data: key))
        return Data(mac)
    }

    public static func constantTimeEquals(_ a: Data, _ b: Data) -> Bool {
        guard a.count == b.count else { return false }
        var diff: UInt8 = 0
        for i in 0..<a.count {
            diff |= a[a.startIndex + i] ^ b[b.startIndex + i]
        }
        return diff == 0
    }

    public static func deviceTag8Bytes(deviceId: String) -> Data {
        let digest = Data(SHA256.hash(data: Data(deviceId.utf8)))
        return Data(digest.prefix(8))
    }

    public static func randomBytes(count: Int) -> Data {
        var bytes = [UInt8](repeating: 0, count: count)
        for i in 0..<count {
            bytes[i] = UInt8.random(in: 0...255)
        }
        return Data(bytes)
    }

    public static func sha256Hex(_ data: Data) -> String {
        Data(SHA256.hash(data: data)).hexEncodedString()
    }

    private static func hkdfSha256(ikm: Data, salt: Data, info: Data, length: Int) -> Data {
        let effectiveSalt = salt.isEmpty ? Data(repeating: 0, count: 32) : salt
        let derived = HKDF<SHA256>.deriveKey(
            inputKeyMaterial: SymmetricKey(data: ikm),
            salt: effectiveSalt,
            info: info,
            outputByteCount: length
        )
        return derived.withUnsafeBytes { Data($0) }
    }
}
