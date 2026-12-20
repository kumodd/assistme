import Foundation

public enum BleProtocolConstants {
    public static let protocolVersion: UInt8 = 1
    public static let envelopeMagic: UInt16 = 0x504D // "PM"
    public static let bleManufacturerId: UInt16 = 0x7D2E
    public static let maxLegacyBleAdvBytes: Int = 31

    public static let roleTagSecondary: UInt8 = 0x01
    public static let roleTagSovereignVault: UInt8 = 0x02

    public static let serviceUuidString = "7D2E0001-8F3A-4C9B-B4E1-9A60C30F0000"
    public static let charCommandUuidString = "7D2E0002-8F3A-4C9B-B4E1-9A60C30F0000"
    public static let charStatusUuidString = "7D2E0003-8F3A-4C9B-B4E1-9A60C30F0000"
    public static let charConfigUuidString = "7D2E0004-8F3A-4C9B-B4E1-9A60C30F0000"
    public static let charAcknowledgementUuidString = "7D2E0005-8F3A-4C9B-B4E1-9A60C30F0000"
    public static let charSyncUuidString = "7D2E0006-8F3A-4C9B-B4E1-9A60C30F0000"
    public static let charDeviceInfoUuidString = "7D2E0007-8F3A-4C9B-B4E1-9A60C30F0000"

    /// Encodes payload bytes WITHOUT the 2-byte manufacturer ID prefix (matches Android's `ScanRecord`).
    public static func encodeManufacturerPayload(role: PeerRoleType, deviceTag8: Data) -> Data {
        var tag = Data(deviceTag8.prefix(8))
        if tag.count < 8 {
            tag.append(Data(repeating: 0, count: 8 - tag.count))
        }
        switch role {
        case .secondaryRecorder:
            return tag
        case .sovereignVault:
            var out = Data(capacity: 9)
            out.append(roleTagSovereignVault)
            out.append(tag)
            return out
        }
    }

    /// Parses CoreBluetooth's `CBAdvertisementDataManufacturerDataKey`, which prepends the
    /// 2-byte Little-Endian company identifier (`0x2E, 0x7D`) before Android's manufacturer payload.
    public static func parseCoreBluetoothManufacturerData(_ raw: Data?) -> (role: PeerRoleType, deviceTagHex: String?)? {
        guard let raw, raw.count >= 2 else { return nil }
        let companyId = UInt16(raw[raw.startIndex]) | (UInt16(raw[raw.startIndex + 1]) << 8)
        guard companyId == bleManufacturerId else { return nil }
        let payload = raw.subdata(in: (raw.startIndex + 2)..<raw.endIndex)
        return parseManufacturerPayload(payload)
    }

    /// Parses manufacturer payload bytes (without 2-byte company ID) identically to Android.
    public static func parseManufacturerPayload(_ payload: Data?) -> (role: PeerRoleType, deviceTagHex: String?) {
        guard let payload, !payload.isEmpty else {
            return (.secondaryRecorder, nil)
        }
        if payload.count == 9 && payload[payload.startIndex] == roleTagSovereignVault {
            let tag = payload.subdata(in: (payload.startIndex + 1)..<payload.endIndex)
            return (.sovereignVault, tag.hexEncodedString())
        }
        if payload.count == 9 && payload[payload.startIndex] == roleTagSecondary {
            let tag = payload.subdata(in: (payload.startIndex + 1)..<payload.endIndex)
            return (.secondaryRecorder, tag.hexEncodedString())
        }
        return (.secondaryRecorder, payload.hexEncodedString())
    }
}

public struct DiscoveredVaultRecord: Sendable, Equatable, Identifiable {
    public var id: String { stableId }
    public let stableId: String
    public let peripheralUuid: UUID
    public let name: String
    public let rssi: Int
    public let deviceTagHex: String?
    public let lastSeenMs: Int64

    public init(
        stableId: String,
        peripheralUuid: UUID,
        name: String,
        rssi: Int,
        deviceTagHex: String?,
        lastSeenMs: Int64
    ) {
        self.stableId = stableId
        self.peripheralUuid = peripheralUuid
        self.name = name
        self.rssi = rssi
        self.deviceTagHex = deviceTagHex
        self.lastSeenMs = lastSeenMs
    }
}

