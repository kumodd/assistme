@preconcurrency import CoreBluetooth
import CryptoKit
import Foundation
import SunboProtocol

public struct L2capChannelBox: @unchecked Sendable {
    public let channel: CBL2CAPChannel
    public init(channel: CBL2CAPChannel) { self.channel = channel }
}

public struct DiscoveredSovereignVault: Sendable, Equatable, Identifiable {
    public var id: UUID { peripheralUuid }
    public let peripheralUuid: UUID
    public let name: String
    public let rssi: Int
    public let deviceTagHex: String?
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
    private let credentialsStore: KeychainCredentialsStore
    private var central: CBCentralManager!

    private var discoveredPeripherals: [UUID: CBPeripheral] = [:]
    private var discoveredModels: [UUID: DiscoveredSovereignVault] = [:]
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
    private var restoredPeripheral: CBPeripheral?
    private var rpaTargetTagHex: String?
    private var rpaScanContinuation: CheckedContinuation<UUID?, Never>?

    // Async GATT operation continuations (serialized on `queue`)
    private var connectReadyContinuation: CheckedContinuation<Bool, Never>?
    private var writeContinuation: CheckedContinuation<Bool, Never>?
    private var readContinuation: CheckedContinuation<Data?, Never>?
    private var l2capContinuation: CheckedContinuation<L2capChannelBox, Error>?
    private var pendingAcks: [String: CheckedContinuation<AcknowledgementPayload?, Never>] = [:]
    private var commandInFlight = false
    private var commandWaiters: [CheckedContinuation<Void, Never>] = []

    // Callbacks delivered asynchronously to RemoteSovereignController
    public var onBluetoothStateChanged: (@Sendable (CBManagerState) -> Void)?
    public var onBleStateChanged: (@Sendable (BleConnectionState) -> Void)?
    public var onScanningChanged: (@Sendable (Bool) -> Void)?
    public var onDiscoveredChanged: (@Sendable ([DiscoveredSovereignVault]) -> Void)?
    public var onPendingSasChanged: (@Sendable (PendingSovereignSas?) -> Void)?
    public var onError: (@Sendable (String) -> Void)?
    public var onLiveStatusPush: (@Sendable (SovereignLiveStatusPayload) -> Void)?
    public var onLiveCaptionPush: (@Sendable (SovereignLiveCaptionPayload) -> Void)?
    public var onAskStreamEvent: (@Sendable (SovereignAskStreamEventPayload) -> Void)?
    public var onVaultRevisionPush: (@Sendable (SovereignVaultRevisionPayload) -> Void)?
    public var onSessionAuthenticated: (@Sendable (DeviceInfoPayload?) -> Void)?

    public private(set) var currentBleState: BleConnectionState = .disconnected

    public init(credentialsStore: KeychainCredentialsStore) {
        self.credentialsStore = credentialsStore
        super.init()
        self.central = CBCentralManager(
            delegate: self,
            queue: queue,
            options: [
                CBCentralManagerOptionRestoreIdentifierKey: Self.restoreIdentifier,
                CBCentralManagerOptionShowPowerAlertKey: true
            ]
        )
    }

    public func getSessionEncryptionKey() -> Data? {
        queue.sync { sessionKeys?.encryptionKey }
    }

    // MARK: - Discovery & Pairing

    public func startScan(timeoutSeconds: TimeInterval = 20) {
        queue.async { [weak self] in
            guard let self else { return }
            guard self.central.state == .poweredOn else {
                self.onError?("Turn on Bluetooth to discover your Sovereign Vault.")
                return
            }
            self.discoveredModels.removeAll()
            self.onDiscoveredChanged?([])
            self.isScanning = true
            self.onScanningChanged?(true)
            self.central.scanForPeripherals(
                withServices: [self.serviceUuid],
                options: [CBCentralManagerScanOptionAllowDuplicatesKey: false]
            )
            self.scanStopWorkItem?.cancel()
            let stopItem = DispatchWorkItem { [weak self] in self?.stopScanLocked() }
            self.scanStopWorkItem = stopItem
            self.queue.asyncAfter(deadline: .now() + timeoutSeconds, execute: stopItem)
        }
    }

    public func stopScan() {
        queue.async { [weak self] in self?.stopScanLocked() }
    }

