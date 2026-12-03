import SwiftUI

/// The 3×3 board in a well. Empty cells are small slabs that press down;
/// filled cells are flat with a piece on them. It renders the snapshot's cells
/// and winning line and reports taps; it never decides whether a move is legal.
struct TicTacToeBoard: View {
    let cells: [Mark]
    let winningLine: [Int]
    /// The game is over: every cell goes flat and stops pressing.
    var isFinished = false
    let isPlayable: (Int) -> Bool
    /// Returns false when the tap was illegal, so the cell shakes.
    let onTap: (Int) -> Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.hapticsEnabled) private var haptics
    @State private var shakes = [Int](repeating: 0, count: 9)
    @State private var illegalTaps = 0

    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let pad = max(8, side * 0.035)
            let gap = max(6, side * 0.03)
            let cell = (side - pad * 2 - gap * 2) / 3
            let depth = cell > 70 ? Tokens.Tactile.lipDepthLarge : Tokens.Tactile.lipDepth
            let geometry = BoardGeometry(pad: pad, gap: gap, cell: cell, depth: depth)
            ZStack(alignment: .topLeading) {
                WellBackground(radius: Tokens.Radius.xl)

                ForEach(0..<9, id: \.self) { index in
                    cellButton(index, geometry: geometry)
                        .frame(width: cell, height: cell)
                        .position(geometry.cellCenter(index))
                }

                if winningLine.count >= 2, let first = winningLine.first, let last = winningLine.last {
                    WinningStroke(from: geometry.faceCenter(first), to: geometry.faceCenter(last),
                                  width: cell * 0.22, reduceMotion: reduceMotion)
                        .id(winningLine)
                        .allowsHitTesting(false)
                }

                ForEach(0..<9, id: \.self) { index in
                    let mark = mark(at: index)
                    if mark != .empty {
                        let winIndex = winningLine.firstIndex(of: index)
                        PlacedPiece(mark: mark, size: cell * 0.62, winOrder: winIndex,
                                    dimmed: !winningLine.isEmpty && winIndex == nil)
                            .id("\(index)-\(mark.label)")
                            .position(geometry.faceCenter(index))
                            .allowsHitTesting(false)
                            .transition(.opacity)
                    }
                }
            }
            .frame(width: side, height: side)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .animation(.gvQuick, value: cells)
        }
        .aspectRatio(1, contentMode: .fit)
        .gvHaptic(.error, trigger: illegalTaps, enabled: haptics)
    }

    private func mark(at index: Int) -> Mark {
        cells.indices.contains(index) ? cells[index] : .empty
    }

    private func cellButton(_ index: Int, geometry: BoardGeometry) -> some View {
        let mark = mark(at: index)
        let playable = isPlayable(index)
        let row = index / 3 + 1, col = index % 3 + 1
        return Button {
            if !onTap(index) {
                illegalTaps += 1
                withAnimation(reduceMotion ? nil : .easeOut(duration: 0.34)) { shakes[index] += 1 }
            }
        } label: {
            // The face; the slab adds the lip below it, filling the cell.
            Color.clear.frame(width: geometry.cell, height: geometry.cell - geometry.depth)
        }
        .buttonStyle(BoardCellStyle(filled: mark != .empty || isFinished, playable: playable && !isFinished,
                                    depth: geometry.depth))
        .modifier(ShakeEffect(trigger: CGFloat(shakes[index])))
        .accessibilityLabel(Text("Row \(row), column \(col), \(mark.label)"))
        .accessibilityHint(playable ? Text("Places your piece here") : Text(""))
        .accessibilityAddTraits(winningLine.contains(index) ? .isSelected : [])
    }
}

/// Cell and face positions on the board.
private struct BoardGeometry {
    let pad: CGFloat
    let gap: CGFloat
    let cell: CGFloat
    let depth: CGFloat

    func cellCenter(_ index: Int) -> CGPoint {
        CGPoint(x: pad + (cell + gap) * CGFloat(index % 3) + cell / 2,
                y: pad + (cell + gap) * CGFloat(index / 3) + cell / 2)
    }

    /// The centre of a cell's face when it's flat (pressed down onto its lip).
    func faceCenter(_ index: Int) -> CGPoint {
        let c = cellCenter(index)
        return CGPoint(x: c.x, y: c.y + depth / 2)
    }
}

