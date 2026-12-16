import SwiftUI

enum AppSection: String, CaseIterable, Identifiable, Hashable {
    case games, stats, settings

    var id: String { rawValue }

    var title: LocalizedStringKey {
        switch self {
        case .games: "Games"
        case .stats: "Stats"
        case .settings: "Settings"
        }
    }

    var index: Int { Self.allCases.firstIndex(of: self) ?? 0 }

    var systemImage: String {
        switch self {
        case .games: "square.grid.2x2.fill"
        case .stats: "chart.bar.fill"
        case .settings: "gearshape.fill"
        }
    }
}

/// Tab bar on iPhone (and compact iPad windows); sidebar on iPad and Mac.
struct RootView: View {
    @Environment(AppModel.self) private var app
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var sizeClass
    #endif
    @SceneStorage("section") private var section: AppSection = .games
    @State private var gamesPath: [GameRoute] = []

    private var usesSidebar: Bool {
        #if os(iOS)
        sizeClass == .regular
        #else
        true
        #endif
    }

    var body: some View {
        Group {
            if usesSidebar {
                sidebarLayout
            } else {
                tabLayout
            }
        }
        .tint(Tokens.Palette.brand)
        .environment(\.hapticsEnabled, app.settings.haptics)
        #if DEBUG
        .task {
            await DebugLaunch.prepare(app: app)
            if let debugSection = DebugLaunch.section { section = debugSection }
            if let game = DebugLaunch.openGame(app: app) {
                section = .games
                gamesPath = [.turnGame(game)]
            }
        }
        .overlay {
            if DebugLaunch.showsGallery { CoverGallery().ignoresSafeArea() }
        }
        #endif
        .preferredColorScheme(app.settings.theme.colorScheme)
        #if os(macOS)
        // preferredColorScheme(nil) doesn't reliably switch a Mac window back
        // to the system appearance, so set the app's appearance directly too.
        .onAppear { applyMacAppearance(app.settings.theme) }
        .onChange(of: app.settings.theme) { _, theme in applyMacAppearance(theme) }
        #endif
    }

    private var tabLayout: some View {
        TabView(selection: $section) {
            NavigationStack(path: $gamesPath) { HomeView(path: $gamesPath) }
                .tabItem { Label(AppSection.games.title, systemImage: AppSection.games.systemImage) }
                .tag(AppSection.games)
            NavigationStack { StatsView() }
                .tabItem { Label(AppSection.stats.title, systemImage: AppSection.stats.systemImage) }
                .tag(AppSection.stats)
            NavigationStack { SettingsView() }
                .tabItem { Label(AppSection.settings.title, systemImage: AppSection.settings.systemImage) }
                .tag(AppSection.settings)
        }
    }

    private var sidebarLayout: some View {
        NavigationSplitView {
            // Our own selection look: a sunken row with a marigold indicator bar and
            // ink text. The system highlight would put white text on marigold.
            List {
                ForEach(AppSection.allCases) { item in
                    let selected = item == section
                    Button { section = item } label: {
                        Label {
                            Text(item.title)
                                .textRole(.headline)
                                .foregroundStyle(Tokens.Palette.textPrimary)
                        } icon: {
                            Image(systemName: item.systemImage)
                                .foregroundStyle(selected ? Tokens.Palette.brand : Tokens.Palette.textSecondary)
                        }
                        .padding(.vertical, Tokens.Space.xs)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .listRowBackground(SidebarSelection(selected: selected))
                    .accessibilityAddTraits(selected ? .isSelected : [])
                    .keyboardShortcut(KeyEquivalent(Character("\(item.index + 1)")), modifiers: .command)
                }
            }
            .scrollContentBackground(.hidden)
            .background(Tokens.Palette.surface.ignoresSafeArea())
            .navigationTitle("Pixels & Pawns")
            .navigationSplitViewColumnWidth(min: 180, ideal: 220, max: 280)
        } detail: {
            switch section {
            case .games:
                NavigationStack(path: $gamesPath) { HomeView(path: $gamesPath) }
            case .stats:
                NavigationStack { StatsView() }
            case .settings:
                NavigationStack { SettingsView() }
            }
        }
    }

    #if os(macOS)
    private func applyMacAppearance(_ theme: Theme) {
        switch theme {
        case .system: NSApp.appearance = nil
        case .light: NSApp.appearance = NSAppearance(named: .aqua)
        case .dark: NSApp.appearance = NSAppearance(named: .darkAqua)
        }
    }
    #endif
}

/// The selected sidebar row: sunken fill with a marigold bar at the leading edge.
private struct SidebarSelection: View {
    let selected: Bool

    var body: some View {
        if selected {
            RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous)
                .fill(Tokens.Palette.surfaceSunken)
                .overlay(alignment: .leading) {
                    Capsule()
                        .fill(Tokens.Palette.brand)
                        .frame(width: 4)
                        .padding(.vertical, Tokens.Space.s)
                        .padding(.leading, Tokens.Space.xs)
                }
                .padding(.horizontal, Tokens.Space.s)
        } else {
            Color.clear
        }
    }
}