    public func beginPairing(peripheralUuid: UUID) {
        Task { [weak self] in
            guard let self else { return }
            self.stopScan()
            let peripheral: CBPeripheral? = self.queue.sync {
                self.manualDisconnect = false
                self.pendingSas = nil
                self.onPendingSasChanged?(nil)
                return self.discoveredPeripherals[peripheralUuid]
                    ?? self.central.retrievePeripherals(withIdentifiers: [peripheralUuid]).first
            }
            guard let peripheral else {
                self.onError?("Selected Sovereign Vault is no longer available. Scan again.")
                return
            }

            let ready = await self.connectAndSetup(peripheral: peripheral)
            guard ready else {
                self.onError?("Could not connect to Sovereign Vault over Bluetooth.")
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
            }
        }
    }

    public func cancelPendingPairing() {
        queue.async { [weak self] in
            self?.pendingSas = nil
            self?.pairingPrivateKey = nil
            self?.onPendingSasChanged?(nil)
        }
        disconnect(userInitiated: true)
    }

    // MARK: - Connection & Passive Reconnect

    public func connectToPairedVault(forceReset: Bool = false) {
        Task { [weak self] in
            guard let self else { return }
            let bundle = self.credentialsStore.getOrCreateIdentity()
            guard bundle.isPaired, let serverId = bundle.pairedServerDeviceId else { return }

            let shouldStart: Bool = self.queue.sync {
                self.manualDisconnect = false
                self.reconnectWorkItem?.cancel()
                self.reconnectWorkItem = nil
                guard self.central.state == .poweredOn else { return false }
                if self.currentBleState == .ready || self.currentBleState == .synchronizing {
                    return false
                }
                if forceReset {
                    if let prev = self.activePeripheral {
                        self.central.cancelPeripheralConnection(prev)
                    }
                    self.resetSessionLocked()
                    self.setBleStateLocked(.disconnected)
                    self.reconnectInFlight = true
                    return true
                }
                if self.reconnectInFlight || self.currentBleState != .disconnected {
                    return false
                }
                self.reconnectInFlight = true
                return true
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
                    self.startAuthWatchdog()
                    return
                }
            }

            // 2. Fast-path direct connect using cached peripheral UUID (bounded timeout so Android RPA
            //    MAC rotations or fresh launches never freeze forever in `.connecting`!)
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

            // 3. RPA-proof fallback: scan by 8-byte SHA-256(serverDeviceId) deviceTag in 0x7D2E beacon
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

            // 4. Vault temporarily out of Bluetooth range — leave UI cleanly disconnected and schedule retry
            self.queue.sync {
                if self.currentBleState == .connecting {
                    self.setBleStateLocked(.disconnected)
                }
            }
            self.scheduleReconnectBackoff(delaySeconds: 5)
        }
    }

    public func disconnect(userInitiated: Bool) {
        queue.async { [weak self] in
            guard let self else { return }
            self.manualDisconnect = userInitiated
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
        let seq: Int64 = queue.sync {
            let s = self.sequenceNumber
            self.sequenceNumber += 1
            return s
        }
        let payloadBytes = Data(payloadJson.utf8)

        for attempt in 0..<max(1, retries) {
            let ack = await sendEnvelopeAndAwaitAck(
                commandType: type,
                payloadBytes: payloadBytes,
                authenticated: true,
                encryptPayload: true,
                explicitCommandId: cmdId,
                explicitSequence: seq,
                timeoutSeconds: timeoutSeconds
            )
            if let ack { return ack }
            if attempt == 0 && retries > 1 && queue.sync(execute: { currentBleState == .ready }) {
                try? await Task.sleep(for: .milliseconds(250))
            }
        }
        return nil
    }

    public func watchdogPing() async -> Bool {
        guard queue.sync(execute: { currentBleState == .ready }) else { return false }
        let pingBytes = (try? JSONEncoder().encode(PingPayload(clientTimeMs: Int64(Date().timeIntervalSince1970 * 1000)))) ?? Data("{}".utf8)
        let seq: Int64 = queue.sync {
            let s = self.sequenceNumber
            self.sequenceNumber += 1
            return s
        }
        let ack = await sendEnvelopeAndAwaitAck(
            commandType: .ping,
            payloadBytes: pingBytes,
            authenticated: true,
            encryptPayload: false,
            explicitSequence: seq,
            timeoutSeconds: 5
        )
        return ack?.success == true
    }

    public func openL2capChannel(psm: Int, timeoutSeconds: TimeInterval = 15) async throws -> L2capChannelBox {
        try await withCheckedThrowingContinuation { continuation in
            queue.async { [weak self] in
                guard let self, let peripheral = self.activePeripheral else {
                    continuation.resume(throwing: SovereignL2capClient.TransferError.streamUnavailable)
                    return
                }
                self.l2capContinuation = continuation
                peripheral.openL2CAPChannel(CBL2CAPPSM(psm))
                self.queue.asyncAfter(deadline: .now() + timeoutSeconds) { [weak self] in
                    guard let self, let pending = self.l2capContinuation else { return }
                    self.l2capContinuation = nil
                    pending.resume(throwing: SovereignL2capClient.TransferError.readTimedOut)
                }
            }
        }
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
                self.rpaTargetTagHex = expectedTagHex
                self.rpaScanContinuation = continuation
                self.central.scanForPeripherals(withServices: [self.serviceUuid], options: nil)
                self.queue.asyncAfter(deadline: .now() + timeoutSeconds) { [weak self] in
                    guard let self, let cont = self.rpaScanContinuation else { return }
                    self.rpaScanContinuation = nil
                    self.rpaTargetTagHex = nil
                    if !self.isScanning {
                        self.central.stopScan()
                    }
                    cont.resume(returning: nil)
                }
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
                self.readContinuation = continuation
                p.readValue(for: ch)
                self.queue.asyncAfter(deadline: .now() + 3) { [weak self] in
                    if let c = self?.readContinuation {
                        self?.readContinuation = nil
                        c.resume(returning: nil)
                    }
                }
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
        explicitSequence: Int64 = 0,
        timeoutSeconds: TimeInterval = 10
    ) async -> AcknowledgementPayload? {
        await acquireCommandLock()
        defer { releaseCommandLock() }

        let prep: (CBPeripheral, CBCharacteristic, [Data])? = queue.sync {
            guard let p = self.activePeripheral, let ch = self.charCommand else { return nil }
            let flags: UInt8 = authenticated
                ? (ProtocolEnvelope.flagRequiresAck | ProtocolEnvelope.flagAuthenticated)
                : ProtocolEnvelope.flagRequiresAck
            let base = ProtocolEnvelope(
                flags: flags,
                msgType: .command,
                opCode: commandType.opCode,
                commandId: explicitCommandId,
                sequenceNumber: explicitSequence,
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
                let maxWrite = min(p.maximumWriteValueLength(for: .withResponse), BleChunkFraming.maxGattValueBytes)
                let id = self.msgIdCounter
                self.msgIdCounter &+= 1
                if self.msgIdCounter == 0 { self.msgIdCounter = 1 }
                let frames = BleChunkFraming.split(messageBytes: encoded, maxWriteBytes: maxWrite, msgId: id)
                return (p, ch, frames)
            } catch {
                return nil
            }
        }

        guard let (peripheral, cmdChar, frames) = prep else { return nil }

        // Register ACK waiter before writing frames so instant ACKs can never race!
        let ackTask = Task<AcknowledgementPayload?, Never> {
            await withCheckedContinuation { cont in
                self.queue.async {
                    self.pendingAcks[explicitCommandId] = cont
                    self.queue.asyncAfter(deadline: .now() + timeoutSeconds) { [weak self] in
                        if let timedOut = self?.pendingAcks.removeValue(forKey: explicitCommandId) {
                            timedOut.resume(returning: nil)
                        }
                    }
                }
            }
        }

        for frame in frames {
            let ok = await writeFrame(peripheral: peripheral, characteristic: cmdChar, data: frame)
            if !ok {
                queue.async {
                    if let c = self.pendingAcks.removeValue(forKey: explicitCommandId) {
                        c.resume(returning: nil)
                    }
                }
                return await ackTask.value
            }
        }

        return await ackTask.value
    }

    private func writeFrame(peripheral: CBPeripheral, characteristic: CBCharacteristic, data: Data) async -> Bool {
        await withCheckedContinuation { cont in
            queue.async { [weak self] in
                guard let self else { cont.resume(returning: false); return }
                self.writeContinuation = cont
                peripheral.writeValue(data, for: characteristic, type: .withResponse)
                self.queue.asyncAfter(deadline: .now() + 4) { [weak self] in
                    if let c = self?.writeContinuation {
                        self?.writeContinuation = nil
                        c.resume(returning: false)
                    }
                }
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
            if let status = try? JSONDecoder().decode(SovereignLiveStatusPayload.self, from: plainPayload) {
                onLiveStatusPush?(status)
            }
        case .svLiveCaptionPush:
            if let caption = try? JSONDecoder().decode(SovereignLiveCaptionPayload.self, from: plainPayload) {
                onLiveCaptionPush?(caption)
            }
        case .svAskStreamEvent:
            if let askEv = try? JSONDecoder().decode(SovereignAskStreamEventPayload.self, from: plainPayload) {
                onAskStreamEvent?(askEv)
            }
        case .svVaultRevisionPush:
            if let rev = try? JSONDecoder().decode(SovereignVaultRevisionPayload.self, from: plainPayload) {
                onVaultRevisionPush?(rev)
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
        guard let ack = try? JSONDecoder().decode(AcknowledgementPayload.self, from: plainPayload) else { return }
        if let waiter = pendingAcks.removeValue(forKey: ack.commandId) {
            waiter.resume(returning: ack)
        }
    }

    private func stopScanLocked() {
        scanStopWorkItem?.cancel()
        scanStopWorkItem = nil
        if isScanning {
            central.stopScan()
            isScanning = false
            onScanningChanged?(false)
        }
    }

    private func resetSessionLocked() {
        connectTimeoutWorkItem?.cancel()
        connectTimeoutWorkItem = nil
        connectAttemptToken = nil
        authWatchdogWorkItem?.cancel()
        authWatchdogWorkItem = nil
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
        for (_, cont) in pendingAcks { cont.resume(returning: nil) }
        pendingAcks.removeAll()
        if let c = connectReadyContinuation {
            connectReadyContinuation = nil
            c.resume(returning: false)
        }
        if let w = writeContinuation {
            writeContinuation = nil
            w.resume(returning: false)
        }
        if let r = readContinuation {
            readContinuation = nil
            r.resume(returning: nil)
        }
        if let l = l2capContinuation {
            l2capContinuation = nil
            l.resume(throwing: SovereignL2capClient.TransferError.streamUnavailable)
        }
    }

    private func setBleStateLocked(_ state: BleConnectionState) {
        if state == .ready {
            authWatchdogWorkItem?.cancel()
            authWatchdogWorkItem = nil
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

// MARK: - CBCentralManagerDelegate & CBPeripheralDelegate

extension SovereignBleCentralManager: CBCentralManagerDelegate, CBPeripheralDelegate {
    public func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        if let restored = dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral],
           let first = restored.first {
            // Defer service discovery & fresh auth handshake until centralManagerDidUpdateState(.poweredOn)
            restoredPeripheral = first
            first.delegate = self
        }
    }

    public func centralManagerDidUpdateState(_ central: CBCentralManager) {
        onBluetoothStateChanged?(central.state)
        switch central.state {
        case .poweredOn:
            if !manualDisconnect && credentialsStore.getOrCreateIdentity().isPaired && currentBleState == .disconnected {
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

        if let targetHex = rpaTargetTagHex, parsed?.deviceTagHex == targetHex, let cont = rpaScanContinuation {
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
        discoveredPeripherals[peripheral.identifier] = peripheral
        discoveredModels[peripheral.identifier] = DiscoveredSovereignVault(
            peripheralUuid: peripheral.identifier,
            name: name,
            rssi: RSSI.intValue,
            deviceTagHex: parsed?.deviceTagHex
        )
        let sorted = discoveredModels.values.sorted { $0.rssi > $1.rssi }
        onDiscoveredChanged?(sorted)
    }

    public func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard peripheral.identifier == activePeripheral?.identifier else { return }
        setBleStateLocked(.connected)
        peripheral.discoverServices([serviceUuid])
    }

    public func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        guard peripheral.identifier == activePeripheral?.identifier else { return }
        resetSessionLocked()
        setBleStateLocked(.disconnected)
        if !manualDisconnect {
            scheduleReconnectBackoff(delaySeconds: 4)
        }
    }

    public func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        guard peripheral.identifier == activePeripheral?.identifier else { return }
        resetSessionLocked()
        setBleStateLocked(.disconnected)
        if !manualDisconnect && credentialsStore.getOrCreateIdentity().isPaired {
            // Re-issue passive connect so iOS bluetoothd reconnects automatically in background!
            scheduleReconnectBackoff(delaySeconds: 2)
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
        connectReadyContinuation?.resume(returning: true)
        connectReadyContinuation = nil
    }

    public func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        let ok = (error == nil)
        if let cont = writeContinuation {
            writeContinuation = nil
            cont.resume(returning: ok)
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        let data = characteristic.value
        if characteristic.uuid == charDeviceInfoUuid, let cont = readContinuation {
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
        guard let cont = l2capContinuation else { return }
        l2capContinuation = nil
        if let error {
            cont.resume(throwing: error)
        } else if let channel {
            cont.resume(returning: L2capChannelBox(channel: channel))
        } else {
            cont.resume(throwing: SovereignL2capClient.TransferError.streamUnavailable)
        }
    }
}
