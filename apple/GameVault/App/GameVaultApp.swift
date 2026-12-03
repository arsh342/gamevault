import SwiftUI

@main
struct GameVaultApp: App {
    /// Opened once at launch: the only blocking work is reading one small file.
    @State private var app = AppModel.launch()

    init() {
        #if os(iOS)
        Self.styleNavigationTitles()
        #endif
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(app)
                #if os(macOS)
                // Keeps the board at least 360pt in the game screen.
                .frame(minWidth: 720, minHeight: 640)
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

    #if os(iOS)
    /// Navigation titles in the rounded display face and ink colour (DESIGN_LANGUAGE.md §4).
    private static func styleNavigationTitles() {
        func rounded(_ style: Tokens.TextStyle, textStyle: UIFont.TextStyle) -> UIFont {
            let weight: UIFont.Weight = style.weight == .heavy ? .heavy : .bold
            let base = UIFont.systemFont(ofSize: style.size, weight: weight)
            let font = base.fontDescriptor.withDesign(.rounded).map { UIFont(descriptor: $0, size: style.size) } ?? base
            return UIFontMetrics(forTextStyle: textStyle).scaledFont(for: font)
        }
        let ink = UIColor(Tokens.Palette.textPrimary)
        let bar = UINavigationBar.appearance()
        bar.largeTitleTextAttributes = [.font: rounded(Tokens.Typography.display, textStyle: .largeTitle), .foregroundColor: ink]
        bar.titleTextAttributes = [.font: rounded(Tokens.Typography.headline, textStyle: .headline), .foregroundColor: ink]
    }
    #endif
}
