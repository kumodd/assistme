@preconcurrency import CoreBluetooth
import CryptoKit
import Foundation
import os
import SunboProtocol
#if os(macOS)
import AppKit
#endif

public struct L2capChannelBox: @unchecked Sendable {
    public let channel: CBL2CAPChannel
    public init(channel: CBL2CAPChannel) { self.channel = channel }
}

public struct DiscoveredSovereignVault: Sendable, Equatable, Identifiable {
    public var id: String { stableId }
    public let stableId: String
    public let peripheralUuid: UUID
    public let name: String
    public let rssi: Int
    public let deviceTagHex: String?

    public init(stableId: String, peripheralUuid: UUID, name: String, rssi: Int, deviceTagHex: String?) {
        self.stableId = stableId
        self.peripheralUuid = peripheralUuid
        self.name = name
        self.rssi = rssi
        self.deviceTagHex = deviceTagHex
    }
}

public struct PendingSovereignSas: Sendable, Equatable {
    public let peripheralUuid: UUID
    public let serverDeviceId: String
    public let serverDeviceName: String
    public let sasCode: String
    public let derivedMasterKey: Data
    public let firmwareVersion: String
}

/// CoreBluetooth Central Manager dedicated exclusively to pairing & communicating with an
/// Android **Sovereign Vault** host device over encrypted GATT + L2CAP CoC with iOS State Restoration.
public final class SovereignBleCentralManager: NSObject, @unchecked Sendable {
    public static let restoreIdentifier = "com.personalai.sunbo.sovereign.central"

    private let serviceUuid = CBUUID(string: BleProtocolConstants.serviceUuidString)
    private let charCommandUuid = CBUUID(string: BleProtocolConstants.charCommandUuidString)
    private let charStatusUuid = CBUUID(string: BleProtocolConstants.charStatusUuidString)
    private let charConfigUuid = CBUUID(string: BleProtocolConstants.charConfigUuidString)
    private let charAckUuid = CBUUID(string: BleProtocolConstants.charAcknowledgementUuidString)
    private let charSyncUuid = CBUUID(string: BleProtocolConstants.charSyncUuidString)
    private let charDeviceInfoUuid = CBUUID(string: BleProtocolConstants.charDeviceInfoUuidString)

    private let queue = DispatchQueue(label: "com.personalai.sunbo.ble.central", qos: .userInitiated)
    private let bleLog = Logger(subsystem: "com.personalai.sunbo", category: "BLE")
    private let credentialsStore: KeychainCredentialsStore
    private var central: CBCentralManager!

    private var discoveredPeripherals: [UUID: CBPeripheral] = [:]
    private var discoveryDeduplicator = SovereignVaultDiscoveryDeduplicator()
    private var lastDiscoveryEmitTime: Date = .distantPast
    private var stalePruneWorkItem: DispatchWorkItem?
    private var pairingInFlight = false
    private var approvalWaitWorkItem: DispatchWorkItem?
    private var rpaScanTimeoutWorkItem: DispatchWorkItem?
    private var activePeripheral: CBPeripheral?
    private var charCommand: CBCharacteristic?
    private var charStatus: CBCharacteristic?
    private var charAck: CBCharacteristic?
    private var charSync: CBCharacteristic?
    private var charDeviceInfo: CBCharacteristic?

    private let statusReassembler = PacketReassembler()
    private let ackReassembler = PacketReassembler()
    private var msgIdCounter: UInt16 = 1
    private var sequenceNumber: Int64 = 1
    private var sessionKeys: SessionKeys?
    private var sessionContext: Data = Data()
    private var pendingAuthChallenge: AuthChallengePayload?
    private var pendingSas: PendingSovereignSas?
    private var pairingPrivateKey: P256.KeyAgreement.PrivateKey?
    private var manualDisconnect = false
    private var isScanning = false
    private var scanStopWorkItem: DispatchWorkItem?
    private var reconnectWorkItem: DispatchWorkItem?
    private var connectTimeoutWorkItem: DispatchWorkItem?
    private var authWatchdogWorkItem: DispatchWorkItem?
    private var connectAttemptToken: UUID?
    private var reconnectInFlight = false
    private var isAppInForeground = true
    private var isPendingPassiveConnect = false
    private var restoredPeripheral: CBPeripheral?
    private var rpaTargetTagHex: String?
    private var rpaScanContinuation: CheckedContinuation<UUID?, Never>?
    private var foregroundReconnectBackoffSeconds: TimeInterval = 2
    #if os(macOS)
    private var macWakeObservers: [NSObjectProtocol] = []
    #endif

    // Async GATT operation continuations (serialized on `queue`)
    private var connectReadyContinuation: CheckedContinuation<Bool, Never>?
    private var writeContinuation: CheckedContinuation<Bool, Never>?
    private var writeTimeoutWorkItem: DispatchWorkItem?
    private var readContinuation: CheckedContinuation<Data?, Never>?
    private var readTimeoutWorkItem: DispatchWorkItem?
    private struct PendingL2capOpen {
        let psm: CBL2CAPPSM
        let timeoutSeconds: TimeInterval
        let continuation: CheckedContinuation<L2capChannelBox, Error>
    }
    private var l2capOpenQueue: [PendingL2capOpen] = []
    private var activeL2capOpen: PendingL2capOpen?
    private var l2capTimeoutWorkItem: DispatchWorkItem?
    private var pendingAcks: [String: CheckedContinuation<AcknowledgementPayload?, Never>] = [:]
    private var pendingAckTimeouts: [String: DispatchWorkItem] = [:]
    private var commandInFlight = false
    private var commandWaiters: [CheckedContinuation<Void, Never>] = []

    // Callbacks delivered asynchronously to RemoteSovereignController
    public var onBluetoothStateChanged: (@Sendable (CBManagerState) -> Void)?
    public var onBleStateChanged: (@Sendable (BleConnectionState) -> Void)?
    public var onScanningChanged: (@Sendable (Bool) -> Void)?
    public var onDiscoveredChanged: (@Sendable ([DiscoveredSovereignVault]) -> Void)?
    public var onPairingBusyChanged: (@Sendable (String?) -> Void)?
    public var onPendingSasChanged: (@Sendable (PendingSovereignSas?) -> Void)?
    public var onError: (@Sendable (String) -> Void)?
    public var onLiveStatusPush: (@Sendable (SovereignLiveStatusPayload) -> Void)?
    public var onLiveCaptionPush: (@Sendable (SovereignLiveCaptionPayload) -> Void)?
    public var onAskStreamEvent: (@Sendable (SovereignAskStreamEventPayload) -> Void)?
    public var onVaultRevisionPush: (@Sendable (SovereignVaultRevisionPayload) -> Void)?
    public var onModelsStatePush: (@Sendable (SovereignModelsStatePayload) -> Void)?
    public var onSessionAuthenticated: (@Sendable (DeviceInfoPayload?) -> Void)?

    public private(set) var currentBleState: BleConnectionState = .disconnected

    public init(credentialsStore: KeychainCredentialsStore) {
        self.credentialsStore = credentialsStore
        super.init()
        #if os(iOS)
        let options: [String: Any] = [
            CBCentralManagerOptionRestoreIdentifierKey: Self.restoreIdentifier,
            CBCentralManagerOptionShowPowerAlertKey: true
        ]
        #else
        let options: [String: Any] = [
            CBCentralManagerOptionShowPowerAlertKey: true
        ]
        #endif
        self.central = CBCentralManager(
            delegate: self,
            queue: queue,
            options: options
        )
        #if os(macOS)
        registerMacWakeObservers()
        #endif
    }

