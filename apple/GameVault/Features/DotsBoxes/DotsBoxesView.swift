import SwiftUI

/// The Dots & Boxes screen: the shared game chrome around the dot grid. The
/// plaques count boxes, and the status says "Go again" after a box is closed.
struct DotsBoxesView: View {
    @Bindable var model: TurnGameModel
    /// Leaves the game and reopens its setup sheet.
    var onChangeSetup: () -> Void = {}

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.hapticsEnabled) private var haptics
    @State private var shakes: [Int: Int] = [:]
    @State private var illegalTaps = 0
    @State private var cursor: Int?

    private struct BoardState {
        var grid = DotsGrid(rows: GameSetup.defaultBoardSize, cols: GameSetup.defaultBoardSize)
        var lines: [Int8] = []
        var boxes: [Int8] = []
        var scores: [Int] = [0, 0]
        var lastCompleted: [UInt8] = []
    }

    private var state: BoardState {
        guard case let .dotsBoxes(rows, cols, lines, boxes, scores, lastCompleted) = model.snapshot.board else {
            return BoardState()
        }
        return BoardState(grid: DotsGrid(rows: Int(rows), cols: Int(cols)), lines: lines, boxes: boxes,
                          scores: scores.map(Int.init), lastCompleted: Array(lastCompleted))
    }

    /// One letter per seat for claimed boxes: the names' initials, or seat
    /// numbers when the initials would be the same.
    private var initials: [String] {
        let letters = model.snapshot.seats.map { seat in
            seat.name.trimmingCharacters(in: .whitespaces).first.map { String($0).uppercased() } ?? ""
        }
        if Set(letters).count == letters.count, !letters.contains("") { return letters }
        return letters.indices.map { "\($0 + 1)" }
    }

    /// "Go again" after the person closes a box and keeps the turn.
    private var status: String? {
        guard model.acceptsInput else { return nil }
        let name = model.seatName(Int(model.snapshot.toMove))
        if state.lastCompleted.isEmpty {
            // Seats are "Player 1/2", so name the player without the label.
            return model.isVsAI ? nil : String(localized: "\(name)'s turn")
        }
        return model.isVsAI ? String(localized: "Go again") : String(localized: "\(name), go again")
    }

    var body: some View {
        let state = state
        TurnGameScreen(
            model: model,
            onChangeSetup: onChangeSetup,
            status: status,
            plaqueScore: { seat in state.scores.indices.contains(seat) ? state.scores[seat] : 0 },
            plaqueScoreDescription: { seat in
                let count = state.scores.indices.contains(seat) ? state.scores[seat] : 0
                return String(localized: "\(count) boxes")
            },
            onKey: { handleKey($0, grid: state.grid) }
        ) {
            DotsBoxesBoard(
                grid: state.grid,
                lines: state.lines,
                boxes: state.boxes,
                lastCompleted: state.lastCompleted,
                lastLine: model.snapshot.lastMove.map(Int.init),
                moveCount: model.snapshot.moveCount,
                toMove: Int(model.snapshot.toMove),
                initials: initials,
                seatNames: model.snapshot.seats.map(\.name),
                isPlayable: model.acceptsInput,
                shakes: shakes,
                cursor: cursor,
                onTap: draw
            )
        }
        .gvHaptic(.error, trigger: illegalTaps, enabled: haptics)
    }

    private func draw(_ line: Int) {
        guard !model.tap(UInt32(line)) else { return }
        illegalTaps += 1
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.34)) { shakes[line, default: 0] += 1 }
    }

    /// Arrow keys move a cursor from line to line; Return or Space draws it.
    private func handleKey(_ press: KeyPress, grid: DotsGrid) -> KeyPress.Result {
        let step: (dx: CGFloat, dy: CGFloat)
        switch press.key {
        case .leftArrow: step = (-1, 0)
        case .rightArrow: step = (1, 0)
        case .upArrow: step = (0, -1)
        case .downArrow: step = (0, 1)
        case .return, .space:
            guard let cursor else { self.cursor = 0; return .handled }
            draw(cursor)
            return .handled
        default:
            return .ignored
        }
        guard let current = cursor, current < grid.lineCount else { cursor = 0; return .handled }
        let line = grid.line(current)
        let mx = CGFloat(line.from.col + line.to.col) / 2, my = CGFloat(line.from.row + line.to.row) / 2
        for distance: CGFloat in [0.5, 1] {
            if let next = grid.line(atUnit: mx + step.dx * distance, my + step.dy * distance), next != current {
                cursor = next
                break
            }
        }
        return .handled
    }
}
