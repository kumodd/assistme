import AVFoundation
import Foundation
import Observation

/// Strictly stateless, RAM-only on-demand WAV audio player for single clips streamed over
/// encrypted BLE L2CAP CoC from the paired Sovereign Vault.
/// Zero raw WAV bytes ever touch the iPhone filesystem; memory buffers are released immediately on stop.
@MainActor
@Observable
public final class RemoteAudioPlayer: NSObject, AVAudioPlayerDelegate {
    public private(set) var playingSegmentId: String?
    public private(set) var playbackProgress: Float = 0

    private var player: AVAudioPlayer?
    private var progressTimer: Timer?

    public override init() {
        super.init()
        Self.shredLegacyDiskCache()
    }

    public func playInMemory(segmentId: String, wavData: Data) {
        if playingSegmentId == segmentId {
            stop()
            return
        }
        stop()
        do {
            #if os(iOS)
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
            try session.setActive(true)
            #endif
            let p = try AVAudioPlayer(data: wavData, fileTypeHint: AVFileType.wav.rawValue)
            p.delegate = self
            p.prepareToPlay()
            guard p.play() else { return }
            player = p
            playingSegmentId = segmentId
            playbackProgress = 0
            progressTimer = Timer.scheduledTimer(withTimeInterval: 0.15, repeats: true) { [weak self] _ in
                Task { @MainActor in
                    guard let self, let p = self.player, p.duration > 0 else { return }
                    self.playbackProgress = min(1, max(0, Float(p.currentTime / p.duration)))
                }
            }
        } catch {
            stop()
        }
    }

    public func stop() {
        progressTimer?.invalidate()
        progressTimer = nil
        player?.stop()
        player = nil
        playingSegmentId = nil
        playbackProgress = 0
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        #endif
    }

    public func clearCache() {
        stop()
        Self.shredLegacyDiskCache()
    }

    nonisolated public func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        Task { @MainActor in self.stop() }
    }

    /// Overwrites and deletes any legacy audio cache directory from earlier versions.
    public static func shredLegacyDiskCache() {
        let fm = FileManager.default
        guard let base = fm.urls(for: .cachesDirectory, in: .userDomainMask).first else { return }
        let dir = base.appendingPathComponent("sv_remote_audio", isDirectory: true)
        guard fm.fileExists(atPath: dir.path) else { return }
        if let files = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) {
            for f in files {
                secureShredFile(at: f)
            }
        }
        try? fm.removeItem(at: dir)
    }

    public static func secureShredFile(at url: URL) {
        let fm = FileManager.default
        guard fm.fileExists(atPath: url.path) else { return }
        if let attrs = try? fm.attributesOfItem(atPath: url.path),
           let size = (attrs[.size] as? NSNumber)?.intValue,
           size > 0,
           let handle = try? FileHandle(forWritingTo: url) {
            let zeros = Data(repeating: 0, count: min(size, 65_536))
            var remaining = size
            try? handle.seek(toOffset: 0)
            while remaining > 0 {
                let n = min(remaining, zeros.count)
                try? handle.write(contentsOf: n == zeros.count ? zeros : zeros.prefix(n))
                remaining -= n
            }
            try? handle.synchronize()
            try? handle.truncate(atOffset: 0)
            try? handle.close()
        }
        try? fm.removeItem(at: url)
    }
}
