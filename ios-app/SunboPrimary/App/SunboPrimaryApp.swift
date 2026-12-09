import SwiftUI

@main
struct SunboPrimaryApp: App {
    @Environment(\.scenePhase) private var scenePhase
    private let env = AppEnvironment()

    var body: some Scene {
        WindowGroup {
            RootShellView(controller: env.controller)
                .preferredColorScheme(.light)
                .tint(SunboPalette.heroCoral)
                .onChange(of: scenePhase) { _, newPhase in
                    if newPhase == .active {
                        env.controller.onAppBecameActive()
                    }
                }
        }
    }
}
