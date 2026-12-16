import SwiftUI

/// The 8×8 board in a well: paper and ink squares, lipped pieces, kings with a
/// marigold crown. Shows the selection being built (destinations, the path so
/// far) and animates each move hop by hop, fading captured pieces in order.
/// It renders the snapshot and reports taps; legality is the core's.
struct CheckersBoard: View {
    let squares: [CheckerSquare]
    let moveCount: UInt32
    let lastPath: [UInt8]
    let lastCaptured: [UInt8]
    let moves: [CheckersMoveView]
    let mustCapture: Bool
    let selection: CheckersSelection
    /// The person to move may pick pieces now.
    let isPlayable: Bool
    /// Draw the board turned 180° (the person plays Black).
    let flipped: Bool
    let seatLabels: [String]
    /// Shake counters per square, bumped on an illegal tap.
    let shakes: [UInt8: Int]
    /// The keyboard cursor's square, if any.
    let cursor: Int?
    let onTap: (UInt8) -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// What is drawn: the snapshot, except while a move is animating.
    @State private var shown: [CheckerSquare]
    @State private var moving: MovingPiece?
    @State private var animation: Task<Void, Never>?

    init(squares: [CheckerSquare], moveCount: UInt32, lastPath: [UInt8], lastCaptured: [UInt8],
         moves: [CheckersMoveView], mustCapture: Bool, selection: CheckersSelection, isPlayable: Bool,
         flipped: Bool, seatLabels: [String], shakes: [UInt8: Int], cursor: Int?, onTap: @escaping (UInt8) -> Void) {
        self.squares = squares
        self.moveCount = moveCount
        self.lastPath = lastPath
        self.lastCaptured = lastCaptured
        self.moves = moves
        self.mustCapture = mustCapture
        self.selection = selection
        self.isPlayable = isPlayable
        self.flipped = flipped
        self.seatLabels = seatLabels
        self.shakes = shakes
        self.cursor = cursor
        self.onTap = onTap
        _shown = State(initialValue: squares)
    }

    private struct MovingPiece: Equatable {
        var piece: CheckerSquare
        var at: UInt8
    }

