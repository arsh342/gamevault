import SwiftUI

/// The dot grid in a well. Tap between two dots, or drag along a line, to
/// draw it; drawn lines take the drawer's seat colour and claimed boxes fill
/// with that seat's tint and initial. It renders the snapshot and reports the
/// line picked; legality is the core's.
struct DotsBoxesBoard: View {
    let grid: DotsGrid
    /// Who drew each line (−1 = free), by line index.
    let lines: [Int8]
    /// Who claimed each box (−1 = nobody), by box index.
    let boxes: [Int8]
    let lastCompleted: [UInt8]
    let lastLine: Int?
    let moveCount: UInt32
    /// The seat to move, for the drag preview.
    let toMove: Int
    let initials: [String]
    let seatNames: [String]
    let isPlayable: Bool
    /// Shake counters per line, bumped on an illegal tap.
    let shakes: [Int: Int]
    /// The keyboard cursor's line, if any.
    let cursor: Int?
    let onTap: (Int) -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var preview: Int?
    @State private var flashLine: Int?

    var body: some View {
        GeometryReader { proxy in
            let spacing = min(proxy.size.width / (CGFloat(grid.cols) + 0.9),
                              proxy.size.height / (CGFloat(grid.rows) + 0.9))
            let g = Geometry(spacing: spacing, inset: spacing * 0.45, grid: grid)
            ZStack(alignment: .topLeading) {
                WellBackground(radius: Tokens.Radius.xl)

                ForEach(0..<grid.boxCount, id: \.self) { box in
                    let owner = boxes.indices.contains(box) ? Int(boxes[box]) : -1
                    if owner >= 0 {
                        ClaimedBox(seat: owner, initial: initial(owner), size: spacing,
                                   animated: lastCompleted.contains(UInt8(box)))
                            .id("\(box)-\(owner)")
                            .position(g.boxCenter(box))
                            .transition(.opacity)
                    }
                }

                ForEach(0..<grid.lineCount, id: \.self) { index in
                    lineView(index, geometry: g)
                }

                ForEach(0...grid.rows, id: \.self) { row in
                    ForEach(0...grid.cols, id: \.self) { col in
                        Dot(size: max(8, spacing * 0.17))
                            .position(g.dot(row, col))
                    }
                }
                .accessibilityHidden(true)

                // One gesture over the whole board: taps and drags pick the nearest line.
                Color.clear
                    .contentShape(Rectangle())
                    .gesture(drawGesture(geometry: g))
                    .accessibilityHidden(true)

                ForEach(0..<grid.lineCount, id: \.self) { index in
                    accessibilityLine(index, geometry: g)
                }
            }
            .frame(width: g.width, height: g.height)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .animation(.gvQuick, value: lines)
            .animation(.gvQuick, value: boxes)
            .onContinuousHover { phase in
                guard isPlayable else { preview = nil; return }
                switch phase {
                case .active(let point):
                    let local = CGPoint(x: point.x - (proxy.size.width - g.width) / 2,
                                        y: point.y - (proxy.size.height - g.height) / 2)
                    preview = grid.line(at: local, origin: g.origin, spacing: spacing).flatMap(freeLine)
                case .ended:
                    preview = nil
                }
            }
        }
        .aspectRatio((CGFloat(grid.cols) + 0.9) / (CGFloat(grid.rows) + 0.9), contentMode: .fit)
        .task(id: moveCount) {
            guard let lastLine, moveCount > 0 else { flashLine = nil; return }
            flashLine = lastLine
            try? await Task.sleep(for: .seconds(1.1))
            guard !Task.isCancelled else { return }
            withAnimation(.gvStandard) { flashLine = nil }
        }
    }

    private func owner(_ line: Int) -> Int {
        lines.indices.contains(line) ? Int(lines[line]) : -1
    }

    private func freeLine(_ line: Int) -> Int? { owner(line) < 0 ? line : nil }

    private func initial(_ seat: Int) -> String {
        initials.indices.contains(seat) ? initials[seat] : "\(seat + 1)"
    }

