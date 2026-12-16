import SwiftUI

/// Shared native chrome for PuzzleSession-backed games.
struct PuzzleGameScreen<Board: View>: View {
    @Bindable var model: PuzzleGameModel
    let onChangeSetup: () -> Void
    let board: () -> Board

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    @State private var showResult = false
    @State private var showRules = false
    @State private var pausedForBackground = false

    init(model: PuzzleGameModel, onChangeSetup: @escaping () -> Void,
         @ViewBuilder board: @escaping () -> Board) {
        self.model = model
        self.onChangeSetup = onChangeSetup
        self.board = board
    }

    var body: some View {
        VStack(spacing: Tokens.Space.m) {
            GameTopBar(title: model.info.name, caption: "\(model.setup.puzzleDifficulty.title) · \(model.timerText)", onBack: { dismiss() }) {
                Button { showRules = true } label: { Label("How to play", systemImage: "book.closed") }
                    .buttonStyle(.plain)
                Button { model.restart() } label: { Label("Restart", systemImage: "arrow.counterclockwise") }
                    .buttonStyle(.plain)
                Button(action: onChangeSetup) { Label("New setup", systemImage: "slider.horizontal.3") }
                    .buttonStyle(.plain)
            }
            StatusLine(text: model.isOver ? model.resultTitle : (model.isPaused ? "Paused" : "In progress"))
            board()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .accessibilityElement(children: .contain)
                .accessibilityLabel(Text("Board"))
            ActionDock {
                Button(model.isPaused ? "Resume" : "Pause") {
                    model.isPaused ? model.resume() : model.pause()
                }
                .buttonStyle(SlabButtonStyle(colors: .secondary, minHeight: 48))
                Button("Restart") { model.restart() }
                    .buttonStyle(SlabButtonStyle(colors: .secondary, minHeight: 48))
            }
            .disabled(model.isOver)
        }
        .padding(.horizontal, Tokens.Space.l)
        .padding(.vertical, Tokens.Space.s)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Tokens.Palette.background.ignoresSafeArea())
        .navigationTitle(model.info.name)
        .navigationBarBackButtonHidden(true)
        #if os(iOS)
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        #endif
        .overlay(alignment: .bottom) {
            if showResult {
                ResultCard(gameId: model.info.id, title: model.resultTitle, summary: model.resultSummary,
                           onPlayAgain: { model.restart() }, onChangeSetup: onChangeSetup,
                           onBack: { dismiss() })
                    .frame(maxWidth: 460)
                    .padding(Tokens.Space.l)
                    .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
            }
        }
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
            model.start()
        }
        .onChange(of: model.feedback) { _, event in
            guard let event else { return }
            app.play(event.kind)
        }
        .onChange(of: scenePhase) { _, phase in
            switch phase {
            case .active:
                if pausedForBackground {
                    pausedForBackground = false
                    model.resume()
                }
            case .inactive, .background:
                if model.acceptsInput {
                    pausedForBackground = true
                    model.pause()
                }
            @unknown default:
                break
            }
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
        .onDisappear { model.stop() }
        .sheet(isPresented: $showRules) {
            HowToPlaySheet(gameId: model.info.id, name: model.info.name)
        }

    }
}
