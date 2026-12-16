import SwiftUI

/// The Ludo screen: shared game chrome around the 4-player track board.
/// Tap your pawn to move it by the rolled die value.
struct LudoView: View {
    @Bindable var model: TurnGameModel
    var onChangeSetup: () -> Void = {}

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.hapticsEnabled) private var haptics
    @State private var shakes: [Int: Int] = [:]
    @State private var illegalTaps = 0

    private struct BoardState {
        var pawns: [Int8] = []
        var toMove: UInt8 = 0
        var dice: UInt8 = 0
        var rollPending: Bool = false
        var finished: [UInt8] = []
    }

    private var state: BoardState {
        guard case let .ludo(pawns, toMove, dice, rollPending, finished) = model.snapshot.board else {
            return BoardState()
        }
        return BoardState(pawns: pawns, toMove: toMove, dice: dice,
                          rollPending: rollPending, finished: Array(finished))
    }

    /// "Roll the die" or which seat is moving.
    private var status: String? {
        guard model.acceptsInput else { return nil }
        if state.rollPending {
            let name = model.seatName(Int(state.toMove))
            return model.isVsAI ? String(localized: "\(name) rolled \(state.dice)") : String(localized: "\(name)'s turn")
        }
        return model.isVsAI ? String(localized: "Roll the die") : String(localized: "\(model.seatName(Int(state.toMove)))'s turn")
    }

    var body: some View {
        let state = state
        TurnGameScreen(
            model: model,
            onChangeSetup: onChangeSetup,
            status: status,
            onKey: handleKey
        ) {
            LudoBoard(
                pawns: state.pawns,
                toMove: Int(state.toMove),
                dice: Int(state.dice),
                rollPending: state.rollPending,
                finished: state.finished.map(Int.init),
                isPlayable: model.acceptsInput,
                isFinished: model.isOver,
                legalMoves: model.snapshot.legalMoves,
                seatLabels: model.info.seatLabels,
                seatNames: model.snapshot.seats.map(\.name),
                shakes: shakes,
                onRoll: model.rollLudo,
                onTap: move
            )
        }
        .gvHaptic(.error, trigger: illegalTaps, enabled: haptics)
    }

    private func move(_ pawn: Int) {
        guard model.acceptsInput else {
            if !model.isOver { reject(pawn) }
            return
        }
        guard state.rollPending else {
            reject(pawn)
            return
        }
        let code: UInt32 = UInt32(pawn) | (UInt32(state.dice) << 8)
        guard model.isLegal(code) else {
            reject(pawn)
            return
        }
        model.play(code)
    }

    private func reject(_ pawn: Int) {
        illegalTaps += 1
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.34)) { shakes[pawn, default: 0] += 1 }
    }

    /// Keys 1–4 move the matching pawn; R rolls the die.
    private func handleKey(_ press: KeyPress) -> KeyPress.Result {
        if press.characters.lowercased() == "r" {
            model.rollLudo()
            return .handled
        }
        if let digit = Int(press.characters), (1...4).contains(digit) {
            move(digit - 1)
            return .handled
        }
        return .ignored
    }
}

/// The Ludo board: 4 home bases, a 52-cell track, and 4 home columns.
private struct LudoBoard: View {
    let pawns: [Int8]
    let toMove: Int
    let dice: Int
    let rollPending: Bool
    let finished: [Int]
    let isPlayable: Bool
    let isFinished: Bool
    let legalMoves: [UInt32]
    let seatLabels: [String]
    let seatNames: [String]
    let shakes: [Int: Int]
    let onRoll: () -> Void
    let onTap: (Int) -> Void