    #if os(macOS)
    private func registerMacWakeObservers() {
        let nc = NSWorkspace.shared.notificationCenter
        let didWake = nc.addObserver(forName: NSWorkspace.didWakeNotification, object: nil, queue: .main) { [weak self] _ in
            self?.handleMacSystemWake()
        }
        let screensWake = nc.addObserver(forName: NSWorkspace.screensDidWakeNotification, object: nil, queue: .main) { [weak self] _ in
            self?.handleMacSystemWake()
        }
        macWakeObservers = [didWake, screensWake]
    }

    private func handleMacSystemWake() {
        guard credentialsStore.getOrCreateIdentity().isPaired else { return }
        queue.asyncAfter(deadline: .now() + 1.5) { [weak self] in
            guard let self, !self.manualDisconnect else { return }
            self.foregroundReconnectBackoffSeconds = 2
            self.connectToPairedVault(forceReset: self.currentBleState != .ready)
        }
    }

    deinit {
        let nc = NSWorkspace.shared.notificationCenter
        for obs in macWakeObservers {
            nc.removeObserver(obs)
        }
    }
    #endif

    public func getSessionEncryptionKey() -> Data? {
        queue.sync { sessionKeys?.encryptionKey }
    }

    public func getSessionHmacKey() -> Data? {
        queue.sync { sessionKeys?.hmacKey }
    }

    public func getSessionContext() -> Data {
        queue.sync { sessionContext }
    }

    // MARK: - Discovery & Pairing

    public func startScan(timeoutSeconds: TimeInterval = 20) {
        queue.async { [weak self] in
            guard let self else { return }
            guard self.central.state == .poweredOn else {
                self.onError?("Turn on Bluetooth to discover your Sovereign Vault.")
                return
            }
            self.discoveredPeripherals.removeAll()
            self.discoveryDeduplicator.removeAll()
            self.lastDiscoveryEmitTime = .distantPast
            self.onDiscoveredChanged?([])
            self.isScanning = true
            self.onScanningChanged?(true)
            self.central.scanForPeripherals(
                withServices: [self.serviceUuid],
                options: [CBCentralManagerScanOptionAllowDuplicatesKey: true]
            )
            self.scheduleStalePruneTickLocked()
            self.scanStopWorkItem?.cancel()
            let stopItem = DispatchWorkItem { [weak self] in self?.stopScanLocked() }
            self.scanStopWorkItem = stopItem
            self.queue.asyncAfter(deadline: .now() + timeoutSeconds, execute: stopItem)
        }
    }

    public func stopScan() {
        queue.async { [weak self] in self?.stopScanLocked() }
    }

    public func beginPairing(peripheralUuid: UUID, deviceTagHex: String? = nil) {
        let stableId = deviceTagHex?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().nilIfEmpty
            ?? peripheralUuid.uuidString.lowercased()
        let acquired: Bool = queue.sync {
            if self.pairingInFlight { return false }
            self.pairingInFlight = true
            return true
        }
        guard acquired else { return }
        onPairingBusyChanged?(stableId)

        Task { [weak self] in
            guard let self else { return }
            defer {
                self.queue.async { [weak self] in self?.pairingInFlight = false }
                self.onPairingBusyChanged?(nil)
            }
            self.stopScan()
            var targetPeripheral: CBPeripheral? = self.queue.sync {
                self.manualDisconnect = false
                self.pendingSas = nil
                self.onPendingSasChanged?(nil)
                return self.discoveredPeripherals[peripheralUuid]
                    ?? self.central.retrievePeripherals(withIdentifiers: [peripheralUuid]).first
            }

            var ready = false
            if let p = targetPeripheral {
                ready = await self.connectAndSetup(peripheral: p, timeoutSeconds: 6.5)
            }
            // If Android rotated its BLE RPA MAC between scan and tap, re-discover by deterministic deviceTagHex.
            if !ready, let tag = deviceTagHex?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(), !tag.isEmpty {
                if let freshUuid = await self.scanForDeviceTag(tag, timeoutSeconds: 6.0) {
                    targetPeripheral = self.queue.sync {
                        self.discoveredPeripherals[freshUuid]
                            ?? self.central.retrievePeripherals(withIdentifiers: [freshUuid]).first
                    }
                    if let fresh = targetPeripheral {
                        ready = await self.connectAndSetup(peripheral: fresh, timeoutSeconds: 6.5)
                    }
                }
            }

            guard let peripheral = targetPeripheral, ready else {
                self.onError?("Could not connect to Sovereign Vault over Bluetooth. Keep both phones close and tap Scan again.")
                return
            }

            let kp = ProtocolCrypto.generateEcKeyPair()
            self.queue.sync { self.pairingPrivateKey = kp }
            let identity = self.credentialsStore.getOrCreateIdentity()
            let req = PairingExchangeRequestPayload(
                clientDeviceId: identity.clientDeviceId,
                clientDeviceName: identity.clientDeviceName,
                clientPublicKeyBase64: ProtocolCrypto.encodePublicKeyBase64(kp.publicKey)
            )
            guard let reqBytes = try? JSONEncoder().encode(req) else { return }
            let ack = await self.sendEnvelopeAndAwaitAck(
                commandType: .pairExchange,
                payloadBytes: reqBytes,
                authenticated: false,
                encryptPayload: false,
                timeoutSeconds: 12
            )
            guard let ack, ack.success, let dataJson = ack.dataJson,
                  let resp = try? JSONDecoder().decode(PairingExchangeResponsePayload.self, from: Data(dataJson.utf8)) else {
                self.onError?(ack?.message ?? "Pairing failed. Ensure Pairing Window is open in Sovereign Vault Settings.")
                return
            }

            guard (resp.peerRole ?? .secondaryRecorder) == .sovereignVault else {
                self.onError?("This iOS app connects exclusively to a Sovereign Vault device (not a Secondary Recorder).")
                self.disconnect(userInitiated: true)
                return
            }

            do {
                let serverPub = try ProtocolCrypto.decodePublicKeyBase64(resp.serverPublicKeyBase64)
                let sharedSecret = try ProtocolCrypto.computeEcdhSharedSecret(privateKey: kp, peerPublicKey: serverPub)
                let masterKey = ProtocolCrypto.deriveMasterKey(
                    sharedSecret: sharedSecret,
                    clientDeviceId: identity.clientDeviceId,
                    serverDeviceId: resp.serverDeviceId
                )
                let sas = ProtocolCrypto.computeSixDigitSas(
                    sharedSecret: sharedSecret,
                    clientPubDer: kp.publicKey.derRepresentation,
                    serverPubDer: serverPub.derRepresentation,
                    serverDeviceId: resp.serverDeviceId
                )
                guard sas == resp.sasCode else {
                    self.onError?("6-digit SAS code mismatch! Aborting pairing for security.")
                    self.disconnect(userInitiated: true)
                    return
                }

                let info = await self.readDeviceInfo()
                let staged = PendingSovereignSas(
                    peripheralUuid: peripheral.identifier,
                    serverDeviceId: resp.serverDeviceId,
                    serverDeviceName: resp.serverDeviceName,
                    sasCode: sas,
                    derivedMasterKey: masterKey,
                    firmwareVersion: info?.firmwareVersion ?? "1.1.0"
                )
                self.queue.sync { self.pendingSas = staged }
                self.onPendingSasChanged?(staged)
            } catch {
                self.onError?("Cryptographic pairing error: \(error.localizedDescription)")
                self.disconnect(userInitiated: true)
            }
        }
    }

