import SwiftUI

/// The Chess screen: shared game chrome around the 8×8 board. Tap a piece,
/// then its destination square; the move plays once legal.
struct ChessView: View {
    @Bindable var model: TurnGameModel
    var onChangeSetup: () -> Void = {}

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.hapticsEnabled) private var haptics
    @State private var selectedSquare: Int? = nil
    @State private var cursorSquare: Int = 4
    @State private var pendingPromotion: [GameVaultCore.ChessMoveView]? = nil
    @State private var shakes: [Int: Int] = [:]
    @State private var illegalTaps = 0

    private var flipped: Bool { model.isVsAI && model.setup.humanSeat == 1 }

    private struct BoardState {
        var squares: [Int8] = []
        var lastFrom: UInt8?
        var lastTo: UInt8?
        var castling: UInt8 = 0
        var enPassant: UInt8 = 255
        var halfmove: UInt8 = 0
        var fullmove: UInt16 = 1
        var moves: [GameVaultCore.ChessMoveView] = []
    }

    private var state: BoardState {
        guard case let .chess(squares, lastFrom, lastTo, castling, enPassant, halfmove, fullmove, moves, _, _, _) = model.snapshot.board else {
            return BoardState()
        }
        return BoardState(squares: squares, lastFrom: lastFrom, lastTo: lastTo, castling: castling, enPassant: enPassant,
                          halfmove: halfmove, fullmove: fullmove, moves: moves)
    }

    /// Whose turn and any status (check, etc.).
    private var status: String? {
        guard model.acceptsInput else { return nil }
        let name = model.seatName(Int(model.snapshot.toMove))
        return model.isVsAI ? String(localized: "\(name)'s turn") : String(localized: "\(name)'s turn")
    }

    var body: some View {
        let state = state
        TurnGameScreen(
            model: model,
            onChangeSetup: onChangeSetup,
            status: status,
            onKey: handleKey
        ) {
            ChessBoard(
                squares: state.squares,
                selectedSquare: selectedSquare,
                cursorSquare: cursorSquare,
                flipped: flipped,
                legalMoves: model.acceptsInput ? state.moves : [],
                lastFrom: state.lastFrom.map(Int.init),
                lastTo: state.lastTo.map(Int.init),
                isPlayable: model.acceptsInput,
                isFinished: model.isOver,
                seatLabels: model.info.seatLabels,
                shakes: shakes,
                onTap: select
            )
        }
        .gvHaptic(.error, trigger: illegalTaps, enabled: haptics)
        .alert("Promote to", isPresented: Binding(
            get: { pendingPromotion != nil },
            set: { if !$0 { pendingPromotion = nil } }
        )) {
            ForEach(pendingPromotion ?? [], id: \.code) { move in
                Button(promotionName(move.promotion)) {
                    model.play(move.code)
                    selectedSquare = nil
                    pendingPromotion = nil
                }
            }
            Button("Cancel", role: .cancel) { pendingPromotion = nil }
        }
    }

    private func promotionName(_ promotion: UInt8) -> String {
        switch promotion {
        case 1: return String(localized: "Queen")
        case 2: return String(localized: "Rook")
        case 3: return String(localized: "Bishop")
        case 4: return String(localized: "Knight")
        default: return "?"
        }
    }

    private func select(_ square: Int) {
        guard model.acceptsInput else {
            if !model.isOver { reject(square) }
            return
        }
        let canMoveFromSquare = state.moves.contains { Int($0.from) == square }

        // Use the engine's legal move list as the source of selectable pieces.
        if let from = selectedSquare {
            let candidates = state.moves.filter { $0.from == UInt8(from) && $0.to == UInt8(square) }
            if candidates.count > 1 {
                // Promotion choice (Q/R/B/N are separate legal moves).
                pendingPromotion = candidates
            } else if let move = candidates.first {
                model.play(move.code)
                selectedSquare = nil
            } else if canMoveFromSquare {
                selectedSquare = square
            } else {
                selectedSquare = nil
            }
        } else if canMoveFromSquare {
            selectedSquare = square
        } else {
            reject(square)
        }
    }

    private func reject(_ square: Int) {
        illegalTaps += 1
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.34)) { shakes[square, default: 0] += 1 }
        selectedSquare = nil
    }

    /// Arrow keys move a cursor (separate from selection); Return taps that square.
    private func handleKey(_ press: KeyPress) -> KeyPress.Result {
        switch press.key {
        case .leftArrow:
            cursorSquare = max(0, cursorSquare - 1)
        case .rightArrow:
            cursorSquare = min(63, cursorSquare + 1)
        case .upArrow:
            cursorSquare = max(0, cursorSquare - 8)
        case .downArrow:
            cursorSquare = min(63, cursorSquare + 8)
        case .return, .space:
            select(cursorSquare)
            return .handled
        case .escape:
            selectedSquare = nil
            return .handled
        default:
            return .ignored
        }
        return .handled
    }
}