/// An empty, playable cell is a raised slab that clicks down; a filled cell is flat.
private struct BoardCellStyle: ButtonStyle {
    let filled: Bool
    let playable: Bool
    let depth: CGFloat

    func makeBody(configuration: Configuration) -> some View {
        BoardCellBody(configuration: configuration, filled: filled, playable: playable, depth: depth)
    }
}

private struct BoardCellBody: View {
    let configuration: ButtonStyleConfiguration
    let filled: Bool
    let playable: Bool
    let depth: CGFloat

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.hapticsEnabled) private var haptics
    @State private var hovering = false

    var body: some View {
        let pressed = configuration.isPressed && playable && !filled
        let colors = SlabColors(face: filled ? Tokens.Palette.surface : Tokens.Palette.surfaceRaised,
                                label: Tokens.Palette.textPrimary,
                                lip: Tokens.Palette.border,
                                border: Tokens.Palette.border)
        configuration.label
            .contentShape(Rectangle())
            .slab(colors, shape: .rounded(Tokens.Radius.m), depth: depth,
                  sink: pressed ? depth : (hovering && playable && !filled ? -1 : 0),
                  flat: filled)
            .animation(reduceMotion ? nil : .gvSpring, value: pressed)
            .animation(reduceMotion ? .gvReducedFade : .gvSpring, value: filled)
            .animation(.gvQuick, value: hovering)
            .onHover { hovering = $0 }
            #if os(iOS)
            .sensoryFeedback(trigger: pressed) { _, new in new && haptics ? .selection : nil }
            #endif
    }
}

/// A piece on the board: drops in when placed; pops in turn when part of the win.
private struct PlacedPiece: View {
    let mark: Mark
    let size: CGFloat
    /// Position in the winning line (0, 1, 2), or nil.
    let winOrder: Int?
    let dimmed: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var popped = false

    var body: some View {
        MarkPiece(mark: mark)
            .frame(width: size, height: size)
            .dropIn(height: size * 0.6)
            .scaleEffect(popped && !reduceMotion ? 1.14 : 1)
            // Losing pieces step back, but stay clearly visible.
            .opacity(dimmed ? 0.5 : 1)
            .animation(.gvStandard, value: dimmed)
            .onChange(of: winOrder, initial: true) { _, order in
                guard let order else { popped = false; return }
                // Pop one after another (40ms stagger), after the line starts drawing.
                let delay = Tokens.Motion.quick + Double(order) * 0.04
                withAnimation(.gvPiece.delay(delay)) { popped = true }
            }
    }
}

/// The marigold line through the winning cells, drawn in under the pieces.
private struct WinningStroke: View {
    let from: CGPoint
    let to: CGPoint
    let width: CGFloat
    let reduceMotion: Bool

    @State private var progress: CGFloat = 0

    var body: some View {
        let dx = to.x - from.x, dy = to.y - from.y
        let len = max(1, (dx * dx + dy * dy).squareRoot())
        let ext = width * 0.9
        let a = CGPoint(x: from.x - dx / len * ext, y: from.y - dy / len * ext)
        let b = CGPoint(x: to.x + dx / len * ext, y: to.y + dy / len * ext)
        let line = Path { p in p.move(to: a); p.addLine(to: b) }
        ZStack {
            // Lip, then face: the line is a paper strip too.
            line.trim(from: 0, to: progress)
                .stroke(Tokens.Palette.brand, style: StrokeStyle(lineWidth: width, lineCap: .round))
                .overlay(line.trim(from: 0, to: progress)
                    .stroke(Color.black.opacity(Tokens.Tactile.lipDarken), style: StrokeStyle(lineWidth: width, lineCap: .round)))
                .offset(y: 3)
            line.trim(from: 0, to: progress)
                .stroke(Tokens.Palette.brand, style: StrokeStyle(lineWidth: width, lineCap: .round))
        }
        .accessibilityHidden(true)
        .onAppear {
            if reduceMotion {
                withAnimation(.gvReducedFade) { progress = 1 }
            } else {
                withAnimation(.easeOut(duration: Tokens.Motion.emphasized)) { progress = 1 }
            }
        }
    }
}
