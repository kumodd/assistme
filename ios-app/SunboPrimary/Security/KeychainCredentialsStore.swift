import Foundation
import Security
import UIKit

public struct KeychainOutboxRecord: Codable, Sendable, Equatable {
    public let mutationId: String
    public let payloadJson: String
    public let createdAtMs: Int64

    public init(mutationId: String, payloadJson: String, createdAtMs: Int64) {
        self.mutationId = mutationId
        self.payloadJson = payloadJson
        self.createdAtMs = createdAtMs
    }
}

public struct SunboIosKeyBundle: Codable, Sendable, Equatable {
    public var clientDeviceId: String
    public var clientDeviceName: String
    public var pairedServerDeviceId: String?
    public var pairedServerName: String?
    public var savedPeripheralUuid: String?
    public var firmwareVersion: String?
    public var masterKeyBase64: String?
    public var pairedAtMs: Int64?
    public var lastVaultRevision: Int64
    public var lastSyncTimestampMs: Int64?
    public var statelessModeEnabled: Bool?
    public var statelessOutboxQueue: [KeychainOutboxRecord]?
    public var cachedProductivityBrief: String?

    public var isPaired: Bool {
        !(pairedServerDeviceId ?? "").isEmpty && !(masterKeyBase64 ?? "").isEmpty
    }

    /// True by default: zero transcripts, memories, tasks, or raw audio written to iPhone flash.
    public var isStatelessMode: Bool {
        statelessModeEnabled ?? true
    }
}

/// Hardware-backed Apple Keychain credentials store (`AfterFirstUnlockThisDeviceOnly`).
/// Pairing master keys never sync to iCloud Keychain, matching Sunbo's 100% local privacy posture.
public final class KeychainCredentialsStore: @unchecked Sendable {
    private static let service = "com.personalai.sunbo.keychain.v1"
    private static let account = "sovereign_primary_bundle_v1"

    private let lock = NSLock()
    private var cached: SunboIosKeyBundle?

    public init() {}

    public func getOrCreateIdentity() -> SunboIosKeyBundle {
        lock.lock()
        defer { lock.unlock() }
        if let cached { return cached }
        if let loaded = loadFromKeychainLocked() {
            cached = loaded
            return loaded
        }
        let deviceName = MainActor.assumeIsolatedIfPossible { UIDevice.current.name } ?? "iPhone"
        let created = SunboIosKeyBundle(
            clientDeviceId: UUID().uuidString.lowercased(),
            clientDeviceName: deviceName,
            pairedServerDeviceId: nil,
            pairedServerName: nil,
            savedPeripheralUuid: nil,
            firmwareVersion: nil,
            masterKeyBase64: nil,
            pairedAtMs: nil,
            lastVaultRevision: 0,
            lastSyncTimestampMs: nil
        )
        saveToKeychainLocked(created)
        cached = created
        return created
    }

    public func savePairing(
        serverDeviceId: String,
        serverName: String,
        peripheralUuid: UUID,
        firmwareVersion: String,
        masterKey: Data
    ) -> SunboIosKeyBundle {
        lock.lock()
        defer { lock.unlock() }
        var cur = cached ?? loadFromKeychainLocked() ?? SunboIosKeyBundle(
            clientDeviceId: UUID().uuidString.lowercased(),
            clientDeviceName: "iPhone",
            lastVaultRevision: 0
        )
        cur.pairedServerDeviceId = serverDeviceId
        cur.pairedServerName = serverName
        cur.savedPeripheralUuid = peripheralUuid.uuidString
        cur.firmwareVersion = firmwareVersion
        cur.masterKeyBase64 = masterKey.base64EncodedString()
        cur.pairedAtMs = Int64(Date().timeIntervalSince1970 * 1000)
        cur.lastVaultRevision = 0
        cur.lastSyncTimestampMs = nil
        saveToKeychainLocked(cur)
        cached = cur
        return cur
    }

    public func updatePeripheralUuid(_ uuid: UUID) {
        lock.lock()
        defer { lock.unlock() }
        guard var cur = cached ?? loadFromKeychainLocked() else { return }
        cur.savedPeripheralUuid = uuid.uuidString
        saveToKeychainLocked(cur)
        cached = cur
    }

    public func updateVaultRevision(_ revision: Int64, syncedAtMs: Int64) {
        lock.lock()
        defer { lock.unlock() }
        guard var cur = cached ?? loadFromKeychainLocked() else { return }
        if revision > cur.lastVaultRevision {
            cur.lastVaultRevision = revision
        }
        cur.lastSyncTimestampMs = syncedAtMs
        saveToKeychainLocked(cur)
        cached = cur
    }

