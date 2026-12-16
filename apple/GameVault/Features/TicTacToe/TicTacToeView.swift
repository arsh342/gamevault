import SwiftUI

/// The Tic Tac Toe screen: top bar, player plaques, status, the board in a
/// well, the action dock and the result card. Renders `TurnGameModel.snapshot`;
/// every decision is the core's.
struct TicTacToeView: View {
    @Bindable var model: TurnGameModel
    /// Leaves the game and reopens its setup sheet.
    var onChangeSetup: () -> Void = {}

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var sizeClass
    private var isRegularWidth: Bool { sizeClass == .regular }
    #else
    private var isRegularWidth: Bool { true }
    #endif
    @FocusState private var boardFocused: Bool
    @State private var showResult = false
    @State private var showRules = false

    private var cells: [Mark] {
        if case let .ticTacToe(cells, _) = model.snapshot.board { return cells }
        return []
    }

    private var winningLine: [Int] {
        if case let .ticTacToe(_, line) = model.snapshot.board { return line.map(Int.init) }
        return []
    }

    private var modeCaption: String {
        model.isVsAI
            ? String(localized: "Vs AI · \(model.setup.difficulty.title)")
            : ModeChip.twoPlayers.title
    }

    var body: some View {
        GeometryReader { proxy in
            let wide = proxy.size.width > proxy.size.height * 1.1
            let largeScreen = isRegularWidth || wide
            VStack(spacing: Tokens.Space.m) {
                topBar
                if wide {
                    HStack(alignment: .center, spacing: Tokens.Space.xxl) {
                        board
                        VStack(spacing: Tokens.Space.l) {
                            plaques(axis: .vertical)
                            StatusLine(text: statusText)
                            Spacer(minLength: 0)
                            dock
                        }
                        .frame(width: min(340, proxy.size.width * 0.36))
                    }
                    .frame(maxWidth: 1100)
                } else {
                    VStack(spacing: 0) {
                        plaques(axis: .horizontal)
                        Spacer(minLength: Tokens.Space.l)
                        // The status stays attached to the board; spare height goes around the pair.
                        VStack(spacing: Tokens.Space.m) {
                            StatusLine(text: statusText)
                            board
                        }
                        .layoutPriority(1)
                        Spacer(minLength: Tokens.Space.l)
                        dock
                    }
                    .frame(maxWidth: 600)
                }
            }
            .padding(.horizontal, Tokens.Space.l)
            .padding(.top, Tokens.Space.s)
            .padding(.bottom, Tokens.Space.s)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .overlay {
                // On large screens the card is centred over a paper scrim.
                if showResult && largeScreen {
                    Tokens.Palette.background.opacity(0.72).ignoresSafeArea()
                        .transition(.opacity)
                }
            }
            .overlay(alignment: largeScreen ? .center : .bottom) {
                if showResult {
                    resultCard
                        .frame(maxWidth: 460)
                        .padding(Tokens.Space.l)
                        .transition(reduceMotion
                            ? .opacity
                            : .move(edge: .bottom).combined(with: .opacity))
                }
            }
            .overlay {
                if showResult, model.winningSeat != nil {
                    PaperBurst(colors: [model.info.accent, Tokens.Palette.brand,
                                        Tokens.seatColor(model.winningSeat ?? 0)],
                               origin: UnitPoint(x: 0.5, y: largeScreen ? 0.4 : 0.62))
                        .ignoresSafeArea()
                }
            }
        }
        .background(Tokens.Palette.background.ignoresSafeArea())
        .navigationTitle(model.info.name)
        .navigationBarBackButtonHidden(true)
        #if os(iOS)
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        #endif
        .focusable()
        .focusEffectDisabled()
        .focused($boardFocused)
        .onKeyPress(characters: .decimalDigits, phases: .down) { press in
            guard let digit = Int(press.characters), (1...9).contains(digit) else { return .ignored }
            model.tap(UInt32(digit - 1))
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
        .task(id: model.isOver) {
            guard model.isOver else {
                withAnimation(.gvQuick) { showResult = false }
                return
            }
            try? await Task.sleep(for: .seconds(Tokens.Motion.resultDelay))
            guard !Task.isCancelled, model.isOver else { return }
            withAnimation(reduceMotion ? .gvReducedFade : .gvSpring) { showResult = true }
        }
        .task {
            app.sounds.preload()
            boardFocused = true
            model.start()
        }
        .onDisappear { model.stop() }
        .sheet(isPresented: $showRules) {
            HowToPlaySheet(gameId: model.info.id, name: model.info.name)
        }
    }

    private var statusText: String {
        model.isOver ? model.resultTitle : model.statusText
    }

    // MARK: Parts

    private var topBar: some View {
        GameTopBar(title: model.info.name, caption: modeCaption, onBack: { dismiss() }) {
            Button { showRules = true } label: {
                Label("How to play", systemImage: "book.closed")
            }
            .buttonStyle(.plain)
            Button { model.restart() } label: {
                Label("Restart", systemImage: "arrow.counterclockwise")
            }
            .buttonStyle(.plain)
            .disabled(model.snapshot.moveCount == 0)
            Button(action: onChangeSetup) {
                Label("New setup", systemImage: "slider.horizontal.3")
            }
            .buttonStyle(.plain)
        }
    }

    private var board: some View {
        TicTacToeBoard(
            cells: cells,
            winningLine: winningLine,
            isFinished: model.isOver,
            isPlayable: { model.isLegal(UInt32($0)) },
            onTap: { model.tap(UInt32($0)) }
        )
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(Text("Board"))
    }

    private func plaques(axis: Axis) -> some View {
        let layout = axis == .horizontal
            ? AnyLayout(HStackLayout(spacing: Tokens.Space.m))
            : AnyLayout(VStackLayout(spacing: Tokens.Space.m))
        return layout {
            ForEach(0..<max(2, model.snapshot.seats.count), id: \.self) { seat in
                let toMove = Int(model.snapshot.toMove) == seat
                Plaque(
                    seat: seat,
                    seatLabel: model.seatLabel(seat),
                    name: model.seatName(seat),
                    score: model.sessionWins.indices.contains(seat) ? model.sessionWins[seat] : 0,
                    isActive: !model.isOver && toMove,
                    isThinking: model.isAIThinking && toMove,
                    isWinner: model.winningSeat == seat
                )
            }
        }
        .padding(.top, Tokens.Space.xs)
    }

    private var dock: some View {
        ActionDock {
            Button {
                model.undo()
            } label: {
                Label("Undo", systemImage: "arrow.uturn.backward")
            }
            .buttonStyle(SlabButtonStyle(colors: .secondary, minHeight: 48))
            .disabled(!model.canUndo)
            .accessibilityHint(Text("Takes back your last move"))

            Button {
                model.restart()
            } label: {
                Label("Restart", systemImage: "arrow.counterclockwise")
            }
            .buttonStyle(SlabButtonStyle(colors: .secondary, minHeight: 48))
            .disabled(model.snapshot.moveCount == 0)
            .accessibilityHint(Text("Starts a new game with the same players"))
        }
        .opacity(showResult ? 0 : 1)
        .allowsHitTesting(!showResult)
    }

    private var resultCard: some View {
        ResultCard(
            gameId: model.info.id,
            title: model.resultTitle,
            summary: model.resultSummary,
            onPlayAgain: { model.restart() },
            onChangeSetup: onChangeSetup,
            onBack: { dismiss() }
        )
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
