import SwiftUI

/// Where the Games section can navigate to.
enum GameRoute: Hashable {
    case turnGame(TurnGameModel)
    case puzzleGame(PuzzleGameModel)
    case stackfallGame(StackfallGameModel)
    case onlineGame
}

/// Home: wordmark header, Continue row, and the shelves of game covers.
/// Tapping a playable card opens its setup sheet.
struct HomeView: View {
    @Binding var path: [GameRoute]
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var typeSize
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var sizeClass
    #endif
    @State private var setupFor: GameInfo?
    @State private var pendingGame: GameRoute?
    @State private var startError: String?
    /// Width of the shelf area, for the column count.
    @State private var contentWidth: CGFloat = 0

    private var isCompact: Bool {
        #if os(iOS)
        sizeClass == .compact
        #else
        false
        #endif
    }

    /// Phone: two columns. iPad and Mac: as many columns of at least 168pt as
    /// fit, stretched to fill the width. Accessibility text sizes: one column.
    private var columns: [GridItem] {
        if typeSize.isAccessibilitySize {
            return [GridItem(.flexible(), spacing: Tokens.Space.l)]
        }
        if isCompact {
            return Array(repeating: GridItem(.flexible(), spacing: Tokens.Space.m, alignment: .top), count: 2)
        }
        let spacing = Tokens.Space.l
        let count = max(2, Int((contentWidth + spacing) / (Self.minCardWidth + spacing)))
        return Array(repeating: GridItem(.flexible(), spacing: spacing, alignment: .top), count: count)
    }

    private static let minCardWidth: CGFloat = 168