    public func confirmSasAndSavePairing() {
        Task { [weak self] in
            guard let self else { return }
            let staged: PendingSovereignSas? = self.queue.sync {
                let s = self.pendingSas
                self.pendingSas = nil
                return s
            }
            guard let staged else { return }
            _ = self.credentialsStore.savePairing(
                serverDeviceId: staged.serverDeviceId,
                serverName: staged.serverDeviceName,
                peripheralUuid: staged.peripheralUuid,
                firmwareVersion: staged.firmwareVersion,
                masterKey: staged.derivedMasterKey
            )
            self.onPendingSasChanged?(nil)

            let queuedChallenge: AuthChallengePayload? = self.queue.sync {
                let c = self.pendingAuthChallenge
                self.pendingAuthChallenge = nil
                return c
            }
            if let queuedChallenge {
                await self.respondToAuthChallenge(queuedChallenge)
            } else {
                self.startApprovalWaitWatchdog()
            }
        }
    }

    private func startApprovalWaitWatchdog() {
        queue.async { [weak self] in
            guard let self else { return }
            self.approvalWaitWorkItem?.cancel()
            // At 4s: cycle CHAR_STATUS CCCD once in case Android missed the initial subscribe.
            let cccdItem = DispatchWorkItem { [weak self] in
                guard let self,
                      self.currentBleState == .connected,
                      self.sessionKeys == nil,
                      let p = self.activePeripheral,
                      let st = self.charStatus else { return }
                p.setNotifyValue(false, for: st)
                let targetUuid = p.identifier
                self.queue.asyncAfter(deadline: .now() + 0.15) { [weak self] in
                    guard let self,
                          self.activePeripheral?.identifier == targetUuid,
                          self.currentBleState == .connected,
                          let statusChar = self.charStatus else { return }
                    self.activePeripheral?.setNotifyValue(true, for: statusChar)
                }
            }
            self.queue.asyncAfter(deadline: .now() + 4.0, execute: cccdItem)

            // At 30s: if still unauthenticated, reset and retry connect cleanly.
            let fallbackItem = DispatchWorkItem { [weak self] in
                guard let self,
                      self.sessionKeys == nil,
                      !self.manualDisconnect,
                      self.credentialsStore.getOrCreateIdentity().isPaired else { return }
                self.connectToPairedVault(forceReset: true)
            }
            self.approvalWaitWorkItem = fallbackItem
            self.queue.asyncAfter(deadline: .now() + 30.0, execute: fallbackItem)
        }
    }

    public func cancelPendingPairing() {
        queue.async { [weak self] in
            self?.approvalWaitWorkItem?.cancel()
            self?.approvalWaitWorkItem = nil
            self?.pendingSas = nil
            self?.pairingPrivateKey = nil
            self?.onPendingSasChanged?(nil)
        }
        disconnect(userInitiated: true)
    }

    public func setAppForegroundState(_ inForeground: Bool) {
        queue.async { [weak self] in
            guard let self else { return }
            #if os(macOS)
            self.isAppInForeground = true
            if inForeground && !self.manualDisconnect && self.currentBleState == .disconnected {
                self.foregroundReconnectBackoffSeconds = 2
                self.connectToPairedVault()
            }
            #else
            self.isAppInForeground = inForeground
            if inForeground {
                if !self.manualDisconnect &&
                    self.credentialsStore.getOrCreateIdentity().isPaired &&
                    (self.currentBleState == .disconnected || self.isPendingPassiveConnect) {
                    self.foregroundReconnectBackoffSeconds = 2
                    self.connectToPairedVault()
                }
            } else {
                // In background: never scan or spin retry timers; arm a single zero-power pending connect()
                // so iOS bluetoothd automatically re-links the moment the Vault is back in range.
                self.reconnectWorkItem?.cancel()
                self.reconnectWorkItem = nil
                self.stopScanLocked()
                if !self.manualDisconnect && self.currentBleState == .disconnected {
                    self.armPendingPassiveConnectLocked()
                }
            }
            #endif
        }
    }

    // MARK: - Connection & Passive Reconnect

    public func connectToPairedVault(forceReset: Bool = false) {
        Task { [weak self] in
            guard let self else { return }
            let bundle = self.credentialsStore.getOrCreateIdentity()
            guard bundle.isPaired, let serverId = bundle.pairedServerDeviceId else {
                self.bleLog.info("connectToPairedVault skipped: isPaired=false")
                return
            }
            self.bleLog.info("connectToPairedVault start: forceReset=\(forceReset, privacy: .public) savedUuid=\(bundle.savedPeripheralUuid ?? "nil", privacy: .public)")

            let (shouldStart, inForeground): (Bool, Bool) = self.queue.sync {
                self.manualDisconnect = false
                self.reconnectWorkItem?.cancel()
                self.reconnectWorkItem = nil
                guard self.central.state == .poweredOn else { return (false, self.isAppInForeground) }
                if self.currentBleState == .ready || self.currentBleState == .synchronizing {
                    return (false, self.isAppInForeground)
                }
                if forceReset {
                    if let prev = self.activePeripheral {
                        self.central.cancelPeripheralConnection(prev)
                    }
                    self.isPendingPassiveConnect = false
                    self.resetSessionLocked()
                    self.setBleStateLocked(.disconnected)
                    self.reconnectInFlight = true
                    return (true, self.isAppInForeground)
                }
                if self.reconnectInFlight {
                    return (false, self.isAppInForeground)
                }
                // Allow foreground wake-up to upgrade a passive background pending connect into an
                // active foreground check (including RPA tag recovery if Android rotated its MAC).
                if self.currentBleState != .disconnected && !self.isPendingPassiveConnect {
                    return (false, self.isAppInForeground)
                }
                self.isPendingPassiveConnect = false
                self.reconnectInFlight = true
                return (true, self.isAppInForeground)
            }
            guard shouldStart else { return }
            defer {
                self.queue.async { [weak self] in self?.reconnectInFlight = false }
            }

            // 1. Check if iOS restored a warm peripheral or holds an OS-level connected peripheral
            let (alreadyConnected, isRestoredConnected): (CBPeripheral?, Bool) = self.queue.sync {
                if let restored = self.restoredPeripheral {
                    self.restoredPeripheral = nil
                    if restored.state == .connected {
                        return (restored, true)
                    }
                }
                let connected = self.central.retrieveConnectedPeripherals(withServices: [self.serviceUuid])
                if let savedStr = bundle.savedPeripheralUuid, let savedUuid = UUID(uuidString: savedStr),
                   let match = connected.first(where: { $0.identifier == savedUuid }) {
                    return (match, false)
                }
                return (connected.first, false)
            }
            if let alreadyConnected {
                let ok = await self.connectAndSetup(
                    peripheral: alreadyConnected,
                    timeoutSeconds: 4.5,
                    alreadyOwnedByCentral: isRestoredConnected
                )
                if ok {
                    self.credentialsStore.updatePeripheralUuid(alreadyConnected.identifier)
                    self.startAuthWatchdog()
                    return
                }
            }

            // 2. If running in background (e.g., CoreBluetooth wake after disconnect/eviction),
            //    use a non-expiring pending connect() on the known Vault peripheral — NO background scan!
            if !inForeground {
                self.queue.sync {
                    self.armPendingPassiveConnectLocked()
                }
                return
            }

            // 3. Foreground fast-path direct connect using cached peripheral UUID (bounded 4s timeout so
            //    Android RPA MAC rotations seamlessly fall through to step 4).
            if let uuidStr = bundle.savedPeripheralUuid, let uuid = UUID(uuidString: uuidStr) {
                let known: CBPeripheral? = self.queue.sync {
                    self.central.retrievePeripherals(withIdentifiers: [uuid]).first
                }
                if let known {
                    let ok = await self.connectAndSetup(peripheral: known, timeoutSeconds: 4.0)
                    if ok {
                        self.startAuthWatchdog()
                        return
                    }
                }
            }

            // 4. Foreground RPA-proof fallback: bounded 8s scan by 8-byte SHA-256(serverDeviceId) deviceTag
            self.queue.sync { self.setBleStateLocked(.connecting) }
            let expectedTag = ProtocolCrypto.deviceTag8Bytes(deviceId: serverId).hexEncodedString()
            if let foundId = await self.scanForDeviceTag(expectedTag, timeoutSeconds: 8.0) {
                self.credentialsStore.updatePeripheralUuid(foundId)
                let found: CBPeripheral? = self.queue.sync {
                    self.discoveredPeripherals[foundId] ?? self.central.retrievePeripherals(withIdentifiers: [foundId]).first
                }
                if let found {
                    let ok = await self.connectAndSetup(peripheral: found, timeoutSeconds: 6.0)
                    if ok {
                        self.startAuthWatchdog()
                        return
                    }
                }
            }

            // 5. Vault is currently out of Bluetooth range — leave UI cleanly Offline and hand off to
            //    CoreBluetooth pending connect() (plus bounded exponential backoff while in foreground
            //    on both iOS and macOS so Android RPA MAC rotations recover automatically).
            self.queue.sync {
                if self.currentBleState == .connecting {
                    self.setBleStateLocked(.disconnected)
                }
                self.armPendingPassiveConnectLocked()
                if self.isAppInForeground && !self.manualDisconnect {
                    let delay = self.foregroundReconnectBackoffSeconds
                    self.foregroundReconnectBackoffSeconds = min(15, delay * 2)
                    self.scheduleReconnectBackoff(delaySeconds: delay)
                }
            }
        }
    }

