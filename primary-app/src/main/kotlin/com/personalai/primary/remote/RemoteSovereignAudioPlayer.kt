package com.personalai.primary.remote

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lightweight on-demand WAV cache & AudioTrack player for playing individual audio clips fetched
 * on demand from a paired Sovereign Vault device (capped at 25 MB LRU in app cache).
 */
@Singleton
class RemoteSovereignAudioPlayer @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheDir: File
        get() = File(context.cacheDir, "sv_remote_audio").apply { mkdirs() }

    private val _playingSegmentId = MutableStateFlow<String?>(null)
    val playingSegmentId: StateFlow<String?> = _playingSegmentId.asStateFlow()

    private val _playbackProgress = MutableStateFlow(0f)
    val playbackProgress: StateFlow<Float> = _playbackProgress.asStateFlow()

    private var playJob: Job? = null
    private var activeTrack: AudioTrack? = null

    fun getCachedWav(segmentId: String): File? {
        val f = File(cacheDir, "$segmentId.wav")
        return if (f.exists() && f.length() > 44L) {
            f.setLastModified(System.currentTimeMillis())
            f
        } else null
    }

    fun putCachedWav(segmentId: String, wavBytes: ByteArray): File {
        val f = File(cacheDir, "$segmentId.wav")
        f.writeBytes(wavBytes)
        pruneCacheLru()
        return f
    }

    fun clearCache() {
        stop()
        cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    fun playWavFile(segmentId: String, wavFile: File) {
        if (_playingSegmentId.value == segmentId) {
            stop()
            return
        }
        stop()
        playJob = scope.launch {
            try {
                val wavBytes = wavFile.readBytes()
                if (wavBytes.size <= 44) return@launch
                val sampleRate = ByteBuffer.wrap(wavBytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    .coerceIn(8_000, 48_000)
                val channels = ByteBuffer.wrap(wavBytes, 22, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt()
                val channelMask = if (channels >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
                val pcmData = wavBytes.copyOfRange(44, wavBytes.size)

                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4_096)

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setChannelMask(channelMask)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                activeTrack = track
                _playingSegmentId.value = segmentId
                _playbackProgress.value = 0f
                track.play()

                var offset = 0
                val chunk = 4_096
                var lastEmit = 0L
                while (isActive && offset < pcmData.size) {
                    val toWrite = minOf(chunk, pcmData.size - offset)
                    val written = track.write(pcmData, offset, toWrite)
                    if (written <= 0) break
                    offset += written
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastEmit >= 150L || offset >= pcmData.size) {
                        lastEmit = now
                        _playbackProgress.value = (offset.toFloat() / pcmData.size.toFloat()).coerceIn(0f, 1f)
                    }
                }
                runCatching { track.stop() }
                runCatching { track.release() }
            } catch (t: Throwable) {
                Log.w(TAG, "Remote audio playback ended: ${t.message}")
            } finally {
                activeTrack = null
                _playingSegmentId.value = null
                _playbackProgress.value = 0f
            }
        }
    }

    fun stop() {
        playJob?.cancel()
        playJob = null
        activeTrack?.let { tr ->
            runCatching { tr.pause() }
            runCatching { tr.flush() }
            runCatching { tr.stop() }
            runCatching { tr.release() }
        }
        activeTrack = null
        _playingSegmentId.value = null
        _playbackProgress.value = 0f
    }

    private fun pruneCacheLru() {
        val files = cacheDir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= MAX_CACHE_BYTES) break
            total -= f.length()
            runCatching { f.delete() }
        }
    }

    companion object {
        private const val TAG = "RemoteSovereignAudio"
        private const val MAX_CACHE_BYTES = 25L * 1024L * 1024L
    }
}
