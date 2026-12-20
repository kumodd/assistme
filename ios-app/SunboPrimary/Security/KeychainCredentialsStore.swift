import Foundation
import Security
#if canImport(UIKit)
import UIKit
#endif

public struct SunboCustomToolPrompt: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    public var title: String
    public var prompt: String
    public var systemHint: String
    public var iconName: String

    public init(
        id: String = UUID().uuidString.lowercased(),
        title: String,
        prompt: String,
        systemHint: String = "",
        iconName: String = "sparkles"
    ) {
        self.id = id
        self.title = title
        self.prompt = prompt
        self.systemHint = systemHint
        self.iconName = iconName
    }

    public static let defaultPresets: [SunboCustomToolPrompt] = [
        SunboCustomToolPrompt(
            id: "preset_morning_brief",
            title: "Morning Ops Audit",
            prompt: "What am I supposed to do today, what is overdue, and which meetings or notes did I capture yesterday?",
            systemHint: "Prioritize urgent deadlines first with exact dates, owners, and [S#] citations.",
            iconName: "sunrise.fill"
        ),
        SunboCustomToolPrompt(
            id: "preset_followup_email",
            title: "Follow-Up Email Writer",
            prompt: "Draft a crisp executive follow-up email from my latest meeting with confirmed decisions and owner action items.",
            systemHint: "Output Subject line, concise recap, Confirmed Decisions, and Action Items by owner.",
            iconName: "envelope.fill"
        ),
        SunboCustomToolPrompt(
            id: "preset_weekly_roll",
            title: "Weekly Meetings & Risks",
            prompt: "List all my meetings and voice journals this week, and highlight recurring blockers or postponed decisions.",
            systemHint: "Group chronologically by weekday and surface risks first.",
            iconName: "calendar.badge.clock"
        ),
        SunboCustomToolPrompt(
            id: "preset_deal_radar",
            title: "Deal & Financial Check",
            prompt: "Summarize active investment opportunities, financial figures, and due diligence next steps.",
            systemHint: "Preserve strict distinction between Tentative, Claimed, and Confirmed figures.",
            iconName: "chart.line.uptrend.xyaxis"
        )
    ]
}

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
    public var stealthDarkEnabled: Bool?
    public var faceIdLockEnabled: Bool?
    public var autoLockTimeoutSeconds: Int?
    public var customPromptInstructions: String?
    public var askToolPolicyMode: String?
    public var customToolPrompts: [SunboCustomToolPrompt]?

    public var isPaired: Bool {
        !(pairedServerDeviceId ?? "").isEmpty && !(masterKeyBase64 ?? "").isEmpty
    }

    /// Encrypted local cache is enabled by default so cached notes remain readable out of BLE range;
    /// toggling RAM-Only Burn Mode switches to pure `:memory:` volatility.
    public var isStatelessMode: Bool {
        statelessModeEnabled ?? false
    }

    /// Defaults to Editorial Light (`false`) to match Android Sovereign Vault (`PrimaryTheme`).
    /// Users can switch anytime to Sovereign Dark in Settings or the macOS sidebar footer.
    public var isStealthDark: Bool {
        stealthDarkEnabled ?? false
    }

    public var isFaceIdLockEnabled: Bool {
        faceIdLockEnabled ?? true
    }

    public var effectiveAutoLockTimeoutSeconds: Int {
        autoLockTimeoutSeconds ?? 60
    }

    public var effectiveCustomPromptInstructions: String {
        customPromptInstructions ?? ""
    }

    public var effectiveAskToolPolicyMode: String {
        let mode = (askToolPolicyMode ?? "AUTO_ALL").trimmingCharacters(in: .whitespacesAndNewlines)
        return mode.isEmpty ? "AUTO_ALL" : mode
    }

    public var effectiveCustomToolPrompts: [SunboCustomToolPrompt] {
        customToolPrompts ?? SunboCustomToolPrompt.defaultPresets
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
        #if os(macOS)
        let deviceName = Host.current().localizedName ?? "Mac"
        #else
        let deviceName = MainActor.assumeIsolatedIfPossible { UIDevice.current.name } ?? "iPhone"
        #endif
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
            clientDeviceName: Self.defaultDeviceName,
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
            clientDeviceName: Self.defaultDeviceName,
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

    @discardableResult
    public func setPrivacyPreferences(
        stealthDark: Bool? = nil,
        faceIdLock: Bool? = nil,
        autoLockTimeoutSeconds: Int? = nil
    ) -> SunboIosKeyBundle {
        lock.lock()
        defer { lock.unlock() }
        var cur = cached ?? loadFromKeychainLocked() ?? SunboIosKeyBundle(
            clientDeviceId: UUID().uuidString.lowercased(),
            clientDeviceName: Self.defaultDeviceName,
            lastVaultRevision: 0
        )
        if let stealthDark { cur.stealthDarkEnabled = stealthDark }
        if let faceIdLock { cur.faceIdLockEnabled = faceIdLock }
        if let autoLockTimeoutSeconds { cur.autoLockTimeoutSeconds = max(0, autoLockTimeoutSeconds) }
        saveToKeychainLocked(cur)
        cached = cur
        return cur
    }

    public func setAiCustomization(
        customPromptInstructions: String? = nil,
        askToolPolicyMode: String? = nil,
        customToolPrompts: [SunboCustomToolPrompt]? = nil
    ) -> SunboIosKeyBundle {
        lock.lock()
        defer { lock.unlock() }
        var cur = cached ?? loadFromKeychainLocked() ?? SunboIosKeyBundle(
            clientDeviceId: UUID().uuidString.lowercased(),
            clientDeviceName: Self.defaultDeviceName,
            lastVaultRevision: 0
        )
        if let customPromptInstructions {
            cur.customPromptInstructions = String(customPromptInstructions.trimmingCharacters(in: .whitespacesAndNewlines).prefix(1200))
        }
        if let askToolPolicyMode {
            let trimmed = askToolPolicyMode.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
            cur.askToolPolicyMode = trimmed.isEmpty ? "AUTO_ALL" : trimmed
        }
        if let customToolPrompts {
            cur.customToolPrompts = customToolPrompts
        }
        saveToKeychainLocked(cur)
        cached = cur
        return cur
    }

    public static let maxOutboxCapacity = 64
    public static let outboxWarningThreshold = 48

    @discardableResult
    public func enqueueStatelessOutbox(_ record: KeychainOutboxRecord) -> (count: Int, evictedOldest: Bool, isNearLimit: Bool) {
        lock.lock()
        defer { lock.unlock() }
        guard var cur = cached ?? loadFromKeychainLocked() else { return (0, false, false) }
        var queue = cur.statelessOutboxQueue ?? []
        queue.removeAll { $0.mutationId == record.mutationId }
        queue.append(record)
        var evicted = false
        // Bound queue to 64 offline mutations so Keychain item stays tiny (< 16 KB)
        if queue.count > Self.maxOutboxCapacity {
            queue = Array(queue.suffix(Self.maxOutboxCapacity))
            evicted = true
        }
        cur.statelessOutboxQueue = queue
        saveToKeychainLocked(cur)
        cached = cur
        return (queue.count, evicted, queue.count >= Self.outboxWarningThreshold)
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
            clientDeviceName: Self.defaultDeviceName,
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

    private static var defaultDeviceName: String {
        #if os(macOS)
        Host.current().localizedName ?? "Mac"
        #else
        "iPhone"
        #endif
    }

    private func saveToKeychainLocked(_ bundle: SunboIosKeyBundle) {
        guard let data = try? JSONEncoder().encode(bundle) else { return }
        #if os(macOS)
        // Always persist to owner-only Application Support storage first on macOS so ad-hoc
        // (`codesign --sign -`) rebuilds never lose pairing due to legacy login.keychain-db cdhash ACL resets.
        saveMacFallbackLocked(data)
        #endif
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: Self.account
        ]
        SecItemDelete(query as CFDictionary)
        var addQuery = query
        addQuery[kSecValueData as String] = data
        #if os(iOS)
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        #endif
        _ = SecItemAdd(addQuery as CFDictionary, nil)
    }

    private func loadFromKeychainLocked() -> SunboIosKeyBundle? {
        #if os(macOS)
        if let local = loadMacFallbackLocked() {
            return local
        }
        #endif
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: Self.account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecSuccess, let data = result as? Data,
           let decoded = try? JSONDecoder().decode(SunboIosKeyBundle.self, from: data) {
            #if os(macOS)
            saveMacFallbackLocked(data)
            #endif
            return decoded
        }
        return nil
    }

    #if os(macOS)
    private static func macFallbackFileURL() -> URL {
        let fm = FileManager.default
        let appSupport = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? fm.temporaryDirectory
        let dir = appSupport.appendingPathComponent("Sunbo", isDirectory: true)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        try? fm.setAttributes([.posixPermissions: NSNumber(value: 0o700)], ofItemAtPath: dir.path)
        return dir.appendingPathComponent("keychain_fallback.json")
    }

    private func saveMacFallbackLocked(_ data: Data) {
        let url = Self.macFallbackFileURL()
        try? data.write(to: url, options: .atomic)
        try? FileManager.default.setAttributes([.posixPermissions: NSNumber(value: 0o600)], ofItemAtPath: url.path)
    }

    private func loadMacFallbackLocked() -> SunboIosKeyBundle? {
        let url = Self.macFallbackFileURL()
        guard let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(SunboIosKeyBundle.self, from: data)
    }
    #endif
}

private extension MainActor {
    static func assumeIsolatedIfPossible<T: Sendable>(_ work: @MainActor () -> T) -> T? {
        if Thread.isMainThread {
            return MainActor.assumeIsolated(work)
        }
        return nil
    }
}