    private struct Change: Equatable {
        var moveCount: UInt32
        var squares: [CheckerSquare]
    }

    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let pad = max(6, side * 0.03)
            let g = Geometry(pad: pad, cell: (side - pad * 2) / 8, flipped: flipped)
            let destinations = selection.destinations(moves)
            let jumped = Set(selection.capturedSoFar(moves))
            let movable = CheckersSelection.movableSquares(moves)
            let hintPieces = isPlayable && mustCapture && selection.isEmpty ? movable : []
            ZStack(alignment: .topLeading) {
                WellBackground(radius: Tokens.Radius.xl)
                CheckerPattern(geometry: g)
                    .padding(pad)

                // The last move's squares, softly marked.
                if moving == nil && selection.isEmpty {
                    ForEach(Array(lastPath.enumerated()), id: \.offset) { _, square in
                        RoundedRectangle(cornerRadius: g.cell * 0.1, style: .continuous)
                            .strokeBorder(Tokens.Palette.brand.opacity(0.85), lineWidth: max(2, g.cell * 0.05))
                            .frame(width: g.cell - 2, height: g.cell - 2)
                            .position(g.center(Int(square)))
                            .allowsHitTesting(false)
                    }
                }

                // The path chosen so far in a multi-jump.
                if selection.prefix.count > 1 {
                    PathTrail(points: selection.prefix.map { g.center(Int($0)) }, width: g.cell * 0.14)
                }

                ForEach(0..<CheckersGrid.squareCount, id: \.self) { square in
                    if case let .piece(seat, king) = shown.indices.contains(square) ? shown[square] : .empty {
                        let s = UInt8(square)
                        let isSelected = selection.selectedSquare == s
                        let travelled = isSelected && selection.prefix.count > 1
                        CheckerPiece(seat: seat, label: label(Int(seat)), king: king, size: g.cell * 0.8,
                                     selected: isSelected && !travelled, hinted: hintPieces.contains(s))
                            .opacity(travelled ? 0.3 : (jumped.contains(s) ? 0.35 : 1))
                            .position(g.center(square))
                            .modifier(ShakeEffect(trigger: CGFloat(shakes[s] ?? 0)))
                            .transition(.opacity)
                            .allowsHitTesting(false)
                    }
                }

                // The piece mid-jump while the person picks the next landing.
                if selection.prefix.count > 1, let start = selection.selectedSquare,
                   case let .piece(seat, king) = shown[Int(start)], let at = selection.currentSquare {
                    CheckerPiece(seat: seat, label: label(Int(seat)), king: king, size: g.cell * 0.8,
                                 selected: true, hinted: false)
                        .position(g.center(Int(at)))
                        .allowsHitTesting(false)
                }

                if let moving, case let .piece(seat, king) = moving.piece {
                    CheckerPiece(seat: seat, label: label(Int(seat)), king: king, size: g.cell * 0.8,
                                 selected: false, hinted: false)
                        .position(g.center(Int(moving.at)))
                        .zIndex(1)
                        .allowsHitTesting(false)
                }

                ForEach(destinations, id: \.self) { square in
                    DestinationMark(size: g.cell)
                        .position(g.center(Int(square)))
                        .allowsHitTesting(false)
                        .transition(.scale.combined(with: .opacity))
                }

                if let cursor {
                    RoundedRectangle(cornerRadius: g.cell * 0.14, style: .continuous)
                        .strokeBorder(Tokens.Palette.focus, lineWidth: 3)
                        .frame(width: g.cell, height: g.cell)
                        .position(g.center(cursor))
                        .allowsHitTesting(false)
                }

                ForEach(0..<CheckersGrid.squareCount, id: \.self) { square in
                    squareButton(UInt8(square), geometry: g, isDestination: destinations.contains(UInt8(square)),
                                 isMovable: movable.contains(UInt8(square)))
                }
            }
            .frame(width: side, height: side)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .animation(.gvSpring.reduced(reduceMotion), value: selection)
        }
        .aspectRatio(1, contentMode: .fit)
        .onChange(of: Change(moveCount: moveCount, squares: squares)) { old, new in
            animate(from: old, to: new)
        }
        .onDisappear { animation?.cancel() }
    }

    private func label(_ seat: Int) -> String {
        seatLabels.indices.contains(seat) ? seatLabels[seat] : "\(seat + 1)"
    }

    // MARK: Squares

    private func squareButton(_ square: UInt8, geometry g: Geometry, isDestination: Bool, isMovable: Bool) -> some View {
        Button {
            onTap(square)
        } label: {
            Color.clear
        }
        .buttonStyle(SquareStyle())
        .frame(width: g.cell, height: g.cell)
        .position(g.center(Int(square)))
        .accessibilityLabel(Text("Square \(CheckersGrid.name(of: Int(square))), \(describe(square))"))
        .accessibilityHint(hint(isDestination: isDestination, isMovable: isMovable, square: square))
        .accessibilityAddTraits(selection.selectedSquare == square ? .isSelected : [])
    }

    private func describe(_ square: UInt8) -> String {
        let piece = squares.indices.contains(Int(square)) ? squares[Int(square)] : .empty
        guard case let .piece(seat, king) = piece else { return String(localized: "empty") }
        let side = label(Int(seat)).lowercased()
        return king ? String(localized: "\(side) king") : String(localized: "\(side) piece")
    }

    private func hint(isDestination: Bool, isMovable: Bool, square: UInt8) -> Text {
        guard isPlayable else { return Text("") }
        if isDestination { return Text("Moves the selected piece here") }
        if selection.selectedSquare == square { return Text("Puts the piece down") }
        if isMovable { return Text(mustCapture ? "Selects this piece; it must capture" : "Selects this piece") }
        return Text("")
    }

    // MARK: Move animation

    /// Slides the moved piece along its path one hop at a time and fades the
    /// captured pieces in the order they were jumped.
    private func animate(from old: Change, to new: Change) {
        animation?.cancel()
        let path = lastPath, captured = lastCaptured
        guard new.moveCount == old.moveCount + 1, path.count >= 2,
              case .piece = old.squares[Int(path[0])], !reduceMotion else {
            moving = nil
            withAnimation(reduceMotion ? .gvReducedFade : .gvQuick) { shown = new.squares }
            return
        }
        var start = old.squares
        let piece = start[Int(path[0])]
        start[Int(path[0])] = .empty
        shown = start
        moving = MovingPiece(piece: piece, at: path[0])
        animation = Task { @MainActor in
            for hop in 1..<path.count {
                withAnimation(.gvSpring) { moving?.at = path[hop] }
                try? await Task.sleep(for: .seconds(Tokens.Motion.standard * 0.9))
                if Task.isCancelled { return }
                if hop - 1 < captured.count {
                    withAnimation(.gvStandard) { shown[Int(captured[hop - 1])] = .empty }
                }
            }
            withAnimation(.gvQuick) {
                shown = new.squares
                moving = nil
            }
        }
    }
}

