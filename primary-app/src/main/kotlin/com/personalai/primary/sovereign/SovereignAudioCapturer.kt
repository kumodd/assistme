package com.personalai.primary.sovereign

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.personalai.protocol.AudioSourcePreset
import com.personalai.protocol.RecorderConfigPayload
import com.personalai.recorder.audio.EnergyFallbackVadEngine
import com.personalai.recorder.audio.SileroOnnxVadEngine
import com.personalai.recorder.audio.VadEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.log10
import kotlin.math.sqrt

sealed interface SovereignAudioEvent {
    data class Frame(
        val samples: ShortArray,
        val vadProbability: Float,
        val audioLevelDb: Float,
        val timestampMs: Long
    ) : SovereignAudioEvent

    data class SilencedChanged(val isSilenced: Boolean, val sourceDesc: String) : SovereignAudioEvent
    data class InputDeviceChanged(val deviceName: String) : SovereignAudioEvent
    data class VadBackendResolved(val label: String, val fallbackReason: String?) : SovereignAudioEvent
    data class CaptureError(val code: Int, val message: String) : SovereignAudioEvent
}

/**
 * Isolated microphone + Silero ONNX VAD capturer exclusively for Sovereign Vault mode.
 * Never shares state with `:recorder-app`'s `AudioCaptureEngine` singleton so Secondary Mode
 * remains 100% untouched. Supports real-time playback echo-gating so local WAV playback never
 * loops back into the live speech detector.
 */
