import SwiftUI

/// The 3×3 board, drawn with shapes. Always square; fills the space it gets.
/// It renders the snapshot's cells and winning line and reports taps; it
/// never decides whether a move is legal.
struct TicTacToeBoard: View {
    let cells: [Mark]
    let winningLine: [Int]
    let accent: Color
    /// Colour of the line through a win (the winner's colour).
    var lineColor: Color
    let isPlayable: (Int) -> Bool
    let onTap: (Int) -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let cell = side / 3
            ZStack {
                RoundedRectangle(cornerRadius: Tokens.Radius.xl, style: .continuous)
                    .fill(Tokens.Palette.surface)
                    .overlay(
                        RoundedRectangle(cornerRadius: Tokens.Radius.xl, style: .continuous)
                            .strokeBorder(Tokens.Palette.border, lineWidth: 1)
                    )
                    .shadow(color: .black.opacity(0.06), radius: 16, y: 6)

                GridLines()
                    .stroke(Tokens.Palette.border, style: StrokeStyle(lineWidth: max(2, side * 0.008), lineCap: .round))
                    .padding(side * 0.06)

                if winningLine.count >= 2 {
                    WinningStroke(from: center(of: winningLine.first!, cell: cell),
                                  to: center(of: winningLine.last!, cell: cell),
                                  side: side, color: lineColor, reduceMotion: reduceMotion)
                        .id(winningLine) // replay the draw-in for each new win
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                }

                VStack(spacing: 0) {
                    ForEach(0..<3, id: \.self) { row in
                        HStack(spacing: 0) {
                            ForEach(0..<3, id: \.self) { col in
                                cellView(index: row * 3 + col, size: cell)
                            }
                        }
                    }
                }

            }
            .frame(width: side, height: side)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .aspectRatio(1, contentMode: .fit)
    }

    private func center(of index: Int, cell: CGFloat) -> CGPoint {
        CGPoint(x: (CGFloat(index % 3) + 0.5) * cell, y: (CGFloat(index / 3) + 0.5) * cell)
    }

    private func cellView(index: Int, size: CGFloat) -> some View {
        let mark = cells.indices.contains(index) ? cells[index] : .empty
        let isWinning = winningLine.contains(index)
        let playable = isPlayable(index)
        let row = index / 3 + 1, col = index % 3 + 1
        return Button {
            onTap(index)
        } label: {
            ZStack {
                Color.clear
                if mark != .empty {
                    MarkGlyph(mark: mark, isWinning: isWinning, dimmed: !winningLine.isEmpty && !isWinning,
                              accent: accent, reduceMotion: reduceMotion)
                        .padding(size * 0.26)
                        .id(mark)
                        .transition(.opacity)
                }
            }
            .frame(width: size, height: size)
            .contentShape(Rectangle())
        }
        .buttonStyle(CellButtonStyle(playable: playable))
        .disabled(!playable && mark == .empty)
        .accessibilityLabel(Text("Row \(row), column \(col), \(mark.label)"))
        .accessibilityHint(playable ? Text("Places your mark here") : Text(""))
        .accessibilityAddTraits(isWinning ? .isSelected : [])
    }
}

/// Highlights an empty cell while pressed or hovered.
private struct CellButtonStyle: ButtonStyle {
    let playable: Bool
    @State private var hovering = false

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(
                RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous)
                    .fill(Tokens.Palette.surfaceSunken)
                    .opacity(playable && (configuration.isPressed || hovering) ? 0.9 : 0)
                    .padding(Tokens.Space.s)
            )
            .onHover { hovering = $0 }
            .animation(.easeOut(duration: Tokens.Motion.tap), value: configuration.isPressed)
    }
}

/// The two inner horizontal and two inner vertical lines.
private struct GridLines: Shape {
    func path(in rect: CGRect) -> Path {
        var p = Path()
        for i in 1...2 {
            let x = rect.minX + rect.width * CGFloat(i) / 3
            let y = rect.minY + rect.height * CGFloat(i) / 3
            p.move(to: CGPoint(x: x, y: rect.minY)); p.addLine(to: CGPoint(x: x, y: rect.maxY))
            p.move(to: CGPoint(x: rect.minX, y: y)); p.addLine(to: CGPoint(x: rect.maxX, y: y))
        }
        return p
    }
}

private struct XShape: Shape {
    func path(in rect: CGRect) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: rect.minX, y: rect.minY)); p.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        p.move(to: CGPoint(x: rect.maxX, y: rect.minY)); p.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
        return p
    }
}

/// An X or O that draws itself in when it appears; winners get a pop.
private struct MarkGlyph: View {
    let mark: Mark
    let isWinning: Bool
    let dimmed: Bool
    let accent: Color
    let reduceMotion: Bool

    @State private var drawn: CGFloat = 0

    private var color: Color {
        mark == .x ? Tokens.seat[0] : Tokens.seat[1]
    }

    var body: some View {
        GeometryReader { proxy in
            let width = max(4, proxy.size.width * 0.15)
            let style = StrokeStyle(lineWidth: width, lineCap: .round, lineJoin: .round)
            Group {
                if mark == .x {
                    XShape().trim(from: 0, to: drawn).stroke(color, style: style)
                } else {
                    Circle().trim(from: 0, to: drawn).stroke(color, style: style).rotationEffect(.degrees(-90))
                }
            }
        }
        .scaleEffect(isWinning && !reduceMotion ? 1.12 : 1)
        .opacity(dimmed ? 0.35 : 1)
        .animation(reduceMotion ? nil : .gvSpring, value: isWinning)
        .animation(.gvStandard, value: dimmed)
        .onAppear {
            if reduceMotion {
                drawn = 1
            } else {
                withAnimation(.easeOut(duration: Tokens.Motion.standard)) { drawn = 1 }
            }
        }
    }
}

/// The line through the three winning cells, drawn in over the board.
private struct WinningStroke: View {
    let from: CGPoint
    let to: CGPoint
    let side: CGFloat
    let color: Color
    let reduceMotion: Bool

    @State private var progress: CGFloat = 0

    var body: some View {
        // Extend a little past the outer cells' centres.
        let dx = to.x - from.x, dy = to.y - from.y
        let len = max(1, (dx * dx + dy * dy).squareRoot())
        let ext = side * 0.08
        let a = CGPoint(x: from.x - dx / len * ext, y: from.y - dy / len * ext)
        let b = CGPoint(x: to.x + dx / len * ext, y: to.y + dy / len * ext)
        Path { p in p.move(to: a); p.addLine(to: b) }
            .trim(from: 0, to: progress)
            .stroke(color.opacity(0.28), style: StrokeStyle(lineWidth: max(10, side * 0.075), lineCap: .round))
            .onAppear {
                if reduceMotion {
                    progress = 1
                } else {
                    withAnimation(.easeInOut(duration: Tokens.Motion.emphasized).delay(Tokens.Motion.quick)) { progress = 1 }
                }
            }
    }
}