    /// Arms an Apple-recommended non-expiring pending `central.connect(known)` request on the known
    /// Vault `CBPeripheral` without timing out or scanning in the background. iOS `bluetoothd` holds
    /// this request across app suspension and memory eviction and wakes the app as soon as the Vault
    /// comes back within Bluetooth range.
    private func armPendingPassiveConnectLocked() {
        guard !manualDisconnect, central.state == .poweredOn else { return }
        let bundle = credentialsStore.getOrCreateIdentity()
        guard bundle.isPaired,
              let uuidStr = bundle.savedPeripheralUuid,
              let uuid = UUID(uuidString: uuidStr),
              let known = central.retrievePeripherals(withIdentifiers: [uuid]).first else {
            return
        }
        activePeripheral = known
        known.delegate = self
        isPendingPassiveConnect = true
        if known.state == .disconnected {
            central.connect(known, options: [
                CBConnectPeripheralOptionNotifyOnDisconnectionKey: true
            ])
        } else if known.state == .connected {
            setBleStateLocked(.connected)
            known.discoverServices([serviceUuid])
        }
    }

    public func disconnect(userInitiated: Bool) {
        queue.async { [weak self] in
            guard let self else { return }
            self.manualDisconnect = userInitiated
            self.isPendingPassiveConnect = false
            self.reconnectWorkItem?.cancel()
            self.reconnectWorkItem = nil
            if let p = self.activePeripheral {
                self.central.cancelPeripheralConnection(p)
            }
            self.resetSessionLocked()
            self.setBleStateLocked(.disconnected)
        }
    }

    public func unpair() {
        disconnect(userInitiated: true)
        _ = credentialsStore.clearPairing()
    }

    // MARK: - Sovereign Encrypted Command Transport & L2CAP

    public func sendSovereignCommand(
        type: CommandType,
        payloadJson: String = "{}",
        timeoutSeconds: TimeInterval = 12,
        retries: Int = 2
    ) async -> AcknowledgementPayload? {
        let state = queue.sync { currentBleState }
        guard state == .ready || state == .synchronizing else {
            return AcknowledgementPayload(
                commandId: UUID().uuidString.lowercased(),
                commandType: type,
                success: false,
                errorCode: .authFailed,
                message: "Sovereign Vault not connected (\(state.rawValue))"
            )
        }
        let cmdId = UUID().uuidString.lowercased()
        let payloadBytes = Data(payloadJson.utf8)

        for attempt in 0..<max(1, retries) {
            // Always allocate a fresh monotonic sequenceNumber on retry (keep cmdId for idempotency)
            // so interleaved status/sync commands never cause Android to reject retries as stale.
            let result = await sendEnvelopeAndAwaitAckWithSeq(
                commandType: type,
                payloadBytes: payloadBytes,
                authenticated: true,
                encryptPayload: true,
                explicitCommandId: cmdId,
                explicitSequence: nil,
                timeoutSeconds: timeoutSeconds
            )
            if let ack = result.ack {
                if !ack.success && ack.errorCode == .authFailed {
                    let isManual = queue.sync { self.manualDisconnect }
                    if !isManual && credentialsStore.getOrCreateIdentity().isPaired {
                        connectToPairedVault(forceReset: true)
                    }
                }
                return ack
            }
            if attempt == 0 && retries > 1 && queue.sync(execute: { currentBleState == .ready }) {
                try? await Task.sleep(for: .milliseconds(250))
            }
        }
        return nil
    }

    public func watchdogPing() async -> Bool {
        guard queue.sync(execute: { currentBleState == .ready }) else { return false }
        let pingBytes = (try? JSONEncoder().encode(PingPayload(clientTimeMs: Int64(Date().timeIntervalSince1970 * 1000)))) ?? Data("{}".utf8)
        let ack = await sendEnvelopeAndAwaitAck(
            commandType: .ping,
            payloadBytes: pingBytes,
            authenticated: true,
            encryptPayload: false,
            explicitSequence: nil,
            timeoutSeconds: 5
        )
        return ack?.success == true
    }

    public func openL2capChannel(psm: Int, timeoutSeconds: TimeInterval = 15) async throws -> L2capChannelBox {
        try await withCheckedThrowingContinuation { continuation in
            queue.async { [weak self] in
                guard let self, self.activePeripheral != nil else {
                    continuation.resume(throwing: SovereignL2capClient.TransferError.streamUnavailable)
                    return
                }
                self.l2capOpenQueue.append(
                    PendingL2capOpen(
                        psm: CBL2CAPPSM(psm),
                        timeoutSeconds: timeoutSeconds,
                        continuation: continuation
                    )
                )
                self.pumpNextL2capOpenLocked()
            }
        }
    }

    private func pumpNextL2capOpenLocked() {
        guard activeL2capOpen == nil, !l2capOpenQueue.isEmpty else { return }
        guard let peripheral = activePeripheral else {
            let queued = l2capOpenQueue
            l2capOpenQueue.removeAll()
            for req in queued {
                req.continuation.resume(throwing: SovereignL2capClient.TransferError.streamUnavailable)
            }
            return
        }
        let next = l2capOpenQueue.removeFirst()
        activeL2capOpen = next
        l2capTimeoutWorkItem?.cancel()
        let timeoutItem = DispatchWorkItem { [weak self] in
            guard let self, let pending = self.activeL2capOpen else { return }
            self.activeL2capOpen = nil
            self.l2capTimeoutWorkItem = nil
            pending.continuation.resume(throwing: SovereignL2capClient.TransferError.readTimedOut)
            self.pumpNextL2capOpenLocked()
        }
        l2capTimeoutWorkItem = timeoutItem
        queue.asyncAfter(deadline: .now() + next.timeoutSeconds, execute: timeoutItem)
        peripheral.openL2CAPChannel(next.psm)
    }