    var body: some View {
        let entries = app.shelfEntries
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.xxl) {
                header
                if let last = app.lastPlayed, let entry = entries.first(where: { $0.id == last.gameId && $0.isPlayable }) {
                    ContinueRow(entry: entry, summary: last.summary) { replayLast() }
                }
                ForEach(Shelf.allCases) { shelf in
                    let games = entries.filter { $0.game.shelf == shelf }
                    if !games.isEmpty {
                        shelfSection(shelf, games: games)
                    }
                }
            }
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { contentWidth = $0 }
            .padding(.horizontal, isCompact ? Tokens.Space.l : Tokens.Space.xl)
            .padding(.top, Tokens.Space.l)
            .padding(.bottom, Tokens.Space.xxxl)
            .frame(maxWidth: 1200, alignment: .leading)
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
                switch model.info.id {
                case "tictactoe": TicTacToeView(model: model) { changeSetup(for: model.info) }
                case "fourinarow": FourInARowView(model: model) { changeSetup(for: model.info) }
                case "checkers": CheckersView(model: model) { changeSetup(for: model.info) }
                case "dotsboxes": DotsBoxesView(model: model) { changeSetup(for: model.info) }
                case "chess": ChessView(model: model) { changeSetup(for: model.info) }
                case "ludo": LudoView(model: model) { changeSetup(for: model.info) }
                case "wordhunch": WordHunchView(model: model) { changeSetup(for: model.info) }
                default:
                    ContentUnavailableView("Coming Soon", systemImage: "clock")
                }
            case .puzzleGame(let model):
                switch model.info.id {
                case "sudoku": SudokuView(model: model) { changeSetup(for: model.info) }
                case "minesweeper": MinesweeperView(model: model) { changeSetup(for: model.info) }
                case "memory": MemoryView(model: model) { changeSetup(for: model.info) }
                case "wordsearch": WordSearchView(model: model) { changeSetup(for: model.info) }
                default: ContentUnavailableView("Coming Soon", systemImage: "clock")
                }
            case .stackfallGame(let model):
                StackfallView(model: model, onBack: { if !path.isEmpty { path.removeLast() } }) {
                    changeSetup(for: model.setup.info)
                }
            case .onlineGame:
                ContentUnavailableView(
                    "Online Multiplayer Unavailable",
                    systemImage: "person.2.slash",
                    description: Text("Online matchmaking and multiplayer are not implemented yet.")
                )
            }
        }
        .sheet(item: $setupFor, onDismiss: {
            if let game = pendingGame {
                pendingGame = nil
                path.append(game)
            }
        }) { info in
            GameSetupSheet(info: info) { setup in
                start(setup)
            }
        }
        #if DEBUG
        .task {
            if DebugLaunch.opensSetup { setupFor = DebugLaunch.setupGame(app: app) }
        }
        #endif
        .alert("Couldn't start the game", isPresented: Binding(get: { startError != nil }, set: { if !$0 { startError = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(startError ?? "")
        }
    }

    // MARK: Actions

    private func start(_ setup: GameSetup) {
        do {
            if setup.info.id == "stackfall" {
                pendingGame = .stackfallGame(app.startStackfall(setup))
            } else if Self.puzzleGameIds.contains(setup.info.id) {
                pendingGame = .puzzleGame(try app.startPuzzle(setup))
            } else {
                pendingGame = .turnGame(try app.startGame(setup))
            }
        } catch {
            startError = error.localizedDescription
        }
        setupFor = nil
    }

    private func replayLast() {
        guard let setup = app.lastSetup() else { return }
        do {
            if setup.info.id == "stackfall" {
                path.append(.stackfallGame(app.startStackfall(setup)))
            } else if Self.puzzleGameIds.contains(setup.info.id) {
                path.append(.puzzleGame(try app.startPuzzle(setup)))
            } else {
                path.append(.turnGame(try app.startGame(setup)))
            }
        } catch {
            startError = error.localizedDescription
        }
    }

    private static let puzzleGameIds: Set<String> = ["sudoku", "minesweeper", "memory", "wordsearch"]

    private func changeSetup(for info: GameInfo) {
        if !path.isEmpty { path.removeLast() }
        setupFor = info
    }

    // MARK: Header

    private var header: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.s) {
            HStack(alignment: .center, spacing: Tokens.Space.m) {
                BrandMark()
                    .frame(width: 34, height: 34)
                Text(verbatim: "Pixels & Pawns")
                    .textRole(.display)
                    .foregroundStyle(Tokens.Palette.textPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 0)
            }
            HStack(alignment: .center, spacing: Tokens.Space.s) {
                Text(greeting)
                    .textRole(.callout)
                    .foregroundStyle(Tokens.Palette.textSecondary)
                Spacer(minLength: 0)
                if app.currentStreak > 0 {
                    Chip(text: String(localized: "Streak \(app.currentStreak)"), systemImage: "flame.fill", tone: .brand)
                        .accessibilityLabel(Text("Win streak: \(app.currentStreak)"))
                }
            }
        }
    }

    private var greeting: String {
        let name = app.settings.playerName.trimmingCharacters(in: .whitespaces)
        let hour = Calendar.current.component(.hour, from: Date())
        let part = hour < 12 ? String(localized: "Good morning") : hour < 18 ? String(localized: "Good afternoon") : String(localized: "Good evening")
        if name.isEmpty || name == "You" { return String(localized: "\(part). Pick a game.") }
        return String(localized: "\(part), \(name). Pick a game.")
    }

    // MARK: Shelves

    private func shelfSection(_ shelf: Shelf, games: [ShelfEntry]) -> some View {
        VStack(alignment: .leading, spacing: Tokens.Space.m) {
            Text(shelf.title)
                .textRole(.title)
                .foregroundStyle(Tokens.Palette.textPrimary)
                .accessibilityAddTraits(.isHeader)
            LazyVGrid(columns: columns, alignment: .leading, spacing: Tokens.Space.l) {
                ForEach(games) { entry in
                    if let info = entry.info {
                        Button { setupFor = info } label: { GameCard(entry: entry) }
                            .buttonStyle(.plain)
                            .background(Tokens.Palette.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.l, style: .continuous))
                            .overlay {
                                RoundedRectangle(cornerRadius: Tokens.Radius.l, style: .continuous)
                                    .strokeBorder(Tokens.Palette.border, lineWidth: 1)
                            }
                            .accessibilityHint(Text("Opens game setup"))
                    } else {
                        GameCard(entry: entry)
                            .background(Tokens.Palette.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.l, style: .continuous))
                            .overlay {
                                RoundedRectangle(cornerRadius: Tokens.Radius.l, style: .continuous)
                                    .strokeBorder(Tokens.Palette.border, lineWidth: 1)
                            }
                    }
                }
            }
        }
    }
}

// MARK: - Card

