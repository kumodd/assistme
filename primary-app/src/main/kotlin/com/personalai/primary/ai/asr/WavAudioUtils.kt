package com.personalai.primary.ai.asr

import com.personalai.primary.ai.contracts.TimedTranscriptSegment
import com.personalai.primary.ai.contracts.TranscriptScriptMetadata
import com.personalai.protocol.SpeechAudioCodec
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

data class DecodedPcmAudio(
    val samples: FloatArray,
    val sampleRateHz: Int,
    val durationMs: Long
)

object WavAudioUtils {

    /**
     * Parses a RIFF/WAVE payload (or raw 16kHz PCM16 fallback) into normalized mono Float32 samples
     * in [-1.0f, 1.0f], resampled linearly to 16 kHz if needed.
     */
    fun decodeWavToMono16k(wavBytes: ByteArray, fallbackRateHz: Int = 16_000): DecodedPcmAudio {
        if (SpeechAudioCodec.isImaAdpcmWav(wavBytes)) {
            val (pcm16, sr) = SpeechAudioCodec.decodeImaAdpcmWavToPcm16(wavBytes)
            val floats = FloatArray(pcm16.size) { idx -> pcm16[idx] / 32768.0f }
            val mono16k = if (sr == 16_000) floats else resampleLinear(floats, sr, 16_000)
            val durMs = ((mono16k.size * 1000.0) / 16_000.0).roundToInt().toLong().coerceAtLeast(1L)
            return DecodedPcmAudio(mono16k, 16_000, durMs)
        }
        if (wavBytes.size < 44 ||
            String(wavBytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(wavBytes, 8, 4, Charsets.US_ASCII) != "WAVE"
        ) {
            val samples = pcm16LeToFloat(wavBytes, 0, wavBytes.size)
            val durMs = (samples.size * 1000L) / fallbackRateHz.coerceAtLeast(1)
            return DecodedPcmAudio(samples, fallbackRateHz, durMs)
        }

        var channels = 1
        var sampleRate = fallbackRateHz
        var bitsPerSample = 16
        var dataOffset = 44
        var dataSize = (wavBytes.size - 44).coerceAtLeast(0)

        var pos = 12
        while (pos + 8 <= wavBytes.size) {
            val chunkId = String(wavBytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = readInt32Le(wavBytes, pos + 4)
            val chunkBody = pos + 8
            if (chunkSize < 0 || chunkBody > wavBytes.size) break
            when (chunkId) {
                "fmt " -> {
                    if (chunkBody + 16 <= wavBytes.size) {
                        channels = readUInt16Le(wavBytes, chunkBody + 2).coerceAtLeast(1)
                        sampleRate = readInt32Le(wavBytes, chunkBody + 4).coerceAtLeast(8_000)
                        bitsPerSample = readUInt16Le(wavBytes, chunkBody + 14)
                    }
                }
                "data" -> {
                    dataOffset = chunkBody
                    dataSize = minOf(chunkSize, wavBytes.size - chunkBody)
                    break
                }
            }
            pos = chunkBody + chunkSize + (chunkSize and 1)
        }

        val rawSamples = when (bitsPerSample) {
            16 -> pcm16LeToMonoFloat(wavBytes, dataOffset, dataSize, channels)
            32 -> pcmFloat32LeToMonoFloat(wavBytes, dataOffset, dataSize, channels)
            else -> pcm16LeToMonoFloat(wavBytes, dataOffset, dataSize, channels)
        }

        val mono16k = if (sampleRate == 16_000) {
            rawSamples
        } else {
            resampleLinear(rawSamples, sampleRate, 16_000)
        }
        val durationMs = ((mono16k.size * 1000.0) / 16_000.0).roundToInt().toLong().coerceAtLeast(1L)
        return DecodedPcmAudio(mono16k, 16_000, durationMs)
    }

    fun classifyScript(text: String): TranscriptScriptMetadata {
        var hasLatin = false
        var hasDevanagari = false
        for (ch in text) {
            when {
                ch in '\u0900'..'\u097F' -> hasDevanagari = true
                ch in 'a'..'z' || ch in 'A'..'Z' -> hasLatin = true
            }
            if (hasLatin && hasDevanagari) return TranscriptScriptMetadata.MIXED_HINGLISH
        }
        return when {
            hasDevanagari -> TranscriptScriptMetadata.DEVANAGARI
            hasLatin -> TranscriptScriptMetadata.LATIN
            else -> TranscriptScriptMetadata.UNKNOWN
        }
    }

    fun buildSegmentsFromSherpa(
        text: String,
        tokens: Array<String>?,
        timestamps: FloatArray?,
        audioDurationMs: Long
    ): List<TimedTranscriptSegment> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        if (tokens.isNullOrEmpty() || timestamps == null || timestamps.isEmpty() || tokens.size != timestamps.size) {
            return listOf(TimedTranscriptSegment(0L, audioDurationMs, clean))
        }
        val startMs = (timestamps.first() * 1000f).toLong().coerceAtLeast(0L)
        val endMs = (timestamps.last() * 1000f).toLong().coerceIn(startMs, audioDurationMs)
        return listOf(TimedTranscriptSegment(startMs, maxOf(endMs, startMs + 100L), clean))
    }

    fun resolveQnnBackendLibIfAvailable(): String? {
        val candidates = listOf(
            "/vendor/lib64/libQnnHtp.so",
            "/odm/lib64/libQnnHtp.so",
            "/system/vendor/lib64/libQnnHtp.so"
        )
        return candidates.firstOrNull { File(it).exists() }
    }

    private fun pcm16LeToFloat(bytes: ByteArray, offset: Int, length: Int): FloatArray {
        val count = (length / 2).coerceAtLeast(0)
        val out = FloatArray(count)
        var i = 0
        var p = offset
        while (i < count && p + 1 < bytes.size) {
            val sample = ((bytes[p + 1].toInt() shl 8) or (bytes[p].toInt() and 0xFF)).toShort()
            out[i] = sample / 32768.0f
            i++
            p += 2
        }
        return out
    }

    private fun pcm16LeToMonoFloat(bytes: ByteArray, offset: Int, length: Int, channels: Int): FloatArray {
        if (channels <= 1) return pcm16LeToFloat(bytes, offset, length)
        val frameBytes = channels * 2
        val frames = (length / frameBytes).coerceAtLeast(0)
        val out = FloatArray(frames)
        var p = offset
        for (f in 0 until frames) {
            var acc = 0f
            for (c in 0 until channels) {
                if (p + 1 >= bytes.size) break
                val sample = ((bytes[p + 1].toInt() shl 8) or (bytes[p].toInt() and 0xFF)).toShort()
                acc += sample / 32768.0f
                p += 2
            }
            out[f] = acc / channels
        }
        return out
    }

    private fun pcmFloat32LeToMonoFloat(bytes: ByteArray, offset: Int, length: Int, channels: Int): FloatArray {
        val frameBytes = channels * 4
        val frames = (length / frameBytes).coerceAtLeast(0)
        val out = FloatArray(frames)
        val buf = ByteBuffer.wrap(bytes, offset, (frames * frameBytes).coerceAtMost(bytes.size - offset))
            .order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) {
            var acc = 0f
            for (c in 0 until channels) {
                acc += if (buf.remaining() >= 4) buf.float else 0f
            }
            out[f] = (acc / channels).coerceIn(-1f, 1f)
        }
        return out
    }

    private fun resampleLinear(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (input.isEmpty() || srcRate == dstRate) return input
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = ((input.size / ratio)).roundToInt().coerceAtLeast(1)
        val out = FloatArray(outLen)
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, input.lastIndex)
            val idx1 = (idx0 + 1).coerceAtMost(input.lastIndex)
            val frac = (srcPos - idx0).toFloat()
            out[i] = input[idx0] * (1f - frac) + input[idx1] * frac
        }
        return out
    }

    fun encodeFloatMono16kToWav(samples: FloatArray, sampleRateHz: Int = 16_000): ByteArray {
        val dataSize = samples.size * 2
        val totalSize = 44 + dataSize
        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(totalSize - 8)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(1) // Mono
        buf.putInt(sampleRateHz)
        buf.putInt(sampleRateHz * 2)
        buf.putShort(2) // Block align
        buf.putShort(16) // Bits per sample
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        for (sample in samples) {
            val clamped = (sample.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
            buf.putShort(clamped.toShort())
        }
        return buf.array()
    }

    private fun readUInt16Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun readInt32Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
