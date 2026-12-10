package com.personalai.primary.sovereign

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.personalai.primary.MainActivity
import com.personalai.primary.audio.AudioPlaybackHelper
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.speaker.MeetingIntelligenceCoordinator
import com.personalai.protocol.RecorderConfigPayload
import com.personalai.recorder.audio.CompletedSpeechSegment
import com.personalai.recorder.audio.SegmentCloseReason
import com.personalai.recorder.audio.SegmenterPhase
import com.personalai.recorder.audio.SpeechSegmenter
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Dedicated `microphone` Foreground Service exclusively for Role #3 (**Sovereign Vault**).
 * Runs Silero ONNX VAD speech capture on an isolated audio thread while feeding sealed segments
 * non-blockingly into [SovereignPipelineCoordinator] for standalone in-app AI processing.
 *
 * Strictly user-initiated from foreground UI; never starts silently in the background.
 */
@AndroidEntryPoint
class SovereignVaultService : LifecycleService() {

    @Inject lateinit var stateMachine: SovereignStateMachine
    @Inject lateinit var capturer: SovereignAudioCapturer
    @Inject lateinit var pipelineCoordinator: SovereignPipelineCoordinator
    @Inject lateinit var sovereignSettingsRepo: SovereignSettingsRepository
    @Inject lateinit var audioPlaybackHelper: AudioPlaybackHelper
    @Inject lateinit var executiveDao: ExecutiveIntelligenceDao
    @Inject lateinit var meetingCoordinator: MeetingIntelligenceCoordinator

    private var activeSessionId: String? = null
    private var speechSegmenter: SpeechSegmenter? = null
    private var currentConfig: RecorderConfigPayload = RecorderConfigPayload()

    private var audioCollectorJob: Job? = null
    private var segmentConsumerJob: Job? = null
    private var playbackObserverJob: Job? = null
    private var settingsObserverJob: Job? = null
    private var notificationObserverJob: Job? = null

