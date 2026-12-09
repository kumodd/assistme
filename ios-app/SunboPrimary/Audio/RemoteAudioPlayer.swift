import AVFoundation
import Foundation
import Observation

/// Lightweight on-demand WAV cache & native AVAudioPlayer for single clips streamed over L2CAP
/// from the paired Sovereign Vault device (25 MB LRU cache inside app Caches directory).
@MainActor
@Observable
public final class RemoteAudioPlayer: NSObject, AVAudioPlayerDelegate {
    public private(set) var playingSegmentId: String?
    public private(set) var playbackProgress: Float = 0

    private var player: AVAudioPlayer?
    private var progressTimer: Timer?
    private let maxCacheBytes: Int64 = 25 * 1024 * 1024

    private var cacheDir: URL {
        let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let dir = base.appendingPathComponent("sv_remote_audio", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    public func cachedWavURL(for segmentId: String) -> URL? {
        let url = cacheDir.appendingPathComponent("\(segmentId).wav")
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: url.path)
        return url
    }

    public func cacheWav(_ wavData: Data, for segmentId: String) throws -> URL {
        let url = cacheDir.appendingPathComponent("\(segmentId).wav")
        try wavData.write(to: url, options: .atomic)
        pruneCacheLru()
        return url
    }

    public func play(segmentId: String, fileURL: URL) {
        if playingSegmentId == segmentId {
            stop()
            return
        }
        stop()
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
            try session.setActive(true)
            let p = try AVAudioPlayer(contentsOf: fileURL)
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
    }

    public func clearCache() {
        stop()
        if let files = try? FileManager.default.contentsOfDirectory(at: cacheDir, includingPropertiesForKeys: nil) {
            for f in files { try? FileManager.default.removeItem(at: f) }
        }
    }

    nonisolated public func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        Task { @MainActor in self.stop() }
    }

    private func pruneCacheLru() {
        guard let urls = try? FileManager.default.contentsOfDirectory(
            at: cacheDir,
            includingPropertiesForKeys: [.contentModificationDateKey, .fileSizeKey]
        ) else { return }
        let sorted = urls.sorted { a, b in
            let da = (try? a.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            let db = (try? b.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            return da < db
        }
        var total: Int64 = sorted.reduce(0) { sum, u in
            sum + Int64((try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
        }
        for u in sorted {
            if total <= maxCacheBytes { break }
            let sz = Int64((try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
            try? FileManager.default.removeItem(at: u)
            total -= sz
        }
    }
}
