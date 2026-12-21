import Foundation

public struct SpeechUtterance: Sendable, Equatable {
    public let samples: [Int16]
    public let startTimestampMs: Int64
    public let endTimestampMs: Int64

    public init(samples: [Int16], startTimestampMs: Int64, endTimestampMs: Int64) {
        self.samples = samples
        self.startTimestampMs = startTimestampMs
        self.endTimestampMs = endTimestampMs
    }

    public var durationMs: Int64 {
        max(0, endTimestampMs - startTimestampMs)
    }
}

/// Lightweight, deterministic frame-level Voice Activity Detector (16 kHz mono Int16, 20 ms frames).
///
/// Filters silent frames completely so dead air never consumes BLE bandwidth, while preserving
/// natural word onsets with a 360 ms pre-roll ring buffer and 900 ms trailing hangover.
public final class SpeechActivityDetector: @unchecked Sendable {
    public struct Config: Sendable {
        public var sampleRateHz: Int
        public var frameSamples: Int
        public var absoluteMinRms: Float
        public var noiseFloorSnrMultiplier: Float
        public var minZcr: Float
        public var maxZcr: Float
        public var preRollFrames: Int
        public var onsetSpeechFrames: Int
        public var hangoverFrames: Int
        public var minUtteranceSamples: Int
        public var maxUtteranceSamples: Int

        public init(
            sampleRateHz: Int = 16_000,
            frameSamples: Int = 320, // 20 ms
            absoluteMinRms: Float = 0.0055, // ~ -45 dBFS
            noiseFloorSnrMultiplier: Float = 2.6,
            minZcr: Float = 0.015,
            maxZcr: Float = 0.45,
            preRollFrames: Int = 18, // 360 ms pre-roll
            onsetSpeechFrames: Int = 3, // 60 ms onset confirmation
            hangoverFrames: Int = 45, // 900 ms trailing silence tolerance
            minUtteranceSamples: Int = 6_400, // 400 ms minimum chunk
            maxUtteranceSamples: Int = 16_000 * 15 // 15 s max utterance chunk
        ) {
            self.sampleRateHz = sampleRateHz
            self.frameSamples = frameSamples
            self.absoluteMinRms = absoluteMinRms
            self.noiseFloorSnrMultiplier = noiseFloorSnrMultiplier
            self.minZcr = minZcr
            self.maxZcr = maxZcr
            self.preRollFrames = preRollFrames
            self.onsetSpeechFrames = onsetSpeechFrames
            self.hangoverFrames = hangoverFrames
            self.minUtteranceSamples = minUtteranceSamples
            self.maxUtteranceSamples = maxUtteranceSamples
        }
    }

    public let config: Config
    public private(set) var isSpeechActive: Bool = false
    public private(set) var totalFramesProcessed: Int = 0
    public private(set) var filteredSilentFrames: Int = 0
    public private(set) var lastFrameDb: Float = -60

    private var remainder: [Int16] = []
    private var preRoll: [[Int16]] = []
    private var noiseFloorRms: Float = 0.003
    private var consecutiveSpeechFrames: Int = 0
    private var hangoverRemaining: Int = 0
    private var activeSamples: [Int16] = []
    private var activeVoicedFrames: Int = 0
    private var utteranceStartMs: Int64 = 0

    public init(config: Config = Config()) {
        self.config = config
    }

    public var filteredSilenceSeconds: Int {
        guard config.sampleRateHz > 0 else { return 0 }
        let samples = Int64(filteredSilentFrames) * Int64(config.frameSamples)
        return Int(samples / Int64(config.sampleRateHz))
    }

    public func process(samples: [Int16], chunkEndTimestampMs: Int64) -> [SpeechUtterance] {
        guard !samples.isEmpty else { return [] }
        remainder.append(contentsOf: samples)

        let frameLen = config.frameSamples
        let availableFrames = remainder.count / frameLen
        guard availableFrames > 0 else { return [] }

        let totalRemainderMs = Int64((remainder.count * 1_000) / max(1, config.sampleRateHz))
        let baseStartMs = chunkEndTimestampMs - totalRemainderMs
        let frameMs = Int64((frameLen * 1_000) / max(1, config.sampleRateHz))

        var emitted: [SpeechUtterance] = []
        var offset = 0
        for fIdx in 0..<availableFrames {
            let frame = Array(remainder[offset..<(offset + frameLen)])
            offset += frameLen
            let frameStartMs = baseStartMs + Int64(fIdx) * frameMs
            let frameEndMs = frameStartMs + frameMs
            if let utt = processFrame(frame, startMs: frameStartMs, endMs: frameEndMs) {
                emitted.append(utt)
            }
        }
        remainder.removeFirst(offset)
        return emitted
    }

