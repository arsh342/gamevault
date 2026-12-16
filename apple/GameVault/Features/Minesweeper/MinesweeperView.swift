import SwiftUI

/// Minesweeper backed by Rust's PuzzleSession. Tap to reveal, double-tap a
/// revealed number to chord, and use the mark control for flag/question cycles.
struct MinesweeperView: View {
    @Bindable var model: PuzzleGameModel
    var onChangeSetup: () -> Void = {}

    @Environment(\.hapticsEnabled) private var haptics

    private var state: MinesweeperBoardState {
        guard case let .minesweeper(rows, cols, cells, mines, remaining, verified) = model.snapshot.view else {
            return .empty
        }
        return MinesweeperBoardState(rows: Int(rows), cols: Int(cols), cells: cells,
                                     mines: mines, minesRemaining: remaining, noGuessVerified: verified)
    }

    var body: some View {
        let board = state
        PuzzleGameScreen(model: model, onChangeSetup: onChangeSetup) {
            VStack(spacing: Tokens.Space.m) {
                HStack {
                    Label("\(board.minesRemaining)", systemImage: "flag.fill")
                        .font(.title3.weight(.bold).monospacedDigit())
                        .foregroundStyle(Tokens.Palette.textPrimary)
                    Spacer()
                    if let verified = board.noGuessVerified {
                        Text(verified ? "No-guess board" : "Guessing may be needed")
                            .font(.caption)
                            .foregroundStyle(Tokens.Palette.textSecondary)
                    }
                }
                .padding(.horizontal, Tokens.Space.s)

                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: Tokens.Space.xxs), count: max(board.cols, 1)),
                          spacing: Tokens.Space.xxs) {
                    ForEach(board.cells.indices, id: \.self) { index in
                        MinesweeperCellView(index: index, cell: board.cells[index],
                                            enabled: model.acceptsInput,
                                            onReveal: { act(.mineReveal(row: UInt8(index / board.cols), col: UInt8(index % board.cols))) },
                                            onChord: { act(.mineChord(row: UInt8(index / board.cols), col: UInt8(index % board.cols))) },
                                            onMark: { act(.mineToggleMark(row: UInt8(index / board.cols), col: UInt8(index % board.cols))) })
                    }
                }
                .padding(Tokens.Space.xs)
            }
        }
        .gvHaptic(.selection, trigger: model.feedback?.id, enabled: haptics)
    }

    private func act(_ action: PuzzleAction) {
        model.act(action)
    }
}

struct MinesweeperBoardState {
    let rows: Int
    let cols: Int
    let cells: [MineCell]
    let mines: UInt16
    let minesRemaining: Int32
    let noGuessVerified: Bool?

    static let empty = MinesweeperBoardState(rows: 0, cols: 0, cells: [], mines: 0, minesRemaining: 0, noGuessVerified: nil)
}

enum MinesweeperCellPresentation {
    static func label(for cell: MineCell, index: Int) -> String {
        let content: String
        switch cell {
        case .hidden: content = "hidden"
        case .flagged: content = "flagged"
        case .questioned: content = "questioned"
        case .revealed(let adjacent): content = adjacent == 0 ? "empty" : "\(adjacent) adjacent mines"
        case .mine: content = "mine"
        case .exploded: content = "exploded"
        case .wrongFlag: content = "incorrect flag"
        }
        return "Cell \(index + 1), \(content)"
    }
}

private struct MinesweeperCellView: View {
    let index: Int
    let cell: MineCell
    let enabled: Bool
    let onReveal: () -> Void
    let onChord: () -> Void
    let onMark: () -> Void

    var body: some View {
        Button(action: { if !cellIsRevealed { onReveal() } }) {
            ZStack {
                RoundedRectangle(cornerRadius: Tokens.Radius.s)
                    .fill(background)
                    .overlay {
                        RoundedRectangle(cornerRadius: Tokens.Radius.s)
                            .strokeBorder(Tokens.Palette.border, lineWidth: 1)
                    }
                content
            }
            .aspectRatio(1, contentMode: .fit)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .simultaneousGesture(TapGesture(count: 2).onEnded { onChord() })
        .contextMenu {
            Button("Change mark") { onMark() }
        }
        .accessibilityLabel(Text(MinesweeperCellPresentation.label(for: cell, index: index)))
        .accessibilityHint(Text(cellIsRevealed ? "Double-tap to open adjacent cells" : "Tap to reveal; use the context menu to mark"))
    }

    private var cellIsRevealed: Bool {
        if case .revealed = cell { return true }
        return false
    }

    private var background: Color {
        switch cell {
        case .revealed: Tokens.Palette.surfaceSunken
        default: Tokens.Palette.surfaceRaised
        }
    }

    @ViewBuilder private var content: some View {
        switch cell {
        case .hidden: EmptyView()
        case .flagged: Image(systemName: "flag.fill").foregroundStyle(Tokens.Palette.danger)
        case .questioned: Text("?").foregroundStyle(Tokens.Palette.textSecondary)
        case .revealed(let adjacent):
            if adjacent > 0 {
                Text("\(adjacent)").font(.callout.weight(.bold)).foregroundStyle(numberColor(adjacent))
            }
        case .mine: Image(systemName: "circle.fill").foregroundStyle(Tokens.Palette.ink)
        case .exploded: Image(systemName: "bomb.fill").foregroundStyle(Tokens.Palette.danger)
        case .wrongFlag: Image(systemName: "flag.slash.fill").foregroundStyle(Tokens.Palette.danger)
        }
    }

    private func numberColor(_ number: UInt8) -> Color {
        switch number {
        case 1: return Color(red: 0.1, green: 0.5, blue: 0.9)
        case 2: return Color(red: 0.1, green: 0.6, blue: 0.2)
        case 3: return Color(red: 0.8, green: 0.3, blue: 0.1)
        case 4: return Color(red: 0.4, green: 0.2, blue: 0.6)
        case 5: return Color(red: 0.7, green: 0.2, blue: 0.2)
        case 6: return Color(red: 0.2, green: 0.5, blue: 0.5)
        default: return Tokens.Palette.textSecondary
        }
    }
}
