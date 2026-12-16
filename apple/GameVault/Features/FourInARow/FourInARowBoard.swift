import SwiftUI

/// The 7×6 frame in a well, with a lane above it where the next disc hovers.
/// Discs fall into their sockets; winning discs pop in turn. It renders the
/// snapshot and reports column taps; it never decides whether a drop is legal.
struct FourInARowBoard: View {
    let cells: [Int8]
    let winningCells: [UInt8]
    /// The column and row of the last disc, to drop it in.
    let lastColumn: Int?
    let lastRow: Int?
    /// The seat to move, for the ghost disc.
    let toMove: Int
    let seatLabels: [String]
    let seatNames: [String]
    /// A person may drop now.
    let isPlayable: Bool
    let isFinished: Bool
    /// Shake counters per column (bumped by the screen on an illegal drop).
    let shakes: [Int]
    /// The column the keyboard points at, if any.
    let keyboardColumn: Int?
    let onTap: (Int) -> Void

    @State private var hoverColumn: Int?

    /// Board proportions in units of one column pitch.
    private static let insetRatio: CGFloat = 0.3
    private static let laneRatio: CGFloat = 0.8
    static var aspectRatio: CGFloat {
        (CGFloat(FourInARowGrid.columns) + insetRatio * 2)
            / (CGFloat(FourInARowGrid.rows) + insetRatio * 2 + laneRatio)
    }

    var body: some View {
        GeometryReader { proxy in
            let pitch = min(proxy.size.width / (7 + Self.insetRatio * 2),
                            proxy.size.height / (6 + Self.insetRatio * 2 + Self.laneRatio))
            let g = Geometry(pitch: pitch, inset: pitch * Self.insetRatio, lane: pitch * Self.laneRatio)
            let order = FourInARowGrid.popOrder(winningCells)
            ZStack(alignment: .topLeading) {
                WellBackground(radius: Tokens.Radius.xl)
                    .frame(width: g.width, height: g.wellHeight)
                    .offset(y: g.lane)

                ForEach(0..<FourInARowGrid.columns, id: \.self) { column in
                    ColumnSockets(geometry: g, column: column)
                }

                ForEach(cells.indices, id: \.self) { index in
                    if cells[index] >= 0 {
                        let seat = Int(cells[index])
                        let row = FourInARowGrid.row(of: index), column = FourInARowGrid.column(of: index)
                        let latest = row == lastRow && column == lastColumn
                        let center = g.center(row: row, column: column)
                        DroppedDisc(seat: seat, label: label(seat), size: g.disc,
                                    fall: latest ? center.y - g.laneCenterY : 0,
                                    bounce: pitch * 0.1,
                                    winOrder: order.firstIndex(of: index),
                                    dimmed: !order.isEmpty && !order.contains(index))
                            .id("\(index)-\(seat)")
                            .position(center)
                            .transition(.opacity)
                    }
                }

                ForEach(0..<FourInARowGrid.columns, id: \.self) { column in
                    columnButton(column, geometry: g)
                }
            }
            .frame(width: g.width, height: g.height)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .animation(.gvQuick, value: cells)
            .onContinuousHover { phase in
                switch phase {
                case .active(let point):
                    let x = point.x - (proxy.size.width - g.width) / 2
                    hoverColumn = FourInARowGrid.column(atX: x, width: g.width, inset: g.inset)
                case .ended:
                    hoverColumn = nil
                }
            }
        }
        .aspectRatio(Self.aspectRatio, contentMode: .fit)
    }

    private func label(_ seat: Int) -> String {
        seatLabels.indices.contains(seat) ? seatLabels[seat] : "\(seat + 1)"
    }

    private func columnButton(_ column: Int, geometry g: Geometry) -> some View {
        let discs = FourInARowGrid.discs(in: column, cells: cells)
        let full = discs.count >= FourInARowGrid.rows
        let x0 = column == 0 ? 0 : g.inset + g.pitch * CGFloat(column)
        let x1 = column == FourInARowGrid.columns - 1 ? g.width : g.inset + g.pitch * CGFloat(column + 1)
        let pointed = hoverColumn == column || keyboardColumn == column
        return Button {
            onTap(column)
        } label: {
            Color.clear
        }
        .buttonStyle(ColumnStyle(geometry: g, seat: toMove, label: label(toMove),
                                 showsGhost: isPlayable && !full, pointed: pointed && !isFinished))
        .frame(width: x1 - x0, height: g.height)
        .modifier(ShakeEffect(trigger: CGFloat(shakes.indices.contains(column) ? shakes[column] : 0)))
        .position(x: (x0 + x1) / 2, y: g.height / 2)
        .accessibilityLabel(Text("Column \(column + 1), \(discs.count) discs"))
        .accessibilityValue(Text(accessibilityValue(discs: discs, full: full)))
        .accessibilityHint(isPlayable && !full ? Text("Drops your disc here") : Text(""))
    }

    private func accessibilityValue(discs: [Int], full: Bool) -> String {
        guard !discs.isEmpty else { return String(localized: "empty") }
        let list = discs.map { seat in
            let name = seatNames.indices.contains(seat) ? seatNames[seat] : ""
            return name.isEmpty ? label(seat) : "\(label(seat)) (\(name))"
        }.joined(separator: ", ")
        return full ? String(localized: "Full. From the bottom: \(list)") : String(localized: "From the bottom: \(list)")
    }
}