    // MARK: - Internal GATT Mechanics

    private func connectAndSetup(
        peripheral: CBPeripheral,
        timeoutSeconds: TimeInterval = 8.0,
        alreadyOwnedByCentral: Bool = false
    ) async -> Bool {
        await withCheckedContinuation { continuation in
            queue.async { [weak self] in
                guard let self else {
                    continuation.resume(returning: false)
                    return
                }
                if let prev = self.activePeripheral, prev.identifier != peripheral.identifier {
                    self.central.cancelPeripheralConnection(prev)
                }
                self.resetSessionLocked()
                let attemptId = UUID()
                self.connectAttemptToken = attemptId
                self.activePeripheral = peripheral
                peripheral.delegate = self
                self.setBleStateLocked(.connecting)
                self.connectReadyContinuation = continuation
                if alreadyOwnedByCentral && peripheral.state == .connected {
                    self.setBleStateLocked(.connected)
                    peripheral.discoverServices([self.serviceUuid])
                } else {
                    self.central.connect(peripheral, options: [
                        CBConnectPeripheralOptionNotifyOnDisconnectionKey: true
                    ])
                }

                let timeoutItem = DispatchWorkItem { [weak self] in
                    guard let self,
                          self.connectAttemptToken == attemptId,
                          let pending = self.connectReadyContinuation else { return }
                    self.connectReadyContinuation = nil
                    self.connectTimeoutWorkItem = nil
                    self.connectAttemptToken = nil
                    if let active = self.activePeripheral {
                        self.central.cancelPeripheralConnection(active)
                    }
                    self.activePeripheral = nil
                    self.setBleStateLocked(.disconnected)
                    pending.resume(returning: false)
                }
                self.connectTimeoutWorkItem = timeoutItem
                self.queue.asyncAfter(deadline: .now() + timeoutSeconds, execute: timeoutItem)
            }
        }
    }

    private func startAuthWatchdog() {
        queue.async { [weak self] in
            guard let self else { return }
            self.authWatchdogWorkItem?.cancel()
            let item = DispatchWorkItem { [weak self] in
                guard let self else { return }
                if self.currentBleState == .connected || self.currentBleState == .authenticating {
                    if let p = self.activePeripheral {
                        self.central.cancelPeripheralConnection(p)
                    }
                    self.resetSessionLocked()
                    self.setBleStateLocked(.disconnected)
                    if !self.manualDisconnect {
                        self.scheduleReconnectBackoff(delaySeconds: 2)
                    }
                }
            }
            self.authWatchdogWorkItem = item
            self.queue.asyncAfter(deadline: .now() + 6.0, execute: item)
        }
    }

    private func scanForDeviceTag(_ expectedTagHex: String, timeoutSeconds: TimeInterval) async -> UUID? {
        await withCheckedContinuation { continuation in
            queue.async { [weak self] in
                guard let self, self.central.state == .poweredOn else {
                    continuation.resume(returning: nil)
                    return
                }
                self.rpaScanTimeoutWorkItem?.cancel()
                self.rpaScanTimeoutWorkItem = nil
                if let prev = self.rpaScanContinuation {
                    self.rpaScanContinuation = nil
                    prev.resume(returning: nil)
                }
                self.rpaTargetTagHex = expectedTagHex.lowercased()
                self.rpaScanContinuation = continuation
                self.central.scanForPeripherals(
                    withServices: [self.serviceUuid],
                    options: [CBCentralManagerScanOptionAllowDuplicatesKey: true]
                )
                let timeout = DispatchWorkItem { [weak self] in
                    guard let self, let cont = self.rpaScanContinuation else { return }
                    self.rpaScanContinuation = nil
                    self.rpaTargetTagHex = nil
                    self.rpaScanTimeoutWorkItem = nil
                    if !self.isScanning {
                        self.central.stopScan()
                    }
                    cont.resume(returning: nil)
                }
                self.rpaScanTimeoutWorkItem = timeout
                self.queue.asyncAfter(deadline: .now() + timeoutSeconds, execute: timeout)
            }
        }
    }

    private func readDeviceInfo() async -> DeviceInfoPayload? {
        let data: Data? = await withCheckedContinuation { continuation in
            queue.async { [weak self] in
                guard let self, let p = self.activePeripheral, let ch = self.charDeviceInfo else {
                    continuation.resume(returning: nil)
                    return
                }
                self.readTimeoutWorkItem?.cancel()
                self.readContinuation = continuation
                p.readValue(for: ch)
                let timeoutItem = DispatchWorkItem { [weak self] in
                    guard let self, let c = self.readContinuation else { return }
                    self.readContinuation = nil
                    self.readTimeoutWorkItem = nil
                    c.resume(returning: nil)
                }
                self.readTimeoutWorkItem = timeoutItem
                self.queue.asyncAfter(deadline: .now() + 3, execute: timeoutItem)
            }
        }
        guard let data else { return nil }
        return try? JSONDecoder().decode(DeviceInfoPayload.self, from: data)
    }

    private func sendEnvelopeAndAwaitAck(
        commandType: CommandType,
        payloadBytes: Data,
        authenticated: Bool,
        encryptPayload: Bool,
        explicitCommandId: String = UUID().uuidString.lowercased(),
        explicitSequence: Int64? = 0,
        timeoutSeconds: TimeInterval = 10
    ) async -> AcknowledgementPayload? {
        await sendEnvelopeAndAwaitAckWithSeq(
            commandType: commandType,
            payloadBytes: payloadBytes,
            authenticated: authenticated,
            encryptPayload: encryptPayload,
            explicitCommandId: explicitCommandId,
            explicitSequence: explicitSequence,
            timeoutSeconds: timeoutSeconds
        ).ack
    }