    public func flush(endTimestampMs: Int64) -> SpeechUtterance? {
        if !remainder.isEmpty && isSpeechActive {
            activeSamples.append(contentsOf: remainder)
        }
        remainder.removeAll()
        return finalizeActiveUtterance(endMs: endTimestampMs)
    }

    public func reset() {
        remainder.removeAll()
        preRoll.removeAll()
        noiseFloorRms = 0.003
        consecutiveSpeechFrames = 0
        hangoverRemaining = 0
        activeSamples.removeAll()
        activeVoicedFrames = 0
        utteranceStartMs = 0
        isSpeechActive = false
        totalFramesProcessed = 0
        filteredSilentFrames = 0
        lastFrameDb = -60
    }

    private func processFrame(_ frame: [Int16], startMs: Int64, endMs: Int64) -> SpeechUtterance? {
        totalFramesProcessed += 1
        var sumSq: Double = 0
        var zeroCrossings = 0
        var prev = frame[0]
        for s in frame {
            let norm = Double(s) / 32_768.0
            sumSq += norm * norm
            if (prev >= 0) != (s >= 0) {
                zeroCrossings += 1
            }
            prev = s
        }
        let rms = Float(sqrt(sumSq / Double(max(1, frame.count))))
        let zcr = Float(zeroCrossings) / Float(max(1, frame.count))
        lastFrameDb = rms > 0.0001 ? max(-60.0, 20.0 * log10(rms)) : -60.0

        let dynamicThreshold = max(config.absoluteMinRms, noiseFloorRms * config.noiseFloorSnrMultiplier)
        let energyOk = rms >= dynamicThreshold
        let zcrOk = zcr >= config.minZcr && zcr <= config.maxZcr
        let isSpeechFrame = energyOk && zcrOk

        if !isSpeechFrame {
            // Adapt noise floor smoothly downward during quiet periods and slowly upward during steady hum.
            let alpha: Float = rms < noiseFloorRms ? 0.06 : 0.008
            noiseFloorRms = (1.0 - alpha) * noiseFloorRms + alpha * min(rms, config.absoluteMinRms * 2.5)
        }

        if !isSpeechActive {
            if isSpeechFrame {
                consecutiveSpeechFrames += 1
                preRoll.append(frame)
                if preRoll.count > config.preRollFrames {
                    preRoll.removeFirst(preRoll.count - config.preRollFrames)
                }
                if consecutiveSpeechFrames >= config.onsetSpeechFrames {
                    isSpeechActive = true
                    hangoverRemaining = config.hangoverFrames
                    activeVoicedFrames = consecutiveSpeechFrames
                    let preRollMs = Int64((preRoll.count * config.frameSamples * 1_000) / max(1, config.sampleRateHz))
                    utteranceStartMs = max(0, endMs - preRollMs)
                    activeSamples.removeAll(keepingCapacity: true)
                    for pr in preRoll {
                        activeSamples.append(contentsOf: pr)
                    }
                    preRoll.removeAll(keepingCapacity: true)
                }
            } else {
                consecutiveSpeechFrames = 0
                filteredSilentFrames += 1
                preRoll.append(frame)
                if preRoll.count > config.preRollFrames {
                    preRoll.removeFirst(preRoll.count - config.preRollFrames)
                }
            }
            return nil
        }

        // Speech currently active
        activeSamples.append(contentsOf: frame)
        if isSpeechFrame {
            activeVoicedFrames += 1
            hangoverRemaining = config.hangoverFrames
        } else {
            hangoverRemaining -= 1
        }

        if activeSamples.count >= config.maxUtteranceSamples || hangoverRemaining <= 0 {
            return finalizeActiveUtterance(endMs: endMs)
        }
        return nil
    }

    private func finalizeActiveUtterance(endMs: Int64) -> SpeechUtterance? {
        defer {
            activeSamples.removeAll(keepingCapacity: false)
            isSpeechActive = false
            consecutiveSpeechFrames = 0
            hangoverRemaining = 0
            activeVoicedFrames = 0
        }
        guard activeSamples.count >= config.minUtteranceSamples,
              activeVoicedFrames >= config.onsetSpeechFrames else {
            return nil
        }
        let durationMs = Int64((activeSamples.count * 1_000) / max(1, config.sampleRateHz))
        let start = utteranceStartMs > 0 ? utteranceStartMs : max(0, endMs - durationMs)
        return SpeechUtterance(
            samples: activeSamples,
            startTimestampMs: start,
            endTimestampMs: max(start + 100, start + durationMs)
        )
    }
}
