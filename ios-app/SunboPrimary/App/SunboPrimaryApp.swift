import SwiftUI
import UIKit

/// Application delegate ensuring `AppEnvironment.shared` (and therefore `CBCentralManager` with
/// persistent restore identifier `com.personalai.sunbo.sovereign.central`) initializes immediately
/// inside `application(_:didFinishLaunchingWithOptions:)`—even when iOS wakes Sunbo headlessly
/// in the background after memory eviction via CoreBluetooth State Restoration.
@MainActor
final class SunboAppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        let env = AppEnvironment.shared
        let launchedInBackground = (application.applicationState == .background)
            || (launchOptions?[.bluetoothCentrals] != nil)
        env.bleManager.setAppForegroundState(!launchedInBackground)
        if launchedInBackground {
            env.controller.onAppEnteredBackground()
        }
        return true
    }
}

@main
struct SunboPrimaryApp: App {
    @UIApplicationDelegateAdaptor(SunboAppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var scenePhase
    private let env = AppEnvironment.shared

    var body: some Scene {
        WindowGroup {
            ZStack {
                RootShellView(controller: env.controller)
                if env.privacyLockManager.isLocked {
                    CompanionBiometricLockScreen(lockManager: env.privacyLockManager)
                        .transition(.opacity)
                }
                if env.privacyLockManager.isPrivacyVeilVisible {
                    CompanionPrivacyVeilView()
                        .transition(.opacity)
                }
            }
            .preferredColorScheme(env.controller.keyBundle.isStealthDark ? .dark : .light)
            .tint(SunboPalette.heroCoral)
            .onChange(of: scenePhase) { _, newPhase in
                env.privacyLockManager.handleScenePhaseChange(newPhase)
                switch newPhase {
                case .active:
                    env.controller.onAppBecameActive()
                case .background:
                    env.controller.onAppEnteredBackground()
                default:
                    break
                }
            }
        }
    }
}

private struct CompanionBiometricLockScreen: View {
    let lockManager: CompanionPrivacyLockManager

    var body: some View {
        ZStack {
            SunboPalette.canvas.ignoresSafeArea()
            VStack(spacing: 18) {
                Circle()
                    .fill(SunboPalette.emeraldSoft)
                    .frame(width: 76, height: 76)
                    .overlay(
                        Image(systemName: "faceid")
                            .font(.system(size: 32, weight: .semibold))
                            .foregroundStyle(SunboPalette.emerald)
                    )
                Text("Sunbo Vault Locked")
                    .font(.title2.bold())
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text("Zero iCloud Sync · Local Keychain & Hardware Biometric Protection")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkMuted)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 28)
                if let err = lockManager.lastAuthError {
                    Text(err)
                        .font(.caption)
                        .foregroundStyle(SunboPalette.heroCoral)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 24)
                }
                Button {
                    lockManager.unlockWithBiometrics()
                } label: {
                    Label(lockManager.isAuthenticating ? "Verifying…" : "Unlock with Face ID", systemImage: "lock.open.fill")
                        .font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 22)
                        .padding(.vertical, 12)
                        .background(SunboPalette.emerald, in: Capsule())
                        .foregroundStyle(.white)
                }
                .disabled(lockManager.isAuthenticating)
            }
        }
        .onAppear {
            lockManager.unlockWithBiometrics()
        }
    }
}

private struct CompanionPrivacyVeilView: View {
    var body: some View {
        ZStack {
            Rectangle().fill(.ultraThinMaterial).ignoresSafeArea()
            SunboPalette.canvas.opacity(0.92).ignoresSafeArea()
            VStack(spacing: 10) {
                Image(systemName: "shield.lefthalf.filled")
                    .font(.system(size: 36, weight: .semibold))
                    .foregroundStyle(SunboPalette.emerald)
                Text("Sunbo Companion")
                    .font(.headline)
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text("Encrypted Boardroom Privacy Shield")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkMuted)
            }
        }
    }
}
