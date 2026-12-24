import HereKit
import SwiftUI

// Here on the iPhone: the API's Moments, places and trips, read into a copy on the phone. It
// only reads for now; nothing is written, changed or published here.

@main
struct HereApp: App {
    @State private var app = AppModel()
    @State private var router = Router()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(app)
                .environment(router)
                .tint(Ink.accent)
                .onOpenURL { router.open($0) }
                .task {
                    #if DEBUG
                    // A page to open from the command line: `-debug_open moments://map`.
                    if let link = UserDefaults.standard.string(forKey: "debug_open").flatMap(URL.init) { router.open(link) }
                    #endif
                }
                .onChange(of: phase, initial: true) { _, phase in
                    if phase == .active { Task { await app.sync() } }
                }
        }
    }
}