@Singleton
class SovereignAudioCapturer @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val captureExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sunbo-audio-capture").apply { isDaemon = true }
    }
    private val captureDispatcher = captureExecutor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + captureDispatcher)

    private val _events = MutableSharedFlow<SovereignAudioEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<SovereignAudioEvent> = _events.asSharedFlow()

    private val running = AtomicBoolean(false)
    private val playbackGated = AtomicBoolean(false)
    private val clientSilenced = AtomicBoolean(false)
    private val resourceLock = Any()
    private val generationCounter = AtomicLong(0L)
    private var activeGeneration = 0L

    private var captureJob: Job? = null
    private var activeAudioRecord: AudioRecord? = null
    private var activeVad: VadEngine? = null
    private var activeCallback: AudioManager.AudioRecordingCallback? = null

    fun setPlaybackGated(gated: Boolean) {
        playbackGated.set(gated)
    }

    fun isRunning(): Boolean = running.get()

    @SuppressLint("MissingPermission")
    fun startCapture(config: RecorderConfigPayload): Result<Unit> {
        if (running.get()) {
            stopCapture()
        }
        val myGeneration = generationCounter.incrementAndGet()
        running.set(true)
        clientSilenced.set(false)

        val sampleRateHz = config.sampleRateHz
        val frameSizeSamples = if (sampleRateHz == 16_000) 512 else 256
        val minBufBytes = AudioRecord.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufBytes == AudioRecord.ERROR || minBufBytes == AudioRecord.ERROR_BAD_VALUE) {
            running.set(false)
            return Result.failure(IllegalStateException("Invalid AudioRecord minBufferSize: $minBufBytes"))
        }

        val frameBytes = frameSizeSamples * 2
        val bufferBytes = maxOf(minBufBytes * 2, frameBytes * 16)
        val audioSource = when (config.audioSource) {
            AudioSourcePreset.VOICE_RECOGNITION -> MediaRecorder.AudioSource.VOICE_RECOGNITION
            AudioSourcePreset.MIC -> MediaRecorder.AudioSource.MIC
            AudioSourcePreset.UNPROCESSED -> MediaRecorder.AudioSource.UNPROCESSED
        }

        val audioRecord = try {
            AudioRecord(
                audioSource,
                sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
        } catch (t: Throwable) {
            running.set(false)
            return Result.failure(t)
        }

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            running.set(false)
            return Result.failure(IllegalStateException("AudioRecord failed to initialize (state=${audioRecord.state})"))
        }

        val engine = createVadEngine(sampleRateHz, frameSizeSamples)
        val targetSessionId = audioRecord.audioSessionId
        val callback = object : AudioManager.AudioRecordingCallback() {
            private var lastSilenced: Boolean? = null
            private var lastDeviceId: Int? = null

            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                val mine = configs.firstOrNull { it.clientAudioSessionId == targetSessionId } ?: return
                val silenced = mine.isClientSilenced
                val device = mine.audioDevice
                val deviceLabel = device?.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Built-in Mic"

                if (device != null && device.id != lastDeviceId) {
                    lastDeviceId = device.id
                    _events.tryEmit(SovereignAudioEvent.InputDeviceChanged(deviceLabel))
                }
                if (lastSilenced != silenced) {
                    lastSilenced = silenced
                    clientSilenced.set(silenced)
                    _events.tryEmit(
                        SovereignAudioEvent.SilencedChanged(
                            isSilenced = silenced,
                            sourceDesc = "audioSource=${mine.clientAudioSource}"
                        )
                    )
                }
            }
        }

        synchronized(resourceLock) {
            cleanupLocked()
            activeGeneration = myGeneration
            activeVad = engine
            activeAudioRecord = audioRecord
            activeCallback = callback
        }
        audioManager.registerAudioRecordingCallback(callback, Handler(Looper.getMainLooper()))

        captureJob = scope.launch {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val frameBuffer = ShortArray(frameSizeSamples)

            try {
                audioRecord.startRecording()
                if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    _events.tryEmit(
                        SovereignAudioEvent.CaptureError(
                            code = -10,
                            message = "AudioRecord failed to enter RECORDSTATE_RECORDING"
                        )
                    )
                    return@launch
                }

                while (isActive && running.get() && generationCounter.get() == myGeneration) {
                    val readCount = audioRecord.read(frameBuffer, 0, frameSizeSamples, AudioRecord.READ_BLOCKING)
                    val nowWallMs = System.currentTimeMillis()
                    if (readCount < 0) {
                        _events.tryEmit(
                            SovereignAudioEvent.CaptureError(
                                code = readCount,
                                message = "AudioRecord.read error code=$readCount"
                            )
                        )
                        break
                    }
                    if (readCount < frameSizeSamples) continue

                    // Skip emitting frames during local WAV playback so we never self-record playback audio.
                    if (playbackGated.get()) {
                        continue
                    }

                    val silenced = clientSilenced.get()
                    val db = computeRmsDb(frameBuffer)
                    val prob = if (silenced || !running.get()) {
                        0f
                    } else {
                        runCatching { engine.processFrame(frameBuffer) }.getOrDefault(0f)
                    }

                    _events.tryEmit(
                        SovereignAudioEvent.Frame(
                            samples = frameBuffer.copyOf(),
                            vadProbability = prob,
                            audioLevelDb = db,
                            timestampMs = nowWallMs
                        )
                    )
                }
            } catch (t: Throwable) {
                if (running.get() && generationCounter.get() == myGeneration) {
                    Log.e(TAG, "Capture loop error: ${t.message}", t)
                    _events.tryEmit(SovereignAudioEvent.CaptureError(-99, t.message ?: "Capture loop error"))
                }
            } finally {
                synchronized(resourceLock) {
                    if (activeGeneration == myGeneration) {
                        cleanupLocked()
                    }
                }
                if (generationCounter.get() == myGeneration) {
                    running.set(false)
                }
            }
        }

        return Result.success(Unit)
    }

    fun stopCapture() {
        running.set(false)
        generationCounter.incrementAndGet()
        captureJob?.cancel()
        captureJob = null
        synchronized(resourceLock) {
            cleanupLocked()
        }
    }

    private fun createVadEngine(sampleRateHz: Int, frameSizeSamples: Int): VadEngine {
        return try {
            val modelBytes = context.assets.open("models/silero_vad.onnx").use { it.readBytes() }
            val engine = SileroOnnxVadEngine(
                modelBytes = modelBytes,
                sampleRateHz = sampleRateHz,
                frameSizeSamples = frameSizeSamples
            )
            _events.tryEmit(SovereignAudioEvent.VadBackendResolved("Silero ONNX", null))
            engine
        } catch (t: Throwable) {
            val reason = "${t.javaClass.simpleName}: ${t.message ?: "unknown ONNX error"}"
            Log.e(TAG, "Silero ONNX VAD load failed; using Energy Fallback: $reason", t)
            _events.tryEmit(SovereignAudioEvent.VadBackendResolved("Energy Fallback", reason))
            EnergyFallbackVadEngine(
                sampleRateHz = sampleRateHz,
                frameSizeSamples = frameSizeSamples
            )
        }
    }

    private fun cleanupLocked() {
        activeCallback?.let { cb ->
            runCatching { audioManager.unregisterAudioRecordingCallback(cb) }
        }
        activeCallback = null

        activeAudioRecord?.let { rec ->
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
            runCatching { rec.release() }
        }
        activeAudioRecord = null

        activeVad?.let { v -> runCatching { v.close() } }
        activeVad = null
    }

    private fun computeRmsDb(samples: ShortArray): Float {
        if (samples.isEmpty()) return -90f
        var sumSq = 0.0
        for (s in samples) {
            val norm = s / 32768.0
            sumSq += norm * norm
        }
        val rms = sqrt(sumSq / samples.size)
        if (rms <= 1e-9) return -90f
        return (20.0 * log10(rms)).toFloat().coerceIn(-90f, 0f)
    }

    companion object {
        private const val TAG = "SovereignAudioCapturer"
    }
}