/// Positions on the board, in points, honouring the flip.
private struct Geometry {
    let pad: CGFloat
    let cell: CGFloat
    let flipped: Bool

    func center(_ square: Int) -> CGPoint {
        let d = CheckersGrid.displayed(row: CheckersGrid.row(of: square), column: CheckersGrid.column(of: square),
                                       flipped: flipped)
        return CGPoint(x: pad + cell * (CGFloat(d.column) + 0.5), y: pad + cell * (CGFloat(d.row) + 0.5))
    }
}

/// Paper and ink squares, with rounded outer corners.
private struct CheckerPattern: View {
    let geometry: Geometry

    var body: some View {
        Canvas { context, size in
            let cell = size.width / 8
            context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Tokens.Palette.surface))
            var ink = Path()
            for row in 0..<8 {
                for column in 0..<8 where (row + column) % 2 == 1 {
                    ink.addRect(CGRect(x: CGFloat(column) * cell, y: CGFloat(row) * cell, width: cell, height: cell))
                }
            }
            context.fill(ink, with: .color(Tokens.Palette.textTertiary))
        }
        .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous))
        .accessibilityHidden(true)
    }
}

/// A checker: a lipped disc in its side's colour; a king carries a marigold crown.
private struct CheckerPiece: View {
    let seat: UInt8
    let label: String
    let king: Bool
    let size: CGFloat
    let selected: Bool
    /// Pulses a marigold ring: this piece can capture (and must).
    let hinted: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var pulse = false

    var body: some View {
        SidePiece(seat: Int(seat), label: label, king: king)
            .frame(width: size, height: size)
            .background {
                Circle()
                    .strokeBorder(Tokens.Palette.brand, lineWidth: max(2, size * 0.08))
                    .padding(-size * 0.09)
                    .opacity(selected || hinted ? (hinted && pulse ? 0.45 : 1) : 0)
            }
            .offset(y: selected && !reduceMotion ? -size * 0.06 : 0)
            .scaleEffect(selected && !reduceMotion ? 1.06 : 1)
            .onChange(of: hinted, initial: true) { _, on in
                guard on, !reduceMotion else { pulse = false; return }
                withAnimation(.easeInOut(duration: 0.8).repeatForever(autoreverses: true)) { pulse = true }
            }
    }
}

/// A marigold dot on a square the selected piece may land on.
private struct DestinationMark: View {
    let size: CGFloat

    var body: some View {
        ZStack {
            Circle().fill(Tokens.Palette.brand.opacity(0.28))
                .frame(width: size * 0.62, height: size * 0.62)
            Circle().fill(Tokens.Palette.brand)
                .frame(width: size * 0.3, height: size * 0.3)
        }
        .accessibilityHidden(true)
    }
}

/// The landings picked so far, joined by a marigold line.
private struct PathTrail: View {
    let points: [CGPoint]
    let width: CGFloat

    var body: some View {
        Path { p in
            guard let first = points.first else { return }
            p.move(to: first)
            for point in points.dropFirst() { p.addLine(to: point) }
        }
        .stroke(Tokens.Palette.brand.opacity(0.75), style: StrokeStyle(lineWidth: width, lineCap: .round, lineJoin: .round))
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

/// Squares don't press like slabs; the pieces and marks show the state.
private struct SquareStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .contentShape(Rectangle())
            .opacity(configuration.isPressed ? 0.8 : 1)
    }
}
