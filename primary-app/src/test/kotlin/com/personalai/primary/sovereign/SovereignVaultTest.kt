package com.personalai.primary.sovereign

import com.personalai.primary.audio.AudioRetentionManager
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.protocol.AudioSourcePreset
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class SovereignVaultTest {

    @Test
    fun `state machine tracks full live capture lifecycle and resets meter when inactive`() {
        val sm = SovereignStateMachine()
        assertEquals(SovereignCaptureState.IDLE, sm.captureSnapshot.value.state)
        assertFalse(sm.captureSnapshot.value.state.isActiveSession)

        sm.dispatch(SovereignCaptureEvent.SessionStarting("sess-1"))
        assertEquals(SovereignCaptureState.STARTING, sm.captureSnapshot.value.state)
        assertEquals("sess-1", sm.captureSnapshot.value.sessionId)
        assertTrue(sm.captureSnapshot.value.state.isActiveSession)

        sm.dispatch(SovereignCaptureEvent.ListeningActive)
        assertEquals(SovereignCaptureState.LISTENING, sm.captureSnapshot.value.state)
        assertTrue(sm.captureSnapshot.value.state.isCapturingMic)

        sm.updateLiveMeter(audioLevelDb = -18f, vadProbability = 0.87f, activeSegmentDurationMs = 1_500L)
        assertEquals(0.87f, sm.liveMeter.value.vadProbability, 0.001f)

        sm.dispatch(SovereignCaptureEvent.SpeechStarted)
        assertEquals(SovereignCaptureState.SPEECH_DETECTED, sm.captureSnapshot.value.state)

        sm.dispatch(SovereignCaptureEvent.TrailingSilenceStarted)
        assertEquals(SovereignCaptureState.TRAILING_SILENCE, sm.captureSnapshot.value.state)

        sm.dispatch(SovereignCaptureEvent.SegmentSealed)
        assertEquals(SovereignCaptureState.LISTENING, sm.captureSnapshot.value.state)
        assertEquals(1, sm.captureSnapshot.value.sessionClipsCount)

        // Echo-guard gate during audio playback pauses capture and resets live meter
        sm.dispatch(SovereignCaptureEvent.PlaybackGatedChanged(true))
        assertEquals(SovereignCaptureState.PLAYBACK_GATED, sm.captureSnapshot.value.state)
        assertFalse(sm.captureSnapshot.value.state.isCapturingMic)
        assertEquals(0f, sm.liveMeter.value.vadProbability, 0.001f)

        sm.dispatch(SovereignCaptureEvent.PlaybackGatedChanged(false))
        assertEquals(SovereignCaptureState.LISTENING, sm.captureSnapshot.value.state)

        // System audio silence guard
        sm.dispatch(SovereignCaptureEvent.AudioSilenced("Another app took the microphone"))
        assertEquals(SovereignCaptureState.AUDIO_SILENCED, sm.captureSnapshot.value.state)
        assertEquals("Another app took the microphone", sm.captureSnapshot.value.interruptionReason)

        sm.dispatch(SovereignCaptureEvent.AudioUnsilenced)
        assertEquals(SovereignCaptureState.LISTENING, sm.captureSnapshot.value.state)
        assertNull(sm.captureSnapshot.value.interruptionReason)

        // Standby pause & stop
        sm.dispatch(SovereignCaptureEvent.PausedStandby)
        assertEquals(SovereignCaptureState.PAUSED_STANDBY, sm.captureSnapshot.value.state)
        assertTrue(sm.captureSnapshot.value.state.isActiveSession)
        assertFalse(sm.captureSnapshot.value.state.isCapturingMic)

        sm.dispatch(SovereignCaptureEvent.Stopped)
        assertEquals(SovereignCaptureState.IDLE, sm.captureSnapshot.value.state)
        assertNull(sm.captureSnapshot.value.sessionId)
    }

    @Test
    fun `privacy kill switch keeps state disabled across stop events until re-enabled`() {
        val sm = SovereignStateMachine()
        sm.dispatch(SovereignCaptureEvent.SessionStarting("sess-2"))
        sm.dispatch(SovereignCaptureEvent.ListeningActive)
        sm.dispatch(SovereignCaptureEvent.PrivacyDisabledChanged(true))
        assertEquals(SovereignCaptureState.PRIVACY_DISABLED, sm.captureSnapshot.value.state)
        assertNull(sm.captureSnapshot.value.sessionId)

        // Subsequent stop must not clear PRIVACY_DISABLED
        sm.dispatch(SovereignCaptureEvent.Stopped)
        assertEquals(SovereignCaptureState.PRIVACY_DISABLED, sm.captureSnapshot.value.state)

        sm.dispatch(SovereignCaptureEvent.PrivacyDisabledChanged(false))
        assertEquals(SovereignCaptureState.IDLE, sm.captureSnapshot.value.state)
    }

    @Test
    fun `inference arbiter enforces mutual exclusion and prioritizes interactive Ask Sunbo`() = runBlocking {
        val arbiter = SovereignInferenceArbiter()
        val executionOrder = Collections.synchronizedList(mutableListOf<String>())

        // Hold lock briefly with an initial ASR job
        val initialJob = async {
            arbiter.withAsrPriority {
                executionOrder.add("asr-1-start")
                delay(180L)
                executionOrder.add("asr-1-end")
            }
        }
        delay(25L)

        // Enqueue both a background extraction job and an interactive Ask Sunbo job while lock is held
        val backgroundJob = async {
            delay(15L)
            arbiter.withBackgroundExtractionPriority {
                executionOrder.add("extract")
            }
        }
        val interactiveJob = async {
            arbiter.withInteractivePriority {
                executionOrder.add("ask")
            }
        }

        initialJob.await()
        interactiveJob.await()
        backgroundJob.await()

        assertFalse(arbiter.hasHighPriorityWaiter())
        assertEquals(listOf("asr-1-start", "asr-1-end", "ask", "extract"), executionOrder)
    }

    @Test
    fun `inference arbiter releases high priority flag on exception`() = runBlocking {
        val arbiter = SovereignInferenceArbiter()
        val failed = runCatching {
            arbiter.withInteractivePriority {
                assertTrue(arbiter.hasHighPriorityWaiter())
                error("simulated failure")
            }
        }
        assertTrue(failed.isFailure)
        assertFalse(arbiter.hasHighPriorityWaiter())
    }

    @Test
    fun `sovereign settings clamp VAD bounds safely when converted to RecorderConfigPayload`() {
        val extremeLow = SovereignVaultSettings(
            vadThreshold = 0.01f,
            silenceTimeoutMs = 100,
            maxSegmentDurationMs = 2_000,
            preRollMs = 10,
            audioSource = AudioSourcePreset.MIC
        ).toRecorderConfig()

        assertEquals(0.20f, extremeLow.vadThreshold, 0.0001f)
        assertEquals(800, extremeLow.silenceTimeoutMs)
        assertEquals(15_000, extremeLow.maxSegmentDurationMs)
        assertEquals(200, extremeLow.preRollMs)
        assertEquals(16_000, extremeLow.sampleRateHz)
        assertEquals(1, extremeLow.channels)
        assertEquals(AudioSourcePreset.MIC, extremeLow.audioSource)

        val extremeHigh = SovereignVaultSettings(
            vadThreshold = 0.99f,
            silenceTimeoutMs = 10_000,
            maxSegmentDurationMs = 120_000,
            preRollMs = 5_000,
            audioSource = AudioSourcePreset.UNPROCESSED
        ).toRecorderConfig()

        assertEquals(0.85f, extremeHigh.vadThreshold, 0.0001f)
        assertEquals(3_500, extremeHigh.silenceTimeoutMs)
        assertEquals(60_000, extremeHigh.maxSegmentDurationMs)
        assertEquals(1_500, extremeHigh.preRollMs)
        assertEquals(AudioSourcePreset.UNPROCESSED, extremeHigh.audioSource)
    }

    @Test
    fun `AudioRetentionManager never auto-shreds FAILED ASR clips and allows COMPLETED non-deleted clips`() {
        assertFalse(AudioRetentionManager.shouldAllowAutoShred(AsrProcessingStatus.FAILED, audioDeleted = false))
        assertFalse(AudioRetentionManager.shouldAllowAutoShred(AsrProcessingStatus.PENDING, audioDeleted = false))
        assertFalse(AudioRetentionManager.shouldAllowAutoShred(AsrProcessingStatus.PROCESSING, audioDeleted = false))
        assertFalse(AudioRetentionManager.shouldAllowAutoShred(AsrProcessingStatus.COMPLETED, audioDeleted = true))
        assertTrue(AudioRetentionManager.shouldAllowAutoShred(AsrProcessingStatus.COMPLETED, audioDeleted = false))
    }
}
