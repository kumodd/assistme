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
            RootShellView(controller: env.controller)
                .preferredColorScheme(.light)
                .tint(SunboPalette.heroCoral)
                .onChange(of: scenePhase) { _, newPhase in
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