    private func drawGesture(geometry g: Geometry) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { value in
                guard isPlayable else { return }
                preview = grid.line(dragFrom: value.startLocation, to: value.location,
                                    origin: g.origin, spacing: g.spacing).flatMap(freeLine)
            }
            .onEnded { value in
                preview = nil
                if let line = grid.line(dragFrom: value.startLocation, to: value.location,
                                        origin: g.origin, spacing: g.spacing) {
                    onTap(line)
                }
            }
    }

    @ViewBuilder
    private func lineView(_ index: Int, geometry g: Geometry) -> some View {
        let line = grid.line(index)
        let seat = owner(index)
        let frame = g.lineFrame(line)
        let thickness = max(5, g.spacing * 0.11)
        ZStack {
            if seat >= 0 {
                if flashLine == index {
                    Capsule()
                        .fill(Tokens.Palette.brand.opacity(0.4))
                        .frame(width: line.orientation == .horizontal ? nil : thickness * 2.2,
                               height: line.orientation == .horizontal ? thickness * 2.2 : nil)
                        .transition(.opacity)
                }
                DrawnLine(color: Tokens.seatColor(seat), thickness: thickness, orientation: line.orientation)
                    .transition(.opacity)
            } else if preview == index || cursor == index {
                Capsule()
                    .fill(Tokens.seatColor(toMove).opacity(0.5))
                    .frame(width: line.orientation == .horizontal ? nil : thickness,
                           height: line.orientation == .horizontal ? thickness : nil)
                    .overlay {
                        if cursor == index {
                            Capsule().strokeBorder(Tokens.Palette.focus, lineWidth: 2)
                                .padding(-3)
                        }
                    }
            } else {
                Capsule()
                    .fill(Tokens.Palette.border)
                    .frame(width: line.orientation == .horizontal ? nil : thickness * 0.45,
                           height: line.orientation == .horizontal ? thickness * 0.45 : nil)
            }
        }
        .frame(width: frame.width, height: frame.height)
        .modifier(ShakeEffect(trigger: CGFloat(shakes[index] ?? 0)))
        .position(x: frame.midX, y: frame.midY)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    /// An invisible element per line for VoiceOver and other assistive input.
    private func accessibilityLine(_ index: Int, geometry g: Geometry) -> some View {
        let line = grid.line(index)
        let frame = g.lineFrame(line).insetBy(dx: line.orientation == .horizontal ? g.spacing * 0.15 : -g.spacing * 0.12,
                                               dy: line.orientation == .horizontal ? -g.spacing * 0.12 : g.spacing * 0.15)
        let seat = owner(index)
        let state = seat >= 0
            ? String(localized: "drawn by \(seatNames.indices.contains(seat) ? seatNames[seat] : initial(seat))")
            : String(localized: "free")
        return Color.clear
            .frame(width: frame.width, height: frame.height)
            .position(x: frame.midX, y: frame.midY)
            .allowsHitTesting(false)
            .accessibilityElement()
            .accessibilityLabel(Text("Line between dot row \(line.from.row + 1) column \(line.from.col + 1) and row \(line.to.row + 1) column \(line.to.col + 1), \(state)"))
            .accessibilityAddTraits(seat < 0 && isPlayable ? .isButton : [])
            .accessibilityHint(seat < 0 && isPlayable ? Text("Draws this line") : Text(""))
            .accessibilityAction { onTap(index) }
    }
}

/// Positions on the board, in points.
private struct Geometry {
    let spacing: CGFloat
    let inset: CGFloat
    let grid: DotsGrid

    var origin: CGPoint { CGPoint(x: inset, y: inset) }
    var width: CGFloat { spacing * CGFloat(grid.cols) + inset * 2 }
    var height: CGFloat { spacing * CGFloat(grid.rows) + inset * 2 }

    func dot(_ row: Int, _ col: Int) -> CGPoint {
        CGPoint(x: inset + spacing * CGFloat(col), y: inset + spacing * CGFloat(row))
    }

    func boxCenter(_ box: Int) -> CGPoint {
        let r = box / grid.cols, c = box % grid.cols
        return CGPoint(x: inset + spacing * (CGFloat(c) + 0.5), y: inset + spacing * (CGFloat(r) + 0.5))
    }

    /// The rectangle a line occupies between its two dots.
    func lineFrame(_ line: DotsGrid.Line) -> CGRect {
        let a = dot(line.from.row, line.from.col), b = dot(line.to.row, line.to.col)
        let thick = spacing * 0.24
        if line.orientation == .horizontal {
            return CGRect(x: a.x, y: a.y - thick / 2, width: b.x - a.x, height: thick)
        }
        return CGRect(x: a.x - thick / 2, y: a.y, width: thick, height: b.y - a.y)
    }
}

/// A drawn line: a seat-coloured strip with a lip.
private struct DrawnLine: View {
    let color: Color
    let thickness: CGFloat
    let orientation: DotsGrid.Orientation
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let lip = max(1.5, thickness * 0.28)
        ZStack {
            Capsule().fill(color)
                .overlay(Capsule().fill(Color.black.opacity(scheme.lipDarken)))
                .offset(y: lip)
            Capsule().fill(color)
        }
        .frame(width: orientation == .horizontal ? nil : thickness,
               height: orientation == .horizontal ? thickness : nil)
        .offset(y: -lip / 2)
    }
}

/// A raised dot.
private struct Dot: View {
    let size: CGFloat

    var body: some View {
        PieceView(kind: .disc, color: Tokens.Palette.textPrimary, depthRatio: 0.16)
            .frame(width: size, height: size)
    }
}

/// A claimed box: the owner's tint and initial. A box closed by the last move pops in.
private struct ClaimedBox: View {
    let seat: Int
    let initial: String
    let size: CGFloat
    let animated: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var popped: Bool

    init(seat: Int, initial: String, size: CGFloat, animated: Bool) {
        self.seat = seat
        self.initial = initial
        self.size = size
        self.animated = animated
        _popped = State(initialValue: !animated)
    }

    var body: some View {
        RoundedRectangle(cornerRadius: size * 0.1, style: .continuous)
            .fill(Tokens.seatColor(seat).opacity(0.24))
            .padding(size * 0.1)
            .overlay {
                Text(initial)
                    .font(.system(size: size * 0.36, weight: .heavy, design: .rounded))
                    .foregroundStyle(Tokens.seatColor(seat))
                    .minimumScaleFactor(0.5)
                    .lineLimit(1)
            }
            .frame(width: size, height: size)
            .scaleEffect(popped || reduceMotion ? 1 : 0.55)
            .opacity(popped ? 1 : 0)
            .onAppear {
                guard !popped else { return }
                withAnimation(reduceMotion ? .gvReducedFade : .gvPiece) { popped = true }
            }
            .accessibilityHidden(true)
    }
}
