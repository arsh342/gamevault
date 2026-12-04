import SwiftUI

/// The Four in a Row screen: the shared game chrome around the 7×6 board.
/// Tap a column (or press 1–7) to drop; a full column shakes.
struct FourInARowView: View {
    @Bindable var model: TurnGameModel
    /// Leaves the game and reopens its setup sheet.
    var onChangeSetup: () -> Void = {}

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.hapticsEnabled) private var haptics
    @State private var shakes = Array(repeating: 0, count: FourInARowGrid.columns)
    @State private var illegalDrops = 0
    @State private var keyboardColumn: Int?

    private var board: (cells: [Int8], winning: [UInt8], lastRow: Int?) {
        if case let .fourInARow(cells, winning, lastRow) = model.snapshot.board {
            return (cells, Array(winning), lastRow.map(Int.init))
        }
        return ([], [], nil)
    }

    var body: some View {
        let state = board
        TurnGameScreen(model: model, onChangeSetup: onChangeSetup, onKey: handleKey) {
            FourInARowBoard(
                cells: state.cells,
                winningCells: state.winning,
                lastColumn: model.snapshot.lastMove.map(Int.init),
                lastRow: state.lastRow,
                toMove: Int(model.snapshot.toMove),
                seatLabels: model.info.seatLabels,
                seatNames: model.snapshot.seats.map(\.name),
                isPlayable: model.acceptsInput,
                isFinished: model.isOver,
                shakes: shakes,
                keyboardColumn: keyboardColumn,
                onTap: drop
            )
        }
        .gvHaptic(.error, trigger: illegalDrops, enabled: haptics)
    }

    private func drop(_ column: Int) {
        guard !model.tap(UInt32(column)) else { return }
        illegalDrops += 1
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.34)) { shakes[column] += 1 }
    }

    /// 1–7 drop into a column; ←/→ move the keyboard ghost and Return drops it.
    private func handleKey(_ press: KeyPress) -> KeyPress.Result {
        if let digit = Int(press.characters), (1...FourInARowGrid.columns).contains(digit) {
            keyboardColumn = digit - 1
            drop(digit - 1)
            return .handled
        }
        switch press.key {
        case .leftArrow:
            keyboardColumn = max(0, (keyboardColumn ?? 4) - 1)
        case .rightArrow:
            keyboardColumn = min(FourInARowGrid.columns - 1, (keyboardColumn ?? 2) + 1)
        case .return, .space:
            guard let column = keyboardColumn else { return .ignored }
            drop(column)
        default:
            return .ignored
        }
        return .handled
    }
}
