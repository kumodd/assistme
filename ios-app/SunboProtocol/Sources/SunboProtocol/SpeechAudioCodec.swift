import Foundation

/// Standard Microsoft IMA-ADPCM (`0x0011`) mono 16 kHz speech codec for compact BLE transfers.
///
/// Byte-identical wire format with Android's `com.personalai.protocol.SpeechAudioCodec`:
///  - `nBlockAlign = 256` bytes, `wSamplesPerBlock = 505` samples (~8,112 B/s, ~4x smaller than PCM16)
///  - Standard RIFF/WAVE container with `fmt ` (20 B), `fact` (4 B sample count), and `data`.
public enum SpeechAudioCodec {
    public static let sampleRateHz: Int = 16_000
    public static let channels: Int = 1
    public static let formatPcm: UInt16 = 1
    public static let formatImaAdpcm: UInt16 = 0x0011
    public static let imaBlockAlign: Int = 256
    public static let imaSamplesPerBlock: Int = 505

    private static let indexTable: [Int] = [
        -1, -1, -1, -1, 2, 4, 6, 8,
        -1, -1, -1, -1, 2, 4, 6, 8
    ]

    private static let stepTable: [Int] = [
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17,
        19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
        50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
        130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
        337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
        876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
        2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358,
        5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
        15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    ]

    public static func isImaAdpcmWav(_ wavData: Data) -> Bool {
        guard wavData.count >= 44 else { return false }
        let bytes = [UInt8](wavData)
        guard bytes[0] == 0x52, bytes[1] == 0x49, bytes[2] == 0x46, bytes[3] == 0x46, // RIFF
              bytes[8] == 0x57, bytes[9] == 0x41, bytes[10] == 0x56, bytes[11] == 0x45 // WAVE
        else { return false }

        var pos = 12
        while pos + 8 <= bytes.count {
            let isFmt = bytes[pos] == 0x66 && bytes[pos + 1] == 0x6d && bytes[pos + 2] == 0x74 && bytes[pos + 3] == 0x20
            let size = Int(readUInt32LE(bytes, pos + 4))
            let body = pos + 8
            if size < 0 || body > bytes.count { break }
            if isFmt && body + 2 <= bytes.count {
                return readUInt16LE(bytes, body) == formatImaAdpcm
            }
            pos = body + size + (size & 1)
        }
        return false
    }

    public static func encodePcm16ToImaAdpcmWav(samples: [Int16], sampleRateHz: Int = sampleRateHz) -> Data {
        let totalSamples = samples.count
        let numBlocks = totalSamples == 0 ? 0 : Int(ceil(Double(totalSamples) / Double(imaSamplesPerBlock)))
        let dataSize = numBlocks * imaBlockAlign
        let avgBytesPerSec = (sampleRateHz * imaBlockAlign) / imaSamplesPerBlock
        let totalFileSize = 60 + dataSize

        var out = Data(capacity: totalFileSize)
        // RIFF header
        out.append(contentsOf: Array("RIFF".utf8))
        appendUInt32LE(&out, UInt32(totalFileSize - 8))
        out.append(contentsOf: Array("WAVE".utf8))

        // fmt chunk (20 bytes)
        out.append(contentsOf: Array("fmt ".utf8))
        appendUInt32LE(&out, 20)
        appendUInt16LE(&out, formatImaAdpcm)
        appendUInt16LE(&out, UInt16(channels))
        appendUInt32LE(&out, UInt32(sampleRateHz))
        appendUInt32LE(&out, UInt32(avgBytesPerSec))
        appendUInt16LE(&out, UInt16(imaBlockAlign))
        appendUInt16LE(&out, 4) // bitsPerSample
        appendUInt16LE(&out, 2) // cbSize
        appendUInt16LE(&out, UInt16(imaSamplesPerBlock))

        // fact chunk (4 bytes)
        out.append(contentsOf: Array("fact".utf8))
        appendUInt32LE(&out, 4)
        appendUInt32LE(&out, UInt32(totalSamples))

        // data chunk
        out.append(contentsOf: Array("data".utf8))
        appendUInt32LE(&out, UInt32(dataSize))

        var stepIndex = 0
        var cursor = 0
        for _ in 0..<numBlocks {
            var predictor = cursor < totalSamples ? Int(samples[cursor]) : 0
            cursor += 1
            appendInt16LE(&out, Int16(max(-32768, min(32767, predictor))))
            out.append(UInt8(max(0, min(88, stepIndex))))
            out.append(0)

            var nibblePair: UInt8 = 0
            var isHighNibble = false
            for _ in 0..<(imaSamplesPerBlock - 1) {
                let target = cursor < totalSamples ? Int(samples[cursor]) : predictor
                cursor += 1

                let step = stepTable[stepIndex]
                var diff = target - predictor
                var code = 0
                if diff < 0 {
                    code = 8
                    diff = -diff
                }
                var vpdiff = step >> 3
                if diff >= step {
                    code |= 4
                    diff -= step
                    vpdiff += step
                }
                if diff >= (step >> 1) {
                    code |= 2
                    diff -= (step >> 1)
                    vpdiff += (step >> 1)
                }
                if diff >= (step >> 2) {
                    code |= 1
                    vpdiff += (step >> 2)
                }

                if (code & 8) != 0 {
                    predictor -= vpdiff
                } else {
                    predictor += vpdiff
                }
                predictor = max(-32768, min(32767, predictor))
                stepIndex = max(0, min(88, stepIndex + indexTable[code]))

                if !isHighNibble {
                    nibblePair = UInt8(code & 0x0F)
                    isHighNibble = true
                } else {
                    nibblePair |= UInt8((code & 0x0F) << 4)
                    out.append(nibblePair)
                    isHighNibble = false
                }
            }
        }
        return out
    }

