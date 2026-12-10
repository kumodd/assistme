package com.personalai.primary.speaker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.personalai.primary.sovereign.SovereignVaultService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

data class EnrollmentRecordingState(
    val elapsedMs: Long,
    val targetDurationMs: Long,
    val rmsLevel: Float
)

@Singleton
class VoiceEnrollmentRecorder @Inject constructor(
    @ApplicationContext private val context: Context
) {
    suspend fun recordSample(
        targetDurationMs: Long = DEFAULT_SAMPLE_DURATION_MS,
        onProgress: (EnrollmentRecordingState) -> Unit = {}
    ): Result<FloatArray> = withContext(Dispatchers.IO) {
        runCatching {
            check(!SovereignVaultService.isServiceRunning) {
                "Stop or pause live Sovereign Vault listening before recording a voice enrollment sample."
            }
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            check(granted) { "Microphone permission is required to enroll a voice profile." }

            val sampleRate = SAMPLE_RATE_HZ
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200)

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            check(recorder.state == AudioRecord.STATE_INITIALIZED) {
                "Unable to initialize microphone for voice enrollment."
            }

            val totalSamplesTarget = ((sampleRate * targetDurationMs) / 1000L).toInt().coerceAtLeast(sampleRate)
            val collected = FloatArray(totalSamplesTarget)
            var offset = 0
            val chunk = ShortArray(1024)

            try {
                recorder.startRecording()
                while (coroutineContext.isActive && offset < totalSamplesTarget) {
                    val read = recorder.read(chunk, 0, minOf(chunk.size, totalSamplesTarget - offset))
                    if (read < 0) break
                    if (read == 0) continue

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val norm = chunk[i] / 32768.0f
                        collected[offset + i] = norm
                        sumSq += norm * norm
                    }
                    offset += read
                    val rms = sqrt(sumSq / read).toFloat().coerceIn(0f, 1f)
                    val elapsedMs = (offset * 1000L) / sampleRate
                    onProgress(EnrollmentRecordingState(elapsedMs, targetDurationMs, rms))
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }

            check(offset >= sampleRate) { "Recorded sample too short (${offset * 1000L / sampleRate} ms). Speak for at least 2 seconds." }
            val result = if (offset == collected.size) collected else collected.copyOf(offset)
            val energy = sqrt(result.sumOf { (it * it).toDouble() } / result.size)
            check(energy >= 0.003) { "Very low speech volume detected — please speak closer to the mic and try again." }
            result
        }
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        const val DEFAULT_SAMPLE_DURATION_MS = 5_000L
    }
}
