import SwiftUI

/// The screen every turn-based board game shares (DESIGN_LANGUAGE.md §7): top
/// bar, player plaques, the fixed status line, the board, the action dock and
/// the result card. The game supplies only its board, plus optional status,
/// plaque score and keyboard handling. Renders `TurnGameModel`; every rule
/// decision is the core's.
struct TurnGameScreen<Board: View>: View {
    @Bindable var model: TurnGameModel
    /// Leaves the game and reopens its setup sheet.
    let onChangeSetup: () -> Void
    /// Replaces the model's status line while the game is going ("Go again").
    let status: String?
    /// The number on each seat's plaque. Default: wins this session.
    let plaqueScore: ((Int) -> Int)?
    /// VoiceOver text for a plaque's score, e.g. "3 boxes".
    let plaqueScoreDescription: ((Int) -> String)?
    /// Keyboard input for the board. Return `.handled` when used.
    let onKey: (KeyPress) -> KeyPress.Result
    let board: () -> Board

    init(model: TurnGameModel,
         onChangeSetup: @escaping () -> Void,
         status: String? = nil,
         plaqueScore: ((Int) -> Int)? = nil,
         plaqueScoreDescription: ((Int) -> String)? = nil,
         onKey: @escaping (KeyPress) -> KeyPress.Result = { _ in .ignored },
         @ViewBuilder board: @escaping () -> Board) {
        self.model = model
        self.onChangeSetup = onChangeSetup
        self.status = status
        self.plaqueScore = plaqueScore
        self.plaqueScoreDescription = plaqueScoreDescription
        self.onKey = onKey
        self.board = board
    }

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var scheme
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var sizeClass
    private var isRegularWidth: Bool { sizeClass == .regular }
    #else
    private var isRegularWidth: Bool { true }
    #endif
    @FocusState private var boardFocused: Bool
    @State private var showResult = false
    @State private var showRules = false

    private var modeCaption: String {
        model.isVsAI
            ? String(localized: "Vs AI · \(model.setup.difficulty.title)")
            : ModeChip.twoPlayers.title
    }

    private var statusText: String {
        if model.isOver { return model.resultTitle }
        if model.isAIThinking { return model.statusText }
        return status ?? model.statusText
    }

    var body: some View {
        GeometryReader { proxy in
            let wide = proxy.size.width > proxy.size.height * 1.1
            let largeScreen = isRegularWidth || wide
            VStack(spacing: Tokens.Space.m) {
                topBar
                if wide {
                    HStack(alignment: .center, spacing: Tokens.Space.xxl) {
                        boardSlot
                        VStack(spacing: Tokens.Space.l) {
                            plaques(axis: .vertical)
                            StatusLine(text: statusText)
                            Spacer(minLength: 0)
                            dock
                        }
                        .frame(width: min(340, proxy.size.width * 0.34))
                    }
                    .frame(maxWidth: 1100)
                } else {
                    VStack(spacing: 0) {
                        plaques(axis: .horizontal)
                        Spacer(minLength: Tokens.Space.l)
                        // The status stays attached to the board; spare height goes around the pair.
                        VStack(spacing: Tokens.Space.m) {
                            StatusLine(text: statusText)
                            boardSlot
                        }
                        .layoutPriority(1)
                        Spacer(minLength: Tokens.Space.l)
                        dock
                    }
                    .frame(maxWidth: 640)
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
                    ResultCard(gameId: model.info.id, title: model.resultTitle, summary: model.resultSummary,
                               onPlayAgain: { model.restart() }, onChangeSetup: onChangeSetup,
                               onBack: { dismiss() })
                        .frame(maxWidth: 460)
                        .padding(Tokens.Space.l)
                        .transition(reduceMotion
                            ? .opacity
                            : .move(edge: .bottom).combined(with: .opacity))
                }
            }
            .overlay {
                if showResult, let winner = model.winningSeat {
                    PaperBurst(colors: [model.info.accent, Tokens.Palette.brand, pieceColor(winner)],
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
        .onKeyPress(phases: .down) { press in
            guard !showResult else { return .ignored }
            return onKey(press)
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

    private var boardSlot: some View {
        board()
            .frame(maxWidth: .infinity)
            .accessibilityElement(children: .contain)
            .accessibilityLabel(Text("Board"))
    }

    private func pieceColor(_ seat: Int) -> Color {
        SidePiece.color(label: model.seatLabel(seat), seat: seat, scheme: scheme)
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
                    score: plaqueScore?(seat) ?? (model.sessionWins.indices.contains(seat) ? model.sessionWins[seat] : 0),
                    isActive: !model.isOver && toMove,
                    isThinking: model.isAIThinking && toMove,
                    isWinner: model.winningSeat == seat,
                    scoreDescription: plaqueScoreDescription?(seat)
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
}