    public static func decodeImaAdpcmWavToPcm16(_ wavData: Data) -> (samples: [Int16], sampleRateHz: Int)? {
        guard wavData.count >= 44 else { return nil }
        let bytes = [UInt8](wavData)
        guard bytes[0] == 0x52, bytes[1] == 0x49, bytes[2] == 0x46, bytes[3] == 0x46,
              bytes[8] == 0x57, bytes[9] == 0x41, bytes[10] == 0x56, bytes[11] == 0x45
        else { return nil }

        var formatTag: UInt16 = formatPcm
        var ch = 1
        var sr = sampleRateHz
        var blockAlign = imaBlockAlign
        var samplesPerBlock = imaSamplesPerBlock
        var factSamples = -1
        var dataOffset = -1
        var dataSize = 0

        var pos = 12
        while pos + 8 <= bytes.count {
            let tag = String(bytes: bytes[pos..<(pos + 4)], encoding: .ascii) ?? ""
            let size = Int(readUInt32LE(bytes, pos + 4))
            let body = pos + 8
            if size < 0 || body > bytes.count { break }
            if tag == "fmt " && body + 16 <= bytes.count {
                formatTag = readUInt16LE(bytes, body)
                ch = max(1, Int(readUInt16LE(bytes, body + 2)))
                sr = max(8_000, Int(readUInt32LE(bytes, body + 4)))
                blockAlign = max(4, Int(readUInt16LE(bytes, body + 12)))
                if size >= 20 && body + 20 <= bytes.count {
                    samplesPerBlock = max(1, Int(readUInt16LE(bytes, body + 18)))
                } else {
                    samplesPerBlock = ((blockAlign - 4 * ch) * 2) / ch + 1
                }
            } else if tag == "fact" && size >= 4 && body + 4 <= bytes.count {
                factSamples = Int(readUInt32LE(bytes, body))
            } else if tag == "data" {
                dataOffset = body
                dataSize = min(size, bytes.count - body)
            }
            pos = body + size + (size & 1)
        }

        guard formatTag == formatImaAdpcm, ch == 1, dataOffset >= 0, dataSize >= 4 else {
            return nil
        }

        let numBlocks = dataSize / blockAlign
        let rawCap = numBlocks * samplesPerBlock
        let targetCount = (factSamples >= 1 && factSamples <= rawCap) ? factSamples : rawCap
        var decoded = [Int16]()
        decoded.reserveCapacity(targetCount)

        var blockPos = dataOffset
        for _ in 0..<numBlocks {
            guard blockPos + blockAlign <= bytes.count, decoded.count < targetCount else { break }
            var predictor = Int(readInt16LE(bytes, blockPos))
            var stepIndex = max(0, min(88, Int(bytes[blockPos + 2])))
            decoded.append(Int16(predictor))

            var byteIdx = blockPos + 4
            let blockEnd = blockPos + blockAlign
            var decodedInBlock = 1
            while byteIdx < blockEnd && decodedInBlock < samplesPerBlock && decoded.count < targetCount {
                let packed = Int(bytes[byteIdx])
                byteIdx += 1
                for n in 0..<2 {
                    if decodedInBlock >= samplesPerBlock || decoded.count >= targetCount { break }
                    let code = n == 0 ? (packed & 0x0F) : ((packed >> 4) & 0x0F)
                    let step = stepTable[stepIndex]
                    var vpdiff = step >> 3
                    if (code & 4) != 0 { vpdiff += step }
                    if (code & 2) != 0 { vpdiff += (step >> 1) }
                    if (code & 1) != 0 { vpdiff += (step >> 2) }
                    predictor = (code & 8) != 0 ? (predictor - vpdiff) : (predictor + vpdiff)
                    predictor = max(-32768, min(32767, predictor))
                    stepIndex = max(0, min(88, stepIndex + indexTable[code]))
                    decoded.append(Int16(predictor))
                    decodedInBlock += 1
                }
            }
            blockPos += blockAlign
        }
        return (decoded, sr)
    }