    public func resetVaultRevision() {
        lock.lock()
        defer { lock.unlock() }
        guard var cur = cached ?? loadFromKeychainLocked() else { return }
        cur.lastVaultRevision = 0
        cur.lastSyncTimestampMs = nil
        saveToKeychainLocked(cur)
        cached = cur
    }

    public func setStatelessMode(_ enabled: Bool) -> SunboIosKeyBundle {
        lock.lock()
        defer { lock.unlock() }
        var cur = cached ?? loadFromKeychainLocked() ?? SunboIosKeyBundle(
            clientDeviceId: UUID().uuidString.lowercased(),
            clientDeviceName: "iPhone",
            lastVaultRevision: 0
        )
        cur.statelessModeEnabled = enabled
        if enabled {
            cur.lastVaultRevision = 0
            cur.lastSyncTimestampMs = nil
            cur.cachedProductivityBrief = nil
        }
        saveToKeychainLocked(cur)
        cached = cur
        return cur
    }

    public func enqueueStatelessOutbox(_ record: KeychainOutboxRecord) {
        lock.lock()
        defer { lock.unlock() }
        guard var cur = cached ?? loadFromKeychainLocked() else { return }
        var queue = cur.statelessOutboxQueue ?? []
        queue.removeAll { $0.mutationId == record.mutationId }
        queue.append(record)
        // Bound queue to 64 offline mutations so Keychain item stays tiny (< 16 KB)
        if queue.count > 64 {
            queue = Array(queue.suffix(64))
        }
        cur.statelessOutboxQueue = queue
        saveToKeychainLocked(cur)
        cached = cur
    }

    public func removeStatelessOutbox(mutationId: String) {
        lock.lock()
        defer { lock.unlock() }
        guard var cur = cached ?? loadFromKeychainLocked() else { return }
        var queue = cur.statelessOutboxQueue ?? []
        queue.removeAll { $0.mutationId == mutationId }
        cur.statelessOutboxQueue = queue.isEmpty ? nil : queue
        saveToKeychainLocked(cur)
        cached = cur
    }

    public func getStatelessOutbox() -> [KeychainOutboxRecord] {
        getOrCreateIdentity().statelessOutboxQueue ?? []
    }

    public func setCachedProductivityBrief(_ brief: String?) {
        lock.lock()
        defer { lock.unlock() }
        guard var cur = cached ?? loadFromKeychainLocked() else { return }
        if cur.isStatelessMode {
            cur.cachedProductivityBrief = nil
        } else {
            let trimmed = brief?.trimmingCharacters(in: .whitespacesAndNewlines)
            cur.cachedProductivityBrief = (trimmed?.isEmpty == false) ? trimmed : nil
        }
        saveToKeychainLocked(cur)
        cached = cur
    }

    public func getMasterKey(forServerId serverId: String? = nil) -> Data? {
        let bundle = getOrCreateIdentity()
        if let serverId, bundle.pairedServerDeviceId != serverId {
            return nil
        }
        return bundle.masterKeyBase64.flatMap { Data(base64Encoded: $0) }
    }

    public func clearPairing() -> SunboIosKeyBundle {
        lock.lock()
        defer { lock.unlock() }
        var cur = cached ?? loadFromKeychainLocked() ?? SunboIosKeyBundle(
            clientDeviceId: UUID().uuidString.lowercased(),
            clientDeviceName: "iPhone",
            lastVaultRevision: 0
        )
        cur.pairedServerDeviceId = nil
        cur.pairedServerName = nil
        cur.savedPeripheralUuid = nil
        cur.firmwareVersion = nil
        cur.masterKeyBase64 = nil
        cur.pairedAtMs = nil
        cur.lastVaultRevision = 0
        cur.lastSyncTimestampMs = nil
        cur.statelessOutboxQueue = nil
        cur.cachedProductivityBrief = nil
        saveToKeychainLocked(cur)
        cached = cur
        return cur
    }

    private func saveToKeychainLocked(_ bundle: SunboIosKeyBundle) {
        guard let data = try? JSONEncoder().encode(bundle) else { return }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: Self.account
        ]
        SecItemDelete(query as CFDictionary)
        var addQuery = query
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(addQuery as CFDictionary, nil)
    }

    private func loadFromKeychainLocked() -> SunboIosKeyBundle? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: Self.account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else { return nil }
        return try? JSONDecoder().decode(SunboIosKeyBundle.self, from: data)
    }
}

private extension MainActor {
    static func assumeIsolatedIfPossible<T: Sendable>(_ work: @MainActor () -> T) -> T? {
        if Thread.isMainThread {
            return MainActor.assumeIsolated(work)
        }
        return nil
    }
}