/// Deduplicates CoreBluetooth Sovereign Vault discoveries across Android RPA MAC rotations
/// and repeated advertising restarts by keying on the deterministic 8-byte `deviceTagHex`.
public struct SovereignVaultDiscoveryDeduplicator: Sendable {
    private static let genericFallbackName = "Sunbo Sovereign Vault"
    private var recordsByStableId: [String: DiscoveredVaultRecord] = [:]

    public init() {}

    public mutating func removeAll() {
        recordsByStableId.removeAll()
    }

    @discardableResult
    public mutating func upsert(
        peripheralUuid: UUID,
        name: String,
        rssi: Int,
        deviceTagHex: String?,
        nowMs: Int64
    ) -> (replacedPeripheralUuid: UUID?, changedStructure: Bool) {
        let normalizedTag = deviceTagHex?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .nilIfBlank
        let stableId = normalizedTag ?? peripheralUuid.uuidString.lowercased()
        let cleanedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let incomingIsGeneric = cleanedName.isEmpty || cleanedName.caseInsensitiveCompare(Self.genericFallbackName) == .orderedSame
        let validRssi: Int? = (rssi != 127 && rssi < 20 && rssi > -120) ? rssi : nil

        if let existing = recordsByStableId[stableId] {
            let replacedUuid = (existing.peripheralUuid != peripheralUuid) ? existing.peripheralUuid : nil
            let chosenName: String
            if incomingIsGeneric {
                chosenName = existing.name.isEmpty ? Self.genericFallbackName : existing.name
            } else {
                chosenName = cleanedName
            }
            let chosenRssi = validRssi ?? existing.rssi
            let nameChanged = chosenName != existing.name
            recordsByStableId[stableId] = DiscoveredVaultRecord(
                stableId: stableId,
                peripheralUuid: peripheralUuid,
                name: chosenName,
                rssi: chosenRssi,
                deviceTagHex: normalizedTag ?? existing.deviceTagHex,
                lastSeenMs: nowMs
            )
            return (replacedUuid, replacedUuid != nil || nameChanged)
        } else {
            let chosenName = cleanedName.isEmpty ? Self.genericFallbackName : cleanedName
            recordsByStableId[stableId] = DiscoveredVaultRecord(
                stableId: stableId,
                peripheralUuid: peripheralUuid,
                name: chosenName,
                rssi: validRssi ?? -99,
                deviceTagHex: normalizedTag,
                lastSeenMs: nowMs
            )
            return (nil, true)
        }
    }

    @discardableResult
    public mutating func pruneStale(nowMs: Int64, maxAgeMs: Int64 = 15_000) -> [UUID] {
        var removedUuids: [UUID] = []
        for (key, rec) in recordsByStableId where nowMs - rec.lastSeenMs > maxAgeMs {
            removedUuids.append(rec.peripheralUuid)
            recordsByStableId.removeValue(forKey: key)
        }
        return removedUuids
    }

    public func sortedResults() -> [DiscoveredVaultRecord] {
        recordsByStableId.values.sorted { lhs, rhs in
            if lhs.rssi != rhs.rssi { return lhs.rssi > rhs.rssi }
            return lhs.stableId < rhs.stableId
        }
    }
}

private extension String {
    var nilIfBlank: String? { isEmpty ? nil : self }
}

public extension Data {
    func hexEncodedString() -> String {
        map { String(format: "%02x", $0) }.joined()
    }

    init?(hexString: String) {
        let clean = hexString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard clean.count % 2 == 0 else { return nil }
        var bytes = Data(capacity: clean.count / 2)
        var idx = clean.startIndex
        while idx < clean.endIndex {
            let next = clean.index(idx, offsetBy: 2)
            guard let b = UInt8(clean[idx..<next], radix: 16) else { return nil }
            bytes.append(b)
            idx = next
        }
        self = bytes
    }
}
