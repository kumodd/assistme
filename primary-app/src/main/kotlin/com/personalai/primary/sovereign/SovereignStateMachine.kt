package com.personalai.primary.sovereign

import com.personalai.primary.data.db.CaptureMode
import com.personalai.protocol.RemotePipelineQueueItemDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class SovereignCaptureState {
    IDLE,
    WAITING_FOR_USER_ACTION,
    STARTING,
    LISTENING,
    SPEECH_DETECTED,
    TRAILING_SILENCE,
    PAUSED_STANDBY,
    AUDIO_SILENCED,
    PLAYBACK_GATED,
    PRIVACY_DISABLED,
    ERROR;

    val isActiveSession: Boolean
        get() = this == STARTING ||
            this == LISTENING ||
            this == SPEECH_DETECTED ||
            this == TRAILING_SILENCE ||
            this == PAUSED_STANDBY ||
            this == AUDIO_SILENCED ||
            this == PLAYBACK_GATED

    val isCapturingMic: Boolean
        get() = this == LISTENING || this == SPEECH_DETECTED || this == TRAILING_SILENCE
}

data class SovereignCaptureSnapshot(
    val state: SovereignCaptureState = SovereignCaptureState.IDLE,
    val sessionId: String? = null,
    val startedAtMs: Long = 0L,
    val captureMode: CaptureMode = CaptureMode.AMBIENT,
    val captureTitle: String = "",
    val meetingCategory: String = "",
    val participantsCsv: String = "",
    val consentConfirmed: Boolean = true,
    val sessionClipsCount: Int = 0,
    val inputDeviceName: String = "Built-in Mic",
    val vadBackendLabel: String = "Silero ONNX",
    val vadFallbackReason: String? = null,
    val waitingReason: String? = null,
    val interruptionReason: String? = null,
    val lastError: String? = null
)

data class SovereignLiveMeter(
    val audioLevelDb: Float = -90f,
    val vadProbability: Float = 0f,
    val activeSegmentDurationMs: Long = 0L
)

data class SovereignPipelineSnapshot(
    val isTranscribing: Boolean = false,
    val isExtracting: Boolean = false,
    val activeSegmentSequence: Long? = null,
    val queuedCount: Int = 0,
    val streamingTranscriptText: String = "",
    val lastProviderUsed: String? = null,
    val backoffMessage: String? = null,
    val lastError: String? = null,
    val currentStageName: String = "IDLE",
    val estimatedSecondsRemaining: Int = 0,
    val thermalPaused: Boolean = false,
    val queueItems: List<RemotePipelineQueueItemDto> = emptyList()
)

sealed interface SovereignCaptureEvent {
    data class SessionStarting(
        val sessionId: String,
        val captureMode: CaptureMode = CaptureMode.AMBIENT,
        val captureTitle: String = "",
        val meetingCategory: String = "",
        val participantsCsv: String = "",
        val consentConfirmed: Boolean = true,
        val startedAtMs: Long = System.currentTimeMillis()
    ) : SovereignCaptureEvent
    data class WaitingForUserAction(
        val sessionId: String,
        val captureMode: CaptureMode = CaptureMode.AMBIENT,
        val captureTitle: String = "",
        val meetingCategory: String = "",
        val participantsCsv: String = "",
        val consentConfirmed: Boolean = true,
        val reason: String
    ) : SovereignCaptureEvent
    data object ListeningActive : SovereignCaptureEvent
    data object SpeechStarted : SovereignCaptureEvent
    data object TrailingSilenceStarted : SovereignCaptureEvent
    data object SegmentSealed : SovereignCaptureEvent
    data object PausedStandby : SovereignCaptureEvent
    data class AudioSilenced(val reason: String) : SovereignCaptureEvent
    data object AudioUnsilenced : SovereignCaptureEvent
    data class PlaybackGatedChanged(val gated: Boolean) : SovereignCaptureEvent
    data class PrivacyDisabledChanged(val disabled: Boolean) : SovereignCaptureEvent
    data class ErrorOccurred(val message: String) : SovereignCaptureEvent
    data object Stopped : SovereignCaptureEvent
}

@Singleton
class SovereignStateMachine @Inject constructor() {
    private val _captureSnapshot = MutableStateFlow(SovereignCaptureSnapshot())
    val captureSnapshot: StateFlow<SovereignCaptureSnapshot> = _captureSnapshot.asStateFlow()

    private val _liveMeter = MutableStateFlow(SovereignLiveMeter())
    val liveMeter: StateFlow<SovereignLiveMeter> = _liveMeter.asStateFlow()

    private val lock = Any()

