import SwiftUI

/// The Sudoku screen: shared game chrome around the 9×9 grid.
/// Tap a cell, then a digit 1–9 to enter it.
struct SudokuView: View {
    @Bindable var model: PuzzleGameModel
    var onChangeSetup: () -> Void = {}
    @State private var selectedCell: Int?
    @State private var notesMode = false

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.hapticsEnabled) private var haptics

    private struct BoardState {
        var values: [UInt8] = []
        var givens: [Bool] = []
        var wrong: [Bool] = []
        var notes: [UInt16] = []
        var remaining: [UInt8] = []
        var maxMistakes: UInt8 = 3
        var mistakes: UInt32 = 0
        var hints: UInt32 = 0
    }

    private var state: BoardState {
        guard case let .sudoku(values, givens, wrong, notes, remaining, maxMistakes) = model.snapshot.view else {
            return BoardState()
        }
        return BoardState(values: Array(values), givens: givens, wrong: wrong,
                          notes: notes, remaining: Array(remaining),
                          maxMistakes: maxMistakes, mistakes: model.snapshot.mistakes,
                          hints: model.snapshot.hints)
    }

    var body: some View {
        let state = state
        PuzzleGameScreen(model: model, onChangeSetup: onChangeSetup) {
            SudokuBoard(
                values: state.values,
                givens: state.givens,
                wrong: state.wrong,
                notes: state.notes,
                remaining: state.remaining,
                maxMistakes: Int(state.maxMistakes),
                mistakes: Int(state.mistakes),
                hints: Int(state.hints),
                selectedCell: selectedCell,
                isPlayable: model.acceptsInput,
                onSelect: { selectedCell = $0 },
                onDigit: enterDigit,
                notesMode: notesMode,
                onToggleNotesMode: { notesMode.toggle() },
                onClear: clearSelected,
                onHint: { model.act(.sudokuHintAnywhere) }
            )
        }
        .gvHaptic(.error, trigger: 0, enabled: haptics)
    }

    private func enterDigit(_ digit: UInt8) {
        guard let selectedCell else { return }
        let row = UInt8(selectedCell / 9)
        let col = UInt8(selectedCell % 9)
        model.act(notesMode
            ? .sudokuToggleNote(row: row, col: col, digit: digit)
            : .sudokuEnter(row: row, col: col, digit: digit))
    }

    private func clearSelected() {
        guard let selectedCell else { return }
        model.act(.sudokuClear(row: UInt8(selectedCell / 9), col: UInt8(selectedCell % 9)))
    }
}

/// The Sudoku board: 9×9 grid with 3×3 boxes highlighted.
private struct SudokuBoard: View {
    let values: [UInt8]
    let givens: [Bool]
    let wrong: [Bool]
    let notes: [UInt16]
    let remaining: [UInt8]
    let maxMistakes: Int
    let mistakes: Int
    let hints: Int
    let selectedCell: Int?
    let isPlayable: Bool
    let onSelect: (Int) -> Void
    let onDigit: (UInt8) -> Void
    let notesMode: Bool
    let onToggleNotesMode: () -> Void
    let onClear: () -> Void
    let onHint: () -> Void

    private func remainingCount(_ digit: Int) -> Int {
        Int(remaining.indices.contains(digit - 1) ? remaining[digit - 1] : 0)
    }

    private func remainingLabel(_ digit: Int) -> String {
        "\(digit):\(remainingCount(digit))"
    }

    private func remainingColor(_ digit: Int) -> Color {
        remainingCount(digit) == 0 ? Tokens.Palette.textTertiary : Tokens.Palette.textSecondary
    }