/// A game on the shelf: cover (top ~60%), name, tagline and mode chips.
/// Games that aren't playable yet show a dimmed cover and a "Coming soon" chip.
struct GameCard: View {
    let entry: ShelfEntry
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            GameCover(id: entry.id, dimmed: !entry.isPlayable)
                .aspectRatio(1.12, contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.l - Tokens.Space.s + 2, style: .continuous))
                .padding([.horizontal, .top], Tokens.Space.s - 2)

            VStack(alignment: .leading, spacing: Tokens.Space.xs) {
                Text(entry.name)
                    .textRole(.headline)
                    .foregroundStyle(entry.isPlayable ? Tokens.Palette.textPrimary : Tokens.Palette.textSecondary)
                    .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                    .minimumScaleFactor(0.85)
                if typeSize.isAccessibilitySize {
                    tagline.lineLimit(6).fixedSize(horizontal: false, vertical: true)
                } else {
                    // A hidden two-line placeholder sizes the slot (line spacing included),
                    // so chips line up across a row whether the tagline wraps or not.
                    Text(verbatim: "Ag\nAg")
                        .textRole(.callout)
                        .hidden()
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .overlay(alignment: .topLeading) { tagline.lineLimit(2) }
                        .accessibilityHidden(true)
                }
                FlowLayout(spacing: Tokens.Space.xs) {
                    if entry.isPlayable {
                        ForEach(entry.modeChips, id: \.self) { chip in
                            Chip(text: chip.title)
                        }
                    } else {
                        Chip(text: String(localized: "Coming soon"), systemImage: "clock")
                    }
                }
                .padding(.top, Tokens.Space.xs)
            }
            .padding(.horizontal, Tokens.Space.m)
            .padding(.top, Tokens.Space.m)
            .padding(.bottom, Tokens.Space.m)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(entry.isPlayable
            ? "\(entry.name). \(entry.game.tagline)"
            : "\(entry.name), coming soon"))
        .accessibilityAddTraits(entry.isPlayable ? .isButton : [])
    }

    private var tagline: some View {
        Text(entry.game.tagline)
            .textRole(.callout)
            .foregroundStyle(Tokens.Palette.textSecondary)
    }
}


// MARK: - Continue

/// The last game played, with "Play again" straight into the same setup.
private struct ContinueRow: View {
    let entry: ShelfEntry
    let summary: String
    let onPlay: () -> Void

    @ScaledMetric(relativeTo: .headline) private var thumb: CGFloat = 56

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.m) {
            Text("Continue")
                .textRole(.title)
                .foregroundStyle(Tokens.Palette.textPrimary)
                .accessibilityAddTraits(.isHeader)
            ViewThatFits(in: .horizontal) {
                HStack(spacing: Tokens.Space.m) {
                    gameInfo
                    Spacer(minLength: Tokens.Space.s)
                    playButton.fixedSize()
                }
                VStack(alignment: .leading, spacing: Tokens.Space.m) {
                    gameInfo
                    playButton
                }
            }
            .padding(Tokens.Space.m)
            .frame(maxWidth: .infinity, alignment: .leading)
            .paperCard(radius: Tokens.Radius.l, fill: Tokens.Palette.surface)
        }
    }

    private var gameInfo: some View {
        HStack(spacing: Tokens.Space.m) {
            GameCover(id: entry.id)
                .frame(width: thumb, height: thumb)
                .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous))
            VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                Text(entry.name)
                    .textRole(.headline)
                    .foregroundStyle(Tokens.Palette.textPrimary)
                Text(summary)
                    .textRole(.callout)
                    .foregroundStyle(Tokens.Palette.textSecondary)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private var playButton: some View {
        Button(action: onPlay) {
            Label("Play again", systemImage: "play.fill")
        }
        .buttonStyle(SlabButtonStyle(colors: .game(entry.id), minHeight: 48, fullWidth: false,
                                     horizontalPadding: Tokens.Space.l))
        .accessibilityLabel(Text("Play \(entry.name) again"))
    }
}

// MARK: - Brand mark

/// GameVault's small marigold tile: a slab with four pips, one round.
struct BrandMark: View {
    var body: some View {
        GeometryReader { proxy in
            let s = min(proxy.size.width, proxy.size.height)
            let depth = max(2, s * 0.09)
            let pip = s * 0.22
            let gap = s * 0.1
            Grid(horizontalSpacing: gap, verticalSpacing: gap) {
                GridRow {
                    RoundedRectangle(cornerRadius: pip * 0.3).frame(width: pip, height: pip)
                    Circle().frame(width: pip, height: pip)
                }
                GridRow {
                    RoundedRectangle(cornerRadius: pip * 0.3).frame(width: pip, height: pip)
                    RoundedRectangle(cornerRadius: pip * 0.3).frame(width: pip, height: pip)
                }
            }
            .foregroundStyle(Tokens.Palette.onBrand)
            .frame(width: s, height: s - depth)
            .slab(.brand, shape: .rounded(s * 0.26), depth: depth)
        }
        .accessibilityHidden(true)
    }
}

extension GameInfo: @retroactive Identifiable {}