    private func sendEnvelopeAndAwaitAckWithSeq(
        commandType: CommandType,
        payloadBytes: Data,
        authenticated: Bool,
        encryptPayload: Bool,
        explicitCommandId: String = UUID().uuidString.lowercased(),
        explicitSequence: Int64? = nil,
        timeoutSeconds: TimeInterval = 10
    ) async -> (ack: AcknowledgementPayload?, usedSequence: Int64) {
        await acquireCommandLock()
        defer { releaseCommandLock() }

        let prep: (CBPeripheral, CBCharacteristic, [Data], Int64)? = queue.sync {
            guard let p = self.activePeripheral, let ch = self.charCommand else { return nil }
            let seqToUse: Int64
            if let explicitSequence {
                seqToUse = explicitSequence
            } else {
                seqToUse = self.sequenceNumber
                self.sequenceNumber += 1
            }
            let flags: UInt8 = authenticated
                ? (ProtocolEnvelope.flagRequiresAck | ProtocolEnvelope.flagAuthenticated)
                : ProtocolEnvelope.flagRequiresAck
            let base = ProtocolEnvelope(
                flags: flags,
                msgType: .command,
                opCode: commandType.opCode,
                commandId: explicitCommandId,
                sequenceNumber: seqToUse,
                timestampMs: Int64(Date().timeIntervalSince1970 * 1000),
                ttlMs: Int32(max(30_000, Int(timeoutSeconds * 1000))),
                payload: payloadBytes
            )
            let finalEnv: ProtocolEnvelope
            do {
                if authenticated {
                    guard let keys = self.sessionKeys else { return nil }
                    let maybeEnc = encryptPayload ? try base.encryptPayload(sessionEncryptionKey: keys.encryptionKey) : base
                    finalEnv = try maybeEnc.signedWith(hmacKey: keys.hmacKey, sessionContext: self.sessionContext)
                } else {
                    finalEnv = base
                }
                let encoded = try finalEnv.encode()
                // Strictly size frames to `.withoutResponse` (`ATT_MTU - 3`) even when writing `.withResponse`,
                // avoiding CoreBluetooth Prepare/Execute Write fragmentation across Android GATT servers.
                let singleAttWriteLimit = max(20, p.maximumWriteValueLength(for: .withoutResponse))
                let maxWrite = min(singleAttWriteLimit, BleChunkFraming.maxGattValueBytes)
                let id = self.msgIdCounter
                self.msgIdCounter &+= 1
                if self.msgIdCounter == 0 { self.msgIdCounter = 1 }
                let frames = BleChunkFraming.split(messageBytes: encoded, maxWriteBytes: maxWrite, msgId: id)
                return (p, ch, frames, seqToUse)
            } catch {
                return nil
            }
        }

        guard let (peripheral, cmdChar, frames, usedSeq) = prep else {
            return (nil, explicitSequence ?? 0)
        }

        // Register ACK waiter before writing frames so instant ACKs can never race!
        let ackTask = Task<AcknowledgementPayload?, Never> {
            await withCheckedContinuation { cont in
                self.queue.async {
                    self.pendingAckTimeouts[explicitCommandId]?.cancel()
                    self.pendingAcks[explicitCommandId] = cont
                    let timeoutItem = DispatchWorkItem { [weak self] in
                        self?.pendingAckTimeouts.removeValue(forKey: explicitCommandId)
                        if let timedOut = self?.pendingAcks.removeValue(forKey: explicitCommandId) {
                            timedOut.resume(returning: nil)
                        }
                    }
                    self.pendingAckTimeouts[explicitCommandId] = timeoutItem
                    self.queue.asyncAfter(deadline: .now() + timeoutSeconds, execute: timeoutItem)
                }
            }
        }

        for frame in frames {
            let ok = await writeFrame(peripheral: peripheral, characteristic: cmdChar, data: frame)
            if !ok {
                queue.async {
                    self.pendingAckTimeouts.removeValue(forKey: explicitCommandId)?.cancel()
                    if let c = self.pendingAcks.removeValue(forKey: explicitCommandId) {
                        c.resume(returning: nil)
                    }
                }
                return (await ackTask.value, usedSeq)
            }
        }

        return (await ackTask.value, usedSeq)
    }

    private func writeFrame(peripheral: CBPeripheral, characteristic: CBCharacteristic, data: Data) async -> Bool {
        await withCheckedContinuation { cont in
            queue.async { [weak self] in
                guard let self else { cont.resume(returning: false); return }
                self.writeTimeoutWorkItem?.cancel()
                self.writeContinuation = cont
                peripheral.writeValue(data, for: characteristic, type: .withResponse)
                let timeoutItem = DispatchWorkItem { [weak self] in
                    guard let self, let c = self.writeContinuation else { return }
                    self.writeContinuation = nil
                    self.writeTimeoutWorkItem = nil
                    c.resume(returning: false)
                }
                self.writeTimeoutWorkItem = timeoutItem
                self.queue.asyncAfter(deadline: .now() + 4, execute: timeoutItem)
            }
        }
    }

    private func acquireCommandLock() async {
        await withCheckedContinuation { cont in
            queue.async {
                if !self.commandInFlight {
                    self.commandInFlight = true
                    cont.resume()
                } else {
                    self.commandWaiters.append(cont)
                }
            }
        }
    }

    private func releaseCommandLock() {
        queue.async {
            if !self.commandWaiters.isEmpty {
                let next = self.commandWaiters.removeFirst()
                next.resume()
            } else {
                self.commandInFlight = false
            }
        }
    }

    private func respondToAuthChallenge(_ challenge: AuthChallengePayload) async {
        guard let masterKey = credentialsStore.getMasterKey(forServerId: challenge.deviceId) else {
            onError?("Missing pairing key for Sovereign Vault. Please re-pair.")
            queue.async { self.setBleStateLocked(.disconnected) }
            return
        }
        queue.async { self.setBleStateLocked(.authenticating) }

        guard let serverNonce = Data(base64Encoded: challenge.serverNonceBase64) else { return }
        let clientNonce = ProtocolCrypto.randomBytes(count: 16)
        let identity = credentialsStore.getOrCreateIdentity()
        let mac = ProtocolCrypto.computeChallengeResponse(
            masterKey: masterKey,
            serverNonce: serverNonce,
            clientNonce: clientNonce,
            clientDeviceId: identity.clientDeviceId
        )

        let verify = AuthVerifyPayload(
            clientDeviceId: identity.clientDeviceId,
            clientNonceBase64: clientNonce.base64EncodedString(),
            challengeResponseBase64: mac.base64EncodedString(),
            clientTimeMs: Int64(Date().timeIntervalSince1970 * 1000)
        )
        guard let payloadBytes = try? JSONEncoder().encode(verify) else { return }
        let ack = await sendEnvelopeAndAwaitAck(
            commandType: .authVerify,
            payloadBytes: payloadBytes,
            authenticated: false,
            encryptPayload: false,
            timeoutSeconds: 10
        )

        if let ack, ack.success {
            let keys = ProtocolCrypto.deriveSessionKeys(masterKey: masterKey, serverNonce: serverNonce, clientNonce: clientNonce)
            var ctx = Data(capacity: serverNonce.count + clientNonce.count)
            ctx.append(serverNonce)
            ctx.append(clientNonce)
            let finalCtx = ctx
            queue.async {
                self.sessionKeys = keys
                self.sessionContext = finalCtx
                self.sequenceNumber = 1
                self.setBleStateLocked(.ready)
            }
            bleLog.info("Session authenticated with Sovereign Vault (ready)")
            let devInfo = ack.dataJson.flatMap { try? JSONDecoder().decode(DeviceInfoPayload.self, from: Data($0.utf8)) }
            onSessionAuthenticated?(devInfo)
        } else {
            onError?(ack?.message ?? "Authentication with Sovereign Vault failed.")
            queue.async { self.setBleStateLocked(.disconnected) }
        }
    }

