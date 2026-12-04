import SwiftUI

// Pieces (DESIGN_LANGUAGE.md §5): tokens with a lip, a highlight and a seat
// colour, always paired with a shape so colour is never the only signal.

/// A chunky X made of two crossed rounded bars.
struct XPieceShape: Shape {
    var thickness: CGFloat = 0.3

    func path(in rect: CGRect) -> Path {
        let side = min(rect.width, rect.height)
        let t = side * thickness
        let length = side * 1.16
        let bar = CGRect(x: -length / 2, y: -t / 2, width: length, height: t)
        let rounded = Path(roundedRect: bar, cornerRadius: t / 2, style: .continuous)
        var p = Path()
        for angle in [CGFloat.pi / 4, -CGFloat.pi / 4] {
            let transform = CGAffineTransform(translationX: rect.midX, y: rect.midY).rotated(by: angle)
            p.addPath(rounded, transform: transform)
        }
        return p
    }
}

/// A thick ring.
struct RingShape: Shape {
    var thickness: CGFloat = 0.3

    func path(in rect: CGRect) -> Path {
        let side = min(rect.width, rect.height)
        let outer = CGRect(x: rect.midX - side / 2, y: rect.midY - side / 2, width: side, height: side)
        let t = side * thickness
        var p = Path(ellipseIn: outer)
        p.addPath(Path(ellipseIn: outer.insetBy(dx: t, dy: t)))
        return p
    }
}

/// The kinds of piece the app draws.
enum PieceKind: Equatable {
    case x, o, disc
}

/// A piece with lip and highlight. `depth` is relative to the piece size.
struct PieceView: View {
    let kind: PieceKind
    let color: Color
    var depthRatio: CGFloat = 0.08
    /// Optional mark drawn on discs (e.g. a crown), in `markColor`.
    var markSymbol: String?
    var markColor: Color = .white

    @Environment(\.colorScheme) private var scheme

    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let depth = max(1.5, side * depthRatio)
            ZStack {
                // Lip
                shapeFill(color)
                    .overlay(shapeFill(Color.black.opacity(scheme.lipDarken)))
                    .offset(y: depth)
                // Face with its 1px highlight along the top edge.
                ZStack {
                    shapeFill(color)
                    shapeFill(Color.white.opacity(Tokens.Tactile.highlightOpacity + 0.08))
                    shapeFill(color).offset(y: max(1, side * 0.02))
                }
                .compositingGroup()
                .mask(shapeFill(.black))
                if kind == .disc, let markSymbol {
                    Image(systemName: markSymbol)
                        .font(.system(size: side * 0.42, weight: .bold, design: .rounded))
                        .foregroundStyle(markColor)
                }
            }
            .frame(width: side, height: side - depth)
            .frame(width: proxy.size.width, height: proxy.size.height)
        }
        .accessibilityHidden(true)
    }

    @ViewBuilder
    private func shapeFill(_ style: Color) -> some View {
        switch kind {
        case .x: XPieceShape().fill(style)
        case .o: RingShape().fill(style, style: FillStyle(eoFill: true))
        case .disc: Circle().fill(style)
        }
    }
}

/// The piece for a Tic Tac Toe mark: X in seat 0's colour, O in seat 1's.
struct MarkPiece: View {
    let mark: Mark

    var body: some View {
        if mark == .x {
            PieceView(kind: .x, color: Tokens.seatColor(0))
        } else if mark == .o {
            PieceView(kind: .o, color: Tokens.seatColor(1))
        }
    }
}

/// A small seat token for plaques and lists: a disc in the seat colour with a
/// shape on it, or the game's own piece where it has one.
struct SeatToken: View {
    let seat: Int
    let label: String

    var body: some View {
        switch label {
        case "X": PieceView(kind: .x, color: Tokens.seatColor(seat))
        case "O": PieceView(kind: .o, color: Tokens.seatColor(seat))
        case "Red", "Yellow", "Black": SidePiece(seat: seat, label: label)
        default:
            PieceView(kind: .disc, color: Tokens.seatColor(seat), markSymbol: Self.symbols[seat % Self.symbols.count],
                      markColor: Tokens.Palette.surface)
        }
    }

    private static let symbols = ["circle.fill", "triangle.fill", "square.fill", "diamond.fill"]
}

// MARK: - Drop in

/// Drops a piece in from above with a small overshoot when it appears.
/// With Reduce Motion it fades in instead.
struct DropIn: ViewModifier {
    var height: CGFloat
    @State private var landed = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content
            .offset(y: landed || reduceMotion ? 0 : -height)
            .scaleEffect(landed || reduceMotion ? 1 : 1.18)
            .opacity(landed ? 1 : 0)
            .onAppear {
                withAnimation(reduceMotion ? .gvReducedFade : .gvPiece) { landed = true }
            }
    }
}

extension View {
    func dropIn(height: CGFloat) -> some View { modifier(DropIn(height: height)) }
}

// MARK: - Coloured sides (Four in a Row, Checkers)

/// A disc for games whose sides are named by colour (Red, Yellow, Black), with
/// an engraved shape so colour is never the only signal.
struct SidePiece: View {
    let seat: Int
    let label: String
    var king = false

    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let color = Self.color(label: label, seat: seat, scheme: scheme)
        PieceView(kind: .disc, color: color, markSymbol: Self.symbol(label: label, king: king),
                  markColor: Self.markColor(label: label, king: king, scheme: scheme))
    }

    /// The face colour for a side. Red and Yellow are seat inks; Black is ink
    /// that stays dark in both themes (lifted a little in dark mode).
    static func color(label: String, seat: Int, scheme: ColorScheme) -> Color {
        switch label {
        case "Red": Tokens.seatColor(1)
        case "Yellow": Tokens.seatColor(2)
        case "Black": scheme == .dark ? Tokens.Palette.border : Tokens.Palette.onBrand
        default: Tokens.seatColor(seat)
        }
    }

    /// Red: a ring; Yellow: a star; Black: a ring; kings: a crown.
    static func symbol(label: String, king: Bool) -> String {
        if king { return "crown.fill" }
        return label == "Yellow" ? "star.fill" : "circle.circle"
    }

    static func markColor(label: String, king: Bool, scheme: ColorScheme) -> Color {
        if king { return Tokens.Palette.brand }
        if label == "Black" { return Color.white.opacity(0.28) }
        return Color.black.opacity(scheme.lipDarken)
    }
}