/// Positions on the board, in points.
private struct Geometry {
    let pitch: CGFloat
    let inset: CGFloat
    let lane: CGFloat

    var width: CGFloat { pitch * CGFloat(FourInARowGrid.columns) + inset * 2 }
    var wellHeight: CGFloat { pitch * CGFloat(FourInARowGrid.rows) + inset * 2 }
    var height: CGFloat { lane + wellHeight }
    var disc: CGFloat { pitch * 0.84 }
    var laneCenterY: CGFloat { lane * 0.46 }

    /// Centre of a socket; row 0 is the bottom row.
    func center(row: Int, column: Int) -> CGPoint {
        let displayRow = FourInARowGrid.rows - 1 - row
        return CGPoint(x: inset + pitch * (CGFloat(column) + 0.5),
                       y: lane + inset + pitch * (CGFloat(displayRow) + 0.5))
    }
}

/// The six empty sockets of one column: holes sunk into the well.
private struct ColumnSockets: View {
    let geometry: Geometry
    let column: Int
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let shade = Color.black.opacity(scheme == .dark ? 0.6 : 0.16)
        ForEach(0..<FourInARowGrid.rows, id: \.self) { row in
            Circle()
                .fill(Color.black.opacity(scheme == .dark ? 0.22 : 0.06)
                    .shadow(.inner(color: shade, radius: 2, x: 0, y: 2)))
                .frame(width: geometry.pitch * 0.86, height: geometry.pitch * 0.86)
                .position(geometry.center(row: row, column: column))
        }
        .accessibilityHidden(true)
    }
}

/// A whole column is one button: pressing or hovering shows a ghost disc in
/// the lane above it, ready to drop.
private struct ColumnStyle: ButtonStyle {
    let geometry: Geometry
    let seat: Int
    let label: String
    let showsGhost: Bool
    let pointed: Bool

    func makeBody(configuration: Configuration) -> some View {
        let active = showsGhost && (configuration.isPressed || pointed)
        configuration.label
            .contentShape(Rectangle())
            .overlay(alignment: .top) {
                SidePiece(seat: seat, label: label)
                    .frame(width: geometry.disc, height: geometry.disc)
                    .offset(y: geometry.laneCenterY - geometry.disc / 2 + (configuration.isPressed ? 2 : 0))
                    .opacity(active ? 0.55 : 0)
                    .scaleEffect(active ? 1 : 0.85, anchor: .bottom)
                    .animation(.gvQuick, value: active)
                    .allowsHitTesting(false)
            }
    }
}

/// A disc in its socket. The newest one falls from the lane and bounces a
/// little on the piece spring; winning discs pop one after another.
private struct DroppedDisc: View {
    let seat: Int
    let label: String
    let size: CGFloat
    /// How far above its socket it starts (0 = already there).
    let fall: CGFloat
    let bounce: CGFloat
    let winOrder: Int?
    let dimmed: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var offset: CGFloat
    @State private var shown: Bool
    @State private var popped = false

    init(seat: Int, label: String, size: CGFloat, fall: CGFloat, bounce: CGFloat, winOrder: Int?, dimmed: Bool) {
        self.seat = seat
        self.label = label
        self.size = size
        self.fall = fall
        self.bounce = bounce
        self.winOrder = winOrder
        self.dimmed = dimmed
        _offset = State(initialValue: -fall)
        _shown = State(initialValue: fall <= 0)
    }

    var body: some View {
        SidePiece(seat: seat, label: label)
            .frame(width: size, height: size)
            .overlay {
                Circle()
                    .strokeBorder(Tokens.Palette.brand, lineWidth: max(2, size * 0.09))
                    .padding(-size * 0.07)
                    .opacity(winOrder != nil && popped ? 1 : 0)
            }
            .scaleEffect(popped && !reduceMotion ? 1.12 : 1)
            .offset(y: reduceMotion ? 0 : offset)
            .opacity(shown ? (dimmed ? 0.45 : 1) : 0)
            .animation(.gvStandard, value: dimmed)
            .onAppear(perform: drop)
            .onChange(of: winOrder, initial: true) { _, order in
                guard let order else { popped = false; return }
                // After the last disc lands, the line pops left to right (40ms stagger).
                let delay = Tokens.Motion.standard + Double(order) * 0.04
                withAnimation(.gvPiece.delay(delay)) { popped = true }
            }
    }

    private func drop() {
        guard fall > 0 else { return }
        if reduceMotion {
            offset = 0
            withAnimation(.gvReducedFade) { shown = true }
            return
        }
        shown = true
        // Gravity: accelerate down, then a small bounce settled by the piece spring.
        let duration = min(0.34, max(0.12, 0.09 * (fall / size).squareRoot() + 0.04))
        withAnimation(.easeIn(duration: duration)) {
            offset = 0
        } completion: {
            withAnimation(.easeOut(duration: Tokens.Motion.tap * 0.8)) {
                offset = -bounce
            } completion: {
                withAnimation(.gvPiece) { offset = 0 }
            }
        }
    }
}