    private func handleStatusEnvelope(_ raw: Data) {
        guard let env = try? ProtocolEnvelope.decode(raw),
              let evType = StatusEventType(rawValue: env.opCode) else { return }

        if evType == .authChallenge {
            guard let challenge = try? JSONDecoder().decode(AuthChallengePayload.self, from: env.payload) else { return }
            if pendingSas != nil {
                pendingAuthChallenge = challenge
                return
            }
            Task { await self.respondToAuthChallenge(challenge) }
            return
        }

        guard let keys = sessionKeys, env.verifyHmac(hmacKey: keys.hmacKey, sessionContext: sessionContext) else { return }
        let plainPayload: Data
        if env.isPayloadEncrypted {
            guard let dec = try? env.decryptPayload(sessionEncryptionKey: keys.encryptionKey) else { return }
            plainPayload = dec.payload
        } else {
            plainPayload = env.payload
        }

        switch evType {
        case .svLiveStatusPush:
            do {
                onLiveStatusPush?(try JSONDecoder().decode(SovereignLiveStatusPayload.self, from: plainPayload))
            } catch {
                print("[SunboBLE] Failed to decode svLiveStatusPush: \(error)")
            }
        case .svLiveCaptionPush:
            do {
                onLiveCaptionPush?(try JSONDecoder().decode(SovereignLiveCaptionPayload.self, from: plainPayload))
            } catch {
                print("[SunboBLE] Failed to decode svLiveCaptionPush: \(error)")
            }
        case .svAskStreamEvent:
            do {
                onAskStreamEvent?(try JSONDecoder().decode(SovereignAskStreamEventPayload.self, from: plainPayload))
            } catch {
                print("[SunboBLE] Failed to decode svAskStreamEvent: \(error)")
            }
        case .svVaultRevisionPush:
            do {
                onVaultRevisionPush?(try JSONDecoder().decode(SovereignVaultRevisionPayload.self, from: plainPayload))
            } catch {
                print("[SunboBLE] Failed to decode svVaultRevisionPush: \(error)")
            }
        case .svModelsStatePush:
            do {
                onModelsStatePush?(try JSONDecoder().decode(SovereignModelsStatePayload.self, from: plainPayload))
            } catch {
                print("[SunboBLE] Failed to decode svModelsStatePush: \(error)")
            }
        default:
            break
        }
    }

    private func handleAckEnvelope(_ raw: Data) {
        guard let env = try? ProtocolEnvelope.decode(raw) else { return }
        if let keys = sessionKeys, env.isAuthenticatedFlagSet {
            guard env.verifyHmac(hmacKey: keys.hmacKey, sessionContext: sessionContext) else { return }
        }
        let plainPayload: Data
        if env.isPayloadEncrypted {
            guard let encKey = sessionKeys?.encryptionKey,
                  let dec = try? env.decryptPayload(sessionEncryptionKey: encKey) else { return }
            plainPayload = dec.payload
        } else {
            plainPayload = env.payload
        }
        let ack: AcknowledgementPayload
        do {
            ack = try JSONDecoder().decode(AcknowledgementPayload.self, from: plainPayload)
        } catch {
            print("[SunboBLE] Failed to decode AcknowledgementPayload: \(error)")
            return
        }
        pendingAckTimeouts.removeValue(forKey: ack.commandId)?.cancel()
        if let waiter = pendingAcks.removeValue(forKey: ack.commandId) {
            waiter.resume(returning: ack)
        }
    }

    private func stopScanLocked() {
        scanStopWorkItem?.cancel()
        scanStopWorkItem = nil
        stalePruneWorkItem?.cancel()
        stalePruneWorkItem = nil
        if isScanning {
            if rpaScanContinuation == nil {
                central.stopScan()
            }
            isScanning = false
            onScanningChanged?(false)
        }
    }

    private func scheduleStalePruneTickLocked() {
        stalePruneWorkItem?.cancel()
        guard isScanning else { return }
        let tick = DispatchWorkItem { [weak self] in
            guard let self, self.isScanning else { return }
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            let pruned = self.discoveryDeduplicator.pruneStale(nowMs: nowMs, maxAgeMs: 15_000)
            if !pruned.isEmpty {
                for uuid in pruned {
                    self.discoveredPeripherals.removeValue(forKey: uuid)
                }
                self.emitDiscoveredLocked(force: true)
            }
            self.scheduleStalePruneTickLocked()
        }
        stalePruneWorkItem = tick
        queue.asyncAfter(deadline: .now() + 3.0, execute: tick)
    }

    private func emitDiscoveredLocked(force: Bool) {
        let now = Date()
        if !force && now.timeIntervalSince(lastDiscoveryEmitTime) < 0.45 {
            return
        }
        lastDiscoveryEmitTime = now
        let mapped = discoveryDeduplicator.sortedResults().map { rec in
            DiscoveredSovereignVault(
                stableId: rec.stableId,
                peripheralUuid: rec.peripheralUuid,
                name: rec.name,
                rssi: rec.rssi,
                deviceTagHex: rec.deviceTagHex
            )
        }
        onDiscoveredChanged?(mapped)
    }

    private func resetSessionLocked() {
        connectTimeoutWorkItem?.cancel()
        connectTimeoutWorkItem = nil
        connectAttemptToken = nil
        authWatchdogWorkItem?.cancel()
        authWatchdogWorkItem = nil
        approvalWaitWorkItem?.cancel()
        approvalWaitWorkItem = nil
        sessionKeys = nil
        sessionContext = Data()
        pendingAuthChallenge = nil
        charCommand = nil
        charStatus = nil
        charAck = nil
        charSync = nil
        charDeviceInfo = nil
        statusReassembler.clear()
        ackReassembler.clear()
        for (_, item) in pendingAckTimeouts { item.cancel() }
        pendingAckTimeouts.removeAll()
        for (_, cont) in pendingAcks { cont.resume(returning: nil) }
        pendingAcks.removeAll()
        if let c = connectReadyContinuation {
            connectReadyContinuation = nil
            c.resume(returning: false)
        }
        writeTimeoutWorkItem?.cancel()
        writeTimeoutWorkItem = nil
        if let w = writeContinuation {
            writeContinuation = nil
            w.resume(returning: false)
        }
        readTimeoutWorkItem?.cancel()
        readTimeoutWorkItem = nil
        if let r = readContinuation {
            readContinuation = nil
            r.resume(returning: nil)
        }
        l2capTimeoutWorkItem?.cancel()
        l2capTimeoutWorkItem = nil
        if let active = activeL2capOpen {
            activeL2capOpen = nil
            active.continuation.resume(throwing: SovereignL2capClient.TransferError.streamUnavailable)
        }
        if !l2capOpenQueue.isEmpty {
            let queued = l2capOpenQueue
            l2capOpenQueue.removeAll()
            for req in queued {
                req.continuation.resume(throwing: SovereignL2capClient.TransferError.streamUnavailable)
            }
        }
    }

    private func setBleStateLocked(_ state: BleConnectionState) {
        if state == .ready {
            authWatchdogWorkItem?.cancel()
            authWatchdogWorkItem = nil
            foregroundReconnectBackoffSeconds = 2
        }
        guard currentBleState != state else { return }
        currentBleState = state
        onBleStateChanged?(state)
    }

    private func scheduleReconnectBackoff(delaySeconds: TimeInterval) {
        queue.async { [weak self] in
            guard let self, !self.manualDisconnect else { return }
            self.reconnectWorkItem?.cancel()
            let item = DispatchWorkItem { [weak self] in self?.connectToPairedVault() }
            self.reconnectWorkItem = item
            self.queue.asyncAfter(deadline: .now() + delaySeconds, execute: item)
        }
    }
}

private extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}

// MARK: - CBCentralManagerDelegate & CBPeripheralDelegate