    var body: some View {
        VStack(spacing: 0) {
            // Digit remaining indicators
            HStack(spacing: Tokens.Space.xs) {
                ForEach(1...9, id: \.self) { digit in
                    Text(remainingLabel(digit))
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(remainingColor(digit))
                }
            }
            .padding(.horizontal, Tokens.Space.m)

            // The 9×9 grid with thicker lines between 3×3 boxes
            VStack(spacing: 0) {
                ForEach(0..<3, id: \.self) { boxRow in
                    HStack(spacing: 0) {
                        ForEach(0..<3, id: \.self) { boxCol in
                            BoxView(
                                boxRow: boxRow,
                                boxCol: boxCol,
                                values: values,
                                givens: givens,
                                wrong: wrong,
                                notes: notes,
                                selectedCell: selectedCell,
                                isPlayable: isPlayable,
                                onSelect: onSelect
                            )
                        }
                    }
                }
            }
            .border(Tokens.Palette.border, width: 2)

            HStack(spacing: Tokens.Space.s) {
                Text("\(mistakes)/\(maxMistakes) mistakes · \(hints) hints")
                    .font(.caption)
                    .foregroundStyle(mistakes >= maxMistakes ? Tokens.Palette.danger : Tokens.Palette.textSecondary)
                Spacer(minLength: 0)
                Button("Notes", action: onToggleNotesMode)
                    .buttonStyle(.bordered)
                    .tint(notesMode ? Tokens.Palette.brand : Tokens.Palette.textSecondary)
                Button("Clear", action: onClear)
                    .buttonStyle(.bordered)
                    .disabled(selectedCell == nil || !isPlayable)
                Button("Hint", action: onHint)
                    .buttonStyle(.bordered)
                    .disabled(!isPlayable)
            }
            .padding(.horizontal, Tokens.Space.s)

            HStack(spacing: Tokens.Space.xs) {
                ForEach(1...9, id: \.self) { digit in
                    Button("\(digit)") { onDigit(UInt8(digit)) }
                        .buttonStyle(.bordered)
                        .disabled(!isPlayable || selectedCell == nil)
                        .frame(maxWidth: .infinity)
                }
            }
            .padding(.horizontal, Tokens.Space.xs)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .aspectRatio(1.0, contentMode: .fit)
    }


}

/// A 3×3 box of Sudoku cells.
private struct BoxView: View {
    let boxRow: Int
    let boxCol: Int
    let values: [UInt8]
    let givens: [Bool]
    let wrong: [Bool]
    let notes: [UInt16]
    let selectedCell: Int?
    let isPlayable: Bool
    let onSelect: (Int) -> Void

    var body: some View {
        VStack(spacing: 0) {
            ForEach(0..<3, id: \.self) { localRow in
                HStack(spacing: 0) {
                    ForEach(0..<3, id: \.self) { localCol in
                        let row = boxRow * 3 + localRow
                        let col = boxCol * 3 + localCol
                        let index = row * 9 + col
                        let value = values.indices.contains(index) ? Int(values[index]) : 0
                        let given = givens.indices.contains(index) ? givens[index] : false
                        let isWrong = wrong.indices.contains(index) ? wrong[index] : false
                        let noteMask = notes.indices.contains(index) ? notes[index] : 0
                        CellView(
                            value: value,
                            isGiven: given,
                            isWrong: isWrong,
                            noteMask: noteMask,
                            isSelected: selectedCell == index,
                            onSelect: { onSelect(index) }
                        )
                    }
                }
            }
        }
        .border(Tokens.Palette.border, width: 1)
    }
}

/// A single Sudoku cell.
private struct CellView: View {
    let value: Int
    let isGiven: Bool
    let isWrong: Bool
    let noteMask: UInt16
    let isSelected: Bool
    let onSelect: () -> Void

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 2)
                .fill(isGiven ? Tokens.Palette.surfaceSunken : Tokens.Palette.surface)
                .overlay(
                    RoundedRectangle(cornerRadius: 2)
                        .stroke(isWrong ? Tokens.Palette.danger : isSelected ? Tokens.Palette.brand : Color.clear, lineWidth: 2)
                )
            if value > 0 {
                Text("\(value)")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(isGiven ? Tokens.Palette.textPrimary :
                                     isWrong ? Tokens.Palette.danger : Tokens.Palette.brand)
            } else if noteMask != 0 {
                VStack(spacing: 0) {
                    ForEach(0..<3, id: \.self) { row in
                        HStack(spacing: 0) {
                            ForEach(0..<3, id: \.self) { col in
                                let digit = row * 3 + col + 1
                                Text(noteMask & (1 << (digit - 1)) != 0 ? "\(digit)" : "")
                                    .font(.system(size: 7, weight: .medium))
                                    .foregroundStyle(Tokens.Palette.textSecondary)
                                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                            }
                        }
                    }
                }
                .padding(1)
            }
        }
        .aspectRatio(1.0, contentMode: .fit)
        .contentShape(Rectangle())
        .onTapGesture { onSelect() }
        .accessibilityLabel(accessibilityLabel)
    }

    private var accessibilityLabel: Text {
        let valueLabel = value > 0 ? String(value) : "empty"
        let givenLabel = isGiven ? ", given" : ""
        let wrongLabel = isWrong ? ", wrong" : ""
        let selectedLabel = isSelected ? ", selected" : ""
        return Text("Cell \(valueLabel)\(givenLabel)\(wrongLabel)\(selectedLabel)")
    }
}
