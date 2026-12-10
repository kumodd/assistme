package com.personalai.primary.sovereign

import com.personalai.primary.data.db.CaptureMode
import com.personalai.protocol.CaptureDeviceType
import com.personalai.protocol.CaptureModePolicy
import com.personalai.protocol.CommandType
import com.personalai.protocol.RemoteConversationSessionDto
import com.personalai.protocol.RemoteSegmentDto
import com.personalai.protocol.SovereignLiveStatusPayload
import com.personalai.protocol.UnifiedRecordingMode
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSpecificRecordingArchitectureTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun `device-to-mode matrix strictly separates Android and iPhone microphones`() {
        // Android owns Ambient & Meeting exclusively
        assertTrue(CaptureModePolicy.canAndroidCapture(CaptureMode.AMBIENT.name))
        assertTrue(CaptureModePolicy.canAndroidCapture(CaptureMode.MEETING.name))
        assertFalse(CaptureModePolicy.canAndroidCapture(CaptureMode.VOICE_JOURNAL.name))
        assertFalse(CaptureModePolicy.canAndroidCapture(CaptureMode.QUICK_CAPTURE.name))

        // iPhone owns Voice Journal & Quick Capture exclusively
        assertTrue(CaptureModePolicy.canIphoneCapture(CaptureMode.VOICE_JOURNAL.name))
        assertTrue(CaptureModePolicy.canIphoneCapture(CaptureMode.QUICK_CAPTURE.name))
        assertFalse(CaptureModePolicy.canIphoneCapture(CaptureMode.AMBIENT.name))
        assertFalse(CaptureModePolicy.canIphoneCapture(CaptureMode.MEETING.name))

        assertEquals(CaptureDeviceType.ANDROID, UnifiedRecordingMode.AMBIENT.requiredDevice)
        assertEquals(CaptureDeviceType.ANDROID, UnifiedRecordingMode.MEETING.requiredDevice)
        assertEquals(CaptureDeviceType.IPHONE, UnifiedRecordingMode.VOICE_JOURNAL.requiredDevice)
        assertEquals(CaptureDeviceType.IPHONE, UnifiedRecordingMode.QUICK_CAPTURE.requiredDevice)
    }

    @Test
    fun `state machine tracks WAITING_FOR_USER_ACTION and clears stale metadata on Stopped`() {
        val sm = SovereignStateMachine()
        sm.dispatch(
            SovereignCaptureEvent.WaitingForUserAction(
                sessionId = "sv-wait-1",
                captureMode = CaptureMode.MEETING,
                captureTitle = "Series B Prep",
                meetingCategory = "Investor",
                participantsCsv = "Rahul,Priya",
                consentConfirmed = true,
                reason = "Tap notification to arm Android mic."
            )
        )
        val waitingSnap = sm.captureSnapshot.value
        assertEquals(SovereignCaptureState.WAITING_FOR_USER_ACTION, waitingSnap.state)
        assertFalse(waitingSnap.state.isActiveSession)
        assertFalse(waitingSnap.state.isCapturingMic)
        assertEquals("sv-wait-1", waitingSnap.sessionId)
        assertEquals("Series B Prep", waitingSnap.captureTitle)
        assertEquals("Tap notification to arm Android mic.", waitingSnap.waitingReason)

        // Arming clears waitingReason and moves to LISTENING
        sm.dispatch(
            SovereignCaptureEvent.SessionStarting(
                sessionId = "sv-wait-1",
                captureMode = CaptureMode.MEETING,
                captureTitle = "Series B Prep",
                meetingCategory = "Investor",
                participantsCsv = "Rahul,Priya",
                startedAtMs = 1_700_000_123_000L
            )
        )
        sm.dispatch(SovereignCaptureEvent.ListeningActive)
        val liveSnap = sm.captureSnapshot.value
        assertEquals(SovereignCaptureState.LISTENING, liveSnap.state)
        assertNull(liveSnap.waitingReason)
        assertEquals(1_700_000_123_000L, liveSnap.startedAtMs)

        // Stopping must clear stale title, category, participants, sessionId, and startedAtMs
        sm.dispatch(SovereignCaptureEvent.Stopped)
        val stoppedSnap = sm.captureSnapshot.value
        assertEquals(SovereignCaptureState.IDLE, stoppedSnap.state)
        assertNull(stoppedSnap.sessionId)
        assertEquals(0L, stoppedSnap.startedAtMs)
        assertEquals("", stoppedSnap.captureTitle)
        assertEquals("", stoppedSnap.meetingCategory)
        assertEquals("", stoppedSnap.participantsCsv)
    }

    @Test
    fun `all cross-device recording and audio ingestion opcodes are unique`() {
        val allOpcodes = CommandType.entries.map { it.opCode }.toSet()
        assertEquals(CommandType.entries.size, allOpcodes.size)
        assertTrue(CommandType.SV_SWITCH_CAPTURE_MODE.isSovereignCommand)
        assertTrue(CommandType.SV_REGISTER_IPHONE_AUDIO.isSovereignCommand)
        assertTrue(CommandType.SV_PUSH_AUDIO_CHUNK_GATT.isSovereignCommand)
        assertTrue(CommandType.SV_COMMIT_IPHONE_SEGMENT.isSovereignCommand)
    }

    @Test
    fun `remote session and status payloads preserve backward compatibility and device metadata`() {
        val status = SovereignLiveStatusPayload(
            captureStateName = "WAITING_FOR_USER_ACTION",
            activeCaptureModeName = "MEETING",
            activeRecordingStateName = "WAITING_FOR_USER_ACTION",
            waitingForUserActionReason = "Tap Android notification",
            waitingForUserActionModeName = "MEETING",
            micPermissionGranted = true,
            importedIphonePendingCount = 2
        )
        val encoded = json.encodeToString(status)
        val decoded = json.decodeFromString<SovereignLiveStatusPayload>(encoded)
        assertEquals("WAITING_FOR_USER_ACTION", decoded.activeRecordingStateName)
        assertEquals("MEETING", decoded.waitingForUserActionModeName)
        assertEquals(2, decoded.importedIphonePendingCount)

        val seg = RemoteSegmentDto(
            segmentId = "ip_seg_1",
            sessionId = "ip_sess_1",
            sequenceNumber = 42L,
            startTimestampMs = 1_000L,
            endTimestampMs = 10_000L,
            durationMs = 9_000L,
            wavSizeBytes = 288_044L,
            checksum = "abcd",
            syncedAtMs = 11_000L,
            asrStatusName = "PENDING",
            captureModeName = "VOICE_JOURNAL",
            sourceDeviceId = "iphone_15_pro",
            transferStateName = "TRANSFERRED"
        )
        val conv = RemoteConversationSessionDto(
            sessionId = "ip_sess_1",
            captureModeName = "VOICE_JOURNAL",
            captureDeviceName = "IPHONE",
            sourceDeviceId = "iphone_15_pro",
            recordingStateName = "SAVED_LOCALLY",
            transferStateName = "TRANSFERRED",
            processingStateName = "PENDING"
        )
        val decodedSeg = json.decodeFromString<RemoteSegmentDto>(json.encodeToString(seg))
        val decodedConv = json.decodeFromString<RemoteConversationSessionDto>(json.encodeToString(conv))
        assertEquals("VOICE_JOURNAL", decodedSeg.captureModeName)
        assertEquals("IPHONE", decodedConv.captureDeviceName)
        assertEquals("TRANSFERRED", decodedConv.transferStateName)
    }
}
