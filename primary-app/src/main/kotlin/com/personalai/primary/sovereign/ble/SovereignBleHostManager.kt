package com.personalai.primary.sovereign.ble

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.ParcelUuid
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.personalai.primary.MainActivity
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.ai.models.ModelCategory
import com.personalai.primary.ai.models.ModelDownloadManager
import com.personalai.primary.ai.runtime.DeviceTierManager
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.audio.AudioRetentionManager
import com.personalai.primary.audio.AudioRetentionPolicy
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.SessionBookmarkDao
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.speaker.MeetingIntelligenceCoordinator
import com.personalai.primary.data.prefs.DeviceTierOverride
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.executive.DailyExecutiveBriefingEngine
import com.personalai.primary.memory.LlmProviderType
import com.personalai.primary.memory.MemoryCoordinator
import com.personalai.primary.memory.SecondMindInsightsEngine
import com.personalai.primary.security.PrimaryCredentialsStore
import com.personalai.primary.sovereign.AndroidRecordingSessionManager
import com.personalai.primary.sovereign.SovereignCaptureEvent
import com.personalai.primary.sovereign.SovereignCaptureState
import com.personalai.primary.sovereign.SovereignPipelineCoordinator
import com.personalai.primary.sovereign.SovereignRoomCommandDedupeStore
import com.personalai.primary.sovereign.SovereignSettingsRepository
import com.personalai.primary.sovereign.SovereignStateMachine
import com.personalai.primary.sovereign.SovereignVaultService
import com.personalai.primary.sovereign.SovereignVaultSyncExporter
import com.personalai.primary.sovereign.StartSessionOutcome
import com.personalai.primary.sovereign.UnifiedAudioIngestionCoordinator
import com.personalai.protocol.AcknowledgementPayload
import com.personalai.protocol.AuthChallengePayload
import com.personalai.protocol.AuthVerifyPayload
import com.personalai.protocol.AudioSourcePreset
import com.personalai.protocol.BleChunkFraming
import com.personalai.protocol.BleConnectionState
import com.personalai.protocol.BleMessageType
import com.personalai.protocol.BleProtocolConstants
import com.personalai.protocol.CaptureModePolicy
import com.personalai.protocol.CommandReplayGuard
import com.personalai.protocol.CommandType
import com.personalai.protocol.CommandValidationResult
import com.personalai.protocol.CommitIphoneSegmentRequestPayload
import com.personalai.protocol.DeviceInfoPayload
import com.personalai.protocol.FetchSegmentChunkRequestPayload
import com.personalai.protocol.FetchSegmentChunkResponsePayload
import com.personalai.protocol.MessageIdGenerator
import com.personalai.protocol.PacketReassembler
import com.personalai.protocol.PairingExchangeRequestPayload
import com.personalai.protocol.PairingExchangeResponsePayload
import com.personalai.protocol.PeerRoleType
import com.personalai.protocol.PingPayload
import com.personalai.protocol.PingResponsePayload
import com.personalai.protocol.ProtocolCrypto
import com.personalai.protocol.ProtocolEnvelope
import com.personalai.protocol.ProtocolErrorCode
import com.personalai.protocol.PushAudioChunkGattRequestPayload
import com.personalai.protocol.RecorderState
import com.personalai.protocol.RegisterIphoneAudioSessionRequestPayload
import com.personalai.protocol.RemoteModelItemDto
import com.personalai.protocol.SessionKeys
import com.personalai.protocol.SovereignAskCancelPayload
import com.personalai.protocol.SovereignAskRequestPayload
import com.personalai.protocol.SovereignAskStreamEventPayload
import com.personalai.protocol.SovereignCaptureAction
import com.personalai.protocol.SovereignCaptureControlPayload
import com.personalai.protocol.SovereignCitedSourceDto
import com.personalai.protocol.SovereignConfigUpdatePayload
import com.personalai.protocol.SovereignFetchAudioRequestPayload
import com.personalai.protocol.SovereignFetchAudioResponsePayload
import com.personalai.protocol.SovereignL2capFraming
import com.personalai.protocol.SovereignLiveCaptionPayload
import com.personalai.protocol.SovereignLiveStatusPayload
import com.personalai.protocol.SovereignModelAction
import com.personalai.protocol.SovereignModelActionRequestPayload
import com.personalai.protocol.SovereignModelsStatePayload
import com.personalai.protocol.SovereignMutationAckData
import com.personalai.protocol.SovereignPipelineAction
import com.personalai.protocol.SovereignPipelineTriggerPayload
import com.personalai.protocol.SovereignReportRequestPayload
import com.personalai.protocol.SovereignReportResponsePayload
import com.personalai.protocol.SovereignReportType
import com.personalai.protocol.SovereignSwitchCaptureModePayload
import com.personalai.protocol.SovereignSyncDeltaRequestPayload
import com.personalai.protocol.SovereignSyncDeltaResponsePayload
import com.personalai.protocol.SovereignVaultMutationPayload
import com.personalai.protocol.StatusEventType
import com.personalai.protocol.SyncTransportMode
import com.personalai.protocol.UnifiedRecordingMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class SovereignBleHostRuntimeState(
    val isHosting: Boolean = false,
    val isAdvertising: Boolean = false,
    val bleState: BleConnectionState = BleConnectionState.DISCONNECTED,
    val connectedDeviceAddress: String? = null,
    val negotiatedMtu: Int = BleChunkFraming.MIN_ATT_MTU,
    val lastHostError: String? = null
)

/**
 * Sovereign Vault BLE GATT Server & Encrypted Command Dispatcher.
 *
 * Allows a paired Primary phone to remotely control Sovereign Vault's Live capture, stream
 * Priority-1 Ask Sunbo responses from the in-process LiteRT-LM engine, and sync/mutate the 2nd Mind vault — while
 * keeping 100% of audio processing & AI inference strictly on this Sovereign Vault device.
 */
@OptIn(FlowPreview::class)
/**
 * Pure JVM BLE advertising policy: balanced/medium power in idle, low-latency/high power
 * only during an active administrator-authorized pairing window.
 */
object BleAdvertisingPolicy {
    data class Params(val advertiseMode: Int, val txPowerLevel: Int)

    fun resolve(pairingWindowOpen: Boolean): Params = if (pairingWindowOpen) {
        Params(
            advertiseMode = AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY,
            txPowerLevel = AdvertiseSettings.ADVERTISE_TX_POWER_HIGH
        )
    } else {
        Params(
            advertiseMode = AdvertiseSettings.ADVERTISE_MODE_BALANCED,
            txPowerLevel = AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM
        )
    }
}