    fun dispatch(event: SovereignCaptureEvent): SovereignCaptureSnapshot = synchronized(lock) {
        val cur = _captureSnapshot.value
        val next = when (event) {
            is SovereignCaptureEvent.SessionStarting -> cur.copy(
                state = SovereignCaptureState.STARTING,
                sessionId = event.sessionId,
                startedAtMs = event.startedAtMs,
                captureMode = event.captureMode,
                captureTitle = event.captureTitle,
                meetingCategory = event.meetingCategory,
                participantsCsv = event.participantsCsv,
                consentConfirmed = event.consentConfirmed,
                sessionClipsCount = 0,
                waitingReason = null,
                interruptionReason = null,
                lastError = null
            )
            is SovereignCaptureEvent.WaitingForUserAction -> cur.copy(
                state = SovereignCaptureState.WAITING_FOR_USER_ACTION,
                sessionId = event.sessionId,
                startedAtMs = 0L,
                captureMode = event.captureMode,
                captureTitle = event.captureTitle,
                meetingCategory = event.meetingCategory,
                participantsCsv = event.participantsCsv,
                consentConfirmed = event.consentConfirmed,
                waitingReason = event.reason,
                interruptionReason = null,
                lastError = null
            )
            SovereignCaptureEvent.ListeningActive -> cur.copy(
                state = SovereignCaptureState.LISTENING,
                startedAtMs = if (cur.startedAtMs > 0L) cur.startedAtMs else System.currentTimeMillis(),
                waitingReason = null,
                interruptionReason = null,
                lastError = null
            )
            SovereignCaptureEvent.SpeechStarted -> {
                if (cur.state.isCapturingMic) cur.copy(state = SovereignCaptureState.SPEECH_DETECTED) else cur
            }
            SovereignCaptureEvent.TrailingSilenceStarted -> {
                if (cur.state == SovereignCaptureState.SPEECH_DETECTED) cur.copy(state = SovereignCaptureState.TRAILING_SILENCE) else cur
            }
            SovereignCaptureEvent.SegmentSealed -> {
                val baseCount = cur.sessionClipsCount + 1
                val nextState = if (cur.state == SovereignCaptureState.SPEECH_DETECTED || cur.state == SovereignCaptureState.TRAILING_SILENCE) {
                    SovereignCaptureState.LISTENING
                } else {
                    cur.state
                }
                cur.copy(state = nextState, sessionClipsCount = baseCount)
            }
            SovereignCaptureEvent.PausedStandby -> cur.copy(state = SovereignCaptureState.PAUSED_STANDBY)
            is SovereignCaptureEvent.AudioSilenced -> cur.copy(
                state = SovereignCaptureState.AUDIO_SILENCED,
                interruptionReason = event.reason
            )
            SovereignCaptureEvent.AudioUnsilenced -> {
                if (cur.state == SovereignCaptureState.AUDIO_SILENCED) {
                    cur.copy(state = SovereignCaptureState.LISTENING, interruptionReason = null)
                } else cur
            }
            is SovereignCaptureEvent.PlaybackGatedChanged -> {
                if (event.gated && cur.state.isCapturingMic) {
                    cur.copy(state = SovereignCaptureState.PLAYBACK_GATED)
                } else if (!event.gated && cur.state == SovereignCaptureState.PLAYBACK_GATED) {
                    cur.copy(state = SovereignCaptureState.LISTENING)
                } else cur
            }
            is SovereignCaptureEvent.PrivacyDisabledChanged -> {
                if (event.disabled) {
                    cur.copy(state = SovereignCaptureState.PRIVACY_DISABLED, sessionId = null)
                } else if (cur.state == SovereignCaptureState.PRIVACY_DISABLED) {
                    cur.copy(state = SovereignCaptureState.IDLE)
                } else cur
            }
            is SovereignCaptureEvent.ErrorOccurred -> cur.copy(
                state = SovereignCaptureState.ERROR,
                lastError = event.message,
                sessionId = null,
                startedAtMs = 0L,
                waitingReason = null
            )
            SovereignCaptureEvent.Stopped -> {
                val nextState = if (cur.state == SovereignCaptureState.PRIVACY_DISABLED) {
                    SovereignCaptureState.PRIVACY_DISABLED
                } else {
                    SovereignCaptureState.IDLE
                }
                cur.copy(
                    state = nextState,
                    sessionId = null,
                    startedAtMs = 0L,
                    captureTitle = "",
                    meetingCategory = "",
                    participantsCsv = "",
                    waitingReason = null,
                    interruptionReason = null
                )
            }
        }
        _captureSnapshot.value = next
        if (!next.state.isCapturingMic) {
            _liveMeter.value = SovereignLiveMeter()
        }
        next
    }

    fun updateDeviceInfo(inputDeviceName: String, vadBackendLabel: String, vadFallbackReason: String?) {
        val cur = _captureSnapshot.value
        if (cur.inputDeviceName != inputDeviceName ||
            cur.vadBackendLabel != vadBackendLabel ||
            cur.vadFallbackReason != vadFallbackReason
        ) {
            _captureSnapshot.value = cur.copy(
                inputDeviceName = inputDeviceName,
                vadBackendLabel = vadBackendLabel,
                vadFallbackReason = vadFallbackReason
            )
        }
    }

    fun updateLiveMeter(audioLevelDb: Float, vadProbability: Float, activeSegmentDurationMs: Long) {
        _liveMeter.value = SovereignLiveMeter(
            audioLevelDb = audioLevelDb,
            vadProbability = vadProbability,
            activeSegmentDurationMs = activeSegmentDurationMs
        )
    }

    fun clearError() {
        val cur = _captureSnapshot.value
        _captureSnapshot.value = cur.copy(
            state = if (cur.state == SovereignCaptureState.ERROR) SovereignCaptureState.IDLE else cur.state,
            lastError = null,
            interruptionReason = null
        )
    }
}
