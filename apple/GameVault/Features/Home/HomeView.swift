import SwiftUI

/// Where the Games section can navigate to.
enum GameRoute: Hashable {
    case turnGame(TurnGameModel)
}

/// Home: a header and a grid of game cards. Tapping a card opens its setup sheet.
struct HomeView: View {
    @Binding var path: [GameRoute]
    @Environment(AppModel.self) private var app
    @State private var setupFor: GameInfo?
    @State private var pendingGame: TurnGameModel?
    @State private var startError: String?

    /// Games still being ported to the new core, shown as "coming soon".
    private static let upcoming: [(id: String, name: String)] = [
        ("fourinarow", "Four in a Row"), ("chess", "Chess"), ("checkers", "Checkers"),
        ("ludo", "Ludo"), ("dotsboxes", "Dots & Boxes"), ("memory", "Memory Match"),
        ("sudoku", "Sudoku"), ("minesweeper", "Minesweeper"), ("wordhunch", "WordHunch"),
        ("wordsearch", "Word Search"), ("stackfall", "Stackfall"),
    ]

    private let columns = [GridItem(.adaptive(minimum: 280, maximum: 420), spacing: Tokens.Space.l)]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.xl) {
                header
                LazyVGrid(columns: columns, alignment: .leading, spacing: Tokens.Space.l) {
                    ForEach(app.catalog, id: \.id) { info in
                        Button { setupFor = info } label: { GameCard(info: info) }
                            .buttonStyle(CardButtonStyle())
                            .accessibilityHint(Text("Opens game setup"))
                    }
                }
                comingSoon
            }
            .padding(.horizontal, Tokens.Space.l)
            .padding(.vertical, Tokens.Space.xl)
            .frame(maxWidth: 960, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .background(Tokens.Palette.background.ignoresSafeArea())
        .navigationTitle("Games")
        #if os(iOS)
        .toolbar(.hidden, for: .navigationBar)
        #endif
        .navigationDestination(for: GameRoute.self) { route in
            switch route {
            case .turnGame(let model):
                TicTacToeView(model: model)
            }
        }
        .sheet(item: $setupFor, onDismiss: {
            if let game = pendingGame {
                pendingGame = nil
                path.append(.turnGame(game))
            }
        }) { info in
            GameSetupSheet(info: info) { setup in
                start(setup)
            }
        }
        #if DEBUG
        .task { if DebugLaunch.opensSetup { setupFor = app.catalog.first } }
        #endif
        .alert("Couldn't start the game", isPresented: Binding(get: { startError != nil }, set: { if !$0 { startError = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(startError ?? "")
        }
    }

    private func start(_ setup: GameSetup) {
        do {
            let model = try TurnGameModel(setup: setup, playerName: app.settings.playerName, store: app.store)
            model.onFinished = { [weak app] in app?.gameFinished() }
            pendingGame = model
        } catch {
            startError = error.localizedDescription
        }
        setupFor = nil
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xs) {
            Text("GameVault")
                .textRole(.display)
                .foregroundStyle(Tokens.Palette.textPrimary)
            Text(greeting)
                .textRole(.body)
                .foregroundStyle(Tokens.Palette.textSecondary)
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }

    private var greeting: String {
        let name = app.settings.playerName.trimmingCharacters(in: .whitespaces)
        if name.isEmpty || name == "You" { return String(localized: "Pick a game and play.") }
        return String(localized: "Hi \(name), pick a game and play.")
    }

    private var comingSoon: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.m) {
            HStack(spacing: Tokens.Space.s) {
                Image(systemName: "sparkles")
                    .foregroundStyle(Tokens.Palette.brand)
                Text("More games coming")
                    .textRole(.headline)
                    .foregroundStyle(Tokens.Palette.textPrimary)
            }
            Text("These favourites are being rebuilt and will appear here soon.")
                .textRole(.callout)
                .foregroundStyle(Tokens.Palette.textSecondary)
            FlowLayout(spacing: Tokens.Space.s) {
                ForEach(Self.upcoming, id: \.id) { game in
                    HStack(spacing: Tokens.Space.xs) {
                        Image(systemName: GameInfo.symbol(for: game.id))
                            .imageScale(.small)
                            .foregroundStyle(Tokens.accent(for: game.id))
                        Text(game.name)
                            .textRole(.caption)
                            .foregroundStyle(Tokens.Palette.textSecondary)
                    }
                    .padding(.horizontal, Tokens.Space.m)
                    .padding(.vertical, Tokens.Space.s - 2)
                    .background(Capsule().fill(Tokens.Palette.surfaceSunken))
                }
            }
        }
        .padding(Tokens.Space.l)
        .frame(maxWidth: .infinity, alignment: .leading)
        .cardSurface()
        .accessibilityElement(children: .combine)
    }
}

