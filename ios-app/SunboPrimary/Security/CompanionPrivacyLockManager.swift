import Foundation
import LocalAuthentication
import Observation
import SwiftUI

/// Executive biometric privacy lock + app-switcher blur veil manager for Sunbo Companion.
@Observable
@MainActor
public final class CompanionPrivacyLockManager {
    private static let lockFeatureFlagKey = "sunbo.feature.vaultLockEnforced"

    /// Master vault lock feature flag: disabled (`false`) by default and configurable
    /// at runtime via Settings (`UserDefaults`), launch arguments (`-ENABLE_VAULT_LOCK` /
    /// `-DISABLE_VAULT_LOCK`), or test runs without requiring code changes.
    public static var isLockEnforced: Bool {
        let args = ProcessInfo.processInfo.arguments
        if args.contains("-DISABLE_VAULT_LOCK") { return false }
        if args.contains("-ENABLE_VAULT_LOCK") { return true }
        if ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil {
            return false
        }
        if let stored = UserDefaults.standard.object(forKey: lockFeatureFlagKey) as? Bool {
            return stored
        }
        return false
    }

    public var lockFeatureFlagEnabled: Bool = CompanionPrivacyLockManager.isLockEnforced
    public var isLocked: Bool = false
    public var isPrivacyVeilVisible: Bool = false
    public var isAuthenticating: Bool = false
    public var lastAuthError: String?

    private let credentialsStore: KeychainCredentialsStore
    private var backgroundEnteredAt: Date?

    public init(credentialsStore: KeychainCredentialsStore) {
        self.credentialsStore = credentialsStore
        let identity = credentialsStore.getOrCreateIdentity()
        self.lockFeatureFlagEnabled = Self.isLockEnforced
        if Self.isLockEnforced && identity.isFaceIdLockEnabled {
            self.isLocked = true
        }
    }

    public func setLockFeatureFlag(_ enabled: Bool) {
        UserDefaults.standard.set(enabled, forKey: Self.lockFeatureFlagKey)
        lockFeatureFlagEnabled = enabled
        if !enabled {
            isLocked = false
            isPrivacyVeilVisible = false
            lastAuthError = nil
            backgroundEnteredAt = nil
        } else {
            refreshPreferenceLockState()
        }
    }

    public func lockNow() {
        guard Self.isLockEnforced else {
            lastAuthError = nil
            isLocked = false
            return
        }
        lastAuthError = nil
        isLocked = true
    }

    public func handleScenePhaseChange(_ newPhase: ScenePhase) {
        guard Self.isLockEnforced else {
            isPrivacyVeilVisible = false
            isLocked = false
            backgroundEnteredAt = nil
            return
        }
        let identity = credentialsStore.getOrCreateIdentity()
        switch newPhase {
        case .inactive:
            isPrivacyVeilVisible = true
        case .background:
            isPrivacyVeilVisible = true
            backgroundEnteredAt = Date()
        case .active:
            isPrivacyVeilVisible = false
            if identity.isFaceIdLockEnabled, let entered = backgroundEnteredAt {
                let elapsed = Date().timeIntervalSince(entered)
                if elapsed >= TimeInterval(identity.effectiveAutoLockTimeoutSeconds) {
                    isLocked = true
                }
            }
            backgroundEnteredAt = nil
        @unknown default:
            break
        }
    }

    public func refreshPreferenceLockState() {
        let identity = credentialsStore.getOrCreateIdentity()
        if !Self.isLockEnforced || !identity.isFaceIdLockEnabled {
            isLocked = false
            lastAuthError = nil
        }
    }

    public func unlockWithBiometrics() {
        guard Self.isLockEnforced else {
            isLocked = false
            lastAuthError = nil
            return
        }
        guard !isAuthenticating else { return }
        let context = LAContext()
        var error: NSError?
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) else {
            lastAuthError = error?.localizedDescription ?? "Device passcode / Face ID unavailable."
            return
        }
        isAuthenticating = true
        lastAuthError = nil
        Task {
            do {
                let ok = try await context.evaluatePolicy(
                    .deviceOwnerAuthentication,
                    localizedReason: "Unlock your encrypted Sunbo Sovereign Companion notes and controls."
                )
                self.isAuthenticating = false
                if ok {
                    self.isLocked = false
                    self.lastAuthError = nil
                }
            } catch {
                self.isAuthenticating = false
                self.lastAuthError = error.localizedDescription
            }
        }
    }
}
