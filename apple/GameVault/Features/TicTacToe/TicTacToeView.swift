import SwiftUI

/// The Tic Tac Toe screen: players, status, board, Undo / Restart and the
/// result banner. Renders `TurnGameModel.snapshot`; every decision is the core's.
struct TicTacToeView: View {
    @Bindable var model: TurnGameModel
    @Environment(AppModel.self) private var app
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @FocusState private var boardFocused: Bool

    private var accent: Color { model.info.accent }

    private var winnerColor: Color {
        if case let .won(seat) = model.snapshot.outcome { return Tokens.seat[Int(seat) % Tokens.seat.count] }
        return accent
    }

    private var cells: [Mark] {
        if case let .ticTacToe(cells, _) = model.snapshot.board { return cells }
        return []
    }

    private var winningLine: [Int] {
        if case let .ticTacToe(_, line) = model.snapshot.board { return line.map(Int.init) }
        return []
    }

    var body: some View {
        GeometryReader { proxy in
            let wide = proxy.size.width > proxy.size.height * 1.15
            Group {
                if wide {
                    HStack(spacing: Tokens.Space.xxl) {
                        board
                        VStack(spacing: Tokens.Space.l) {
                            players
                            status
                            Spacer(minLength: 0)
                            bottomPanel
                        }
                        .frame(maxWidth: 360)
                    }
                } else {
                    VStack(spacing: Tokens.Space.l) {
                        players
                        status
                        board
                        bottomPanel
                    }
                    .frame(maxWidth: 560)
                }
            }
            .padding(Tokens.Space.l)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(Tokens.Palette.background.ignoresSafeArea())
        .navigationTitle(model.info.name)
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.hidden, for: .tabBar)
        #endif
        .focusable()
        .focusEffectDisabled()
        .focused($boardFocused)
        .onKeyPress(characters: .decimalDigits, phases: .down) { press in
            guard let digit = Int(press.characters), (1...9).contains(digit) else { return .ignored }
            model.play(UInt32(digit - 1))
            return .handled
        }
        .focusedSceneValue(\.activeGame, model)
        .onChange(of: model.feedback) { _, event in
            if let event { app.play(event.kind) }
        }
        #if os(iOS)
        .sensoryFeedback(trigger: model.feedback) {
            guard app.settings.haptics, let kind = model.feedback?.kind else { return nil }
            switch kind {
            case .move: return .impact(weight: .light)
            case .victory: return .success
            case .defeat: return .error
            case .draw: return .warning
            }
        }
        #endif
        .task {
            app.sounds.preload()
            boardFocused = true
            model.start()
        }
        .onDisappear { model.stop() }
    }

    // MARK: Pieces

    private var board: some View {
        TicTacToeBoard(
            cells: cells,
            winningLine: winningLine,
            accent: accent,
            lineColor: winnerColor,
            isPlayable: { model.isLegal(UInt32($0)) },
            onTap: { model.play(UInt32($0)) }
        )
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(Text("Board"))
    }

    private var players: some View {
        HStack(spacing: Tokens.Space.m) {
            ForEach(0..<2, id: \.self) { seat in
                SeatChip(
                    label: model.seatLabel(seat),
                    name: model.seatName(seat),
                    color: Tokens.seat[seat],
                    isActive: !model.isOver && Int(model.snapshot.toMove) == seat,
                    isWinner: model.snapshot.outcome == .won(seat: UInt8(seat))
                )
            }
        }
        .animation(reduceMotion ? nil : .gvSpring, value: model.snapshot.toMove)
    }

    private var modeCaption: String {
        model.isVsAI
            ? String(localized: "Vs AI · \(model.setup.difficulty.title)")
            : PlayMode.local.title
    }

    private var status: some View {
        VStack(spacing: Tokens.Space.xxs) {
            HStack(spacing: Tokens.Space.s) {
                if model.isAIThinking {
                    ProgressView().controlSize(.small)
                }
                Text(model.isOver ? String(localized: "Game over") : model.statusText)
                    .textRole(.headline)
                    .foregroundStyle(Tokens.Palette.textPrimary)
                    .contentTransition(.opacity)
            }
            .frame(minHeight: 28)
            Text(modeCaption)
                .textRole(.caption)
                .foregroundStyle(Tokens.Palette.textTertiary)
        }
        .animation(.gvQuick, value: model.statusText)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.updatesFrequently)
    }

    @ViewBuilder private var bottomPanel: some View {
        ZStack {
            if model.isOver {
                ResultBanner(model: model, accent: accent)
                    .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
            } else {
                controls
                    .transition(.opacity)
            }
        }
        .animation(reduceMotion ? .gvQuick : .gvSpring, value: model.isOver)
    }

    private var controls: some View {
        HStack(spacing: Tokens.Space.m) {
            Button {
                model.undo()
            } label: {
                Label("Undo", systemImage: "arrow.uturn.backward")
            }
            .buttonStyle(SecondaryButtonStyle())
            .disabled(!model.canUndo)
            .accessibilityHint(Text("Takes back your last move"))

            Button {
                model.restart()
            } label: {
                Label("Restart", systemImage: "arrow.counterclockwise")
            }
            .buttonStyle(SecondaryButtonStyle())
            .disabled(model.snapshot.moveCount == 0)
            .accessibilityHint(Text("Starts a new game with the same players"))
        }
    }
}