    private let trackCells = 52
    private let startSquares: [Int] = [1, 14, 27, 40]

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: Tokens.Radius.l)
                .fill(Tokens.Palette.surfaceRaised)
                .slab(.secondary, shape: .rounded(Tokens.Radius.l), depth: Tokens.Tactile.lipDepth)
            VStack(spacing: Tokens.Space.s) {
                // Die indicator
                HStack {
                    Text(String(localized: "Die"))
                        .font(.callout.weight(.medium))
                        .foregroundStyle(Tokens.Palette.textSecondary)
                    Spacer()
                    Button(action: onRoll) {
                        DieView(value: dice, rolled: rollPending)
                    }
                    .buttonStyle(.plain)
                    .disabled(!isPlayable || rollPending || isFinished)
                    .accessibilityLabel(rollPending
                        ? String(localized: "Die showing \(dice)")
                        : String(localized: "Roll the die"))
                    .accessibilityHint(rollPending ? "" : String(localized: "Double-tap to roll"))
                }
                .padding(.horizontal, Tokens.Space.m)
                // The track as a rounded rectangle path
                TrackView(
                    pawns: pawns,
                    toMove: toMove,
                    startSquares: startSquares,
                    isPlayable: isPlayable,
                    onTap: { pawn in
                        // TrackView already resolved the tapped cell to a pawn index
                        // of the seat to move; play it if the move is legal.
                        let code = UInt32(pawn) | (UInt32(dice) << 8)
                        if legalMoves.contains(code) {
                            onTap(pawn)
                        }
                    }
                )
                HStack(spacing: Tokens.Space.xs) {
                    ForEach(0..<4, id: \.self) { pawn in
                        let index = toMove * 4 + pawn
                        let position = pawns.indices.contains(index) ? Int(pawns[index]) : -1
                        let code = UInt32(pawn) | (UInt32(dice) << 8)
                        Button { onTap(pawn) } label: {
                            VStack(spacing: 2) {
                                Circle().fill(ludoSeatColor(toMove)).frame(width: 16, height: 16)
                                Text("P\(pawn + 1)").font(.caption2.weight(.semibold))
                                Text(pawnLocation(position)).font(.caption2).lineLimit(1)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, Tokens.Space.xs)
                            .background(Tokens.Palette.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.s))
                        }
                        .buttonStyle(.plain)
                        .disabled(!isPlayable || !rollPending || !legalMoves.contains(code))
                    }
                }
            }
            .padding(Tokens.Space.m)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .aspectRatio(1.0, contentMode: .fit)
    }
}

/// A single die face.
private struct DieView: View {
    let value: Int
    let rolled: Bool

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: Tokens.Radius.m)
                .fill(Tokens.Palette.surface)
                .frame(width: 44, height: 44)
            if rolled {
                Text("\(value)")
                    .font(.title2.weight(.bold))
                    .foregroundStyle(Tokens.Palette.brand)
            } else {
                Text("?")
                    .font(.callout)
                    .foregroundStyle(Tokens.Palette.textTertiary)
            }
        }
    }
}

private func pawnLocation(_ position: Int) -> String {
    switch position {
    case -1: return String(localized: "Yard")
    case 56: return String(localized: "Home")
    case 52...55: return String(localized: "Home lane")
    default: return String(localized: "Track \(position + 1)")
    }
}

private func ludoSeatColor(_ seat: Int) -> Color {
    switch seat {
    case 0: return Color(red: 0.9, green: 0.2, blue: 0.2)
    case 1: return Color(red: 0.2, green: 0.7, blue: 0.2)
    case 2: return Color(red: 0.9, green: 0.7, blue: 0.1)
    default: return Color(red: 0.2, green: 0.4, blue: 0.9)
    }
}

/// The Ludo track: 52 cells around a square path.
private struct TrackView: View {
    let pawns: [Int8]
    let toMove: Int
    let startSquares: [Int]
    let isPlayable: Bool
    let onTap: (Int) -> Void

    private let trackCells = 52

