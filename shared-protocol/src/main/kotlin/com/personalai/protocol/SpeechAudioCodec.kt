package com.personalai.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil

/**
 * Standard Microsoft IMA-ADPCM (0x0011) mono 16 kHz speech codec for compact BLE transfers.
 *
 * Block layout (256 bytes = 505 mono samples @ 16 kHz -> ~8,112 B/s, ~4x smaller than PCM16):
 *  - Bytes 0..1: signed 16-bit LE predictor sample (first sample of block)
 *  - Byte 2: step index (0..88)
 *  - Byte 3: reserved (0)
 *  - Bytes 4..255: 252 bytes = 504 4-bit ADPCM nibbles (low nibble first, then high nibble)
 */
object SpeechAudioCodec {
    const val SAMPLE_RATE_HZ = 16_000
    const val CHANNELS = 1
    const val FORMAT_PCM = 1
    const val FORMAT_IMA_ADPCM = 0x0011
    const val IMA_BLOCK_ALIGN = 256
    const val IMA_SAMPLES_PER_BLOCK = 505

    private val INDEX_TABLE = intArrayOf(
        -1, -1, -1, -1, 2, 4, 6, 8,
        -1, -1, -1, -1, 2, 4, 6, 8
    )

    private val STEP_TABLE = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17,
        19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
        50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
        130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
        337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
        876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
        2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358,
        5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
        15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    )

    fun isImaAdpcmWav(wavBytes: ByteArray): Boolean {
        if (wavBytes.size < 44) return false
        if (String(wavBytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(wavBytes, 8, 4, Charsets.US_ASCII) != "WAVE"
        ) return false
        var pos = 12
        while (pos + 8 <= wavBytes.size) {
            val id = String(wavBytes, pos, 4, Charsets.US_ASCII)
            val size = readInt32Le(wavBytes, pos + 4)
            val body = pos + 8
            if (size < 0 || body > wavBytes.size) break
            if (id == "fmt " && body + 2 <= wavBytes.size) {
                return readUInt16Le(wavBytes, body) == FORMAT_IMA_ADPCM
            }
            pos = body + size + (size and 1)
        }
        return false
    }

    fun encodePcm16ToImaAdpcmWav(samples: ShortArray, sampleRateHz: Int = SAMPLE_RATE_HZ): ByteArray {
        val totalSamples = samples.size
        val numBlocks = if (totalSamples == 0) 0 else ceil(totalSamples.toDouble() / IMA_SAMPLES_PER_BLOCK).toInt()
        val dataSize = numBlocks * IMA_BLOCK_ALIGN
        val avgBytesPerSec = ((sampleRateHz.toLong() * IMA_BLOCK_ALIGN) / IMA_SAMPLES_PER_BLOCK).toInt()

        // RIFF header (12) + fmt (28: 8+20) + fact (12: 8+4) + data header (8) + dataSize
        val totalFileSize = 60 + dataSize
        val out = ByteBuffer.allocate(totalFileSize).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray(Charsets.US_ASCII))
        out.putInt(totalFileSize - 8)
        out.put("WAVE".toByteArray(Charsets.US_ASCII))

        // fmt chunk (20 bytes)
        out.put("fmt ".toByteArray(Charsets.US_ASCII))
        out.putInt(20)
        out.putShort(FORMAT_IMA_ADPCM.toShort())
        out.putShort(CHANNELS.toShort())
        out.putInt(sampleRateHz)
        out.putInt(avgBytesPerSec)
        out.putShort(IMA_BLOCK_ALIGN.toShort())
        out.putShort(4) // bits per sample
        out.putShort(2) // cbSize
        out.putShort(IMA_SAMPLES_PER_BLOCK.toShort())

        // fact chunk (4 bytes)
        out.put("fact".toByteArray(Charsets.US_ASCII))
        out.putInt(4)
        out.putInt(totalSamples)

        // data chunk
        out.put("data".toByteArray(Charsets.US_ASCII))
        out.putInt(dataSize)

        var stepIndex = 0
        var sampleCursor = 0
        for (b in 0 until numBlocks) {
            var predictor = if (sampleCursor < totalSamples) samples[sampleCursor].toInt() else 0
            sampleCursor++
            out.putShort(predictor.toShort())
            out.put(stepIndex.coerceIn(0, 88).toByte())
            out.put(0.toByte())

            var nibblePair = 0
            var isHighNibble = false
            val encodedSamplesInBlock = IMA_SAMPLES_PER_BLOCK - 1
            for (i in 0 until encodedSamplesInBlock) {
                val target = if (sampleCursor < totalSamples) samples[sampleCursor].toInt() else predictor
                sampleCursor++

                val step = STEP_TABLE[stepIndex]
                var diff = target - predictor
                var code = 0
                if (diff < 0) {
                    code = 8
                    diff = -diff
                }
                var vpdiff = step shr 3
                if (diff >= step) {
                    code = code or 4
                    diff -= step
                    vpdiff += step
                }
                if (diff >= step shr 1) {
                    code = code or 2
                    diff -= step shr 1
                    vpdiff += step shr 1
                }
                if (diff >= step shr 2) {
                    code = code or 1
                    vpdiff += step shr 2
                }

                if ((code and 8) != 0) {
                    predictor -= vpdiff
                } else {
                    predictor += vpdiff
                }
                predictor = predictor.coerceIn(-32768, 32767)
                stepIndex = (stepIndex + INDEX_TABLE[code]).coerceIn(0, 88)

                if (!isHighNibble) {
                    nibblePair = code and 0x0F
                    isHighNibble = true
                } else {
                    nibblePair = nibblePair or ((code and 0x0F) shl 4)
                    out.put(nibblePair.toByte())
                    isHighNibble = false
                }
            }
        }
        return out.array()
    }

    fun decodeImaAdpcmWavToPcm16(wavBytes: ByteArray): Pair<ShortArray, Int> {
        require(wavBytes.size >= 44) { "Invalid WAV payload (< 44 bytes)" }
        require(
            String(wavBytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(wavBytes, 8, 4, Charsets.US_ASCII) == "WAVE"
        ) { "Not a RIFF/WAVE payload" }

        var formatTag = FORMAT_PCM
        var channels = CHANNELS
        var sampleRate = SAMPLE_RATE_HZ
        var blockAlign = IMA_BLOCK_ALIGN
        var samplesPerBlock = IMA_SAMPLES_PER_BLOCK
        var factSamples = -1
        var dataOffset = -1
        var dataSize = 0

        var pos = 12
        while (pos + 8 <= wavBytes.size) {
            val id = String(wavBytes, pos, 4, Charsets.US_ASCII)
            val size = readInt32Le(wavBytes, pos + 4)
            val body = pos + 8
            if (size < 0 || body > wavBytes.size) break
            when (id) {
                "fmt " -> {
                    if (body + 16 <= wavBytes.size) {
                        formatTag = readUInt16Le(wavBytes, body)
                        channels = readUInt16Le(wavBytes, body + 2).coerceAtLeast(1)
                        sampleRate = readInt32Le(wavBytes, body + 4).coerceAtLeast(8_000)
                        blockAlign = readUInt16Le(wavBytes, body + 12).coerceAtLeast(4)
                        if (size >= 20 && body + 20 <= wavBytes.size) {
                            samplesPerBlock = readUInt16Le(wavBytes, body + 18).coerceAtLeast(1)
                        } else {
                            samplesPerBlock = ((blockAlign - 4 * channels) * 2) / channels + 1
                        }
                    }
                }
                "fact" -> {
                    if (size >= 4 && body + 4 <= wavBytes.size) {
                        factSamples = readInt32Le(wavBytes, body)
                    }
                }
                "data" -> {
                    dataOffset = body
                    dataSize = minOf(size, wavBytes.size - body)
                }
            }
            pos = body + size + (size and 1)
        }

        require(formatTag == FORMAT_IMA_ADPCM) { "WAV formatTag=$formatTag is not IMA-ADPCM" }
        require(channels == 1) { "Only mono IMA-ADPCM is supported (channels=$channels)" }
        require(dataOffset >= 0 && dataSize >= 4) { "Missing or empty IMA-ADPCM data chunk" }

        val numBlocks = dataSize / blockAlign
        val rawCapacity = numBlocks * samplesPerBlock
        val targetLen = if (factSamples in 1..rawCapacity) factSamples else rawCapacity
        val decoded = ShortArray(targetLen)

        var outPos = 0
        var blockPos = dataOffset
        for (b in 0 until numBlocks) {
            if (blockPos + blockAlign > wavBytes.size || outPos >= targetLen) break
            var predictor = readInt16Le(wavBytes, blockPos)
            var stepIndex = (wavBytes[blockPos + 2].toInt() and 0xFF).coerceIn(0, 88)
            decoded[outPos++] = predictor.toShort()

            var byteIdx = blockPos + 4
            val blockEnd = blockPos + blockAlign
            var decodedInBlock = 1
            while (byteIdx < blockEnd && decodedInBlock < samplesPerBlock && outPos < targetLen) {
                val packed = wavBytes[byteIdx++].toInt() and 0xFF
                for (n in 0 until 2) {
                    if (decodedInBlock >= samplesPerBlock || outPos >= targetLen) break
                    val code = if (n == 0) packed and 0x0F else (packed ushr 4) and 0x0F
                    val step = STEP_TABLE[stepIndex]
                    var vpdiff = step shr 3
                    if ((code and 4) != 0) vpdiff += step
                    if ((code and 2) != 0) vpdiff += step shr 1
                    if ((code and 1) != 0) vpdiff += step shr 2
                    predictor = if ((code and 8) != 0) predictor - vpdiff else predictor + vpdiff
                    predictor = predictor.coerceIn(-32768, 32767)
                    stepIndex = (stepIndex + INDEX_TABLE[code]).coerceIn(0, 88)
                    decoded[outPos++] = predictor.toShort()
                    decodedInBlock++
                }
            }
            blockPos += blockAlign
        }

        val trimmed = if (outPos == decoded.size) decoded else decoded.copyOf(outPos)
        return trimmed to sampleRate
    }

    fun decodeImaAdpcmWavToPcm16Wav(wavBytes: ByteArray): ByteArray {
        val (pcm, sampleRate) = decodeImaAdpcmWavToPcm16(wavBytes)
        return encodePcm16ToWav(pcm, sampleRate)
    }

    fun encodePcm16ToWav(samples: ShortArray, sampleRateHz: Int = SAMPLE_RATE_HZ): ByteArray {
        val pcmBytes = samples.size * 2
        val byteRate = sampleRateHz * 2
        val buf = ByteBuffer.allocate(44 + pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + pcmBytes)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(FORMAT_PCM.toShort())
        buf.putShort(CHANNELS.toShort())
        buf.putInt(sampleRateHz)
        buf.putInt(byteRate)
        buf.putShort(2) // blockAlign
        buf.putShort(16) // bitsPerSample
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(pcmBytes)
        for (s in samples) {
            buf.putShort(s)
        }
        return buf.array()
    }

    private fun readUInt16Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun readInt16Le(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) or (bytes[offset + 1].toInt() shl 8)).toShort().toInt()

    private fun readInt32Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