@Singleton
class SovereignBleHostManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val stateMachine: SovereignStateMachine,
    private val pipelineCoordinator: SovereignPipelineCoordinator,
    private val sovereignSettingsRepo: SovereignSettingsRepository,
    private val primarySettingsRepo: PrimarySettingsRepository,
    private val syncedContentDao: SyncedContentDao,
    private val memoryDao: MemoryDao,
    private val memoryCoordinator: MemoryCoordinator,
    private val audioRetentionManager: AudioRetentionManager,
    private val deviceTierManager: DeviceTierManager,
    private val localModelRegistry: LocalModelRegistry,
    private val modelDownloadManager: ModelDownloadManager,
    private val asrEngine: AsrEngine,
    private val llmEngine: LlmEngine,
    private val embeddingEngine: EmbeddingEngine,
    private val primaryCredentialsStore: PrimaryCredentialsStore,
    private val syncExporter: SovereignVaultSyncExporter,
    private val credentialsStore: SovereignBleCredentialsStore,
    private val dedupeStore: SovereignRoomCommandDedupeStore,
    private val l2capServer: SovereignL2capServer,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val executiveGraphDao: ExecutiveGraphDao,
    private val sessionManager: AndroidRecordingSessionManager,
    private val ingestionCoordinator: UnifiedAudioIngestionCoordinator,
    private val sessionBookmarkDao: SessionBookmarkDao,
    private val meetingIntelligence: dagger.Lazy<MeetingIntelligenceCoordinator>
) {
    private class ClientBleSession(
        val device: BluetoothDevice,
        val replayGuard: CommandReplayGuard,
        @Volatile var negotiatedMtu: Int = BleChunkFraming.MIN_ATT_MTU,
        val cccdSubscriptions: MutableSet<UUID> = ConcurrentHashMap.newKeySet(),
        val reassembler: PacketReassembler = PacketReassembler(),
        @Volatile var challengeNonce: ByteArray? = null,
        @Volatile var lastAuthChallengeElapsedMs: Long = 0L,
        @Volatile var sessionKeys: SessionKeys? = null,
        @Volatile var sessionContext: ByteArray = ByteArray(0),
        @Volatile var clientDeviceId: String? = null,
        @Volatile var clientName: String? = null,
        @Volatile var hasAclHold: Boolean = false
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val secureRandom = SecureRandom()
    private val msgIdGenerator = MessageIdGenerator()
    private val notifyMutex = Mutex()
    private val commandValidationMutex = Mutex()
    private val advertiseMutex = Mutex()
    private val preparedWriteBuffers = ConcurrentHashMap<String, java.io.ByteArrayOutputStream>()
    private val hostStartElapsedMs = SystemClock.elapsedRealtime()

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager.adapter

    private val _hostState = MutableStateFlow(SovereignBleHostRuntimeState())
    val hostState: StateFlow<SovereignBleHostRuntimeState> = _hostState.asStateFlow()

    val pairingState: StateFlow<SovereignBlePairingUiState> = credentialsStore.uiState

    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var receiverRegistered = false

    private val sessions = ConcurrentHashMap<String, ClientBleSession>()

    private fun getOrCreateSession(device: BluetoothDevice): ClientBleSession {
        return sessions.getOrPut(device.address) {
            ClientBleSession(
                device = device,
                replayGuard = CommandReplayGuard(dedupeStore)
            )
        }
    }

    private fun authenticatedStatusSessions(): List<ClientBleSession> =
        sessions.values.filter {
            it.sessionKeys != null && it.cccdSubscriptions.contains(BleProtocolConstants.CHAR_STATUS_UUID)
        }

    private fun refreshHostConnectionSummary() {
        val all = sessions.values.toList()
        val authed = all.filter { it.sessionKeys != null }
        val state = when {
            authed.isNotEmpty() -> BleConnectionState.READY
            all.any { it.challengeNonce != null } -> BleConnectionState.AUTHENTICATING
            all.isNotEmpty() -> BleConnectionState.CONNECTING
            else -> BleConnectionState.DISCONNECTED
        }
        val label = when {
            authed.isNotEmpty() -> authed.joinToString(", ") { it.clientName ?: it.device.address }
            else -> all.firstOrNull()?.device?.address
        }
        val maxMtu = all.maxOfOrNull { it.negotiatedMtu } ?: BleChunkFraming.MIN_ATT_MTU
        _hostState.value = _hostState.value.copy(
            bleState = state,
            connectedDeviceAddress = label,
            negotiatedMtu = maxMtu
        )
    }

    private lateinit var charCommand: BluetoothGattCharacteristic
    private lateinit var charStatus: BluetoothGattCharacteristic
    private lateinit var charConfig: BluetoothGattCharacteristic
    private lateinit var charAck: BluetoothGattCharacteristic
    private lateinit var charSync: BluetoothGattCharacteristic
    private lateinit var charDeviceInfo: BluetoothGattCharacteristic

    private data class OutgoingNotify(
        val device: BluetoothDevice,
        val characteristic: BluetoothGattCharacteristic,
        val frame: ByteArray
    )

    private var priorityNotifyChannel = Channel<OutgoingNotify>(capacity = Channel.UNLIMITED)
    private var notifyChannel = Channel<OutgoingNotify>(capacity = Channel.UNLIMITED)
    private var notifyWorkerJob: Job? = null
    @Volatile
    private var notifySentDeferred: CompletableDeferred<Int>? = null
    private var statusPushJob: Job? = null
    private var captionPushJob: Job? = null
    private var revisionPushJob: Job? = null
    private var modelsPushJob: Job? = null
    private var advertiseRestartJob: Job? = null
    private val activeAskJobs = ConcurrentHashMap<String, Job>()

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                when (state) {
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                        resetConnectionSession()
                        _hostState.value = _hostState.value.copy(
                            isAdvertising = false,
                            bleState = BleConnectionState.DISCONNECTED,
                            lastHostError = "Bluetooth turned off — waiting for radio"
                        )
                    }
                    BluetoothAdapter.STATE_ON -> {
                        if (_hostState.value.isHosting) {
                            scope.launch {
                                stopHostingInternal(keepHostingFlag = true)
                                startHosting()
                            }
                        }
                    }
                }
            }
        }
    }

    fun isBluetoothAvailable(): Boolean = bluetoothAdapter != null

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    fun reportHostError(message: String) {
        _hostState.value = _hostState.value.copy(
            isHosting = false,
            isAdvertising = false,
            bleState = BleConnectionState.DISCONNECTED,
            lastHostError = message
        )
    }

    fun hasBleHostPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun startHosting(): Result<Unit> {
        if (_hostState.value.isHosting && gattServer != null) return Result.success(Unit)
        val adapter = bluetoothAdapter ?: run {
            val msg = "Bluetooth hardware unavailable"
            _hostState.value = _hostState.value.copy(isHosting = false, isAdvertising = false, lastHostError = msg)
            return Result.failure(IllegalStateException(msg))
        }
        if (!adapter.isEnabled) {
            val msg = "Bluetooth is turned off"
            _hostState.value = _hostState.value.copy(isHosting = false, isAdvertising = false, lastHostError = msg)
            return Result.failure(IllegalStateException(msg))
        }
        if (!hasBleHostPermissions()) {
            val msg = "Grant Bluetooth Connect & Advertise permissions first"
            _hostState.value = _hostState.value.copy(isHosting = false, isAdvertising = false, lastHostError = msg)
            return Result.failure(SecurityException(msg))
        }

        credentialsStore.getOrCreateIdentity()
        registerBtReceiver()
        startNotifyWorker()

        val server = bluetoothManager.openGattServer(context, gattCallback) ?: run {
            val msg = "Unable to open BluetoothGattServer"
            _hostState.value = _hostState.value.copy(isHosting = false, isAdvertising = false, lastHostError = msg)
            return Result.failure(IllegalStateException(msg))
        }
        gattServer = server

        if (!server.addService(buildGattService())) {
            runCatching { server.close() }
            gattServer = null
            val msg = "Failed adding Sovereign BLE GATT service"
            _hostState.value = _hostState.value.copy(isHosting = false, isAdvertising = false, lastHostError = msg)
            return Result.failure(IllegalStateException(msg))
        }

        _hostState.value = _hostState.value.copy(
            isHosting = true,
            bleState = if (sessions.isNotEmpty()) _hostState.value.bleState else BleConnectionState.DISCONNECTED,
            lastHostError = null
        )
        scheduleAdvertisingRestart(adapter, delayMs = 0L)
        startLiveObservers()
        return Result.success(Unit)
    }

    @SuppressLint("MissingPermission")
    fun stopHosting(preserveError: Boolean = false) {
        stopHostingInternal(keepHostingFlag = false, preserveError = preserveError)
    }

    @SuppressLint("MissingPermission")
    private fun stopHostingInternal(keepHostingFlag: Boolean, preserveError: Boolean = false) {
        advertiseRestartJob?.cancel()
        advertiseRestartJob = null
        statusPushJob?.cancel()
        statusPushJob = null
        captionPushJob?.cancel()
        captionPushJob = null
        revisionPushJob?.cancel()
        revisionPushJob = null
        modelsPushJob?.cancel()
        modelsPushJob = null
        activeAskJobs.values.forEach { it.cancel() }
        activeAskJobs.clear()
        notifyWorkerJob?.cancel()
        notifyWorkerJob = null

        advertiseCallback?.let { cb -> runCatching { advertiser?.stopAdvertising(cb) } }
        advertiseCallback = null
        advertiser = null

        runCatching { gattServer?.clearServices() }
        runCatching { gattServer?.close() }
        gattServer = null

        resetConnectionSession()
        if (!keepHostingFlag) {
            unregisterBtReceiver()
        }

        val keptError = if (preserveError) _hostState.value.lastHostError else null
        _hostState.value = SovereignBleHostRuntimeState(
            isHosting = keepHostingFlag,
            isAdvertising = false,
            bleState = BleConnectionState.DISCONNECTED,
            lastHostError = keptError
        )
    }

    fun setPairingWindowOpen(open: Boolean) {
        credentialsStore.setPairingWindowOpen(open)
        if (open && _hostState.value.isHosting && !_hostState.value.isAdvertising) {
            bluetoothAdapter?.takeIf { it.isEnabled }?.let { adapter ->
                Log.i(TAG, "Restarting BLE advertising for pairing window (multi-companion enabled)")
                scheduleAdvertisingRestart(adapter, delayMs = 150L)
            }
        }
    }

    fun approvePendingPairing() {
        val pendingAddr = credentialsStore.uiState.value.pendingPairing?.clientAddress
        val targetSession = pendingAddr?.let { sessions[it] }
            ?: sessions.values.firstOrNull { it.sessionKeys == null }
            ?: sessions.values.firstOrNull()
        val approved = credentialsStore.approvePendingPairing(targetSession?.device?.address ?: pendingAddr) ?: return
        Log.i(TAG, "Approved Sovereign Vault pairing with companion=${approved.pairedClientName} (${approved.pairedClientDeviceId})")
        scope.launch {
            sovereignSettingsRepo.setRemoteBleHostEnabled(true)
            val session = targetSession ?: return@launch
            if (!session.cccdSubscriptions.contains(BleProtocolConstants.CHAR_STATUS_UUID)) {
                Log.w(TAG, "CHAR_STATUS CCCD not recorded yet on approve; sending auth challenge proactively")
            }
            sendAuthChallenge(session.device)
        }
    }

    fun rejectPendingPairing() {
        credentialsStore.rejectPendingPairing()
    }

    fun unpairClient() {
        credentialsStore.unpair()
        resetConnectionSession()
    }

    private fun buildGattService(): BluetoothGattService {
        val service = BluetoothGattService(
            BleProtocolConstants.SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        charCommand = BluetoothGattCharacteristic(
            BleProtocolConstants.CHAR_COMMAND_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        charStatus = BluetoothGattCharacteristic(
            BleProtocolConstants.CHAR_STATUS_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    BleProtocolConstants.CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
        }
        charConfig = BluetoothGattCharacteristic(
            BleProtocolConstants.CHAR_CONFIG_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        charAck = BluetoothGattCharacteristic(
            BleProtocolConstants.CHAR_ACKNOWLEDGEMENT_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    BleProtocolConstants.CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
        }
        charSync = BluetoothGattCharacteristic(
            BleProtocolConstants.CHAR_SYNC_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    BleProtocolConstants.CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
        }
        charDeviceInfo = BluetoothGattCharacteristic(
            BleProtocolConstants.CHAR_DEVICE_INFO_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        )

        service.addCharacteristic(charCommand)
        service.addCharacteristic(charStatus)
        service.addCharacteristic(charConfig)
        service.addCharacteristic(charAck)
        service.addCharacteristic(charSync)
        service.addCharacteristic(charDeviceInfo)
        return service
    }

    private fun scheduleAdvertisingRestart(adapter: BluetoothAdapter, delayMs: Long = 220L) {
        advertiseRestartJob?.cancel()
        advertiseRestartJob = scope.launch {
            if (delayMs > 0L) kotlinx.coroutines.delay(delayMs)
            restartAdvertisingSerialized(adapter)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun restartAdvertisingSerialized(adapter: BluetoothAdapter) = advertiseMutex.withLock {
        if (!_hostState.value.isHosting || !adapter.isEnabled) return@withLock
        if (sessions.size >= MAX_CONCURRENT_COMPANIONS) return@withLock
        val leAdv = adapter.bluetoothLeAdvertiser ?: run {
            _hostState.value = _hostState.value.copy(isAdvertising = false, lastHostError = "BLE advertising unsupported")
            return@withLock
        }
        val prevCb = advertiseCallback
        if (prevCb != null) {
            runCatching { leAdv.stopAdvertising(prevCb) }
            advertiseCallback = null
            // Give Android's Bluetooth stack a brief window to release the legacy advertising slot.
            kotlinx.coroutines.delay(120L)
        }
        if (!_hostState.value.isHosting || !adapter.isEnabled) return@withLock
        if (sessions.size >= MAX_CONCURRENT_COMPANIONS) return@withLock
        startAdvertising(adapter)
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertising(adapter: BluetoothAdapter) {
        val leAdv = adapter.bluetoothLeAdvertiser
        if (leAdv == null) {
            _hostState.value = _hostState.value.copy(isAdvertising = false, lastHostError = "BLE advertising unsupported")
            return
        }
        advertiseCallback?.let { prev -> runCatching { leAdv.stopAdvertising(prev) } }
        advertiseCallback = null
        advertiser = leAdv

        val identity = credentialsStore.getOrCreateIdentity()
        val tag8 = ProtocolCrypto.deviceTag8Bytes(identity.serverDeviceId)
        val beaconBytes = BleProtocolConstants.encodeManufacturerBeacon(PeerRoleType.SOVEREIGN_VAULT, tag8)

        val advPolicy = BleAdvertisingPolicy.resolve(credentialsStore.uiState.value.pairingWindowOpen)
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(advPolicy.advertiseMode)
            .setConnectable(true)
            .setTimeout(0)
            .setTxPowerLevel(advPolicy.txPowerLevel)
            .build()

        val advData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(BleProtocolConstants.SERVICE_UUID))
            .build()

        val adapterNameBytes = adapter.name?.toByteArray(Charsets.UTF_8)?.size ?: Int.MAX_VALUE
        val includeNameInScanResp = adapterNameBytes in 1..BleProtocolConstants.MAX_SAFE_SOVEREIGN_ADV_NAME_UTF8_BYTES

        fun buildScanResponse(includeName: Boolean): AdvertiseData = AdvertiseData.Builder()
            .setIncludeDeviceName(includeName)
            .addManufacturerData(BleProtocolConstants.BLE_MANUFACTURER_ID, beaconBytes)
            .build()

        var retriedWithoutName = false
        val callback = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                _hostState.value = _hostState.value.copy(isAdvertising = true, lastHostError = null)
            }

            override fun onStartFailure(errorCode: Int) {
                if (errorCode == ADVERTISE_FAILED_DATA_TOO_LARGE && includeNameInScanResp && !retriedWithoutName) {
                    retriedWithoutName = true
                    leAdv.startAdvertising(settings, advData, buildScanResponse(false), this)
                    return
                }
                _hostState.value = _hostState.value.copy(
                    isAdvertising = false,
                    lastHostError = "BLE advertise failed (errorCode=$errorCode)"
                )
            }
        }
        advertiseCallback = callback
        leAdv.startAdvertising(settings, advData, buildScanResponse(includeNameInScanResp), callback)
    }

    private fun startNotifyWorker() {
        notifyWorkerJob?.cancel()
        priorityNotifyChannel = Channel(capacity = Channel.UNLIMITED)
        notifyChannel = Channel(capacity = Channel.UNLIMITED)
        notifyWorkerJob = scope.launch {
            while (true) {
                val next = priorityNotifyChannel.tryReceive().getOrNull()
                    ?: notifyChannel.tryReceive().getOrNull()
                    ?: select<OutgoingNotify> {
                        priorityNotifyChannel.onReceive { it }
                        notifyChannel.onReceive { it }
                    }
                sendNotifyFrameBlocking(next)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun sendNotifyFrameBlocking(item: OutgoingNotify) = notifyMutex.withLock {
        val server = gattServer ?: return@withLock
        val deferred = CompletableDeferred<Int>()
        notifySentDeferred = deferred
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            server.notifyCharacteristicChanged(item.device, item.characteristic, false, item.frame) ==
                BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            item.characteristic.value = item.frame
            @Suppress("DEPRECATION")
            server.notifyCharacteristicChanged(item.device, item.characteristic, false)
        }
        if (ok) {
            withTimeoutOrNull(1_200L) { deferred.await() }
        } else {
            notifySentDeferred = null
        }
    }

    private fun enqueueEnvelopeNotification(
        device: BluetoothDevice,
        characteristic: BluetoothGattCharacteristic,
        envelope: ProtocolEnvelope,
        encryptIfSessionReady: Boolean,
        highPriority: Boolean = false
    ) {
        val session = sessions[device.address]
        val keys = session?.sessionKeys
        val finalEnv = if (keys != null && session != null) {
            val payloadReady = if (encryptIfSessionReady) envelope.encryptPayload(keys.encryptionKey) else envelope
            payloadReady.signedWith(keys.hmacKey, session.sessionContext)
        } else {
            envelope
        }
        val frames = BleChunkFraming.split(
            messageBytes = finalEnv.encode(),
            attMtu = session?.negotiatedMtu ?: BleChunkFraming.MIN_ATT_MTU,
            msgId = msgIdGenerator.next()
        )
        val targetChannel = if (highPriority) priorityNotifyChannel else notifyChannel
        for (frame in frames) {
            targetChannel.trySend(OutgoingNotify(device, characteristic, frame))
        }
    }

    private fun startLiveObservers() {
        statusPushJob?.cancel()
        statusPushJob = scope.launch {
            var lastStatusSentMs = 0L
            combine(
                stateMachine.captureSnapshot,
                pipelineCoordinator.pipelineSnapshot.map { it.copy(streamingTranscriptText = "") },
                deviceTierManager.snapshot,
                sovereignSettingsRepo.settingsFlow,
                primarySettingsRepo.settingsFlow
            ) { cap, pipe, tier, sv, pri ->
                listOf(cap, pipe, tier, sv, pri)
            }
                .distinctUntilChanged()
                .debounce(280L)
                .collect {
                    val targets = authenticatedStatusSessions()
                    if (targets.isEmpty()) return@collect
                    val now = SystemClock.elapsedRealtime()
                    if (activeAskJobs.isNotEmpty() && now - lastStatusSentMs < 3_000L) {
                        return@collect
                    }
                    lastStatusSentMs = now
                    targets.forEach { pushLiveStatus(it.device) }
                }
        }

        captionPushJob?.cancel()
        captionPushJob = scope.launch {
            var lastSent = ""
            var lastSentMs = 0L
            pipelineCoordinator.pipelineSnapshot
                .map { it.activeSegmentSequence to it.streamingTranscriptText }
                .distinctUntilChanged()
                .collect { (seq, text) ->
                    val targets = authenticatedStatusSessions()
                    if (targets.isEmpty()) return@collect
                    val now = SystemClock.elapsedRealtime()
                    if (text == lastSent) return@collect
                    val minIntervalMs = if (activeAskJobs.isNotEmpty()) 1_500L else 240L
                    if (text.isNotEmpty() && now - lastSentMs < minIntervalMs) return@collect
                    lastSent = text
                    lastSentMs = now
                    val payload = SovereignLiveCaptionPayload(
                        segmentSequence = seq,
                        text = text,
                        isFinal = text.isEmpty(),
                        providerName = pipelineCoordinator.pipelineSnapshot.value.lastProviderUsed,
                        timestampMs = System.currentTimeMillis()
                    )
                    targets.forEach { target ->
                        val env = ProtocolEnvelope(
                            flags = ProtocolEnvelope.FLAG_AUTHENTICATED,
                            msgType = BleMessageType.STATUS_EVENT,
                            opCode = StatusEventType.SV_LIVE_CAPTION_PUSH.opCode,
                            commandId = UUID.randomUUID().toString(),
                            sequenceNumber = 0L,
                            timestampMs = System.currentTimeMillis(),
                            ttlMs = 15_000,
                            payload = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
                        )
                        enqueueEnvelopeNotification(target.device, charStatus, env, encryptIfSessionReady = true)
                    }
                }
        }

        revisionPushJob?.cancel()
        revisionPushJob = scope.launch {
            syncExporter.vaultRevisionEvents.collect { revEvent ->
                val targets = authenticatedStatusSessions()
                if (targets.isEmpty()) return@collect
                targets.forEach { target ->
                    val env = ProtocolEnvelope(
                        flags = ProtocolEnvelope.FLAG_AUTHENTICATED,
                        msgType = BleMessageType.STATUS_EVENT,
                        opCode = StatusEventType.SV_VAULT_REVISION_PUSH.opCode,
                        commandId = UUID.randomUUID().toString(),
                        sequenceNumber = 0L,
                        timestampMs = System.currentTimeMillis(),
                        ttlMs = 30_000,
                        payload = json.encodeToString(revEvent).toByteArray(Charsets.UTF_8)
                    )
                    enqueueEnvelopeNotification(target.device, charStatus, env, encryptIfSessionReady = true)
                }
            }
        }

        modelsPushJob?.cancel()
        modelsPushJob = scope.launch {
            var lastPushMs = 0L
            var prevActiveCount = -1
            combine(
                localModelRegistry.models,
                modelDownloadManager.downloads,
                deviceTierManager.snapshot,
                primarySettingsRepo.settingsFlow
            ) { models, downloads, tier, pri ->
                listOf(models, downloads, tier, pri)
            }
                .distinctUntilChanged()
                .collect {
                    val targets = authenticatedStatusSessions()
                    if (targets.isEmpty()) return@collect
                    val activeCount = modelDownloadManager.downloads.value.values.count { it.state.isActive }
                    val now = SystemClock.elapsedRealtime()
                    val isTransition = activeCount != prevActiveCount || activeCount == 0
                    prevActiveCount = activeCount
                    // Throttle active download updates instead of debouncing (which drops intermediate progress emitted every 350ms).
                    if (!isTransition && now - lastPushMs < 700L) {
                        return@collect
                    }
                    lastPushMs = now
                    targets.forEach { pushModelsState(it.device) }
                }
        }
    }

    private suspend fun pushLiveStatus(device: BluetoothDevice) {
        val payload = buildLiveStatusPayload()
        val env = ProtocolEnvelope(
            flags = ProtocolEnvelope.FLAG_AUTHENTICATED,
            msgType = BleMessageType.STATUS_EVENT,
            opCode = StatusEventType.SV_LIVE_STATUS_PUSH.opCode,
            commandId = UUID.randomUUID().toString(),
            sequenceNumber = 0L,
            timestampMs = System.currentTimeMillis(),
            ttlMs = 20_000,
            payload = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        )
        enqueueEnvelopeNotification(device, charStatus, env, encryptIfSessionReady = true)
    }

    private suspend fun pushModelsState(device: BluetoothDevice) {
        val payload = buildModelsStatePayload()
        val env = ProtocolEnvelope(
            flags = ProtocolEnvelope.FLAG_AUTHENTICATED,
            msgType = BleMessageType.STATUS_EVENT,
            opCode = StatusEventType.SV_MODELS_STATE_PUSH.opCode,
            commandId = UUID.randomUUID().toString(),
            sequenceNumber = 0L,
            timestampMs = System.currentTimeMillis(),
            ttlMs = 20_000,
            payload = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        )
        enqueueEnvelopeNotification(device, charStatus, env, encryptIfSessionReady = true)
    }

    private suspend fun sendAuthChallenge(device: BluetoothDevice) {
        val session = getOrCreateSession(device)
        val nowElapsed = SystemClock.elapsedRealtime()
        val prev = session.lastAuthChallengeElapsedMs
        if (nowElapsed - prev < 1_200L && session.challengeNonce != null && session.sessionKeys == null) {
            return
        }
        session.lastAuthChallengeElapsedMs = nowElapsed

        val identity = credentialsStore.getOrCreateIdentity()
        val nonce = ByteArray(16).also(secureRandom::nextBytes)
        session.challengeNonce = nonce
        session.sessionKeys = null
        session.sessionContext = ByteArray(0)
        session.replayGuard.resetSessionSequence()
        refreshHostConnectionSummary()

        val payload = AuthChallengePayload(
            serverNonceBase64 = Base64.encodeToString(nonce, Base64.NO_WRAP),
            serverTimeMs = System.currentTimeMillis(),
            deviceId = identity.serverDeviceId,
            pairedDeviceId = identity.pairedClientDeviceId
        )
        val env = ProtocolEnvelope(
            flags = 0,
            msgType = BleMessageType.STATUS_EVENT,
            opCode = StatusEventType.AUTH_CHALLENGE.opCode,
            commandId = UUID.randomUUID().toString(),
            sequenceNumber = 0L,
            timestampMs = System.currentTimeMillis(),
            ttlMs = 30_000,
            payload = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        )
        enqueueEnvelopeNotification(device, charStatus, env, encryptIfSessionReady = false, highPriority = true)
    }

    private fun resetConnectionSession() {
        val allSessions = sessions.values.toList()
        sessions.clear()
        for (session in allSessions) {
            if (session.hasAclHold) {
                runCatching { gattServer?.cancelConnection(session.device) }
            }
            session.reassembler.clear()
            session.replayGuard.resetSessionSequence()
        }
        preparedWriteBuffers.clear()
        l2capServer.closeChannel()
        activeAskJobs.values.forEach { it.cancel() }
        activeAskJobs.clear()
        refreshHostConnectionSummary()
    }

    private fun removeDeviceSession(device: BluetoothDevice) {
        l2capServer.closeChannel(device.address)
        val removed = sessions.remove(device.address)
        if (removed != null) {
            if (removed.hasAclHold) {
                runCatching { gattServer?.cancelConnection(removed.device) }
            }
            removed.reassembler.clear()
            removed.replayGuard.resetSessionSequence()
        }
        val prefix = "${device.address}|"
        preparedWriteBuffers.keys.filter { it.startsWith(prefix) }.forEach { preparedWriteBuffers.remove(it) }
        refreshHostConnectionSummary()
    }

    private val gattCallback = object : BluetoothGattServerCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    val session = getOrCreateSession(device)
                    if (session.sessionKeys != null) {
                        // Ignore duplicate STATE_CONNECTED callbacks emitted after gattServer.connect(device, false)
                        return
                    }
                    session.sessionKeys = null
                    session.challengeNonce = null
                    session.cccdSubscriptions.clear()
                    session.reassembler.clear()
                    session.replayGuard.resetSessionSequence()
                    if (!session.hasAclHold) {
                        session.hasAclHold = true
                        // Acquire Fluoride GATT server ACL hold (Hold link status size=1) so closing an
                        // ephemeral L2CAP CoC socket does NOT arm Android's 4-second idle disconnect (Reason=22).
                        runCatching { gattServer?.connect(device, false) }
                    }
                    refreshHostConnectionSummary()
                    // Keep advertising so a second paired companion (iPhone + MacBook) can connect concurrently.
                    if (sessions.size < MAX_CONCURRENT_COMPANIONS && _hostState.value.isHosting) {
                        bluetoothAdapter?.takeIf { it.isEnabled }?.let { scheduleAdvertisingRestart(it, delayMs = 250L) }
                    }
                    // Warm-ACL recovery: if a companion stays connected without re-writing CCCD after Vault restart,
                    // proactively issue an auth challenge once after 1.5s; if still unauthenticated with zero CCCD
                    // subscriptions at 4.5s, cycle the stale ACL so the companion receives didDisconnect and reconnects cleanly.
                    scope.launch {
                        kotlinx.coroutines.delay(1_500L)
                        val active = sessions[device.address] ?: return@launch
                        if (active.sessionKeys == null && active.challengeNonce == null && credentialsStore.uiState.value.isPaired) {
                            Log.i(TAG, "Proactively sending AUTH_CHALLENGE to warm-ACL companion=${device.address}")
                            sendAuthChallenge(device)
                        }
                        kotlinx.coroutines.delay(3_000L)
                        val stillStale = sessions[device.address] ?: return@launch
                        if (stillStale.sessionKeys == null &&
                            stillStale.cccdSubscriptions.isEmpty() &&
                            !credentialsStore.uiState.value.pairingWindowOpen
                        ) {
                            Log.i(TAG, "Cycling stale warm-ACL without CCCD for companion=${device.address} to trigger clean reconnect")
                            runCatching { gattServer?.cancelConnection(device) }
                            removeDeviceSession(device)
                            bluetoothAdapter?.takeIf { _hostState.value.isHosting && it.isEnabled }?.let {
                                scheduleAdvertisingRestart(it, delayMs = 250L)
                            }
                        }
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    removeDeviceSession(device)
                    // Always restart advertising cleanly: many Android 14+ BLE controllers silently
                    // stop connectable advertising when a GATT link opens without notifying callback.
                    bluetoothAdapter?.takeIf { _hostState.value.isHosting && it.isEnabled }?.let {
                        scheduleAdvertisingRestart(it, delayMs = 250L)
                    }
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            val session = getOrCreateSession(device)
            session.negotiatedMtu = mtu.coerceIn(BleChunkFraming.MIN_ATT_MTU, 517)
            refreshHostConnectionSummary()
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            notifySentDeferred?.complete(status)
            notifySentDeferred = null
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            scope.launch {
                val payload = when (characteristic.uuid) {
                    BleProtocolConstants.CHAR_DEVICE_INFO_UUID -> {
                        val isAuth = _hostState.value.bleState == BleConnectionState.READY
                        val pairingOpen = credentialsStore.uiState.value.pairingWindowOpen
                        json.encodeToString(buildDeviceInfo(includeSensitiveFields = isAuth || pairingOpen))
                            .toByteArray(Charsets.UTF_8)
                    }
                    else -> ByteArray(0)
                }
                val slice = if (offset >= payload.size) ByteArray(0) else payload.copyOfRange(offset, payload.size)
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (descriptor.uuid == BleProtocolConstants.CCCD_UUID) {
                val session = getOrCreateSession(device)
                val charUuid = descriptor.characteristic.uuid
                val enabled = value != null && value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                if (enabled) session.cccdSubscriptions.add(charUuid) else session.cccdSubscriptions.remove(charUuid)
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                }
                if (enabled && charUuid == BleProtocolConstants.CHAR_STATUS_UUID) {
                    // Handles both fresh connects and warm OS-bonded ACL reconnects.
                    scope.launch { sendAuthChallenge(device) }
                }
            } else if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            }
            val fragment = value ?: return
            val session = getOrCreateSession(device)
            if (preparedWrite) {
                val key = "${device.address}|${characteristic.uuid}"
                val buf = preparedWriteBuffers.getOrPut(key) { java.io.ByteArrayOutputStream() }
                if (offset == 0) buf.reset()
                buf.write(fragment)
                return
            }
            val assembled = session.reassembler.acceptFrame(fragment) ?: return
            scope.launch {
                handleAssembledEnvelope(device, assembled)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            val session = getOrCreateSession(device)
            val prefix = "${device.address}|"
            val keys = preparedWriteBuffers.keys.filter { it.startsWith(prefix) }
            for (key in keys) {
                val stream = preparedWriteBuffers.remove(key) ?: continue
                if (!execute) continue
                val frame = stream.toByteArray()
                val assembled = session.reassembler.acceptFrame(frame) ?: continue
                scope.launch {
                    handleAssembledEnvelope(device, assembled)
                }
            }
        }
    }

    private suspend fun handleAssembledEnvelope(device: BluetoothDevice, bytes: ByteArray) {
        val session = getOrCreateSession(device)
        val decoded = ProtocolEnvelope.decode(bytes).getOrElse { err ->
            Log.w(TAG, "Malformed incoming BLE envelope (${bytes.size}B): ${err.message}")
            return
        }
        val validation = commandValidationMutex.withLock {
            session.replayGuard.validateIncoming(
                envelope = decoded,
                sessionHmacKey = session.sessionKeys?.hmacKey,
                sessionContext = session.sessionContext,
                allowPreAuthCommands = true
            )
        }
        when (validation) {
            is CommandValidationResult.Rejected -> {
                val cmd = CommandType.fromOpCode(decoded.opCode) ?: CommandType.PING
                Log.w(TAG, "Rejected BLE cmd=${cmd.name} code=${validation.errorCode.name} reason=${validation.reason}")
                sendAck(
                    device = device,
                    commandId = decoded.commandId,
                    commandType = cmd,
                    success = false,
                    errorCode = validation.errorCode,
                    message = validation.reason,
                    encryptPayload = session.sessionKeys != null && cmd.isSovereignCommand
                )
                if (validation.errorCode == ProtocolErrorCode.AUTH_FAILED &&
                    session.sessionKeys == null &&
                    credentialsStore.uiState.value.isPaired
                ) {
                    sendAuthChallenge(device)
                }
            }
            is CommandValidationResult.DuplicateCached -> {
                val cmd = validation.cachedAck.commandType
                sendAckPayload(
                    device = device,
                    ack = validation.cachedAck,
                    encryptPayload = session.sessionKeys != null && cmd.isSovereignCommand
                )
            }
            is CommandValidationResult.Execute -> {
                if (validation.commandType.isSovereignCommand && !validation.envelope.isPayloadEncrypted) {
                    sendAck(
                        device = device,
                        commandId = validation.envelope.commandId,
                        commandType = validation.commandType,
                        success = false,
                        errorCode = ProtocolErrorCode.AUTH_FAILED,
                        message = "Sovereign commands require encrypted payload",
                        encryptPayload = session.sessionKeys != null
                    )
                    return
                }
                val env = if (validation.envelope.isPayloadEncrypted) {
                    val encKey = session.sessionKeys?.encryptionKey
                    if (encKey == null) {
                        sendAck(
                            device,
                            validation.envelope.commandId,
                            validation.commandType,
                            false,
                            ProtocolErrorCode.AUTH_FAILED,
                            "Encrypted command requires active session",
                            encryptPayload = false
                        )
                        if (session.sessionKeys == null && credentialsStore.uiState.value.isPaired) {
                            sendAuthChallenge(device)
                        }
                        return
                    }
                    runCatching { validation.envelope.decryptPayload(encKey) }.getOrElse { err ->
                        Log.w(TAG, "Decrypt failed for cmd=${validation.commandType.name}: ${err.message}")
                        sendAck(
                            device,
                            validation.envelope.commandId,
                            validation.commandType,
                            false,
                            ProtocolErrorCode.AUTH_FAILED,
                            "Payload decryption failed: ${err.message}",
                            encryptPayload = true
                        )
                        return
                    }
                } else {
                    validation.envelope
                }
                executeValidatedCommand(device, env, validation.commandType)
            }
        }
    }

    private suspend fun executeValidatedCommand(
        device: BluetoothDevice,
        envelope: ProtocolEnvelope,
        commandType: CommandType
    ) {
        var postAckGate: CompletableDeferred<Unit>? = null
        val ack = when (commandType) {
            CommandType.GET_DEVICE_INFO -> buildAck(
                envelope.commandId,
                commandType,
                true,
                dataJson = json.encodeToString(buildDeviceInfo())
            )
            CommandType.PAIR_EXCHANGE -> handlePairExchange(device, envelope)
            CommandType.AUTH_VERIFY -> handleAuthVerify(device, envelope)
            CommandType.PING -> handlePing(envelope)
            CommandType.FETCH_SEGMENT_CHUNK -> handleFetchChunkFallback(envelope)
            CommandType.SV_GET_LIVE_STATUS -> {
                deviceTierManager.refreshTelemetry()
                buildAck(
                    envelope.commandId,
                    commandType,
                    true,
                    dataJson = json.encodeToString(buildLiveStatusPayload())
                )
            }
            CommandType.SV_CONTROL_CAPTURE -> handleCaptureControl(envelope)
            CommandType.SV_UPDATE_CONFIG -> handleConfigUpdate(envelope)
            CommandType.SV_TRIGGER_PIPELINE -> handlePipelineTrigger(envelope)
            CommandType.SV_ASK_QUESTION -> {
                val gate = CompletableDeferred<Unit>()
                postAckGate = gate
                handleRemoteAskStart(device, envelope, gate)
            }
            CommandType.SV_ASK_CANCEL -> handleRemoteAskCancel(envelope)
            CommandType.SV_MUTATE_VAULT -> handleRemoteMutation(envelope)
            CommandType.SV_GENERATE_AI_REPORT -> handleGenerateReport(envelope)
            CommandType.SV_SYNC_DELTA -> handleSyncDelta(device, envelope)
            CommandType.SV_FETCH_AUDIO_CLIP -> handleFetchAudioClip(device, envelope)
            CommandType.SV_GET_MODELS_STATE -> {
                deviceTierManager.refreshTelemetry()
                buildAck(
                    envelope.commandId,
                    commandType,
                    true,
                    dataJson = json.encodeToString(buildModelsStatePayload())
                )
            }
            CommandType.SV_MANAGE_MODEL -> handleManageModel(envelope)
            CommandType.SV_SWITCH_CAPTURE_MODE -> handleSwitchCaptureMode(envelope)
            CommandType.SV_REGISTER_IPHONE_AUDIO -> handleRegisterIphoneAudio(device, envelope)
            CommandType.SV_PUSH_AUDIO_CHUNK_GATT -> handlePushAudioChunkGatt(envelope)
            CommandType.SV_COMMIT_IPHONE_SEGMENT -> handleCommitIphoneSegment(envelope)
            else -> buildAck(
                envelope.commandId,
                commandType,
                false,
                ProtocolErrorCode.INVALID_ARGUMENT,
                "Command ${commandType.name} not supported by Sovereign Vault host"
            )
        }

        val session = sessions[device.address]
        val shouldEncrypt = session?.sessionKeys != null &&
            (commandType.isSovereignCommand || commandType == CommandType.FETCH_SEGMENT_CHUNK)
        if (!ack.success) {
            Log.w(TAG, "BLE cmd=${commandType.name} ack=false code=${ack.errorCode} msg=${ack.message}")
        }
        if (commandType != CommandType.PAIR_EXCHANGE && commandType != CommandType.AUTH_VERIFY && commandType != CommandType.GET_DEVICE_INFO) {
            session?.replayGuard?.recordOutcome(envelope, ack)
        }
        sendAckPayload(device, ack, encryptPayload = shouldEncrypt)
        postAckGate?.complete(Unit)

        if (commandType == CommandType.AUTH_VERIFY && ack.success) {
            scope.launch {
                pushLiveStatus(device)
                pushModelsState(device)
            }
        }
    }

    private fun handlePairExchange(device: BluetoothDevice, envelope: ProtocolEnvelope): AcknowledgementPayload {
        if (!credentialsStore.isPairingWindowOpen()) {
            return buildAck(
                envelope.commandId,
                CommandType.PAIR_EXCHANGE,
                false,
                ProtocolErrorCode.USER_INTERACTION_REQUIRED,
                "Open Pairing Window in Sovereign Vault Settings first."
            )
        }
        val req = runCatching {
            json.decodeFromString<PairingExchangeRequestPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.PAIR_EXCHANGE, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid pairing request")
        }

        val identity = credentialsStore.getOrCreateIdentity()
        val serverKeyPair = ProtocolCrypto.generateEcKeyPair()
        val clientPub = runCatching { ProtocolCrypto.decodePublicKeyBase64(req.clientPublicKeyBase64) }.getOrElse {
            return buildAck(envelope.commandId, CommandType.PAIR_EXCHANGE, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid client public key")
        }
        val sharedSecret = ProtocolCrypto.computeEcdhSharedSecret(serverKeyPair.private, clientPub)
        val masterKey = ProtocolCrypto.deriveMasterKey(sharedSecret, req.clientDeviceId, identity.serverDeviceId)
        val sasCode = ProtocolCrypto.computeSixDigitSas(
            sharedSecret = sharedSecret,
            clientPubEncoded = clientPub.encoded,
            serverPubEncoded = serverKeyPair.public.encoded,
            serverDeviceId = identity.serverDeviceId
        )

        credentialsStore.stagePendingPairing(
            PendingSovereignPairing(
                clientDeviceId = req.clientDeviceId,
                clientDeviceName = req.clientDeviceName,
                clientAddress = device.address,
                sasCode = sasCode,
                derivedMasterKey = masterKey
            )
        )

        val resp = PairingExchangeResponsePayload(
            serverDeviceId = identity.serverDeviceId,
            serverDeviceName = identity.serverDeviceName,
            serverPublicKeyBase64 = ProtocolCrypto.encodePublicKeyBase64(serverKeyPair.public),
            sasCode = sasCode,
            accepted = true,
            peerRole = PeerRoleType.SOVEREIGN_VAULT
        )
        return buildAck(
            envelope.commandId,
            CommandType.PAIR_EXCHANGE,
            true,
            message = "Verify 6-digit SAS on Sovereign Vault",
            dataJson = json.encodeToString(resp)
        )
    }

    private fun handleAuthVerify(device: BluetoothDevice, envelope: ProtocolEnvelope): AcknowledgementPayload {
        val session = getOrCreateSession(device)
        val req = runCatching {
            json.decodeFromString<AuthVerifyPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.AUTH_VERIFY, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid auth payload")
        }
        val serverNonce = session.challengeNonce ?: return buildAck(
            envelope.commandId,
            CommandType.AUTH_VERIFY,
            false,
            ProtocolErrorCode.AUTH_FAILED,
            "No active auth challenge"
        )
        val masterKey = credentialsStore.getMasterKey(req.clientDeviceId) ?: return buildAck(
            envelope.commandId,
            CommandType.AUTH_VERIFY,
            false,
            ProtocolErrorCode.AUTH_FAILED,
            "Client not paired with this Sovereign Vault"
        )
        val clientNonce = runCatching { Base64.decode(req.clientNonceBase64, Base64.NO_WRAP) }.getOrNull()
            ?: return buildAck(envelope.commandId, CommandType.AUTH_VERIFY, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid client nonce")
        val providedResp = runCatching { Base64.decode(req.challengeResponseBase64, Base64.NO_WRAP) }.getOrNull()
            ?: return buildAck(envelope.commandId, CommandType.AUTH_VERIFY, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid response")

        val expectedResp = ProtocolCrypto.computeChallengeResponse(masterKey, serverNonce, clientNonce, req.clientDeviceId)
        if (!ProtocolCrypto.constantTimeEquals(expectedResp, providedResp)) {
            return buildAck(envelope.commandId, CommandType.AUTH_VERIFY, false, ProtocolErrorCode.AUTH_FAILED, "Challenge verification failed")
        }

        val keys = ProtocolCrypto.deriveSessionKeys(masterKey, serverNonce, clientNonce)
        val clientLabel = credentialsStore.getClientName(req.clientDeviceId) ?: req.clientDeviceId
        session.sessionKeys = keys
        session.sessionContext = ByteArray(serverNonce.size + clientNonce.size).also {
            System.arraycopy(serverNonce, 0, it, 0, serverNonce.size)
            System.arraycopy(clientNonce, 0, it, serverNonce.size, clientNonce.size)
        }
        session.clientDeviceId = req.clientDeviceId
        session.clientName = clientLabel
        session.replayGuard.calibrateClockSkew(req.clientTimeMs, System.currentTimeMillis())
        Log.i(TAG, "Authenticated Sovereign Vault companion: $clientLabel (${req.clientDeviceId}) [activeSessions=${sessions.values.count { it.sessionKeys != null }}]")
        refreshHostConnectionSummary()
        _hostState.value = _hostState.value.copy(lastHostError = null)
        return buildAck(
            envelope.commandId,
            CommandType.AUTH_VERIFY,
            true,
            message = "Sovereign Vault session authenticated",
            dataJson = json.encodeToString(buildDeviceInfo())
        )
    }

    private fun handlePing(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<PingPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrDefault(PingPayload(System.currentTimeMillis()))
        val resp = PingResponsePayload(
            clientTimeMs = req.clientTimeMs,
            serverTimeMs = System.currentTimeMillis(),
            recorderState = mapCaptureStateToLegacyRecorderState(stateMachine.captureSnapshot.value.state.name),
            uptimeMs = SystemClock.elapsedRealtime() - hostStartElapsedMs
        )
        return buildAck(envelope.commandId, CommandType.PING, true, dataJson = json.encodeToString(resp))
    }

    private suspend fun handleCaptureControl(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<SovereignCaptureControlPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_CONTROL_CAPTURE, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid control payload")
        }

        val settings = sovereignSettingsRepo.getSettings()
        if (settings.privacyKillSwitch && req.action != SovereignCaptureAction.STOP) {
            return buildAck(
                envelope.commandId,
                CommandType.SV_CONTROL_CAPTURE,
                false,
                ProtocolErrorCode.USER_INTERACTION_REQUIRED,
                "Privacy Kill-Switch is ON on Sovereign Vault."
            )
        }

        return when (req.action) {
            SovereignCaptureAction.PAUSE_STANDBY -> {
                sessionManager.pauseSession()
                buildAck(envelope.commandId, CommandType.SV_CONTROL_CAPTURE, true, message = "Mic paused in standby (instant remote resume ready)")
            }
            SovereignCaptureAction.RESUME_STANDBY -> {
                val res = sessionManager.resumeSession()
                if (res.isSuccess) {
                    buildAck(envelope.commandId, CommandType.SV_CONTROL_CAPTURE, true, message = "Resumed live listening on Android")
                } else {
                    val waitMode = stateMachine.captureSnapshot.value.captureMode
                    if (stateMachine.captureSnapshot.value.state == SovereignCaptureState.IDLE) {
                        sessionManager.startOrRequestSession(
                            captureMode = waitMode,
                            title = req.meetingTitle.orEmpty(),
                            category = req.meetingCategory.orEmpty(),
                            participantsCsv = req.participantsCsv.orEmpty(),
                            consentConfirmed = true
                        ).fold(
                            onSuccess = { outcome ->
                                when (outcome) {
                                    is StartSessionOutcome.WaitingForUserAction -> buildAck(
                                        envelope.commandId,
                                        CommandType.SV_CONTROL_CAPTURE,
                                        false,
                                        ProtocolErrorCode.USER_INTERACTION_REQUIRED,
                                        outcome.reason
                                    )
                                    else -> buildAck(envelope.commandId, CommandType.SV_CONTROL_CAPTURE, true, message = "Resumed live listening")
                                }
                            },
                            onFailure = { err ->
                                buildAck(envelope.commandId, CommandType.SV_CONTROL_CAPTURE, false, ProtocolErrorCode.SERVICE_NOT_RUNNING, err.message ?: "Unable to resume mic")
                            }
                        )
                    } else {
                        buildAck(
                            envelope.commandId,
                            CommandType.SV_CONTROL_CAPTURE,
                            false,
                            ProtocolErrorCode.USER_INTERACTION_REQUIRED,
                            res.exceptionOrNull()?.message ?: "Tap notification on Android phone to arm mic."
                        )
                    }
                }
            }
            SovereignCaptureAction.START -> {
                val requestedModeName = req.captureModeName?.trim()?.uppercase()
                if (!requestedModeName.isNullOrEmpty() && !CaptureModePolicy.canAndroidCapture(requestedModeName)) {
                    return buildAck(
                        envelope.commandId,
                        CommandType.SV_CONTROL_CAPTURE,
                        false,
                        ProtocolErrorCode.INVALID_ARGUMENT,
                        "$requestedModeName captures exclusively on iPhone and cannot start on Android."
                    )
                }
                val requestedMode = requestedModeName
                    ?.let { runCatching { CaptureMode.valueOf(it) }.getOrNull() }
                    ?: CaptureMode.AMBIENT
                val outcomeRes = sessionManager.startOrRequestSession(
                    captureMode = requestedMode,
                    title = req.meetingTitle.orEmpty(),
                    category = req.meetingCategory.orEmpty(),
                    participantsCsv = req.participantsCsv.orEmpty(),
                    consentConfirmed = true
                )
                outcomeRes.fold(
                    onSuccess = { outcome ->
                        when (outcome) {
                            is StartSessionOutcome.Started,
                            is StartSessionOutcome.ResumedExisting,
                            is StartSessionOutcome.SwitchedToNew,
                            is StartSessionOutcome.AlreadyActive -> {
                                val modeLabel = if (req.meetingTitle.isNullOrBlank()) requestedMode.displayName else "${requestedMode.displayName}: ${req.meetingTitle}"
                                buildAck(envelope.commandId, CommandType.SV_CONTROL_CAPTURE, true, message = "Started $modeLabel on Android")
                            }
                            is StartSessionOutcome.WaitingForUserAction -> buildAck(
                                envelope.commandId,
                                CommandType.SV_CONTROL_CAPTURE,
                                false,
                                ProtocolErrorCode.USER_INTERACTION_REQUIRED,
                                outcome.reason
                            )
                        }
                    },
                    onFailure = { err ->
                        val code = if (err is SecurityException) ProtocolErrorCode.PERMISSION_MISSING else ProtocolErrorCode.INVALID_ARGUMENT
                        buildAck(envelope.commandId, CommandType.SV_CONTROL_CAPTURE, false, code, err.message ?: "Unable to start Android mic")
                    }
                )
            }
            SovereignCaptureAction.STOP -> {
                sessionManager.stopSession()
                buildAck(envelope.commandId, CommandType.SV_CONTROL_CAPTURE, true, message = "Stopped listening on Android")
            }
            SovereignCaptureAction.SWITCH_MODE -> {
                performAndroidModeSwitch(
                    commandId = envelope.commandId,
                    commandType = CommandType.SV_CONTROL_CAPTURE,
                    targetModeName = req.captureModeName,
                    title = req.meetingTitle.orEmpty(),
                    category = req.meetingCategory.orEmpty(),
                    participantsCsv = req.participantsCsv.orEmpty()
                )
            }
        }
    }

    private fun handleSwitchCaptureMode(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<SovereignSwitchCaptureModePayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_SWITCH_CAPTURE_MODE, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid switch-mode payload")
        }
        return performAndroidModeSwitch(
            commandId = envelope.commandId,
            commandType = CommandType.SV_SWITCH_CAPTURE_MODE,
            targetModeName = req.targetModeName,
            title = req.meetingTitle.orEmpty(),
            category = req.meetingCategory.orEmpty(),
            participantsCsv = req.participantsCsv.orEmpty()
        )
    }

    private fun performAndroidModeSwitch(
        commandId: String,
        commandType: CommandType,
        targetModeName: String?,
        title: String,
        category: String,
        participantsCsv: String
    ): AcknowledgementPayload {
        val cleanName = targetModeName?.trim()?.uppercase().orEmpty()
        if (!CaptureModePolicy.canAndroidCapture(cleanName)) {
            return buildAck(
                commandId,
                commandType,
                false,
                ProtocolErrorCode.INVALID_ARGUMENT,
                "${cleanName.ifEmpty { "Requested mode" }} records exclusively on iPhone mic."
            )
        }
        val targetMode = CaptureMode.valueOf(cleanName)
        return sessionManager.switchMode(
            targetMode = targetMode,
            title = title,
            category = category,
            participantsCsv = participantsCsv,
            consentConfirmed = true
        ).fold(
            onSuccess = {
                val cur = stateMachine.captureSnapshot.value
                if (cur.state == SovereignCaptureState.WAITING_FOR_USER_ACTION) {
                    buildAck(
                        commandId,
                        commandType,
                        false,
                        ProtocolErrorCode.USER_INTERACTION_REQUIRED,
                        cur.waitingReason ?: "Tap notification on Android phone to start ${targetMode.displayName}."
                    )
                } else {
                    buildAck(commandId, commandType, true, message = "Switched Android recording to ${targetMode.displayName}")
                }
            },
            onFailure = { err ->
                buildAck(commandId, commandType, false, ProtocolErrorCode.INTERNAL_ERROR, err.message ?: "Mode switch failed")
            }
        )
    }

    private suspend fun handleRegisterIphoneAudio(device: BluetoothDevice, envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<RegisterIphoneAudioSessionRequestPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_REGISTER_IPHONE_AUDIO, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid register audio payload")
        }
        val adapter = bluetoothAdapter
        val session = sessions[device.address]
        val keys = session?.sessionKeys
        val psm = if (req.preferL2cap && adapter != null && keys != null && session != null) {
            l2capServer.openChannelForSession(
                adapter = adapter,
                sessionEncryptionKey = keys.encryptionKey,
                sessionHmacKey = keys.hmacKey,
                sessionContext = session.sessionContext,
                requireAuth = true,
                companionKey = device.address
            )
        } else null

        val sourceId = session?.clientDeviceId ?: credentialsStore.getOrCreateIdentity().pairedClientDeviceId ?: req.sourceDeviceId
        val res = ingestionCoordinator.registerIphoneSession(
            request = req,
            sourceDeviceId = sourceId,
            transportMode = if (psm != null) SyncTransportMode.L2CAP_COC else SyncTransportMode.GATT_CHUNKED,
            l2capPsm = psm
        )
        return res.fold(
            onSuccess = { resp ->
                buildAck(envelope.commandId, CommandType.SV_REGISTER_IPHONE_AUDIO, true, dataJson = json.encodeToString(resp))
            },
            onFailure = { err ->
                buildAck(envelope.commandId, CommandType.SV_REGISTER_IPHONE_AUDIO, false, ProtocolErrorCode.INVALID_ARGUMENT, err.message ?: "Rejected iPhone session")
            }
        )
    }

    private suspend fun handlePushAudioChunkGatt(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<PushAudioChunkGattRequestPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_PUSH_AUDIO_CHUNK_GATT, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid push chunk payload")
        }
        val rawBytes = runCatching { Base64.decode(req.dataBase64, Base64.NO_WRAP) }.getOrNull()
            ?: return buildAck(envelope.commandId, CommandType.SV_PUSH_AUDIO_CHUNK_GATT, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid chunk Base64")
        return ingestionCoordinator.handleGattPushChunk(req, rawBytes).fold(
            onSuccess = { resp ->
                buildAck(envelope.commandId, CommandType.SV_PUSH_AUDIO_CHUNK_GATT, true, dataJson = json.encodeToString(resp))
            },
            onFailure = { err ->
                buildAck(envelope.commandId, CommandType.SV_PUSH_AUDIO_CHUNK_GATT, false, ProtocolErrorCode.INTERNAL_ERROR, err.message ?: "Chunk write failed")
            }
        )
    }

    private suspend fun handleCommitIphoneSegment(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<CommitIphoneSegmentRequestPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_COMMIT_IPHONE_SEGMENT, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid commit payload")
        }
        return ingestionCoordinator.commitStagedPartFile(req.sessionId, req.segmentId, req.expectedSha256).fold(
            onSuccess = { resp ->
                buildAck(envelope.commandId, CommandType.SV_COMMIT_IPHONE_SEGMENT, resp.verified, dataJson = json.encodeToString(resp), message = resp.message)
            },
            onFailure = { err ->
                buildAck(envelope.commandId, CommandType.SV_COMMIT_IPHONE_SEGMENT, false, ProtocolErrorCode.INTERNAL_ERROR, err.message ?: "Segment verification failed")
            }
        )
    }

    private suspend fun handleConfigUpdate(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<SovereignConfigUpdatePayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_UPDATE_CONFIG, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid config payload")
        }

        req.vadThreshold?.let { sovereignSettingsRepo.setVadThreshold(it) }
        req.silenceTimeoutMs?.let { sovereignSettingsRepo.setSilenceTimeoutMs(it) }
        req.maxSegmentDurationMs?.let { sovereignSettingsRepo.setMaxSegmentDurationMs(it) }
        req.audioSourceName?.let { name ->
            runCatching { AudioSourcePreset.valueOf(name) }.getOrNull()?.let { sovereignSettingsRepo.setAudioSource(it) }
        }
        req.useStreamingAsr?.let { sovereignSettingsRepo.setUseStreamingAsr(it) }
        req.privacyKillSwitch?.let { disabled ->
            sovereignSettingsRepo.setPrivacyKillSwitch(disabled)
            stateMachine.dispatch(SovereignCaptureEvent.PrivacyDisabledChanged(disabled))
            if (disabled) SovereignVaultService.stop(context)
        }
        req.vaultTabEnabled?.let { sovereignSettingsRepo.setVaultTabEnabled(it) }
        req.asrLanguageName?.let { name ->
            runCatching { AsrLanguageMode.valueOf(name) }.getOrNull()?.let { primarySettingsRepo.setAsrLanguage(it) }
        }
        req.asrBackendId?.let { primarySettingsRepo.setAsrBackendId(AsrBackendId.fromWireId(it)) }
        req.asrScriptName?.let { name ->
            primarySettingsRepo.setAsrScriptMode(AsrScriptMode.fromWire(name))
        }
        req.llmProviderName?.let { name ->
            runCatching { LlmProviderType.valueOf(name) }.getOrNull()?.let { primarySettingsRepo.setLlmProvider(it) }
        }
        req.autoTranscribe?.let { primarySettingsRepo.setAutoTranscribeSynced(it) }
        req.autoExtractMemory?.let { primarySettingsRepo.setAutoExtractMemory(it) }
        req.audioRetentionPolicyName?.let { name ->
            runCatching { AudioRetentionPolicy.valueOf(name) }.getOrNull()?.let {
                primarySettingsRepo.setAudioRetentionPolicy(it)
                audioRetentionManager.enforceRetentionPolicy()
            }
        }
        return buildAck(
            envelope.commandId,
            CommandType.SV_UPDATE_CONFIG,
            true,
            message = "Updated Sovereign Vault settings",
            dataJson = json.encodeToString(buildLiveStatusPayload())
        )
    }

    private suspend fun handlePipelineTrigger(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<SovereignPipelineTriggerPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_TRIGGER_PIPELINE, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid trigger payload")
        }

        val message = when (req.action) {
            SovereignPipelineAction.RUN_PENDING_ASR -> {
                pipelineCoordinator.triggerDrainAsync()
                "Triggered pending local ASR transcription"
            }
            SovereignPipelineAction.RETRY_SEGMENT_ASR -> {
                val segId = req.segmentId ?: return buildAck(envelope.commandId, CommandType.SV_TRIGGER_PIPELINE, false, ProtocolErrorCode.INVALID_ARGUMENT, "segmentId required")
                pipelineCoordinator.retrySegment(segId)
                "Re-queued clip for local ASR transcription"
            }
            SovereignPipelineAction.RETRY_ALL_FAILED_ASR -> {
                pipelineCoordinator.retryAllFailed()
                "Retrying all failed clips"
            }
            SovereignPipelineAction.EXTRACT_MEMORIES -> {
                scope.launch { pipelineCoordinator.runManualExtraction() }
                val activeModel = deviceTierManager.snapshot.value.activeLlmModelId
                    ?: primarySettingsRepo.getSettings().preferredLlmModelId.takeIf { it != "auto" }
                    ?: "On-device LLM"
                "Running $activeModel memory extraction on Sovereign Vault"
            }
            SovereignPipelineAction.RETRY_FAILED_EXTRACTION -> {
                memoryCoordinator.retryFailedExtractions()
                "Retrying failed memory extractions"
            }
            SovereignPipelineAction.PURGE_EXPIRED_AUDIO -> {
                val rep = audioRetentionManager.enforceRetentionPolicy()
                if (rep.deletedChunks > 0) syncExporter.notifyVaultMutated("audio_purged")
                "Cleaned ${rep.deletedChunks} verified clip(s)"
            }
            SovereignPipelineAction.DELETE_SEGMENT_AUDIO -> {
                val segId = req.segmentId ?: return buildAck(envelope.commandId, CommandType.SV_TRIGGER_PIPELINE, false, ProtocolErrorCode.INVALID_ARGUMENT, "segmentId required")
                val res = audioRetentionManager.deleteSpecificChunkAudio(segId)
                if (res.isFailure) {
                    return buildAck(envelope.commandId, CommandType.SV_TRIGGER_PIPELINE, false, ProtocolErrorCode.INTERNAL_ERROR, res.exceptionOrNull()?.message ?: "Delete failed")
                }
                syncExporter.notifyVaultMutated("audio_deleted")
                "Deleted raw audio on Sovereign Vault (transcript preserved)"
            }
            SovereignPipelineAction.REFRESH_LOCAL_AI -> {
                deviceTierManager.refreshTelemetry()
                "Refreshed local AI runtime & model status"
            }
        }
        return buildAck(
            envelope.commandId,
            CommandType.SV_TRIGGER_PIPELINE,
            true,
            message = message,
            dataJson = json.encodeToString(buildLiveStatusPayload())
        )
    }

    private fun handleRemoteAskStart(
        device: BluetoothDevice,
        envelope: ProtocolEnvelope,
        ackGate: CompletableDeferred<Unit>? = null
    ): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<SovereignAskRequestPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_ASK_QUESTION, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid Ask request")
        }
        if (req.question.isBlank()) {
            return buildAck(envelope.commandId, CommandType.SV_ASK_QUESTION, false, ProtocolErrorCode.INVALID_ARGUMENT, "Question cannot be blank")
        }

        // Cancel any previous remote Ask job so Priority-1 stays crisp and native LLM never overlaps.
        memoryCoordinator.cancelActiveGeneration()
        activeAskJobs.values.forEach { it.cancel() }
        activeAskJobs.clear()

        val seqCounter = AtomicInteger(1)
        val hasStreamedTokens = java.util.concurrent.atomic.AtomicBoolean(false)
        val isFinished = java.util.concurrent.atomic.AtomicBoolean(false)
        val job = scope.launch {
            ackGate?.await()
            var sentLen = 0
            var lastPushElapsedMs = 0L
            try {
                val priorTurns = req.priorTurns.map {
                    com.personalai.primary.memory.AskConversationTurn(
                        question = it.question,
                        answer = it.answer,
                        citedTranscriptIds = it.citedTranscriptIds,
                        citedSessionIds = it.citedSessionIds,
                        temporalLabel = it.temporalLabel
                    )
                }
                val answer = pipelineCoordinator.runInteractiveAsk(
                    question = req.question,
                    priorTurns = priorTurns,
                    sessionId = req.sessionId,
                    customSystemPrompt = req.customSystemPrompt,
                    toolPolicyMode = req.toolPolicyMode,
                    thinkingBudget = req.thinkingBudget,
                    preferredModelId = req.preferredModelId,
                    generalChatMode = req.generalChatMode,
                    attachedDocumentsContext = req.attachedDocumentsContext,
                    onActivityEvent = { ev ->
                        val isPreTokenStage = ev.stageCode in setOf("CHECKING_MODEL", "LOADING_MODEL", "SEARCHING_VAULT")
                        if (isFinished.get() || (isPreTokenStage && hasStreamedTokens.get())) return@runInteractiveAsk
                        scope.launch {
                            if (isFinished.get() || (isPreTokenStage && hasStreamedTokens.get())) return@launch
                            pushAskStreamEvent(
                                device = device,
                                event = SovereignAskStreamEventPayload(
                                    queryId = req.queryId,
                                    chunkSeq = -1,
                                    deltaText = "",
                                    isFinal = false,
                                    stageLabel = ev.label,
                                    stageCode = ev.stageCode,
                                    activeModelId = ev.activeModelId,
                                    activeToolName = ev.activeToolName,
                                    thinkingTokens = ev.thinkingTokens,
                                    thinkingDurationMs = ev.thinkingDurationMs,
                                    elapsedMs = ev.elapsedMs
                                )
                            )
                        }
                    }
                ) { fullSoFar ->
                    val now = SystemClock.elapsedRealtime()
                    if (fullSoFar.length > sentLen && (sentLen == 0 || now - lastPushElapsedMs >= 100L || fullSoFar.length - sentLen >= 100)) {
                        hasStreamedTokens.set(true)
                        val delta = fullSoFar.substring(sentLen)
                        sentLen = fullSoFar.length
                        lastPushElapsedMs = now
                        pushAskStreamEvent(
                            device = device,
                            event = SovereignAskStreamEventPayload(
                                queryId = req.queryId,
                                chunkSeq = seqCounter.getAndIncrement(),
                                deltaText = delta,
                                isFinal = false
                            )
                        )
                    }
                }
                isFinished.set(true)
                val rev = if (answer.vaultMutated) {
                    syncExporter.notifyVaultMutated("ask_tool_mutation")
                } else {
                    syncExporter.currentRevision()
                }
                val citedDtos = answer.citedSources.take(5).mapIndexed { idx, src ->
                    val parsedIdx = src.citationTag.removePrefix("S").removePrefix("s").toIntOrNull() ?: (idx + 1)
                    SovereignCitedSourceDto(
                        sourceIndex = parsedIdx,
                        ownerType = src.category?.name ?: (src.recordType ?: "TRANSCRIPT"),
                        transcriptId = src.transcriptId,
                        memoryId = src.memoryId,
                        title = src.citationTag,
                        snippet = src.text.take(140),
                        timestampMs = src.timestampMs,
                        certainty = src.certaintyLevel?.name ?: "EXPLICIT",
                        sessionId = src.sessionId,
                        sourceLabel = src.sourceLabel,
                        speakerLabel = src.speakerLabel,
                        relativeTimestampLabel = src.relativeTimestampLabel,
                        recordType = src.recordType,
                        verificationLabel = src.verificationLabel,
                        sourceCaptureMode = src.sourceCaptureMode
                    )
                }
                pushAskStreamEvent(
                    device = device,
                    event = SovereignAskStreamEventPayload(
                        queryId = req.queryId,
                        chunkSeq = seqCounter.getAndIncrement(),
                        deltaText = "",
                        isFinal = true,
                        fullAnswer = answer.answer,
                        citedSources = citedDtos,
                        followUpSuggestions = answer.followUpSuggestions,
                        providerUsed = answer.providerUsed,
                        grounded = answer.grounded,
                        vaultRevision = rev,
                        detectedIntentLabel = answer.detectedIntentLabel,
                        retrievalChannelsUsed = answer.retrievalChannelsUsed,
                        stageCode = "COMPLETED",
                        activeModelId = answer.activeModelId,
                        thinkingTokens = answer.thinkingTokens,
                        thinkingDurationMs = answer.thinkingDurationMs
                    )
                )
            } catch (_: CancellationException) {
                pushAskStreamEvent(
                    device = device,
                    event = SovereignAskStreamEventPayload(
                        queryId = req.queryId,
                        chunkSeq = seqCounter.getAndIncrement(),
                        isFinal = true,
                        errorMessage = "Generation stopped."
                    )
                )
            } catch (t: Throwable) {
                pushAskStreamEvent(
                    device = device,
                    event = SovereignAskStreamEventPayload(
                        queryId = req.queryId,
                        chunkSeq = seqCounter.getAndIncrement(),
                        isFinal = true,
                        errorMessage = t.message ?: "Ask Sunbo failed on Sovereign Vault"
                    )
                )
            } finally {
                activeAskJobs.remove(req.queryId)
            }
        }
        activeAskJobs[req.queryId] = job

        return buildAck(envelope.commandId, CommandType.SV_ASK_QUESTION, true, message = "Streaming answer from Sovereign Vault")
    }

    private fun handleRemoteAskCancel(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<SovereignAskCancelPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrNull()
        memoryCoordinator.cancelActiveGeneration()
        if (req != null) {
            activeAskJobs.remove(req.queryId)?.cancel()
        } else {
            activeAskJobs.values.forEach { it.cancel() }
            activeAskJobs.clear()
        }
        return buildAck(envelope.commandId, CommandType.SV_ASK_CANCEL, true, message = "Cancelled Ask generation")
    }

    private suspend fun handleRemoteMutation(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<SovereignVaultMutationPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_MUTATE_VAULT, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid mutation payload")
        }
        return syncExporter.applyRemoteMutation(req).fold(
            onSuccess = { (rev, msg) ->
                val data = SovereignMutationAckData(mutationId = req.mutationId, vaultRevision = rev, message = msg)
                buildAck(envelope.commandId, CommandType.SV_MUTATE_VAULT, true, message = msg, dataJson = json.encodeToString(data))
            },
            onFailure = { err ->
                buildAck(envelope.commandId, CommandType.SV_MUTATE_VAULT, false, ProtocolErrorCode.INTERNAL_ERROR, err.message ?: "Mutation failed")
            }
        )
    }

    private suspend fun handleGenerateReport(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<SovereignReportRequestPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_GENERATE_AI_REPORT, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid report request")
        }

        return runCatching {
            pipelineCoordinator.runPriorityReport {
                when (req.reportType) {
                    SovereignReportType.DAILY_DIGEST -> {
                        val sum = memoryCoordinator.generateSummary(SummaryType.DAILY).getOrThrow()
                        SovereignReportResponsePayload(
                            reportType = req.reportType,
                            summaryId = sum.summaryId,
                            vaultRevision = syncExporter.currentRevision()
                        )
                    }
                    SovereignReportType.WEEKLY_DIGEST -> {
                        val sum = memoryCoordinator.generateSummary(SummaryType.WEEKLY).getOrThrow()
                        SovereignReportResponsePayload(
                            reportType = req.reportType,
                            summaryId = sum.summaryId,
                            vaultRevision = syncExporter.currentRevision()
                        )
                    }
                    SovereignReportType.CONVERSATION_DIGEST -> {
                        val tpl = req.templateKey?.ifBlank { null } ?: "EXECUTIVE_BRIEF"
                        val sum = memoryCoordinator.generateSummary(
                            summaryType = SummaryType.CONVERSATION,
                            sessionId = req.sessionId,
                            templateKey = tpl
                        ).getOrThrow()
                        SovereignReportResponsePayload(
                            reportType = req.reportType,
                            summaryId = sum.summaryId,
                            vaultRevision = syncExporter.notifyVaultMutated("conversation_digest")
                        )
                    }
                    SovereignReportType.MEETING_DIGEST -> {
                        val tpl = req.templateKey?.ifBlank { null } ?: "EXECUTIVE_BRIEF"
                        val sum = if (!req.sessionId.isNullOrBlank()) {
                            meetingIntelligence.get().generateMeetingSummary(req.sessionId!!, templateKey = tpl).getOrThrow()
                        } else {
                            memoryCoordinator.generateSummary(SummaryType.MEETING, templateKey = tpl).getOrThrow()
                        }
                        SovereignReportResponsePayload(
                            reportType = req.reportType,
                            summaryId = sum.summaryId,
                            vaultRevision = syncExporter.notifyVaultMutated("meeting_digest")
                        )
                    }
                    SovereignReportType.PRODUCTIVITY_BRIEF -> {
                        val segs = syncedContentDao.observeSegmentsWithTranscripts(300).first()
                        val mems = memoryDao.observeActiveMemories(300).first()
                        val tasks = memoryDao.observeTasks().first()
                        val ents = memoryDao.observeTopEntities(50).first()
                        val insights = SecondMindInsightsEngine.compute(segs, mems, tasks, ents)
                        val brief = memoryCoordinator.generateProductivityBrief(insights).getOrThrow()
                        SovereignReportResponsePayload(
                            reportType = req.reportType,
                            briefText = brief,
                            vaultRevision = syncExporter.currentRevision()
                        )
                    }
                    SovereignReportType.DAILY_EXECUTIVE_BRIEFING -> {
                        val report = DailyExecutiveBriefingEngine.generateReport(
                            nowMs = System.currentTimeMillis(),
                            commitments = executiveDao.getAllCommitments(300),
                            decisions = executiveDao.getAllDecisions(300),
                            opportunities = executiveDao.getAllOpportunities(200),
                            risks = executiveDao.getAllRisks(200),
                            financials = executiveDao.getAllFinancialRecords(200),
                            openQuestions = executiveDao.getAllOpenQuestions(200),
                            people = executiveGraphDao.getAllPeople(),
                            companies = executiveGraphDao.getAllCompanies(),
                            relationships = executiveGraphDao.getAllRelationships(300),
                            sessions = executiveDao.getRecentConversations(120),
                            evidenceReferences = executiveDao.getRecentEvidence(400)
                        )
                        val rev = syncExporter.notifyVaultMutated("daily_executive_briefing")
                        SovereignReportResponsePayload(
                            reportType = req.reportType,
                            briefText = report.markdownBody,
                            vaultRevision = rev
                        )
                    }
                }
            }
        }.fold(
            onSuccess = { resp ->
                buildAck(envelope.commandId, CommandType.SV_GENERATE_AI_REPORT, true, message = "Generated on Sovereign Vault", dataJson = json.encodeToString(resp))
            },
            onFailure = { err ->
                buildAck(envelope.commandId, CommandType.SV_GENERATE_AI_REPORT, false, ProtocolErrorCode.INTERNAL_ERROR, err.message ?: "Report generation failed")
            }
        )
    }

    private suspend fun handleSyncDelta(device: BluetoothDevice, envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<SovereignSyncDeltaRequestPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrDefault(SovereignSyncDeltaRequestPayload())

        val bundle = syncExporter.exportDelta(
            sinceRevision = req.sinceRevision,
            sinceTimestampMs = req.sinceTimestampMs,
            syncTier = req.syncTier,
            targetSessionId = req.targetSessionId
        )
        val totalItems = bundle.segments.size + bundle.memories.size + bundle.tasks.size +
            bundle.summaries.size + bundle.askHistory.size + bundle.commitments.size +
            bundle.decisions.size + bundle.opportunities.size + bundle.people.size +
            bundle.speakerTurns.size + bundle.bookmarks.size
        val plainBytes = json.encodeToString(bundle).toByteArray(Charsets.UTF_8)
        val payloadSha256 = ProtocolCrypto.sha256Hex(plainBytes)
        val gzipBytes = SovereignL2capFraming.gzipCompress(plainBytes)

        // Small & medium deltas (<= 12 KB GZIP, ~60 KB JSON) ride inline over 2M PHY GATT in <200ms
        // without churning ephemeral L2CAP CoC channels.
        if (gzipBytes.size <= 12_000) {
            val resp = SovereignSyncDeltaResponsePayload(
                latestRevision = bundle.latestRevision,
                transportMode = SyncTransportMode.GATT_CHUNKED,
                inlineGzipBase64 = Base64.encodeToString(gzipBytes, Base64.NO_WRAP),
                totalItemCount = totalItems,
                message = "Inline delta ready (${gzipBytes.size}B)",
                protocolVersion = 2,
                payloadSha256 = payloadSha256,
                syncTier = req.syncTier,
                hasMoreTranscripts = bundle.hasMoreTranscripts
            )
            return buildAck(envelope.commandId, CommandType.SV_SYNC_DELTA, true, dataJson = json.encodeToString(resp))
        }

        val cacheKey = "delta:${req.sinceRevision}:${req.syncTier.name}:${req.targetSessionId.orEmpty()}"
        l2capServer.cachePayloadForGattFallback(cacheKey, gzipBytes)
        val adapter = bluetoothAdapter
        val session = sessions[device.address]
        val keys = session?.sessionKeys
        val psm = if (req.preferL2cap && adapter != null && keys != null && session != null) {
            l2capServer.openChannelForSession(
                adapter = adapter,
                sessionEncryptionKey = keys.encryptionKey,
                sessionHmacKey = keys.hmacKey,
                sessionContext = session.sessionContext,
                requireAuth = true,
                precomputedDeltaKey = cacheKey,
                precomputedDeltaGzip = gzipBytes,
                companionKey = device.address
            )
        } else null

        val resp = SovereignSyncDeltaResponsePayload(
            latestRevision = bundle.latestRevision,
            transportMode = if (psm != null) SyncTransportMode.L2CAP_COC else SyncTransportMode.GATT_CHUNKED,
            l2capPsm = psm,
            totalItemCount = totalItems,
            message = if (psm != null) "L2CAP delta ready (${gzipBytes.size}B)" else "GATT fallback delta ready (${gzipBytes.size}B)",
            protocolVersion = 2,
            payloadSha256 = payloadSha256,
            syncTier = req.syncTier,
            hasMoreTranscripts = bundle.hasMoreTranscripts
        )
        return buildAck(envelope.commandId, CommandType.SV_SYNC_DELTA, true, dataJson = json.encodeToString(resp))
    }

    private suspend fun handleFetchAudioClip(device: BluetoothDevice, envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<SovereignFetchAudioRequestPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_FETCH_AUDIO_CLIP, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid audio fetch payload")
        }
        val segment = syncedContentDao.getSegment(req.segmentId) ?: return buildAck(
            envelope.commandId,
            CommandType.SV_FETCH_AUDIO_CLIP,
            false,
            ProtocolErrorCode.INVALID_ARGUMENT,
            "Clip not found on Sovereign Vault"
        )
        if (segment.audioDeleted) {
            return buildAck(
                envelope.commandId,
                CommandType.SV_FETCH_AUDIO_CLIP,
                false,
                ProtocolErrorCode.AUDIO_ALREADY_SHREDDED,
                "Raw audio was already shredded on Sovereign Vault (transcript preserved)."
            )
        }
        val wavRes = l2capServer.loadAudioClipWav(req.segmentId)
        if (wavRes.isFailure) {
            return buildAck(
                envelope.commandId,
                CommandType.SV_FETCH_AUDIO_CLIP,
                false,
                ProtocolErrorCode.STORAGE_FULL,
                wavRes.exceptionOrNull()?.message ?: "Audio unavailable"
            )
        }
        val wavBytes = wavRes.getOrThrow()
        val adapter = bluetoothAdapter
        val session = sessions[device.address]
        val keys = session?.sessionKeys
        val psm = if (req.preferL2cap && adapter != null && keys != null && session != null) {
            l2capServer.openChannelForSession(
                adapter = adapter,
                sessionEncryptionKey = keys.encryptionKey,
                sessionHmacKey = keys.hmacKey,
                sessionContext = session.sessionContext,
                requireAuth = true,
                companionKey = device.address
            )
        } else null

        val resp = SovereignFetchAudioResponsePayload(
            segmentId = req.segmentId,
            transportMode = if (psm != null) SyncTransportMode.L2CAP_COC else SyncTransportMode.GATT_CHUNKED,
            l2capPsm = psm,
            wavSizeBytes = wavBytes.size.toLong(),
            sha256Checksum = segment.checksum,
            message = if (psm != null) "L2CAP audio stream ready" else "GATT chunk fallback ready"
        )
        return buildAck(envelope.commandId, CommandType.SV_FETCH_AUDIO_CLIP, true, dataJson = json.encodeToString(resp))
    }

    private suspend fun handleFetchChunkFallback(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<FetchSegmentChunkRequestPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.FETCH_SEGMENT_CHUNK, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid chunk request")
        }
        val res = l2capServer.readChunkForGattFallback(req.segmentId, req.byteOffset, req.maxBytes)
        if (res.isFailure) {
            return buildAck(envelope.commandId, CommandType.FETCH_SEGMENT_CHUNK, false, ProtocolErrorCode.INTERNAL_ERROR, res.exceptionOrNull()?.message ?: "Chunk unavailable")
        }
        val (slice, total, eof) = res.getOrThrow()
        val resp = FetchSegmentChunkResponsePayload(
            segmentId = req.segmentId,
            byteOffset = req.byteOffset,
            totalBytes = total,
            eof = eof,
            dataBase64 = Base64.encodeToString(slice, Base64.NO_WRAP)
        )
        return buildAck(envelope.commandId, CommandType.FETCH_SEGMENT_CHUNK, true, dataJson = json.encodeToString(resp))
    }

    private fun pushAskStreamEvent(device: BluetoothDevice, event: SovereignAskStreamEventPayload) {
        val session = sessions[device.address] ?: return
        if (session.sessionKeys == null || !session.cccdSubscriptions.contains(BleProtocolConstants.CHAR_STATUS_UUID)) return
        val env = ProtocolEnvelope(
            flags = ProtocolEnvelope.FLAG_AUTHENTICATED,
            msgType = BleMessageType.STATUS_EVENT,
            opCode = StatusEventType.SV_ASK_STREAM_EVENT.opCode,
            commandId = UUID.randomUUID().toString(),
            sequenceNumber = 0L,
            timestampMs = System.currentTimeMillis(),
            ttlMs = 30_000,
            payload = json.encodeToString(event).toByteArray(Charsets.UTF_8)
        )
        enqueueEnvelopeNotification(device, charStatus, env, encryptIfSessionReady = true)
    }

    private fun sendAck(
        device: BluetoothDevice,
        commandId: String,
        commandType: CommandType,
        success: Boolean,
        errorCode: ProtocolErrorCode = ProtocolErrorCode.NONE,
        message: String = "",
        dataJson: String? = null,
        encryptPayload: Boolean
    ) {
        sendAckPayload(device, buildAck(commandId, commandType, success, errorCode, message, dataJson), encryptPayload)
    }

    private fun sendAckPayload(device: BluetoothDevice, ack: AcknowledgementPayload, encryptPayload: Boolean) {
        val hasSession = sessions[device.address]?.sessionKeys != null
        val env = ProtocolEnvelope(
            flags = if (hasSession) ProtocolEnvelope.FLAG_AUTHENTICATED else 0,
            msgType = BleMessageType.ACK,
            opCode = ack.commandType.opCode,
            commandId = ack.commandId,
            sequenceNumber = 0L,
            timestampMs = System.currentTimeMillis(),
            ttlMs = 20_000,
            payload = json.encodeToString(ack).toByteArray(Charsets.UTF_8)
        )
        enqueueEnvelopeNotification(device, charAck, env, encryptIfSessionReady = encryptPayload, highPriority = true)
    }

    private fun buildAck(
        commandId: String,
        commandType: CommandType,
        success: Boolean,
        errorCode: ProtocolErrorCode = ProtocolErrorCode.NONE,
        message: String = "",
        dataJson: String? = null
    ) = AcknowledgementPayload(
        commandId = commandId,
        commandType = commandType,
        success = success,
        errorCode = errorCode,
        message = message,
        serverTimeMs = System.currentTimeMillis(),
        dataJson = dataJson
    )

    private fun buildDeviceInfo(includeSensitiveFields: Boolean = true): DeviceInfoPayload {
        val identity = credentialsStore.getOrCreateIdentity()
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.2.2"
        }.getOrDefault("1.2.2")
        return DeviceInfoPayload(
            deviceId = identity.serverDeviceId,
            deviceName = identity.serverDeviceName,
            firmwareVersion = versionName,
            protocolVersion = BleProtocolConstants.PROTOCOL_VERSION,
            pairedDeviceId = if (includeSensitiveFields) identity.pairedClientDeviceId else null,
            l2capSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
            maxMtuHint = BleChunkFraming.MAX_GATT_VALUE_BYTES,
            manufacturer = if (includeSensitiveFields) Build.MANUFACTURER else "",
            model = if (includeSensitiveFields) Build.MODEL else "",
            androidSdk = if (includeSensitiveFields) Build.VERSION.SDK_INT else 0,
            peerRole = PeerRoleType.SOVEREIGN_VAULT
        )
    }

    private suspend fun buildLiveStatusPayload(): SovereignLiveStatusPayload {
        val cap = stateMachine.captureSnapshot.value
        val pipe = pipelineCoordinator.pipelineSnapshot.value
        val sv = sovereignSettingsRepo.getSettings()
        val pri = primarySettingsRepo.getSettings()
        val tierSnapshot = deviceTierManager.snapshot.value
        val installedModels = localModelRegistry.models.value
        val hasInstalledLlm = installedModels.any { it.spec.category == ModelCategory.LLM && it.isPresent }
        val hasInstalledAsr = installedModels.any { it.spec.category == ModelCategory.ASR && it.isPresent }
        val activeLlmModelName = tierSnapshot.activeLlmModelId
            ?: pri.preferredLlmModelId.takeIf { it != "auto" && hasInstalledLlm }
            ?: installedModels.firstOrNull { it.spec.category == ModelCategory.LLM && it.isPresent }?.spec?.id
        val localAiReady = tierSnapshot.llmResident || tierSnapshot.asrResident || hasInstalledAsr || hasInstalledLlm
        val localAiStatusLabel = buildString {
            append(tierSnapshot.activeProfile.label.substringBefore(" •"))
            append(" · ")
            if (tierSnapshot.llmResident && tierSnapshot.activeLlmModelId != null) {
                append(tierSnapshot.activeLlmModelId)
            } else if (tierSnapshot.asrResident && tierSnapshot.activeAsrBackend != null) {
                append("${tierSnapshot.activeAsrBackend.displayName} Ready")
            } else if (hasInstalledAsr || hasInstalledLlm) {
                append(tierSnapshot.statusLabel)
            } else {
                append("Models Not Sideloaded")
            }
            append(" (${tierSnapshot.totalPssMb}MB)")
        }

        val (battPct, charging) = readBattery()
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.currentThermalStatus ?: 0
        } else 0
        val stat = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()
        val freeBytes = stat?.availableBytes ?: 0L
        val totalBytes = stat?.totalBytes ?: 0L

        val segs = syncedContentDao.observeSegmentsWithTranscripts(300).first()
        val totalClips = syncedContentDao.observeTotalSyncedCount().first()
        val pendingAsr = syncedContentDao.observePendingAsrCount().first()
        val activeChunks = syncedContentDao.observeActiveAudioChunkCount().first()
        val activeBytes = syncedContentDao.observeActiveAudioBytes().first()
        val failedAsr = segs.count { it.segment.asrStatus == AsrProcessingStatus.FAILED }

        return SovereignLiveStatusPayload(
            captureStateName = cap.state.name,
            sessionId = cap.sessionId,
            sessionClipsCount = cap.sessionClipsCount,
            inputDeviceName = cap.inputDeviceName,
            vadBackendLabel = cap.vadBackendLabel,
            interruptionReason = cap.interruptionReason,
            captureError = cap.lastError,
            isTranscribing = pipe.isTranscribing,
            isExtracting = pipe.isExtracting,
            activeSegmentSequence = pipe.activeSegmentSequence,
            queuedCount = pipe.queuedCount,
            lastProviderUsed = pipe.lastProviderUsed,
            pipelineBackoffMessage = pipe.backoffMessage,
            pipelineError = pipe.lastError,
            localAiStatusLabel = localAiStatusLabel,
            localAiReady = localAiReady,
            activeLlmModelName = activeLlmModelName,
            asrBackendId = pri.asrBackendId.wireId,
            asrScriptName = pri.asrScriptMode.name,
            asrLanguageName = pri.asrLanguageMode.name,
            llmProviderName = pri.llmProviderType.name,
            autoTranscribe = pri.autoTranscribeSynced,
            autoExtractMemory = pri.autoExtractMemory,
            audioRetentionPolicyName = pri.audioRetentionPolicy.name,
            vadThreshold = sv.vadThreshold,
            silenceTimeoutMs = sv.silenceTimeoutMs,
            maxSegmentDurationMs = sv.maxSegmentDurationMs,
            audioSourceName = sv.audioSource.name,
            useStreamingAsr = sv.useStreamingAsr,
            privacyKillSwitch = sv.privacyKillSwitch,
            vaultTabEnabled = sv.vaultTabEnabled,
            batteryPct = battPct,
            isCharging = charging,
            thermalStatus = thermal,
            freeStorageBytes = freeBytes,
            totalStorageBytes = totalBytes,
            totalClipsCount = totalClips,
            pendingAsrCount = pendingAsr,
            failedAsrCount = failedAsr,
            activeAudioChunkCount = activeChunks,
            activeAudioBytes = activeBytes,
            vaultRevision = syncExporter.currentRevision(),
            timestampMs = System.currentTimeMillis(),
            activeCaptureModeName = cap.captureMode.name,
            activeCaptureTitle = cap.captureTitle.ifBlank { null },
            activeRecordingStateName = when (cap.state) {
                SovereignCaptureState.LISTENING,
                SovereignCaptureState.SPEECH_DETECTED,
                SovereignCaptureState.TRAILING_SILENCE -> "RECORDING"
                SovereignCaptureState.PAUSED_STANDBY,
                SovereignCaptureState.PLAYBACK_GATED,
                SovereignCaptureState.AUDIO_SILENCED -> "PAUSED"
                SovereignCaptureState.WAITING_FOR_USER_ACTION -> "WAITING_FOR_USER_ACTION"
                SovereignCaptureState.STARTING -> "STARTING"
                else -> "IDLE"
            },
            waitingForUserActionReason = cap.waitingReason,
            waitingForUserActionModeName = if (cap.state == SovereignCaptureState.WAITING_FOR_USER_ACTION) cap.captureMode.name else null,
            waitingForUserActionTitle = if (cap.state == SovereignCaptureState.WAITING_FOR_USER_ACTION) cap.captureTitle.ifBlank { null } else null,
            activeSessionStartedAtMs = cap.startedAtMs.takeIf { it > 0L },
            micPermissionGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            lastFinalizedSessionId = sessionManager.completedMeetingSessionId.value,
            importedIphonePendingCount = segs.count {
                (it.segment.sourceDeviceId.startsWith("iphone", ignoreCase = true) || it.segment.sessionId.startsWith("ip_")) &&
                    (it.segment.asrStatus == AsrProcessingStatus.PENDING || it.segment.asrStatus == AsrProcessingStatus.PROCESSING)
            },
            pipelineStageName = pipe.currentStageName,
            estimatedQueueSecondsRemaining = pipe.estimatedSecondsRemaining,
            thermalPaused = pipe.thermalPaused,
            activeSessionBookmarkCount = cap.sessionId?.let { runCatching { sessionBookmarkDao.countForSession(it) }.getOrDefault(0) } ?: 0,
            pipelineQueueItems = pipe.queueItems,
            textModelLoaded = tierSnapshot.llmResident,
            loadedTextModelId = if (tierSnapshot.llmResident) tierSnapshot.activeLlmModelId else null,
            asrModelLoaded = tierSnapshot.asrResident,
            embeddingModelLoaded = tierSnapshot.embeddingResident
        )
    }

    private suspend fun handleManageModel(envelope: ProtocolEnvelope): AcknowledgementPayload {
        val req = runCatching {
            json.decodeFromString<SovereignModelActionRequestPayload>(envelope.payload.toString(Charsets.UTF_8))
        }.getOrElse {
            return buildAck(envelope.commandId, CommandType.SV_MANAGE_MODEL, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid model action payload")
        }

        val message: String = when (req.action) {
            SovereignModelAction.LOAD_MODEL -> {
                val id = req.modelId?.trim().orEmpty()
                val status = localModelRegistry.getStatus(id)
                    ?: return buildAck(envelope.commandId, CommandType.SV_MANAGE_MODEL, false, ProtocolErrorCode.INVALID_ARGUMENT, "Unknown model '$id'")
                val file = status.resolvedFile
                    ?: return buildAck(envelope.commandId, CommandType.SV_MANAGE_MODEL, false, ProtocolErrorCode.INVALID_ARGUMENT, "${status.spec.displayName} is not downloaded yet")
                val res: Result<Long> = when (status.spec.category) {
                    ModelCategory.LLM -> {
                        primarySettingsRepo.setPreferredLlmModelId(status.spec.id)
                        val t0 = SystemClock.elapsedRealtime()
                        deviceTierManager.ensureLlmReady(isNightDeepBrief = false).map {
                            (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
                        }
                    }
                    ModelCategory.ASR -> {
                        val backend = AsrBackendId.fromWireId(status.spec.id)
                        primarySettingsRepo.setAsrBackendId(backend)
                        asrEngine.preloadBackend(backend)
                    }
                    ModelCategory.EMBEDDINGS -> {
                        val backend = EmbeddingBackendId.fromWireId(status.spec.id)
                        primarySettingsRepo.setEmbeddingBackendId(backend)
                        embeddingEngine.load(backend, file)
                    }
                    ModelCategory.SPEAKER -> Result.success(0L)
                }
                if (res.isFailure) {
                    return buildAck(
                        envelope.commandId,
                        CommandType.SV_MANAGE_MODEL,
                        false,
                        ProtocolErrorCode.INTERNAL_ERROR,
                        res.exceptionOrNull()?.message ?: "Failed loading ${status.spec.displayName}"
                    )
                }
                deviceTierManager.refreshTelemetry()
                "Loaded ${status.spec.displayName} in ${res.getOrDefault(0L)}ms"
            }
            SovereignModelAction.LOAD_ALL_MODELS -> {
                val res = deviceTierManager.ensureAllInstalledModelsLoaded(
                    reason = "Companion Load All",
                    isAutomatic = false
                )
                if (res.loadedCount == 0 && res.failedMessages.isNotEmpty()) {
                    return buildAck(
                        envelope.commandId,
                        CommandType.SV_MANAGE_MODEL,
                        false,
                        ProtocolErrorCode.INTERNAL_ERROR,
                        res.failedMessages.first()
                    )
                }
                when {
                    res.loadedCount > 0 && res.failedMessages.isNotEmpty() ->
                        "Loaded ${res.loadedCount} model(s); failed: ${res.failedMessages.first()}"
                    res.loadedCount > 0 ->
                        "Loaded ${res.loadedCount} model(s) on Vault"
                    res.alreadyLoadedCount > 0 ->
                        "All installed models already loaded"
                    else ->
                        "No local models downloaded on Vault yet"
                }
            }
            SovereignModelAction.UNLOAD_MODEL -> {
                val id = req.modelId?.trim().orEmpty()
                val status = localModelRegistry.getStatus(id)
                when (status?.spec?.category) {
                    ModelCategory.LLM -> {
                        llmEngine.cancelActiveGeneration()
                        if (llmEngine.isLoaded() && (id.isEmpty() || llmEngine.activeModelId().equals(id, ignoreCase = true))) {
                            llmEngine.unload()
                        }
                    }
                    ModelCategory.ASR -> asrEngine.unloadStandbyBackends(except = null)
                    ModelCategory.EMBEDDINGS -> embeddingEngine.unload()
                    ModelCategory.SPEAKER -> Unit
                    null -> deviceTierManager.releaseTransientModelsImmediately("Remote model unload")
                }
                deviceTierManager.refreshTelemetry()
                "Unloaded ${status?.spec?.displayName ?: id} from Vault RAM"
            }
            SovereignModelAction.UNLOAD_ALL_TRANSIENT -> {
                deviceTierManager.releaseTransientModelsImmediately("Released remotely from iOS companion")
                "Released Vault LLM & Embedding RAM"
            }
            SovereignModelAction.DOWNLOAD_MODEL -> {
                val id = req.modelId?.trim().orEmpty()
                val res = modelDownloadManager.enqueueDownload(id, customUrlOverride = req.value)
                if (res.isFailure) {
                    return buildAck(
                        envelope.commandId,
                        CommandType.SV_MANAGE_MODEL,
                        false,
                        ProtocolErrorCode.INVALID_ARGUMENT,
                        res.exceptionOrNull()?.message ?: "Unable to start download"
                    )
                }
                res.getOrDefault("Queued download")
            }
            SovereignModelAction.DOWNLOAD_RECOMMENDED_PACK -> {
                val snap = deviceTierManager.snapshot.value
                val count = modelDownloadManager.enqueueRecommendedPack(
                    isTier2 = snap.activeProfile.isModeA,
                    detectedRamGb = snap.detectedRamGb
                )
                if (count > 0) "Queued $count recommended model(s) on Vault" else "Recommended pack already installed"
            }
            SovereignModelAction.DOWNLOAD_ALL_MISSING -> {
                val count = modelDownloadManager.enqueueDownloadAllMissing(includeGated = primaryCredentialsStore.hasHuggingFaceToken())
                if (count > 0) "Queued $count missing model(s) on Vault" else "All unlocked models already installed"
            }
            SovereignModelAction.CANCEL_DOWNLOAD -> {
                val id = req.modelId?.trim().orEmpty()
                if (id.isEmpty()) {
                    modelDownloadManager.cancelAllDownloads()
                    "Cancelled all Vault downloads"
                } else {
                    modelDownloadManager.cancelDownload(id)
                    "Cancelled download for $id"
                }
            }
            SovereignModelAction.DELETE_MODEL -> {
                val id = req.modelId?.trim().orEmpty()
                val status = localModelRegistry.getStatus(id)
                if (status != null) {
                    when (status.spec.category) {
                        ModelCategory.LLM -> if (llmEngine.activeModelId().equals(id, ignoreCase = true)) llmEngine.unload()
                        ModelCategory.ASR -> if (asrEngine.activeBackendId()?.wireId == id) asrEngine.unloadStandbyBackends(except = null)
                        ModelCategory.EMBEDDINGS -> if (embeddingEngine.activeBackendId.wireId == id) embeddingEngine.unload()
                        ModelCategory.SPEAKER -> Unit
                    }
                }
                val res = localModelRegistry.deleteModel(id)
                if (res.isFailure) {
                    return buildAck(envelope.commandId, CommandType.SV_MANAGE_MODEL, false, ProtocolErrorCode.INTERNAL_ERROR, res.exceptionOrNull()?.message ?: "Delete failed")
                }
                deviceTierManager.refreshTelemetry()
                "Deleted $id from Vault storage"
            }
            SovereignModelAction.SET_PREFERRED_LLM -> {
                val value = req.value ?: req.modelId ?: "auto"
                primarySettingsRepo.setPreferredLlmModelId(value)
                deviceTierManager.refreshTelemetry()
                "Set preferred LLM to $value"
            }
            SovereignModelAction.SET_EMBEDDING_BACKEND -> {
                val raw = req.value ?: req.modelId ?: EmbeddingBackendId.EMBEDDING_GEMMA_2.wireId
                val backend = EmbeddingBackendId.fromWireId(raw)
                primarySettingsRepo.setEmbeddingBackendId(backend)
                deviceTierManager.refreshTelemetry()
                "Set embedding backend to ${backend.displayName}"
            }
            SovereignModelAction.SET_DEVICE_TIER_OVERRIDE -> {
                val raw = req.value.orEmpty()
                val override = runCatching { DeviceTierOverride.valueOf(raw) }.getOrNull()
                    ?: return buildAck(envelope.commandId, CommandType.SV_MANAGE_MODEL, false, ProtocolErrorCode.INVALID_ARGUMENT, "Invalid tier '$raw'")
                primarySettingsRepo.setDeviceTierOverride(override)
                deviceTierManager.refreshTelemetry()
                "Set Vault tier override to ${override.displayName}"
            }
            SovereignModelAction.SET_HF_TOKEN -> {
                primaryCredentialsStore.setHuggingFaceToken(req.value)
                if (primaryCredentialsStore.hasHuggingFaceToken()) "Saved encrypted HF token on Vault" else "Cleared HF token on Vault"
            }
            SovereignModelAction.SET_AUTO_LOAD_ALL_MODELS -> {
                val enabled = req.value.equals("true", ignoreCase = true) || req.value == "1"
                primarySettingsRepo.setAutoLoadAllModels(enabled)
                if (enabled) {
                    deviceTierManager.triggerAutoLoadAllAsync("Companion enabled auto-load")
                }
                "Auto-Load All Models ${if (enabled) "enabled" else "disabled"} on Vault"
            }
        }

        val modelsState = buildModelsStatePayload()
        authenticatedStatusSessions().forEach { session ->
            pushLiveStatus(session.device)
        }
        return buildAck(
            envelope.commandId,
            CommandType.SV_MANAGE_MODEL,
            true,
            message = message,
            dataJson = json.encodeToString(modelsState)
        )
    }

    private suspend fun buildModelsStatePayload(): SovereignModelsStatePayload {
        val tier = deviceTierManager.snapshot.value
        val pri = primarySettingsRepo.getSettings()
        val catalog = localModelRegistry.models.value.ifEmpty { localModelRegistry.refreshSync() }
        val dlMap = modelDownloadManager.downloads.value
        val freeBytes = runCatching { StatFs(context.filesDir.absolutePath).availableBytes }.getOrDefault(0L)

        val items = catalog.map { st ->
            val spec = st.spec
            val isLoaded = when (spec.category) {
                ModelCategory.LLM -> tier.llmResident && tier.activeLlmModelId.equals(spec.id, ignoreCase = true)
                ModelCategory.ASR -> tier.asrResident && tier.activeAsrBackend?.wireId.equals(spec.id, ignoreCase = true)
                ModelCategory.EMBEDDINGS -> tier.embeddingResident && tier.activeEmbeddingModelId.equals(spec.id, ignoreCase = true)
                ModelCategory.SPEAKER -> tier.speakerResident && st.isPresent
            }
            val dl = dlMap[spec.id]
            RemoteModelItemDto(
                modelId = spec.id,
                categoryName = spec.category.name,
                displayName = spec.displayName,
                recommendedTier = spec.recommendedTier,
                isPresent = st.isPresent,
                isLoaded = isLoaded,
                sizeBytes = st.sizeBytes,
                approxDownloadMb = spec.approxDownloadSizeMb,
                requiresHfToken = spec.requiresHfToken,
                isVirtualSharedLlm = spec.isVirtualSharedLlm,
                downloadState = dl?.state?.name ?: "IDLE",
                downloadProgress = dl?.progressFraction ?: 0f,
                bytesDownloaded = dl?.bytesDownloaded ?: 0L,
                totalBytes = dl?.totalBytes ?: 0L,
                errorMessage = dl?.errorMessage,
                supportsThinking = spec.supportsThinking
            )
        }

        return SovereignModelsStatePayload(
            activeProfileLabel = tier.activeProfile.label,
            tierOverrideName = tier.tierOverride.name,
            detectedRamGb = tier.detectedRamGb,
            totalPssMb = tier.totalPssMb,
            hardPssLimitMb = tier.activeProfile.hardPssLimitMb,
            freeStorageBytes = freeBytes,
            preferredLlmModelId = pri.preferredLlmModelId,
            activeAsrBackendId = pri.asrBackendId.wireId,
            activeEmbeddingBackendId = pri.embeddingBackendId.wireId,
            hasHfToken = primaryCredentialsStore.hasHuggingFaceToken(),
            activeDownloadCount = dlMap.values.count { it.state.isActive },
            autoLoadAllModels = pri.autoLoadAllModels,
            models = items,
            timestampMs = System.currentTimeMillis()
        )
    }

    private fun readBattery(): Pair<Int, Boolean> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return -1 to false
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) (level * 100) / scale else -1
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }

    private fun isAppVisibleInForeground(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null && !pm.isInteractive) return false
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun postTapToArmNotification() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            ARM_PROMPT_CHANNEL_ID,
            "Sovereign Remote Arm Prompt",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts when your Primary phone requests starting a stopped Sovereign Vault microphone"
        }
        nm.createNotificationChannel(channel)
        val openIntent = PendingIntent.getActivity(
            context,
            3020,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_ARM_SOVEREIGN_MIC, true)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(context, ARM_PROMPT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Tap to Start Sovereign Vault Mic")
            .setContentText("Your paired phone requested live listening. Tap once to start (use Pause Mic for instant remote resume).")
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        nm.notify(3021, notif)
    }

    private fun mapCaptureStateToLegacyRecorderState(name: String): RecorderState = when (name) {
        "LISTENING" -> RecorderState.ACTIVE_LISTENING
        "SPEECH_DETECTED" -> RecorderState.SPEECH_DETECTED
        "TRAILING_SILENCE" -> RecorderState.SILENCE
        "PAUSED_STANDBY" -> RecorderState.ARMED
        "AUDIO_SILENCED" -> RecorderState.AUDIO_SILENCED
        "PRIVACY_DISABLED" -> RecorderState.DISABLED
        "ERROR" -> RecorderState.ERROR
        else -> RecorderState.IDLE
    }

    private fun registerBtReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        ContextCompat.registerReceiver(context, btReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        receiverRegistered = true
    }

    private fun unregisterBtReceiver() {
        if (!receiverRegistered) return
        runCatching { context.unregisterReceiver(btReceiver) }
        receiverRegistered = false
    }

    companion object {
        private const val TAG = "SovereignBleHost"
        private const val ARM_PROMPT_CHANNEL_ID = "sovereign_arm_prompt"
        private const val MAX_CONCURRENT_COMPANIONS = 4
    }
}