/// A player's mark and name; the player to move is highlighted.
private struct SeatChip: View {
    let label: String
    let name: String
    let color: Color
    let isActive: Bool
    let isWinner: Bool

    var body: some View {
        HStack(spacing: Tokens.Space.s) {
            Text(label)
                .textRole(.headline)
                .foregroundStyle(color)
                .frame(width: 32, height: 32)
                .background(Circle().fill(color.opacity(0.14)))
            Text(name)
                .textRole(.callout)
                .foregroundStyle(Tokens.Palette.textPrimary)
                .lineLimit(1)
                .truncationMode(.tail)
            Spacer(minLength: 0)
            if isWinner {
                Image(systemName: "crown.fill")
                    .foregroundStyle(Tokens.Palette.warning)
                    .accessibilityHidden(true)
            }
        }
        .padding(.horizontal, Tokens.Space.m)
        .padding(.vertical, Tokens.Space.s)
        .frame(maxWidth: .infinity)
        .background(
            RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous)
                .fill(Tokens.Palette.surface)
        )
        .overlay(
            RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous)
                .strokeBorder(isActive || isWinner ? color : Tokens.Palette.border, lineWidth: isActive || isWinner ? 2 : 1)
        )
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text("\(label): \(name)"))
        .accessibilityValue(isWinner ? Text("Winner") : (isActive ? Text("To move") : Text("")))
    }
}

/// Shown when the game ends: the result and Play Again.
private struct ResultBanner: View {
    let model: TurnGameModel
    let accent: Color

    private var symbol: (String, Color) {
        switch model.snapshot.result {
        case .won: ("trophy.fill", Tokens.Palette.warning)
        case .lost: ("flag.fill", Tokens.Palette.danger)
        case .draw, .none: ("equal.circle.fill", Tokens.Palette.textSecondary)
        }
    }

    var body: some View {
        VStack(spacing: Tokens.Space.m) {
            HStack(spacing: Tokens.Space.s) {
                Image(systemName: symbol.0)
                    .foregroundStyle(symbol.1)
                    .accessibilityHidden(true)
                Text(model.statusText)
                    .textRole(.title)
                    .foregroundStyle(Tokens.Palette.textPrimary)
            }
            Button {
                model.restart()
            } label: {
                Label("Play Again", systemImage: "arrow.counterclockwise")
            }
            .buttonStyle(PrimaryButtonStyle(tint: accent))
            .keyboardShortcut(.defaultAction)
        }
        .padding(Tokens.Space.l)
        .cardSurface()
        .accessibilityElement(children: .contain)
    }
}

// MARK: - Menu commands (⌘Z undo, ⌘N new game)

private struct ActiveGameKey: FocusedValueKey {
    typealias Value = TurnGameModel
}

extension FocusedValues {
    /// The game shown in the focused window, for menu commands.
    var activeGame: TurnGameModel? {
        get { self[ActiveGameKey.self] }
        set { self[ActiveGameKey.self] = newValue }
    }
}

struct GameCommands: Commands {
    @FocusedValue(\.activeGame) private var game

    var body: some Commands {
        CommandGroup(replacing: .undoRedo) {
            if let game {
                Button("Undo Move") { game.undo() }
                    .keyboardShortcut("z", modifiers: .command)
                    .disabled(!game.canUndo)
            } else {
                // No game focused: keep normal text editing undo/redo working.
                Button("Undo") { Self.sendEditAction("undo:") }
                    .keyboardShortcut("z", modifiers: .command)
                Button("Redo") { Self.sendEditAction("redo:") }
                    .keyboardShortcut("z", modifiers: [.command, .shift])
            }
        }
        CommandGroup(replacing: .newItem) {
            Button("New Game") { game?.restart() }
                .keyboardShortcut("n", modifiers: .command)
                .disabled(game == nil)
        }
    }

    private static func sendEditAction(_ name: String) {
        #if os(macOS)
        NSApp.sendAction(Selector((name)), to: nil, from: nil)
        #endif
    }
}