    public static func durationMs(forWavData wavData: Data) -> Int64 {
        guard wavData.count >= 44 else { return 0 }
        let bytes = [UInt8](wavData)
        guard bytes[0] == 0x52, bytes[1] == 0x49, bytes[2] == 0x46, bytes[3] == 0x46,
              bytes[8] == 0x57, bytes[9] == 0x41, bytes[10] == 0x56, bytes[11] == 0x45
        else { return 0 }

        var formatTag: UInt16 = formatPcm
        var sr: Int64 = Int64(sampleRateHz)
        var byteRate: Int64 = Int64(sampleRateHz * 2)
        var factSamples: Int64 = -1
        var dataSize: Int64 = 0

        var pos = 12
        while pos + 8 <= bytes.count {
            let tag = String(bytes: bytes[pos..<(pos + 4)], encoding: .ascii) ?? ""
            let size = Int(readUInt32LE(bytes, pos + 4))
            let body = pos + 8
            if size < 0 || body > bytes.count { break }
            if tag == "fmt " && body + 16 <= bytes.count {
                formatTag = readUInt16LE(bytes, body)
                sr = max(8_000, Int64(readUInt32LE(bytes, body + 4)))
                byteRate = max(1, Int64(readUInt32LE(bytes, body + 8)))
            } else if tag == "fact" && size >= 4 && body + 4 <= bytes.count {
                factSamples = Int64(readUInt32LE(bytes, body))
            } else if tag == "data" {
                dataSize = Int64(min(size, bytes.count - body))
            }
            pos = body + size + (size & 1)
        }

        if formatTag == formatImaAdpcm && factSamples > 0 {
            return max(1, (factSamples * 1_000) / sr)
        }
        return max(1, (dataSize * 1_000) / byteRate)
    }

    public static func encodePcm16Wav(samples: [Int16], sampleRateHz: Int = sampleRateHz) -> Data {
        let pcmByteCount = samples.count * 2
        let byteRate = sampleRateHz * 2
        var out = Data(capacity: 44 + pcmByteCount)
        out.append(contentsOf: Array("RIFF".utf8))
        appendUInt32LE(&out, UInt32(36 + pcmByteCount))
        out.append(contentsOf: Array("WAVE".utf8))
        out.append(contentsOf: Array("fmt ".utf8))
        appendUInt32LE(&out, 16)
        appendUInt16LE(&out, formatPcm)
        appendUInt16LE(&out, UInt16(channels))
        appendUInt32LE(&out, UInt32(sampleRateHz))
        appendUInt32LE(&out, UInt32(byteRate))
        appendUInt16LE(&out, 2)
        appendUInt16LE(&out, 16)
        out.append(contentsOf: Array("data".utf8))
        appendUInt32LE(&out, UInt32(pcmByteCount))
        for s in samples {
            appendInt16LE(&out, s)
        }
        return out
    }

    private static func readUInt16LE(_ b: [UInt8], _ off: Int) -> UInt16 {
        UInt16(b[off]) | (UInt16(b[off + 1]) << 8)
    }

    private static func readInt16LE(_ b: [UInt8], _ off: Int) -> Int16 {
        Int16(bitPattern: readUInt16LE(b, off))
    }

    private static func readUInt32LE(_ b: [UInt8], _ off: Int) -> UInt32 {
        UInt32(b[off]) |
            (UInt32(b[off + 1]) << 8) |
            (UInt32(b[off + 2]) << 16) |
            (UInt32(b[off + 3]) << 24)
    }

    private static func appendUInt16LE(_ out: inout Data, _ v: UInt16) {
        var le = v.littleEndian
        withUnsafeBytes(of: &le) { out.append(contentsOf: $0) }
    }

    private static func appendInt16LE(_ out: inout Data, _ v: Int16) {
        var le = v.littleEndian
        withUnsafeBytes(of: &le) { out.append(contentsOf: $0) }
    }

    private static func appendUInt32LE(_ out: inout Data, _ v: UInt32) {
        var le = v.littleEndian
        withUnsafeBytes(of: &le) { out.append(contentsOf: $0) }
    }
}
