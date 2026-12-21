package com.personalai.primary.sovereign

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.personalai.primary.MainActivity
import com.personalai.primary.kiosk.InternalArmMicToken
import com.personalai.primary.kiosk.SovereignNotificationIds
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.speaker.MeetingIntelligenceCoordinator
import com.personalai.protocol.CaptureDeviceType
import com.personalai.protocol.CaptureModePolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class WaitingArmRequest(
    val sessionId: String,
    val captureMode: CaptureMode,
    val captureTitle: String,
    val meetingCategory: String,
    val participantsCsv: String,
    val consentConfirmed: Boolean,
    val reason: String,
    val requestedAtMs: Long = System.currentTimeMillis()
)

sealed interface StartSessionOutcome {
    data class Started(val sessionId: String, val mode: CaptureMode) : StartSessionOutcome
    data class ResumedExisting(val sessionId: String, val mode: CaptureMode) : StartSessionOutcome
    data class SwitchedToNew(val sessionId: String, val mode: CaptureMode) : StartSessionOutcome
    data class AlreadyActive(val sessionId: String, val mode: CaptureMode) : StartSessionOutcome
    data class WaitingForUserAction(val sessionId: String, val mode: CaptureMode, val reason: String) : StartSessionOutcome
}

/**
 * Activity-independent session controller for Android's exclusive microphone modes
 * ([CaptureMode.AMBIENT] and [CaptureMode.MEETING]).
 *
 * Strictly enforces:
 *  - Device-to-mode boundaries (`AMBIENT` & `MEETING` ONLY on Android; rejects `VOICE_JOURNAL` & `QUICK_CAPTURE`)
 *  - Safe Android 14+ foreground service restrictions (`WAITING_FOR_USER_ACTION` + tap-to-arm notification when
 *    background FGS mic start is blocked by OS)
 *  - In-place `AMBIENT <-> MEETING` transitions inside the live FGS without dropping audio or restarting service
 *  - Independent post-stop ASR drain & Meeting speaker diarization unaffected by Activity/ViewModel teardown
 */