/// A game on Home: accent tile with its symbol, name, tagline and modes.
struct GameCard: View {
    let info: GameInfo

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ZStack(alignment: .bottomLeading) {
                LinearGradient(colors: [info.accent, info.accent.opacity(0.75)], startPoint: .topLeading, endPoint: .bottomTrailing)
                Image(systemName: info.symbol)
                    .font(.system(size: 120, weight: .heavy))
                    .foregroundStyle(.white.opacity(0.13))
                    .rotationEffect(.degrees(-14))
                    .offset(x: 18, y: 26)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .trailing)
                    .accessibilityHidden(true)
                Image(systemName: info.symbol)
                    .font(.system(size: 30, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(Tokens.Space.l)
            }
            .frame(height: 112)
            .clipped()

            VStack(alignment: .leading, spacing: Tokens.Space.xs) {
                Text(info.name)
                    .textRole(.headline)
                    .foregroundStyle(Tokens.Palette.textPrimary)
                Text(info.tagline)
                    .textRole(.callout)
                    .foregroundStyle(Tokens.Palette.textSecondary)
                FlowLayout(spacing: Tokens.Space.xs) {
                    ForEach(info.modes, id: \.self) { mode in
                        Label(mode.title, systemImage: mode.systemImage)
                            .labelStyle(.titleAndIcon)
                            .textRole(.caption)
                            .lineLimit(1)
                            .fixedSize()
                            .foregroundStyle(info.accent)
                            .padding(.horizontal, Tokens.Space.s)
                            .padding(.vertical, Tokens.Space.xs)
                            .background(Capsule().fill(info.accent.opacity(0.12)))
                    }
                }
                .padding(.top, Tokens.Space.xs)
            }
            .padding(Tokens.Space.l)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.l, style: .continuous))
        .cardSurface()
        .shadow(color: .black.opacity(0.05), radius: 12, y: 4)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text("\(info.name). \(info.tagline)"))
        .accessibilityAddTraits(.isButton)
    }
}

/// Presses a card in slightly; lifts it on hover (Mac, iPad pointer).
private struct CardButtonStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var hovering = false

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(reduceMotion ? 1 : (configuration.isPressed ? 0.97 : (hovering ? 1.015 : 1)))
            .animation(.gvSpring, value: configuration.isPressed)
            .animation(.gvSpring, value: hovering)
            .onHover { hovering = $0 }
            .contentShape(RoundedRectangle(cornerRadius: Tokens.Radius.l, style: .continuous))
    }
}

/// Lays out children in rows, wrapping as needed.
struct FlowLayout: Layout {
    var spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        var x: CGFloat = 0, y: CGFloat = 0, rowHeight: CGFloat = 0, maxX: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > 0, x + size.width > width {
                x = 0; y += rowHeight + spacing; rowHeight = 0
            }
            x += size.width + spacing
            maxX = max(maxX, x - spacing)
            rowHeight = max(rowHeight, size.height)
        }
        return CGSize(width: proposal.width ?? maxX, height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX, y = bounds.minY, rowHeight: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > bounds.minX, x + size.width > bounds.maxX {
                x = bounds.minX; y += rowHeight + spacing; rowHeight = 0
            }
            view.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            x += size.width + spacing
            rowHeight = max(rowHeight, size.height)
        }
    }
}

extension GameInfo: @retroactive Identifiable {}