    var body: some View {
        GeometryReader { proxy in
            let size = min(proxy.size.width, proxy.size.height)
            let cell = size / 14
            let offset = (proxy.size.width - size) / 2
            ZStack {
                // Draw track cells
                ForEach(0..<trackCells, id: \.self) { index in
                    let pos = trackPosition(index: index, cell: cell, offset: offset)
                    let occupant = pawns.firstIndex { $0 == Int8(index) }
                    let seat = occupant.map { $0 / 4 } ?? -1
                    let currentPawn = pawns.indices.first { pawns[$0] == Int8(index) && $0 / 4 == toMove }
                    let isStart = startSquares.contains(index)
                    CellView(
                        index: index,
                        position: pos,
                        cellSize: cell,
                        seat: seat,
                        isStart: isStart,
                        isToMove: seat == toMove && isPlayable,
                        onTap: {
                            if let currentPawn { onTap(currentPawn % 4) }
                        }
                    )
                }
            }
        }
    }

    private func trackPosition(index: Int, cell: CGFloat, offset: CGFloat) -> CGPoint {
        // 52 cells: 10 per side, starting bottom-left going clockwise
        // Side 0 (bottom): cells 0-9, left to right
        // Side 1 (right): cells 10-19, bottom to top
        // Side 2 (top): cells 20-29, right to left
        // Side 3 (left): cells 30-39, top to bottom
        // Home columns: cells 40-51
        if index < 10 {
            return CGPoint(x: offset + cell * (1 + CGFloat(index)), y: cell)
        } else if index < 20 {
            return CGPoint(x: offset + cell * 11, y: cell * (1 + CGFloat(index - 10)))
        } else if index < 30 {
            return CGPoint(x: offset + cell * (11 - CGFloat(index - 19)), y: cell * 11)
        } else if index < 40 {
            return CGPoint(x: offset, y: cell * (11 - CGFloat(index - 29)))
        } else {
            // Home column - stacked vertically on each side
            let seat = (index - 40) / 3
            let step = (index - 40) % 3
            let x = offset + cell * (seat == 0 || seat == 3 ? 2 : 10)
            let y = cell * (seat == 0 ? 2 + CGFloat(step) : seat == 1 ? 9 - CGFloat(step) : seat == 2 ? 2 + CGFloat(step) : 9 - CGFloat(step))
            return CGPoint(x: x, y: y)
        }
    }
}

/// A single track cell.
private struct CellView: View {
    let index: Int
    let position: CGPoint
    let cellSize: CGFloat
    let seat: Int
    let isStart: Bool
    let isToMove: Bool
    let onTap: () -> Void

    var body: some View {
        let color = seatColor(seat)
        ZStack {
            RoundedRectangle(cornerRadius: Tokens.Radius.s)
                .fill(isStart ? Tokens.Palette.surfaceSunken : Tokens.Palette.surface)
                .frame(width: cellSize * 0.8, height: cellSize * 0.8)
                .overlay(
                    RoundedRectangle(cornerRadius: Tokens.Radius.s)
                        .stroke(color.opacity(0.5), lineWidth: 2)
                )
            if seat >= 0 {
                Circle()
                    .fill(color)
                    .frame(width: cellSize * 0.45, height: cellSize * 0.45)
                    .overlay(
                        Circle()
                            .stroke(Color.white, lineWidth: 2)
                    )
                    .scaleEffect(isToMove ? 1.1 : 1.0)
                    .animation(.spring(response: 0.3), value: isToMove)
            }
        }
        .position(position)
        .contentShape(Rectangle())
        .onTapGesture { onTap() }
        .accessibilityLabel(Text("Cell \(index)\(seat >= 0 ? ", seat \(seat)" : "")"))
    }

    private func seatColor(_ seat: Int) -> Color {
        switch seat {
        case 0: return Color(red: 0.9, green: 0.2, blue: 0.2)    // Red
        case 1: return Color(red: 0.2, green: 0.7, blue: 0.2)    // Green
        case 2: return Color(red: 0.9, green: 0.7, blue: 0.1)    // Yellow
        case 3: return Color(red: 0.2, green: 0.4, blue: 0.9)    // Blue
        default: return Tokens.Palette.textTertiary
        }
    }
}