@Singleton
class AndroidRecordingSessionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val stateMachine: SovereignStateMachine,
    private val sovereignSettingsRepo: SovereignSettingsRepository,
    private val pipelineCoordinator: SovereignPipelineCoordinator,
    private val ingestionCoordinator: UnifiedAudioIngestionCoordinator,
    private val meetingCoordinator: MeetingIntelligenceCoordinator
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _waitingArmRequest = MutableStateFlow<WaitingArmRequest?>(null)
    val waitingArmRequest: StateFlow<WaitingArmRequest?> = _waitingArmRequest.asStateFlow()

    private val _completedMeetingSessionId = MutableStateFlow<String?>(null)
    val completedMeetingSessionId: StateFlow<String?> = _completedMeetingSessionId.asStateFlow()

    fun isModeAllowedOnAndroid(mode: CaptureMode): Boolean =
        CaptureModePolicy.canAndroidCapture(mode.name)

    fun startOrRequestSession(
        captureMode: CaptureMode,
        title: String = "",
        category: String = "",
        participantsCsv: String = "",
        consentConfirmed: Boolean = true
    ): Result<StartSessionOutcome> {
        if (!isModeAllowedOnAndroid(captureMode)) {
            val msg = "${captureMode.displayName} is captured exclusively on iPhone and cannot be recorded on Android."
            return Result.failure(IllegalArgumentException(msg))
        }

        if (!hasMicPermission()) {
            val msg = "Microphone permission is required on Android before recording."
            stateMachine.dispatch(SovereignCaptureEvent.ErrorOccurred(msg))
            return Result.failure(SecurityException(msg))
        }

        val cur = stateMachine.captureSnapshot.value
        val cleanTitle = title.trim()
        val cleanCategory = category.trim()
        val cleanParticipants = participantsCsv.trim()

        if (cur.state.isActiveSession) {
            return if (cur.captureMode != captureMode) {
                switchMode(captureMode, cleanTitle, cleanCategory, cleanParticipants, consentConfirmed)
                    .map { newId -> StartSessionOutcome.SwitchedToNew(newId, captureMode) }
            } else if (cur.state == SovereignCaptureState.PAUSED_STANDBY) {
                resumeSession()
                    .map { StartSessionOutcome.ResumedExisting(cur.sessionId.orEmpty(), cur.captureMode) }
            } else {
                Result.success(StartSessionOutcome.AlreadyActive(cur.sessionId.orEmpty(), cur.captureMode))
            }
        }

        _waitingArmRequest.value = null
        cancelArmNotification()
        _completedMeetingSessionId.value = null
        stateMachine.clearError()

        val newSessionId = "sv_${UUID.randomUUID()}"
        val startResult = SovereignVaultService.startSession(
            context = context,
            sessionId = newSessionId,
            captureMode = captureMode,
            captureTitle = cleanTitle,
            meetingCategory = cleanCategory,
            participantsCsv = cleanParticipants,
            consentConfirmed = consentConfirmed
        )
        return startResult.fold(
            onSuccess = {
                Result.success(StartSessionOutcome.Started(newSessionId, captureMode))
            },
            onFailure = { err ->
                val reason = classifyForegroundRestrictionReason(err)
                onForegroundMicBlockedByOs(
                    sessionId = newSessionId,
                    mode = captureMode,
                    title = cleanTitle,
                    category = cleanCategory,
                    participantsCsv = cleanParticipants,
                    consentConfirmed = consentConfirmed,
                    reason = reason
                )
                Result.success(StartSessionOutcome.WaitingForUserAction(newSessionId, captureMode, reason))
            }
        )
    }

    fun switchMode(
        targetMode: CaptureMode,
        title: String = "",
        category: String = "",
        participantsCsv: String = "",
        consentConfirmed: Boolean = true
    ): Result<String> {
        if (!isModeAllowedOnAndroid(targetMode)) {
            return Result.failure(
                IllegalArgumentException("${targetMode.displayName} captures on iPhone only; cannot switch Android mic to ${targetMode.name}.")
            )
        }
        val cur = stateMachine.captureSnapshot.value
        if (!cur.state.isActiveSession || !SovereignVaultService.isServiceRunning) {
            return startOrRequestSession(targetMode, title, category, participantsCsv, consentConfirmed).map { outcome ->
                when (outcome) {
                    is StartSessionOutcome.Started -> outcome.sessionId
                    is StartSessionOutcome.ResumedExisting -> outcome.sessionId
                    is StartSessionOutcome.SwitchedToNew -> outcome.sessionId
                    is StartSessionOutcome.AlreadyActive -> outcome.sessionId
                    is StartSessionOutcome.WaitingForUserAction -> outcome.sessionId
                }
            }
        }
        val newSessionId = "sv_${UUID.randomUUID()}"
        val res = SovereignVaultService.switchMode(
            context = context,
            newSessionId = newSessionId,
            captureMode = targetMode,
            captureTitle = title.trim(),
            meetingCategory = category.trim(),
            participantsCsv = participantsCsv.trim(),
            consentConfirmed = consentConfirmed
        )
        return res.map { newSessionId }
    }

    fun pauseSession(): Result<Unit> {
        val cur = stateMachine.captureSnapshot.value
        if (!cur.state.isActiveSession) {
            return Result.failure(IllegalStateException("No active Android recording session to pause."))
        }
        if (cur.state == SovereignCaptureState.PAUSED_STANDBY) {
            return Result.success(Unit)
        }
        SovereignVaultService.pauseStandby(context)
        cur.sessionId?.let { sid ->
            scope.launch {
                ingestionCoordinator.updateAndroidSessionRecordingState(sid, recordingState = "PAUSED")
            }
        }
        return Result.success(Unit)
    }

    fun resumeSession(): Result<Unit> {
        val cur = stateMachine.captureSnapshot.value
        if (cur.state == SovereignCaptureState.WAITING_FOR_USER_ACTION || _waitingArmRequest.value != null) {
            return armPendingSessionFromForeground().map { }
        }
        if (cur.state != SovereignCaptureState.PAUSED_STANDBY) {
            return if (cur.state.isCapturingMic) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("No paused Android session to resume."))
            }
        }
        SovereignVaultService.resumeStandby(context)
        cur.sessionId?.let { sid ->
            scope.launch {
                ingestionCoordinator.updateAndroidSessionRecordingState(sid, recordingState = "RECORDING")
            }
        }
        return Result.success(Unit)
    }

    fun stopSession(): Result<Unit> {
        val cur = stateMachine.captureSnapshot.value
        if (cur.state == SovereignCaptureState.WAITING_FOR_USER_ACTION) {
            _waitingArmRequest.value = null
            cancelArmNotification()
            stateMachine.dispatch(SovereignCaptureEvent.Stopped)
            return Result.success(Unit)
        }
        if (!cur.state.isActiveSession && !SovereignVaultService.isServiceRunning) {
            stateMachine.dispatch(SovereignCaptureEvent.Stopped)
            return Result.success(Unit)
        }
        SovereignVaultService.stop(context)
        return Result.success(Unit)
    }

    fun armPendingSessionFromForeground(): Result<String> {
        val req = _waitingArmRequest.value ?: return startOrRequestSession(CaptureMode.AMBIENT).map { outcome ->
            when (outcome) {
                is StartSessionOutcome.Started -> outcome.sessionId
                is StartSessionOutcome.ResumedExisting -> outcome.sessionId
                is StartSessionOutcome.SwitchedToNew -> outcome.sessionId
                is StartSessionOutcome.AlreadyActive -> outcome.sessionId
                is StartSessionOutcome.WaitingForUserAction -> outcome.sessionId
            }
        }
        _waitingArmRequest.value = null
        cancelArmNotification()
        stateMachine.clearError()

        val res = SovereignVaultService.startSession(
            context = context,
            sessionId = req.sessionId,
            captureMode = req.captureMode,
            captureTitle = req.captureTitle,
            meetingCategory = req.meetingCategory,
            participantsCsv = req.participantsCsv,
            consentConfirmed = req.consentConfirmed
        )
        return res.fold(
            onSuccess = { Result.success(req.sessionId) },
            onFailure = { err ->
                val reason = classifyForegroundRestrictionReason(err)
                onForegroundMicBlockedByOs(
                    sessionId = req.sessionId,
                    mode = req.captureMode,
                    title = req.captureTitle,
                    category = req.meetingCategory,
                    participantsCsv = req.participantsCsv,
                    consentConfirmed = req.consentConfirmed,
                    reason = reason
                )
                Result.failure(err)
            }
        )
    }

    fun onForegroundMicBlockedByOs(
        sessionId: String,
        mode: CaptureMode,
        title: String,
        category: String,
        participantsCsv: String,
        consentConfirmed: Boolean,
        reason: String
    ) {
        val resolvedMode = if (isModeAllowedOnAndroid(mode)) mode else CaptureMode.AMBIENT
        val req = WaitingArmRequest(
            sessionId = sessionId,
            captureMode = resolvedMode,
            captureTitle = title,
            meetingCategory = category,
            participantsCsv = participantsCsv,
            consentConfirmed = consentConfirmed,
            reason = reason
        )
        _waitingArmRequest.value = req
        stateMachine.dispatch(
            SovereignCaptureEvent.WaitingForUserAction(
                sessionId = sessionId,
                captureMode = resolvedMode,
                captureTitle = title,
                meetingCategory = category,
                participantsCsv = participantsCsv,
                consentConfirmed = consentConfirmed,
                reason = reason
            )
        )
        postTapToArmNotification(req)
    }

    suspend fun onServiceSessionStarted(
        sessionId: String,
        mode: CaptureMode,
        title: String,
        category: String,
        participantsCsv: String,
        consentConfirmed: Boolean
    ) {
        _waitingArmRequest.value = null
        cancelArmNotification()
        ingestionCoordinator.createOrUpdateAndroidSession(
            sessionId = sessionId,
            captureMode = mode,
            title = title,
            category = category,
            participantsCsv = participantsCsv,
            consentConfirmed = consentConfirmed,
            recordingState = "RECORDING"
        )
    }

    fun onServiceSessionFinalized(sessionId: String, mode: CaptureMode) {
        if (mode == CaptureMode.MEETING) {
            _completedMeetingSessionId.value = sessionId
        }
        scope.launch {
            val now = System.currentTimeMillis()
            runCatching {
                ingestionCoordinator.updateAndroidSessionRecordingState(
                    sessionId = sessionId,
                    recordingState = "COMPLETED",
                    endTimestampMs = now
                )
            }
            if (mode == CaptureMode.MEETING) {
                delay(1_200L)
                runCatching { pipelineCoordinator.drainPendingQueue() }
                runCatching { meetingCoordinator.runSessionDiarization(sessionId) }
                runCatching {
                    ingestionCoordinator.updateAndroidSessionRecordingState(
                        sessionId = sessionId,
                        recordingState = "COMPLETED",
                        endTimestampMs = now
                    )
                }
            } else {
                runCatching { pipelineCoordinator.triggerDrainAsync() }
            }
        }
    }

    fun dismissCompletedMeetingBanner() {
        _completedMeetingSessionId.value = null
    }

    private fun postTapToArmNotification(req: WaitingArmRequest) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val ch = NotificationChannel(
            ARM_CHANNEL_ID,
            "Sunbo Mic Activation",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Tap to arm Android microphone when requested remotely by iPhone"
        }
        nm.createNotificationChannel(ch)

        val tapIntent = PendingIntent.getActivity(
            context,
            401,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_ARM_SOVEREIGN_MIC, true)
                putExtra(MainActivity.EXTRA_ARM_SOVEREIGN_MIC_TOKEN, InternalArmMicToken.currentToken())
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(context, ARM_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Tap to Start ${req.captureMode.displayName}")
            .setContentText("iPhone requested Android microphone capture. Tap to open Sunbo and start mic.")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(tapIntent)
            .build()
        runCatching { nm.notify(ARM_NOTIFICATION_ID, notif) }
            .onFailure { Log.w(TAG, "Unable to post arm notification: ${it.message}") }
    }

    private fun cancelArmNotification() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(ARM_NOTIFICATION_ID)
    }

    private fun classifyForegroundRestrictionReason(err: Throwable): String {
        val raw = err.message.orEmpty()
        return if ((android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S && err is ForegroundServiceStartNotAllowedException) ||
            raw.contains("eligible state", ignoreCase = true) ||
            raw.contains("FOREGROUND_SERVICE_MICROPHONE", ignoreCase = true) ||
            raw.contains("FGS", ignoreCase = true)
        ) {
            "Android OS paused background mic start. Tap notification or open Sunbo on Android once; use Pause Mic for instant remote resume."
        } else {
            err.message ?: "Tap to arm Android microphone from foreground."
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "AndroidRecSessionMgr"
        private const val ARM_CHANNEL_ID = "sunbo_arm_mic_channel"
        private const val ARM_NOTIFICATION_ID = SovereignNotificationIds.TAP_TO_ARM_MIC
    }
}
