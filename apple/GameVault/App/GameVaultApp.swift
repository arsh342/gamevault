import SwiftUI

@main
struct GameVaultApp: App {
    /// Opened once at launch: the only blocking work is reading one small file.
    @State private var app = AppModel.launch()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(app)
                #if os(macOS)
                .frame(minWidth: 640, minHeight: 520)
                #endif
        }
        #if os(macOS)
        .defaultSize(width: 1040, height: 760)
        #endif
        .commands {
            GameCommands()
            SidebarCommands()
        }
    }
}
