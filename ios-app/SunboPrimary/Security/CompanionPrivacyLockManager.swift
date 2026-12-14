import Foundation
import LocalAuthentication
import Observation
import SwiftUI

/// Executive biometric privacy lock + app-switcher blur veil manager for Sunbo Companion.
@Observable
@MainActor
public final class CompanionPrivacyLockManager {
    public var isLocked: Bool = false
    public var isPrivacyVeilVisible: Bool = false
    public var isAuthenticating: Bool = false
    public var lastAuthError: String?

    private let credentialsStore: KeychainCredentialsStore
    private var backgroundEnteredAt: Date?

    public init(credentialsStore: KeychainCredentialsStore) {
        self.credentialsStore = credentialsStore
        let identity = credentialsStore.getOrCreateIdentity()
        if identity.isFaceIdLockEnabled {
            self.isLocked = true
        }
    }

    public func lockNow() {
        lastAuthError = nil
        isLocked = true
    }

    public func handleScenePhaseChange(_ newPhase: ScenePhase) {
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
        if !identity.isFaceIdLockEnabled {
            isLocked = false
            lastAuthError = nil
        }
    }

    public func unlockWithBiometrics() {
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