    private var segmentChannel = Channel<CompletedSpeechSegment>(capacity = 32)
    private val stopping = AtomicBoolean(false)
    @Volatile
    private var lastMeterEmitElapsedMs = 0L

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                lifecycleScope.launch { stopSessionAndSelf() }
            }
            ACTION_PAUSE_STANDBY -> {
                lifecycleScope.launch { pauseToStandby() }
            }
            ACTION_RESUME -> {
                lifecycleScope.launch { resumeFromStandby() }
            }
            ACTION_START, null -> {
                val modeName = intent?.getStringExtra(EXTRA_CAPTURE_MODE)
                val mode = runCatching { CaptureMode.valueOf(modeName.orEmpty()) }.getOrDefault(CaptureMode.AMBIENT)
                val title = intent?.getStringExtra(EXTRA_CAPTURE_TITLE).orEmpty().trim()
                val category = intent?.getStringExtra(EXTRA_MEETING_CATEGORY).orEmpty().trim()
                val participantsCsv = intent?.getStringExtra(EXTRA_MEETING_PARTICIPANTS_CSV).orEmpty().trim()
                val consent = intent?.getBooleanExtra(EXTRA_CONSENT_CONFIRMED, true) ?: true
                startSovereignCapture(mode, title, category, participantsCsv, consent)
            }
        }
        return START_NOT_STICKY
    }

    private fun startSovereignCapture(
        captureMode: CaptureMode = CaptureMode.AMBIENT,
        captureTitle: String = "",
        meetingCategory: String = "",
        participantsCsv: String = "",
        consentConfirmed: Boolean = true
    ) {
        val curState = stateMachine.captureSnapshot.value.state
        if (activeSessionId != null && curState.isActiveSession) {
            if (curState == SovereignCaptureState.PAUSED_STANDBY) {
                lifecycleScope.launch { resumeFromStandby() }
            }
            return
        }
        stopping.set(false)

        if (!hasMicPermission()) {
            stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred("Microphone permission is required to listen."))
            stopSelf()
            return
        }

        val sessionId = "sv_${UUID.randomUUID()}"
        stateMachine.dispatch(
            SovereignCaptureEvent.SessionStarting(
                sessionId = sessionId,
                captureMode = captureMode,
                captureTitle = captureTitle,
                meetingCategory = meetingCategory,
                participantsCsv = participantsCsv,
                consentConfirmed = consentConfirmed
            )
        )

        try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                fgsType
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Microphone FGS denied by Android OS: ${e.message}")
            val raw = e.message.orEmpty()
            val friendly = if (raw.contains("eligible state", ignoreCase = true) ||
                raw.contains("FOREGROUND_SERVICE_MICROPHONE", ignoreCase = true)
            ) {
                "Android requires opening Sunbo on this phone once to start the mic. Use Pause Mic (Standby) for instant remote resume."
            } else {
                "Microphone permission or foreground access was denied. Tap Start Listening while Sunbo is open."
            }
            stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred(friendly))
            stopSelf()
            return
        } catch (e: Throwable) {
            Log.w(TAG, "Unable to start foreground capture: ${e.message}")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred("Android requires tapping Start Listening while Sunbo is open."))
            } else {
                stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred("Unable to start live listening. Tap Start Listening again."))
            }
            stopSelf()
            return
        }

        lifecycleScope.launch {
            val svSettings = sovereignSettingsRepo.getSettings()
            if (svSettings.privacyKillSwitch) {
                stateMachine.dispatch(SovereignCaptureEvent.PrivacyDisabledChanged(true))
                stopSessionAndSelf()
                return@launch
            }

            if (!hasEnoughFreeStorage(svSettings.minFreeStorageMb)) {
                stateMachine.dispatch(
                    SovereignCaptureEvent.ErrorOccurred("Storage below ${svSettings.minFreeStorageMb} MB safety floor.")
                )
                stopSessionAndSelf()
                return@launch
            }

            val batteryPct = readBatteryPct()
            if (batteryPct in 0 until svSettings.minBatteryPct && !isDeviceCharging()) {
                stateMachine.dispatch(
                    SovereignCaptureEvent.ErrorOccurred("Battery critically low ($batteryPct%). Connect charger to continue.")
                )
                stopSessionAndSelf()
                return@launch
            }

            currentConfig = svSettings.toRecorderConfig()
            activeSessionId = sessionId
            val nowMs = System.currentTimeMillis()
            runCatching {
                if (captureMode == CaptureMode.MEETING) {
                    meetingCoordinator.ensureSessionCreatedForMeeting(
                        sessionId = sessionId,
                        title = captureTitle.ifBlank { "Meeting" },
                        category = meetingCategory,
                        participantsCsv = participantsCsv,
                        consentConfirmed = consentConfirmed
                    )
                } else {
                    executiveDao.upsertConversationSession(
                        ConversationSessionEntity(
                            sessionId = sessionId,
                            captureMode = captureMode,
                            title = captureTitle,
                            category = meetingCategory,
                            participantsCsv = participantsCsv,
                            consentConfirmed = consentConfirmed,
                            preserveAudio = false,
                            createdAtMs = nowMs,
                            updatedAtMs = nowMs
                        )
                    )
                }
            }
            speechSegmenter = SpeechSegmenter(sessionId = sessionId, config = currentConfig)
            segmentChannel = Channel(capacity = 32)

            startSegmentConsumer()
            startPlaybackEchoGuard()
            startNotificationObserver()

            val startRes = capturer.startCapture(currentConfig)
            if (startRes.isFailure) {
                val msg = startRes.exceptionOrNull()?.message ?: "Unable to initialize microphone"
                stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred(msg))
                stopSessionAndSelf()
                return@launch
            }

            stateMachine.dispatch(SovereignCaptureEvent.ListeningActive)
            startAudioEventCollector(sessionId)
            startSettingsObserver()
            pipelineCoordinator.recoverInterruptedAndDrain()
        }
    }

    private fun startAudioEventCollector(sessionId: String) {
        audioCollectorJob?.cancel()
        val handler = CoroutineExceptionHandler { _, throwable ->
            Log.e(TAG, "Audio collector error: ${throwable.message}", throwable)
            lifecycleScope.launch {
                stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred(throwable.message ?: "Capture error"))
                stopSessionAndSelf()
            }
        }
        audioCollectorJob = lifecycleScope.launch(Dispatchers.Default + handler) {
            capturer.events.collect { event ->
                when (event) {
                    is SovereignAudioEvent.Frame -> {
                        val segmenter = speechSegmenter ?: return@collect
                        val step = segmenter.onFrame(
                            pcm16 = event.samples,
                            speechProbability = event.vadProbability,
                            frameStartTimestampMs = event.timestampMs
                        )
                        val nowElapsed = SystemClock.elapsedRealtime()
                        if (nowElapsed - lastMeterEmitElapsedMs >= 95L) {
                            lastMeterEmitElapsedMs = nowElapsed
                            stateMachine.updateLiveMeter(
                                audioLevelDb = event.audioLevelDb,
                                vadProbability = event.vadProbability,
                                activeSegmentDurationMs = step.activeDurationMs
                            )
                        }

                        when (step.phase) {
                            SegmenterPhase.SPEECH_ACTIVE -> {
                                if (stateMachine.captureSnapshot.value.state != SovereignCaptureState.SPEECH_DETECTED) {
                                    stateMachine.dispatch(SovereignCaptureEvent.SpeechStarted)
                                }
                            }
                            SegmenterPhase.TRAILING_SILENCE -> {
                                if (stateMachine.captureSnapshot.value.state != SovereignCaptureState.TRAILING_SILENCE) {
                                    stateMachine.dispatch(SovereignCaptureEvent.TrailingSilenceStarted)
                                }
                            }
                            SegmenterPhase.LISTENING -> {
                                val st = stateMachine.captureSnapshot.value.state
                                if (st == SovereignCaptureState.SPEECH_DETECTED || st == SovereignCaptureState.TRAILING_SILENCE) {
                                    stateMachine.dispatch(SovereignCaptureEvent.ListeningActive)
                                }
                            }
                        }

                        step.completedSegment?.let { completed ->
                            stateMachine.dispatch(SovereignCaptureEvent.SegmentSealed)
                            val sendRes = segmentChannel.trySend(completed)
                            if (sendRes.isFailure) {
                                // Channel saturated — fallback to IO launch so we never drop speech.
                                lifecycleScope.launch(Dispatchers.IO) {
                                    runCatching {
                                        pipelineCoordinator.ingestCapturedSegment(
                                            segment = completed,
                                            sampleRateHz = currentConfig.sampleRateHz,
                                            channels = currentConfig.channels
                                        )
                                    }
                                }
                            }
                        }
                    }

                    is SovereignAudioEvent.SilencedChanged -> {
                        if (event.isSilenced) {
                            flushCurrentSegmentAsync(SegmentCloseReason.INTERRUPTED)
                            stateMachine.dispatch(SovereignCaptureEvent.AudioSilenced("Microphone paused by another app or call"))
                        } else {
                            if (hasMicPermission()) {
                                stateMachine.dispatch(SovereignCaptureEvent.AudioUnsilenced)
                            }
                        }
                    }

                    is SovereignAudioEvent.InputDeviceChanged -> {
                        val cur = stateMachine.captureSnapshot.value
                        stateMachine.updateDeviceInfo(
                            inputDeviceName = event.deviceName,
                            vadBackendLabel = cur.vadBackendLabel,
                            vadFallbackReason = cur.vadFallbackReason
                        )
                    }

                    is SovereignAudioEvent.VadBackendResolved -> {
                        val cur = stateMachine.captureSnapshot.value
                        stateMachine.updateDeviceInfo(
                            inputDeviceName = cur.inputDeviceName,
                            vadBackendLabel = event.label,
                            vadFallbackReason = event.fallbackReason
                        )
                    }

                    is SovereignAudioEvent.CaptureError -> {
                        stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred(event.message))
                        stopSessionAndSelf()
                    }
                }
            }
        }
    }

    private fun startSegmentConsumer() {
        segmentConsumerJob?.cancel()
        segmentConsumerJob = lifecycleScope.launch(Dispatchers.IO) {
            for (segment in segmentChannel) {
                runCatching {
                    pipelineCoordinator.ingestCapturedSegment(
                        segment = segment,
                        sampleRateHz = currentConfig.sampleRateHz,
                        channels = currentConfig.channels
                    )
                }.onFailure { err ->
                    Log.e(TAG, "Failed ingesting segment ${segment.segmentId}: ${err.message}", err)
                }
            }
        }
    }

    private fun startPlaybackEchoGuard() {
        playbackObserverJob?.cancel()
        playbackObserverJob = lifecycleScope.launch {
            audioPlaybackHelper.playingSegmentId.collect { playingId ->
                val isPlaying = playingId != null
                if (isPlaying) {
                    flushCurrentSegmentAsync(SegmentCloseReason.MANUAL_FLUSH)
                }
                capturer.setPlaybackGated(isPlaying)
                stateMachine.dispatch(SovereignCaptureEvent.PlaybackGatedChanged(isPlaying))
            }
        }
    }

    private fun startSettingsObserver() {
        settingsObserverJob?.cancel()
        settingsObserverJob = lifecycleScope.launch {
            sovereignSettingsRepo.settingsFlow.collect { sv ->
                if (sv.privacyKillSwitch) {
                    stateMachine.dispatch(SovereignCaptureEvent.PrivacyDisabledChanged(true))
                    stopSessionAndSelf()
                    return@collect
                }
                val newCfg = sv.toRecorderConfig()
                if (newCfg != currentConfig) {
                    val sourceChanged = newCfg.audioSource != currentConfig.audioSource
                    currentConfig = newCfg
                    val sid = activeSessionId
                    if (sid != null && stateMachine.captureSnapshot.value.state.isCapturingMic) {
                        flushCurrentSegmentAsync(SegmentCloseReason.MANUAL_FLUSH)
                        speechSegmenter = SpeechSegmenter(sessionId = sid, config = currentConfig)
                        if (sourceChanged) {
                            capturer.startCapture(currentConfig)
                        }
                    }
                }
            }
        }
    }

    private fun startNotificationObserver() {
        notificationObserverJob?.cancel()
        notificationObserverJob = lifecycleScope.launch {
            combine(
                stateMachine.captureSnapshot,
                pipelineCoordinator.pipelineSnapshot
            ) { cap, pipe -> cap to pipe }.collect {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification())
            }
        }
    }

    private suspend fun pauseToStandby() {
        val st = stateMachine.captureSnapshot.value.state
        if (!st.isActiveSession || st == SovereignCaptureState.PAUSED_STANDBY) return

        audioCollectorJob?.cancel()
        capturer.stopCapture()
        flushCurrentSegmentSync(SegmentCloseReason.MANUAL_FLUSH)
        stateMachine.dispatch(SovereignCaptureEvent.PausedStandby)
    }

    private suspend fun resumeFromStandby() {
        if (stateMachine.captureSnapshot.value.state != SovereignCaptureState.PAUSED_STANDBY) return
        val sid = activeSessionId ?: return
        if (!hasMicPermission()) {
            stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred("Microphone permission revoked."))
            stopSessionAndSelf()
            return
        }
        val sv = sovereignSettingsRepo.getSettings()
        if (sv.privacyKillSwitch) {
            stateMachine.dispatch(SovereignCaptureEvent.PrivacyDisabledChanged(true))
            stopSessionAndSelf()
            return
        }
        currentConfig = sv.toRecorderConfig()
        speechSegmenter = SpeechSegmenter(sessionId = sid, config = currentConfig)
        val res = capturer.startCapture(currentConfig)
        if (res.isFailure) {
            stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred(res.exceptionOrNull()?.message ?: "Failed to resume mic"))
            stopSessionAndSelf()
            return
        }
        stateMachine.dispatch(SovereignCaptureEvent.ListeningActive)
        startAudioEventCollector(sid)
    }

    private suspend fun stopSessionAndSelf() {
        if (!stopping.compareAndSet(false, true)) return
        audioCollectorJob?.cancel()
        playbackObserverJob?.cancel()
        settingsObserverJob?.cancel()
        notificationObserverJob?.cancel()
        capturer.setPlaybackGated(false)
        capturer.stopCapture()

        flushCurrentSegmentSync(SegmentCloseReason.MANUAL_FLUSH)
        segmentChannel.close()
        segmentConsumerJob?.join()

        activeSessionId = null
        speechSegmenter = null
        stateMachine.dispatch(SovereignCaptureEvent.Stopped)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun flushCurrentSegmentAsync(reason: SegmentCloseReason) {
        val pending = speechSegmenter?.flush(reason) ?: return
        stateMachine.dispatch(SovereignCaptureEvent.SegmentSealed)
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                pipelineCoordinator.ingestCapturedSegment(
                    segment = pending,
                    sampleRateHz = currentConfig.sampleRateHz,
                    channels = currentConfig.channels
                )
            }
        }
    }

    private suspend fun flushCurrentSegmentSync(reason: SegmentCloseReason) {
        val pending = speechSegmenter?.flush(reason) ?: return
        stateMachine.dispatch(SovereignCaptureEvent.SegmentSealed)
        withContext(Dispatchers.IO) {
            runCatching {
                pipelineCoordinator.ingestCapturedSegment(
                    segment = pending,
                    sampleRateHz = currentConfig.sampleRateHz,
                    channels = currentConfig.channels
                )
            }
        }
    }

    override fun onDestroy() {
        isServiceRunning = false
        capturer.setPlaybackGated(false)
        capturer.stopCapture()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            "Sunbo Sovereign Vault",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Persistent status indicator while Sovereign Vault listens and transcribes offline in-app"
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        val cap = stateMachine.captureSnapshot.value
        val pipe = pipelineCoordinator.pipelineSnapshot.value

        val openIntent = PendingIntent.getActivity(
            this,
            30,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            31,
            Intent(this, SovereignVaultService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val isPaused = cap.state == SovereignCaptureState.PAUSED_STANDBY
        val togglePauseIntent = PendingIntent.getService(
            this,
            32,
            Intent(this, SovereignVaultService::class.java).apply {
                action = if (isPaused) ACTION_RESUME else ACTION_PAUSE_STANDBY
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val modePrefix = if (cap.captureMode == CaptureMode.AMBIENT) "" else "${cap.captureMode.displayName} • "
        val title = when {
            cap.state == SovereignCaptureState.SPEECH_DETECTED -> "Sunbo • ${modePrefix}Capturing Speech"
            cap.state == SovereignCaptureState.PAUSED_STANDBY -> "Sunbo • ${modePrefix}Mic Paused"
            cap.state == SovereignCaptureState.AUDIO_SILENCED -> "Sunbo • Mic Silenced"
            cap.state == SovereignCaptureState.PLAYBACK_GATED -> "Sunbo • Playback Active"
            pipe.isTranscribing -> "Sunbo • ${modePrefix}Listening & Transcribing"
            else -> "Sunbo • ${modePrefix}Listening (Silero VAD)"
        }

        val detail = when {
            pipe.isTranscribing -> "Transcribing #${pipe.activeSegmentSequence ?: "-"} locally • Session clips: ${cap.sessionClipsCount}"
            pipe.queuedCount > 0 -> "Queued for local ASR: ${pipe.queuedCount} • Session clips: ${cap.sessionClipsCount}"
            else -> "On-device Silero VAD + Local AI ready • Session clips: ${cap.sessionClipsCount}"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(
                if (isPaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                if (isPaused) "Resume Mic" else "Pause Mic",
                togglePauseIntent
            )
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hasEnoughFreeStorage(minFreeMb: Long): Boolean {
        val statFs = StatFs(filesDir.absolutePath)
        return statFs.availableBytes >= minFreeMb * 1024L * 1024L
    }

    private fun readBatteryPct(): Int {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return -1
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return -1
        return (level * 100) / scale
    }

    private fun isDeviceCharging(): Boolean {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }

    companion object {
        private const val TAG = "SovereignVaultService"
        const val CHANNEL_ID = "sovereign_vault_channel"
        const val NOTIFICATION_ID = 3001

        const val ACTION_START = "com.personalai.primary.sovereign.ACTION_START"
        const val ACTION_PAUSE_STANDBY = "com.personalai.primary.sovereign.ACTION_PAUSE_STANDBY"
        const val ACTION_RESUME = "com.personalai.primary.sovereign.ACTION_RESUME"
        const val ACTION_STOP = "com.personalai.primary.sovereign.ACTION_STOP"
        const val EXTRA_CAPTURE_MODE = "extra_capture_mode"
        const val EXTRA_CAPTURE_TITLE = "extra_capture_title"
        const val EXTRA_MEETING_CATEGORY = "extra_meeting_category"
        const val EXTRA_MEETING_PARTICIPANTS_CSV = "extra_meeting_participants_csv"
        const val EXTRA_CONSENT_CONFIRMED = "extra_consent_confirmed"

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        fun start(
            context: Context,
            captureMode: CaptureMode = CaptureMode.AMBIENT,
            captureTitle: String = "",
            meetingCategory: String = "",
            participantsCsv: String = "",
            consentConfirmed: Boolean = true
        ) {
            val intent = Intent(context, SovereignVaultService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_CAPTURE_MODE, captureMode.name)
                putExtra(EXTRA_CAPTURE_TITLE, captureTitle)
                putExtra(EXTRA_MEETING_CATEGORY, meetingCategory)
                putExtra(EXTRA_MEETING_PARTICIPANTS_CSV, participantsCsv)
                putExtra(EXTRA_CONSENT_CONFIRMED, consentConfirmed)
            }
            context.startForegroundService(intent)
        }

        fun pauseStandby(context: Context) {
            if (!isServiceRunning) return
            val intent = Intent(context, SovereignVaultService::class.java).apply { action = ACTION_PAUSE_STANDBY }
            context.startService(intent)
        }

        fun resumeStandby(context: Context) {
            if (!isServiceRunning) return
            val intent = Intent(context, SovereignVaultService::class.java).apply { action = ACTION_RESUME }
            context.startService(intent)
        }

        fun stop(context: Context) {
            if (!isServiceRunning) return
            val intent = Intent(context, SovereignVaultService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }
    }
}
