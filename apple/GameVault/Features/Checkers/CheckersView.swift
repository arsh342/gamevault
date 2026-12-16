import SwiftUI

/// The Checkers screen: the shared game chrome around the 8×8 board. Tap a
/// piece, then each landing square; the move plays once only one legal move
/// matches the squares tapped.
struct CheckersView: View {
    @Bindable var model: TurnGameModel
    /// Leaves the game and reopens its setup sheet.
    var onChangeSetup: () -> Void = {}

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.hapticsEnabled) private var haptics
    @State private var selection = CheckersSelection()
    @State private var shakes: [UInt8: Int] = [:]
    @State private var illegalTaps = 0
    /// Keyboard cursor, in display coordinates (row 0 at the top).
    @State private var cursor: (row: Int, column: Int)?

    private struct BoardState {
        var squares: [CheckerSquare] = []
        var mustCapture = false
        var moves: [CheckersMoveView] = []
        var lastPath: [UInt8] = []
        var lastCaptured: [UInt8] = []
    }

    private var state: BoardState {
        guard case let .checkers(squares, mustCapture, moves, lastPath, lastCaptured) = model.snapshot.board else {
            return BoardState()
        }
        return BoardState(squares: squares, mustCapture: mustCapture, moves: moves,
                          lastPath: Array(lastPath), lastCaptured: Array(lastCaptured))
    }

    /// The person's pieces sit at the bottom: flip when they play Black against the AI.
    private var flipped: Bool { model.isVsAI && model.setup.humanSeat == 1 }

    /// "You must capture" replaces "Your turn" when a capture is compulsory.
    private var status: String? {
        guard model.acceptsInput, state.mustCapture else { return nil }
        if model.isVsAI { return String(localized: "You must capture") }
        return String(localized: "\(model.seatName(Int(model.snapshot.toMove))) must capture")
    }

    var body: some View {
        let state = state
        TurnGameScreen(model: model, onChangeSetup: onChangeSetup, status: status, onKey: handleKey) {
            CheckersBoard(
                squares: state.squares,
                moveCount: model.snapshot.moveCount,
                lastPath: state.lastPath,
                lastCaptured: state.lastCaptured,
                moves: model.acceptsInput ? state.moves : [],
                mustCapture: state.mustCapture,
                selection: selection,
                isPlayable: model.acceptsInput,
                flipped: flipped,
                seatLabels: model.info.seatLabels,
                shakes: shakes,
                cursor: cursor.flatMap { CheckersGrid.square(row: $0.row, column: $0.column, flipped: flipped) },
                onTap: tap
            )
        }
        .gvHaptic(.error, trigger: illegalTaps, enabled: haptics)
        .onChange(of: model.snapshot.revision) {
            selection.revalidate(model.acceptsInput ? self.state.moves : [])
        }
        #if DEBUG
        .task {
            if let prefix = DebugLaunch.checkersSelection(moves: self.state.moves) {
                for square in prefix { _ = selection.tap(square, moves: self.state.moves) }
            }
        }
        #endif
    }

    private func tap(_ square: UInt8) {
        guard model.acceptsInput else {
            if !model.isOver { reject(square) }
            return
        }
        switch selection.tap(square, moves: state.moves) {
        case .play(let code):
            model.play(code)
        case .rejected:
            reject(square)
        case .selected, .extended, .deselected:
            break
        }
    }

    private func reject(_ square: UInt8) {
        illegalTaps += 1
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.34)) { shakes[square, default: 0] += 1 }
    }

    /// Arrow keys move a cursor over the board; Return or Space taps; Escape
    /// puts the selected piece down.
    private func handleKey(_ press: KeyPress) -> KeyPress.Result {
        var c = cursor ?? (row: 5, column: 2)
        switch press.key {
        case .upArrow: c.row = max(0, c.row - 1)
        case .downArrow: c.row = min(7, c.row + 1)
        case .leftArrow: c.column = max(0, c.column - 1)
        case .rightArrow: c.column = min(7, c.column + 1)
        case .return, .space:
            guard let current = cursor else { cursor = c; return .handled }
            if let square = CheckersGrid.square(row: current.row, column: current.column, flipped: flipped) {
                tap(UInt8(square))
            }
            return .handled
        case .escape:
            guard !selection.isEmpty else { return .ignored }
            selection.clear()
            return .handled
        default:
            return .ignored
        }
        cursor = c
        return .handled
    }
}
