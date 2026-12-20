import SwiftUI
import UIKit

@main
struct PhuDeApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            CaptionScreen(model: delegate.model)
                .preferredColorScheme(.dark)
                .onChange(of: phase) { delegate.model.onPhase($0) }
        }
    }
}

final class AppDelegate: NSObject, UIApplicationDelegate {
    @MainActor lazy var model = CaptionModel()

    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        model.launch()
        return true
    }

    func applicationWillTerminate(_ application: UIApplication) {
        model.terminate()
    }
}
