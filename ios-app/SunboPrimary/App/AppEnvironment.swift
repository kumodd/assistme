import Foundation
import SunboProtocol

/// Composition root wiring hardware Keychain credentials (`ThisDeviceOnly`), actor-isolated
/// SQLite3+FTS5 store (RAM-only `:memory:` by default in Stateless Mode, or `NSFileProtectionComplete`
/// + `isExcludedFromBackup = true` when optional offline mirror is enabled), CoreBluetooth Central,
/// RAM-only `RemoteAudioPlayer`, and `RemoteSovereignController`.
@MainActor
public final class AppEnvironment {
    /// Singleton initialized early in `SunboAppDelegate.didFinishLaunchingWithOptions` so
    /// CoreBluetooth State Restoration always receives `willRestoreState` even on background wakes.
    public static let shared = AppEnvironment()

    public let credentialsStore: KeychainCredentialsStore
    public let mirrorStore: SovereignMirrorStore
    public let bleManager: SovereignBleCentralManager
    public let audioPlayer: RemoteAudioPlayer
    public let controller: RemoteSovereignController

    public init() {
        let credentials = KeychainCredentialsStore()
        let identity = credentials.getOrCreateIdentity()

        let store: SovereignMirrorStore
        if identity.isStatelessMode {
            // Strictly stateless RAM-only mode: shred any legacy mirror DB files and force fresh sync in RAM.
            Self.shredOnDiskMirrorFiles()
            RemoteAudioPlayer.shredLegacyDiskCache()
            if identity.lastVaultRevision != 0 {
                credentials.resetVaultRevision()
            }
            store = try! SovereignMirrorStore(path: ":memory:")
        } else {
            let dbPath = Self.resolveProtectedMirrorDatabasePath()
            if let opened = try? SovereignMirrorStore(path: dbPath) {
                store = opened
            } else {
                store = try! SovereignMirrorStore(path: ":memory:")
            }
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

    public static func shredOnDiskMirrorFiles() {
        let fm = FileManager.default
        guard let appSupport = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else { return }
        let dir = appSupport.appendingPathComponent("Sunbo", isDirectory: true)
        guard fm.fileExists(atPath: dir.path) else { return }
        if let files = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) {
            for f in files {
                RemoteAudioPlayer.secureShredFile(at: f)
            }
        }
        try? fm.removeItem(at: dir)
    }

    private static func resolveProtectedMirrorDatabasePath() -> String {
        let fm = FileManager.default
        let appSupport = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? fm.temporaryDirectory
        let dir = appSupport.appendingPathComponent("Sunbo", isDirectory: true)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        // Strictly exclude from iCloud / iTunes backups and enforce Complete File Protection while locked.
        var resourceValues = URLResourceValues()
        resourceValues.isExcludedFromBackup = true
        var mutableDir = dir
        try? mutableDir.setResourceValues(resourceValues)
        try? fm.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: dir.path)
        let dbUrl = dir.appendingPathComponent("sovereign_mirror.sqlite")
        if fm.fileExists(atPath: dbUrl.path) {
            try? fm.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: dbUrl.path)
        }
        return dbUrl.path
    }
}