/// The Chess board: 8×8 alternating squares with pieces.
private struct ChessBoard: View {
    let squares: [Int8]
    let selectedSquare: Int?
    var cursorSquare: Int? = nil
    var flipped: Bool = false
    let legalMoves: [GameVaultCore.ChessMoveView]
    let lastFrom: Int?
    let lastTo: Int?
    let isPlayable: Bool
    let isFinished: Bool
    let seatLabels: [String]
    let shakes: [Int: Int]
    let onTap: (Int) -> Void

    private let lightColor = Color(red: 0.94, green: 0.89, blue: 0.79)
    private let darkColor = Color(red: 0.76, green: 0.60, blue: 0.47)

    var body: some View {
        VStack(spacing: 0) {
            ForEach(0..<8, id: \.self) { displayRow in
                let row = flipped ? displayRow : 7 - displayRow
                HStack(spacing: 0) {
                    ForEach(0..<8, id: \.self) { displayCol in
                        let col = flipped ? 7 - displayCol : displayCol
                        let index = row * 8 + col
                        let square = squares.indices.contains(index) ? squares[index] : -1
                        let isLight = (row + col) % 2 == 0
                        let isSelected = selectedSquare == index
                        let isLegalTarget = selectedSquare.map { sel in
                            legalMoves.contains { Int($0.from) == sel && $0.to == UInt8(index) }
                        } == true
                        let isLastMove = lastFrom.map { $0 == index } == true || lastTo.map { $0 == index } == true
                        Cell(
                            index: index,
                            square: square,
                            isLight: isLight,
                            isSelected: isSelected,
                            isCursor: cursorSquare == index,
                            isLegalTarget: isLegalTarget && isPlayable,
                            isLastMove: isLastMove,
                            shake: shakes[index, default: 0],
                            onTap: { if isPlayable { onTap(index) } }
                        )
                    }
                }
            }
        }
    }

    private struct Cell: View {
        let index: Int
        let square: Int8
        let isLight: Bool
        let isSelected: Bool
        var isCursor: Bool = false
        let isLegalTarget: Bool
        let isLastMove: Bool
        let shake: Int
        let onTap: () -> Void

        var body: some View {
            ZStack {
                RoundedRectangle(cornerRadius: 2)
                    .fill(isSelected ? Tokens.Palette.brand.opacity(0.3) :
                          isLegalTarget ? Tokens.Palette.success.opacity(0.2) :
                          isLastMove ? Tokens.Palette.warning.opacity(0.2) :
                          isLight ? Tokens.Palette.surface : Tokens.Palette.surfaceSunken)
                    .overlay {
                        if isCursor {
                            RoundedRectangle(cornerRadius: 2)
                                .strokeBorder(Tokens.Palette.brand, lineWidth: 2)
                        }
                    }
                if let pieceCode = chessPieceCode(square) {
                    PieceView(seat: pieceCode >> 7 & 1, type: pieceCode & 0x07)
                }
            }
            .aspectRatio(1.0, contentMode: .fit)
            .contentShape(Rectangle())
            .onTapGesture { onTap() }
            .offset(x: CGFloat(shake) > 0 ? sin(CGFloat(shake) * 0.5) * 4 : 0)
            .animation(.spring(response: 0.3, dampingFraction: 0.6), value: shake)
        }
    }

    private struct PieceView: View {
        let seat: Int
        let type: Int

        var body: some View {
            Text(pieceSymbol)
                .font(.system(size: 32))
                .foregroundStyle(seat == 0 ? Color(red: 0.98, green: 0.97, blue: 0.93) : Color(red: 0.08, green: 0.08, blue: 0.09))
                .shadow(color: seat == 0 ? .black.opacity(0.65) : .white.opacity(0.35), radius: 1, x: 0, y: 1)
        }

        private var pieceSymbol: String {
            let symbols = seat == 0
                ? ["♙", "♘", "♗", "♖", "♕", "♔"]
                : ["♟", "♞", "♝", "♜", "♛", "♚"]
            let base = symbols.indices.contains(type) ? symbols[type] : "?"
            return base
        }
    }
}

private func chessPieceCode(_ square: Int8) -> Int? {
    guard square != -1 else { return nil }
    return Int(UInt8(bitPattern: square))
}
