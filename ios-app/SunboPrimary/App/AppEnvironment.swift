import Foundation
import SunboProtocol

/// Composition root wiring Keychain credentials, actor-isolated SQLite3+FTS5 mirror store,
/// CoreBluetooth Sovereign Central Manager, on-demand AVAudioPlayer, and `RemoteSovereignController`.
@MainActor
public final class AppEnvironment {
    public let credentialsStore: KeychainCredentialsStore
    public let mirrorStore: SovereignMirrorStore
    public let bleManager: SovereignBleCentralManager
    public let audioPlayer: RemoteAudioPlayer
    public let controller: RemoteSovereignController

    public init() {
        let credentials = KeychainCredentialsStore()
        let dbPath = Self.resolveMirrorDatabasePath()
        let store: SovereignMirrorStore
        if let opened = try? SovereignMirrorStore(path: dbPath) {
            store = opened
        } else {
            store = try! SovereignMirrorStore(path: ":memory:")
        }

        let ble = SovereignBleCentralManager(credentialsStore: credentials)
        let player = RemoteAudioPlayer()
        let ctrl = RemoteSovereignController(
            credentialsStore: credentials,
            mirrorStore: store,
            bleManager: ble,
            audioPlayer: player
        )

        self.credentialsStore = credentials
        self.mirrorStore = store
        self.bleManager = ble
        self.audioPlayer = player
        self.controller = ctrl
    }

    private static func resolveMirrorDatabasePath() -> String {
        let fm = FileManager.default
        let appSupport = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? fm.temporaryDirectory
        let dir = appSupport.appendingPathComponent("Sunbo", isDirectory: true)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        let dbUrl = dir.appendingPathComponent("sovereign_mirror.sqlite")
        // Exclude local mirror DB from iCloud Backup to maintain 100% local-only privacy.
        var resourceValues = URLResourceValues()
        resourceValues.isExcludedFromBackup = true
        var mutableDir = dir
        try? mutableDir.setResourceValues(resourceValues)
        return dbUrl.path
    }
}