extension SovereignBleCentralManager: CBCentralManagerDelegate, CBPeripheralDelegate {
    #if os(iOS)
    public func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        if let restored = dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral],
           let first = restored.first {
            // Re-assign delegate immediately per Apple State Restoration contract so pending connect()
            // completions and characteristic events route cleanly to this central manager after wake.
            activePeripheral = first
            first.delegate = self
            if first.state == .connected {
                restoredPeripheral = first
            } else if first.state == .connecting {
                isPendingPassiveConnect = true
            }
        }
    }
    #endif

    public func centralManagerDidUpdateState(_ central: CBCentralManager) {
        let paired = credentialsStore.getOrCreateIdentity().isPaired
        bleLog.info("centralManagerDidUpdateState state=\(central.state.rawValue, privacy: .public) isPaired=\(paired, privacy: .public)")
        onBluetoothStateChanged?(central.state)
        switch central.state {
        case .poweredOn:
            if !manualDisconnect && paired && currentBleState == .disconnected {
                connectToPairedVault()
            }
        case .poweredOff, .unauthorized, .unsupported:
            stopScanLocked()
            resetSessionLocked()
            setBleStateLocked(.disconnected)
        default:
            break
        }
    }

    public func centralManager(
        _ central: CBCentralManager,
        didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any],
        rssi RSSI: NSNumber
    ) {
        let mfgRaw = advertisementData[CBAdvertisementDataManufacturerDataKey] as? Data
        let parsed = BleProtocolConstants.parseCoreBluetoothManufacturerData(mfgRaw)

        // Strictly filter to Sovereign Vault hosts (role tag 0x02) — ignore Secondary Recorders!
        guard parsed?.role == .sovereignVault else { return }

        if let targetHex = rpaTargetTagHex, parsed?.deviceTagHex?.lowercased() == targetHex, let cont = rpaScanContinuation {
            rpaScanTimeoutWorkItem?.cancel()
            rpaScanTimeoutWorkItem = nil
            rpaScanContinuation = nil
            rpaTargetTagHex = nil
            if !isScanning { central.stopScan() }
            discoveredPeripherals[peripheral.identifier] = peripheral
            cont.resume(returning: peripheral.identifier)
            return
        }

        let name = (advertisementData[CBAdvertisementDataLocalNameKey] as? String)
            ?? peripheral.name
            ?? "Sunbo Sovereign Vault"
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let outcome = discoveryDeduplicator.upsert(
            peripheralUuid: peripheral.identifier,
            name: name,
            rssi: RSSI.intValue,
            deviceTagHex: parsed?.deviceTagHex,
            nowMs: nowMs
        )
        if let oldUuid = outcome.replacedPeripheralUuid, oldUuid != peripheral.identifier {
            discoveredPeripherals.removeValue(forKey: oldUuid)
        }
        discoveredPeripherals[peripheral.identifier] = peripheral
        emitDiscoveredLocked(force: outcome.changedStructure)
    }

    public func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard peripheral.identifier == activePeripheral?.identifier else { return }
        bleLog.info("didConnect peripheral=\(peripheral.identifier.uuidString, privacy: .public)")
        isPendingPassiveConnect = false
        foregroundReconnectBackoffSeconds = 2
        setBleStateLocked(.connected)
        peripheral.discoverServices([serviceUuid])
    }

    public func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        guard peripheral.identifier == activePeripheral?.identifier else { return }
        isPendingPassiveConnect = false
        resetSessionLocked()
        setBleStateLocked(.disconnected)
        if !manualDisconnect && credentialsStore.getOrCreateIdentity().isPaired {
            if isAppInForeground {
                scheduleReconnectBackoff(delaySeconds: 4)
            } else {
                armPendingPassiveConnectLocked()
            }
        }
    }

    public func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        guard peripheral.identifier == activePeripheral?.identifier else { return }
        bleLog.info("didDisconnect peripheral=\(peripheral.identifier.uuidString, privacy: .public) err=\(error?.localizedDescription ?? "none", privacy: .public)")
        isPendingPassiveConnect = false
        resetSessionLocked()
        setBleStateLocked(.disconnected)
        if !manualDisconnect && credentialsStore.getOrCreateIdentity().isPaired {
            if isAppInForeground {
                // Short foreground backoff handles transient drops or Android RPA rotation cleanly
                scheduleReconnectBackoff(delaySeconds: 2)
            } else {
                // Immediately arm Apple's zero-power non-expiring pending connect() in background!
                armPendingPassiveConnectLocked()
            }
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard error == nil, let service = peripheral.services?.first(where: { $0.uuid == serviceUuid }) else {
            connectReadyContinuation?.resume(returning: false)
            connectReadyContinuation = nil
            return
        }
        peripheral.discoverCharacteristics(
            [charCommandUuid, charStatusUuid, charConfigUuid, charAckUuid, charSyncUuid, charDeviceInfoUuid],
            for: service
        )
    }

    public func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard error == nil, let chars = service.characteristics else {
            connectReadyContinuation?.resume(returning: false)
            connectReadyContinuation = nil
            return
        }
        for ch in chars {
            switch ch.uuid {
            case charCommandUuid: charCommand = ch
            case charStatusUuid: charStatus = ch
            case charAckUuid: charAck = ch
            case charSyncUuid: charSync = ch
            case charDeviceInfoUuid: charDeviceInfo = ch
            default: break
            }
        }
        guard let st = charStatus, let ack = charAck, charCommand != nil else {
            connectReadyContinuation?.resume(returning: false)
            connectReadyContinuation = nil
            return
        }
        // Subscribe CHAR_SYNC first, then CHAR_ACK, then CHAR_STATUS (triggers Android's AUTH_CHALLENGE).
        // On warm restored/reused ACLs, CoreBluetooth suppresses setNotifyValue(true) if isNotifying is already true;
        // explicitly cycling false -> true guarantees an over-the-air CCCD write so Android issues a fresh AUTH_CHALLENGE.
        if let sync = charSync, !sync.isNotifying { peripheral.setNotifyValue(true, for: sync) }
        if !ack.isNotifying { peripheral.setNotifyValue(true, for: ack) }
        if st.isNotifying {
            peripheral.setNotifyValue(false, for: st)
            let targetUuid = peripheral.identifier
            queue.asyncAfter(deadline: .now() + 0.15) { [weak self] in
                guard let self,
                      let active = self.activePeripheral,
                      active.identifier == targetUuid,
                      let statusChar = self.charStatus else { return }
                active.setNotifyValue(true, for: statusChar)
            }
        } else {
            peripheral.setNotifyValue(true, for: st)
        }
        connectTimeoutWorkItem?.cancel()
        connectTimeoutWorkItem = nil
        connectAttemptToken = nil
        if let pending = connectReadyContinuation {
            connectReadyContinuation = nil
            pending.resume(returning: true)
        } else {
            // Reached via a background pending connect() or State Restoration wake — arm auth watchdog!
            startAuthWatchdog()
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        let ok = (error == nil)
        writeTimeoutWorkItem?.cancel()
        writeTimeoutWorkItem = nil
        if let cont = writeContinuation {
            writeContinuation = nil
            cont.resume(returning: ok)
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        let data = characteristic.value
        if characteristic.uuid == charDeviceInfoUuid, let cont = readContinuation {
            readTimeoutWorkItem?.cancel()
            readTimeoutWorkItem = nil
            readContinuation = nil
            cont.resume(returning: error == nil ? data : nil)
            return
        }
        guard error == nil, let frame = data else { return }
        switch characteristic.uuid {
        case charStatusUuid:
            if let assembled = statusReassembler.acceptFrame(frame) {
                handleStatusEnvelope(assembled)
            }
        case charAckUuid:
            if let assembled = ackReassembler.acceptFrame(frame) {
                handleAckEnvelope(assembled)
            }
        default:
            break
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didOpen channel: CBL2CAPChannel?, error: Error?) {
        l2capTimeoutWorkItem?.cancel()
        l2capTimeoutWorkItem = nil
        guard let pending = activeL2capOpen else { return }
        activeL2capOpen = nil
        if let error {
            pending.continuation.resume(throwing: error)
        } else if let channel {
            pending.continuation.resume(returning: L2capChannelBox(channel: channel))
        } else {
            pending.continuation.resume(throwing: SovereignL2capClient.TransferError.streamUnavailable)
        }
        pumpNextL2capOpenLocked()
    }
}
