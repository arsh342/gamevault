import SwiftUI

/// A game's "box lid": paper-cut shapes from the game's own pieces, drawn in
/// code on its print ink (DESIGN_LANGUAGE.md §6). Scales from thumbnails to
/// full headers and adapts to light and dark mode. Fills whatever frame it gets;
/// the art stays square and centred.
struct GameCover: View {
    let id: String
    /// Not playable yet: desaturated by 60%.
    var dimmed = false

    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Canvas { context, size in
            var painter = CoverPainter(context: context, size: size, id: id, scheme: scheme)
            painter.drawBackground()
            painter.drawArt()
        }
        .saturation(dimmed ? 0.4 : 1)
        .accessibilityHidden(true)
    }
}

// MARK: - Painter

/// Draws paper-cut pieces in a 100×100 art space centred in the canvas.
private struct CoverPainter {
    var context: GraphicsContext
    let size: CGSize
    let id: String
    let scheme: ColorScheme

    // Tones: the game's ink, a deeper ink, one paper tone, and onAccent.
    let accent: Color
    let deep: Color
    let deeper: Color
    let paper: Color
    let on: Color
    let darken: Double

    init(context: GraphicsContext, size: CGSize, id: String, scheme: ColorScheme) {
        self.context = context
        self.size = size
        self.id = id
        self.scheme = scheme
        let env = context.environment
        accent = Tokens.accent(for: id)
        deep = accent.mixedWithBlack(0.26, in: env)
        deeper = accent.mixedWithBlack(0.55, in: env)
        // Paper is cream in both modes: the light surface, or the dark-mode text colour.
        paper = scheme == .dark ? Tokens.Palette.textPrimary : Tokens.Palette.surface
        on = Tokens.onAccent(for: id)
        darken = scheme.lipDarken
    }

    /// Side of the square art space in points.
    var side: CGFloat { min(size.width, size.height) * 0.9 }
    var unit: CGFloat { side / 100 }

    mutating func drawBackground() {
        let rect = CGRect(origin: .zero, size: size)
        context.fill(Path(rect), with: .color(accent))
        // A large, slightly lighter paper-cut disc behind the art adds depth.
        let r = max(size.width, size.height) * 0.62
        let c = CGPoint(x: size.width * 0.78, y: size.height * 0.12)
        context.fill(Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: r * 2, height: r * 2)),
                     with: .color(Color.white.opacity(scheme == .dark ? 0.10 : 0.12)))
    }

    mutating func drawArt() {
        // Map the 100×100 art space into a centred square.
        let origin = CGPoint(x: (size.width - side) / 2, y: (size.height - side) / 2)
        context.translateBy(x: origin.x, y: origin.y)
        context.scaleBy(x: unit, y: unit)
        switch id {
        case "tictactoe": ticTacToe()
        case "fourinarow": fourInARow()
        case "ludo": ludo()
        case "checkers": checkers()
        case "memory": memory()
        case "chess": chess()
        case "dotsboxes": dotsAndBoxes()
        case "sudoku": sudoku()
        case "stackfall": stackfall()
        case "wordhunch": wordHunch()
        case "minesweeper": minesweeper()
        case "wordsearch": wordSearch()
        default: fallback()
        }
    }

    // MARK: Primitives

    /// A paper-cut piece: soft contact shadow, lip `depth` below, face, and a
    /// thin highlight along the top edge.
    func piece(_ path: Path, _ color: Color, depth: CGFloat = 3.2, eo: Bool = false, highlight: Bool = true) {
        let style = FillStyle(eoFill: eo)
        let lip = path.offsetBy(dx: 0, dy: depth)
        context.drawLayer { layer in
            let shadowColor = scheme == .dark ? Color.black.opacity(0.45) : Tokens.Elevation.card.color.opacity(0.35)
            layer.addFilter(.shadow(color: shadowColor, radius: 1.6, x: 0, y: 1.2))
            layer.fill(lip, with: .color(color.mixedWithBlack(darken, in: context.environment)), style: style)
        }
        context.fill(path, with: .color(color), style: style)
        if highlight {
            context.drawLayer { layer in
                layer.clip(to: path, style: style)
                layer.fill(path, with: .color(.white.opacity(Tokens.Tactile.highlightOpacity + 0.1)), style: style)
                layer.fill(path.offsetBy(dx: 0, dy: 0.9), with: .color(color), style: style)
            }
        }
    }

    /// A flat shape with no lip (recesses, printed marks).
    func flat(_ path: Path, _ color: Color, eo: Bool = false) {
        context.fill(path, with: .color(color), style: FillStyle(eoFill: eo))
    }

    func rect(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, r: CGFloat) -> Path {
        Path(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerRadius: r, style: .continuous)
    }

    func circle(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat) -> Path {
        Path(ellipseIn: CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2))
    }

    func ring(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, thickness: CGFloat) -> Path {
        var p = circle(cx, cy, r)
        p.addPath(circle(cx, cy, r - thickness))
        return p
    }

    func cross(_ cx: CGFloat, _ cy: CGFloat, _ s: CGFloat, thickness: CGFloat) -> Path {
        XPieceShape(thickness: thickness / s).path(in: CGRect(x: cx - s / 2, y: cy - s / 2, width: s, height: s))
    }

    /// Rotates a path by `degrees` around a point.
    func rotate(_ path: Path, _ degrees: CGFloat, _ cx: CGFloat, _ cy: CGFloat) -> Path {
        let t = CGAffineTransform(translationX: cx, y: cy)
            .rotated(by: degrees * .pi / 180)
            .translatedBy(x: -cx, y: -cy)
        return path.applying(t)
    }

    /// A pawn: round head over a bell-shaped body.
    func pawn(_ cx: CGFloat, _ base: CGFloat, height h: CGFloat) -> Path {
        let w = h * 0.78
        var p = Path()
        let headR = h * 0.2
        let neckY = base - h * 0.56
        p.move(to: CGPoint(x: cx - w / 2, y: base - h * 0.06))
        p.addQuadCurve(to: CGPoint(x: cx - w / 2 + h * 0.06, y: base), control: CGPoint(x: cx - w / 2, y: base))
        p.addLine(to: CGPoint(x: cx + w / 2 - h * 0.06, y: base))
        p.addQuadCurve(to: CGPoint(x: cx + w / 2, y: base - h * 0.06), control: CGPoint(x: cx + w / 2, y: base))
        p.addQuadCurve(to: CGPoint(x: cx + h * 0.13, y: neckY), control: CGPoint(x: cx + h * 0.16, y: base - h * 0.22))
        p.addLine(to: CGPoint(x: cx - h * 0.13, y: neckY))
        p.addQuadCurve(to: CGPoint(x: cx - w / 2, y: base - h * 0.06), control: CGPoint(x: cx - h * 0.16, y: base - h * 0.22))
        p.closeSubpath()
        // Collar
        p.addPath(rect(cx - h * 0.21, neckY - h * 0.05, h * 0.42, h * 0.1, r: h * 0.05))
        p.addPath(circle(cx, neckY - h * 0.05 - headR * 0.9, headR))
        return p
    }

    // MARK: Covers

    /// A 3×3 grid with three pieces, X and O, one X tilted.
    func ticTacToe() {
        let tilt: CGFloat = -5
        let board = rect(15, 15, 70, 70, r: 11)
        piece(rotate(board, tilt, 50, 50), paper, depth: 3.6)
        var lines = Path()
        for i in 1...2 {
            let p = 15 + 70 * CGFloat(i) / 3
            lines.addPath(rect(p - 1.6, 21, 3.2, 58, r: 1.6))
            lines.addPath(rect(21, p - 1.6, 58, 3.2, r: 1.6))
        }
        flat(rotate(lines, tilt, 50, 50), accent.opacity(0.32))
        let cell = 70.0 / 3
        func center(_ col: CGFloat, _ row: CGFloat) -> (CGFloat, CGFloat) {
            (15 + cell * (col + 0.5), 15 + cell * (row + 0.5))
        }
        let (ax, ay) = center(0, 0)
        piece(rotate(cross(ax, ay - 1, 15, thickness: 5), tilt, 50, 50), on, depth: 2.6)
        let (bx, by) = center(1, 1)
        piece(rotate(ring(bx, by - 1, 8, thickness: 4.6), tilt, 50, 50), accent, depth: 2.6, eo: true)
        let (cx, cy) = center(2, 2)
        // The tilted X, lifted a little as if just placed.
        piece(rotate(cross(cx + 1, cy - 4, 16, thickness: 5.2), tilt + 18, 50, 50), on, depth: 3.4)
    }

    /// Four discs dropping diagonally into a slotted frame.
    func fourInARow() {
        let cols: [CGFloat] = [25, 41.67, 58.33, 75]
        let rows: [CGFloat] = [48, 64, 80]
        let discR: CGFloat = 6.6
        // Discs already in the frame sit behind it, seen through the holes.
        for (c, r) in [(1, 2), (2, 2), (2, 1), (3, 2)] {
            flat(circle(cols[c], rows[r], discR + 0.6), deep)
        }
        for (c, r) in [(0, 2), (1, 1), (2, 0)] {
            flat(circle(cols[c], rows[r], discR + 0.6), on)
        }
        var frame = rect(14, 38, 72, 52, r: 9)
        for c in cols { for r in rows { frame.addPath(circle(c, r, discR)) } }
        piece(frame, paper, depth: 3.6, eo: true)
        // The fourth disc dropping into the last column, tilted as it falls.
        piece(circle(cols[3], 23, discR + 0.8), on, depth: 3)
        // A faint trail above the falling disc.
        flat(circle(cols[3], 9, 3.2), on.opacity(0.35))
    }

    /// Four pawns around a centre cross of four triangles.
    func ludo() {
        let tilt: CGFloat = -5
        // The board: a paper square with a home corner per seat and the centre cross.
        piece(rotate(rect(12, 12, 76, 76, r: 10), tilt, 50, 50), paper, depth: 3.6)
        let seats = (0..<4).map { Tokens.seatColor($0) }
        let corners: [(CGFloat, CGFloat)] = [(17, 17), (61, 17), (61, 61), (17, 61)]
        for (i, (x, y)) in corners.enumerated() {
            flat(rotate(rect(x, y, 22, 22, r: 6), tilt, 50, 50), seats[i].opacity(0.22))
        }
        let c = CGPoint(x: 50, y: 50), h: CGFloat = 11
        let pts = [CGPoint(x: 50 - h, y: 50 - h), CGPoint(x: 50 + h, y: 50 - h),
                   CGPoint(x: 50 + h, y: 50 + h), CGPoint(x: 50 - h, y: 50 + h)]
        for i in 0..<4 {
            var tri = Path()
            tri.move(to: pts[i]); tri.addLine(to: pts[(i + 1) % 4]); tri.addLine(to: c); tri.closeSubpath()
            flat(rotate(tri, tilt, 50, 50), seats[i])
        }
        // A round-headed pawn on each home corner; one leans as if just moved.
        let homes: [(CGFloat, CGFloat, CGFloat)] = [(28, 37, 0), (72, 37, 0), (72, 81, 0), (28, 81, 12)]
        for (i, (x, base, lean)) in homes.enumerated() {
            let p = rotate(ludoPawn(x, base, height: 24), tilt + lean, 50, 50)
            piece(p, seats[i], depth: 2.4)
            // A soft shine on the round head.
            let head = rotate(circle(x - 1.8, base - 24 + 5.2, 1.9), tilt + lean, 50, 50)
            flat(head, .white.opacity(0.55))
        }
    }

    /// A ludo pawn: a ball on a cone-shaped base.
    func ludoPawn(_ cx: CGFloat, _ base: CGFloat, height h: CGFloat) -> Path {
        let w = h * 0.72
        let headR = h * 0.24
        var p = Path()
        p.move(to: CGPoint(x: cx - w / 2, y: base - h * 0.08))
        p.addQuadCurve(to: CGPoint(x: cx, y: base), control: CGPoint(x: cx - w / 2, y: base))
        p.addQuadCurve(to: CGPoint(x: cx + w / 2, y: base - h * 0.08), control: CGPoint(x: cx + w / 2, y: base))
        p.addLine(to: CGPoint(x: cx + h * 0.1, y: base - h * 0.66))
        p.addLine(to: CGPoint(x: cx - h * 0.1, y: base - h * 0.66))
        p.closeSubpath()
        p.addPath(circle(cx, base - h + headR, headR))
        return p
    }

    /// Three checkers in a stack, the top one crowned, on two squares.
    func checkers() {
        // Two squares as one strip.
        let strip = rect(14, 56, 72, 30, r: 7)
        piece(rotate(strip, -4, 50, 70), paper, depth: 3.4)
        var dark = Path()
        dark.addRoundedRect(in: CGRect(x: 50, y: 56, width: 36, height: 30),
                            cornerRadii: RectangleCornerRadii(topLeading: 0, bottomLeading: 0, bottomTrailing: 7, topTrailing: 7),
                            style: .continuous)
        flat(rotate(dark, -4, 50, 70), deep)
        // A stack of three checkers seen from slightly above.
        let cx: CGFloat = 52, rx: CGFloat = 19, ry: CGFloat = 12.5, thick: CGFloat = 5
        for i in 0..<3 {
            let cy = 66 - CGFloat(i) * (thick + 1.4)
            let disc = Path(ellipseIn: CGRect(x: cx - rx, y: cy - ry, width: rx * 2, height: ry * 2))
            let color = i == 1 ? deeper : on
            piece(disc, color, depth: thick)
            // Groove on the face.
            flat(Path(ellipseIn: CGRect(x: cx - rx * 0.66, y: cy - ry * 0.66, width: rx * 1.32, height: ry * 1.32)),
                 color.mixedWithBlack(0.12, in: context.environment))
            flat(Path(ellipseIn: CGRect(x: cx - rx * 0.6, y: cy - ry * 0.6, width: rx * 1.2, height: ry * 1.2)), color)
        }
        // Crown on the top checker.
        let top = 66 - 2 * (thick + 1.4)
        var crown = Path()
        let w: CGFloat = 18, h: CGFloat = 11
        let left = cx - w / 2, base = top + 3.2
        crown.move(to: CGPoint(x: left, y: base))
        crown.addLine(to: CGPoint(x: left - 1, y: base - h))
        crown.addLine(to: CGPoint(x: left + w * 0.27, y: base - h * 0.45))
        crown.addLine(to: CGPoint(x: cx, y: base - h * 1.15))
        crown.addLine(to: CGPoint(x: left + w * 0.73, y: base - h * 0.45))
        crown.addLine(to: CGPoint(x: left + w + 1, y: base - h))
        crown.addLine(to: CGPoint(x: left + w, y: base))
        crown.closeSubpath()
        let rounded = crown.strokedPath(StrokeStyle(lineWidth: 2.2, lineCap: .round, lineJoin: .round))
        var full = crown
        full.addPath(rounded)
        piece(full, accent, depth: 1.8)
    }

    /// Two cards fanned: one face-down with a pattern back, one face-up with a symbol.
    func memory() {
        let w: CGFloat = 40, h: CGFloat = 54
        // Face-down card.
        let back = rotate(rect(16, 24, w, h, r: 7), -13, 36, 51)
        piece(back, on, depth: 3.2)
        var pattern = Path()
        for row in 0..<4 {
            for col in 0..<3 {
                let x = 16 + 8.5 + CGFloat(col) * 11.5
                let y = 24 + 10 + CGFloat(row) * 11.4
                var diamond = Path()
                diamond.move(to: CGPoint(x: x, y: y - 3.6))
                diamond.addLine(to: CGPoint(x: x + 3.6, y: y))
                diamond.addLine(to: CGPoint(x: x, y: y + 3.6))
                diamond.addLine(to: CGPoint(x: x - 3.6, y: y))
                diamond.closeSubpath()
                pattern.addPath(diamond)
            }
        }
        var inner = rect(19.5, 27.5, w - 7, h - 7, r: 4.5)
        inner.addPath(rect(21, 29, w - 10, h - 10, r: 3.5))
        flat(rotate(inner, -13, 36, 51), deep.opacity(0.55), eo: true)
        flat(rotate(pattern, -13, 36, 51), deep.opacity(0.55))
        // Face-up card with a star.
        let front = rotate(rect(46, 22, w, h, r: 7), 9, 66, 49)
        piece(front, paper, depth: 3.4)
        piece(rotate(star(66, 50, outer: 13, inner: 6.2), 9, 66, 49), accent, depth: 2)
    }

    func star(_ cx: CGFloat, _ cy: CGFloat, outer: CGFloat, inner: CGFloat) -> Path {
        var p = Path()
        for i in 0..<10 {
            let r = i.isMultiple(of: 2) ? outer : inner
            let a = -CGFloat.pi / 2 + CGFloat(i) * .pi / 5
            let pt = CGPoint(x: cx + cos(a) * r, y: cy + sin(a) * r)
            if i == 0 { p.move(to: pt) } else { p.addLine(to: pt) }
        }
        p.closeSubpath()
        // Soften the points.
        return p.strokedPath(StrokeStyle(lineWidth: 2.4, lineJoin: .round)).union(p)
    }

    /// A knight silhouette and a pawn on a strip of three squares.
    func chess() {
        let strip = rect(13, 68, 74, 22, r: 6)
        piece(strip, paper, depth: 3.4)
        flat(Path(CGRect(x: 13 + 74 / 3, y: 68, width: 74 / 3, height: 22)), deep)
        // Knight, standing on the first square and leaning in.
        piece(rotate(knight(x: 14, y: 22, w: 34, h: 50), -4, 31, 72), deeper, depth: 3)
        // Pawn on the third square.
        piece(pawn(70, 74, height: 30), on, depth: 2.8)
    }

    func knight(x: CGFloat, y: CGFloat, w: CGFloat, h: CGFloat) -> Path {
        func p(_ u: CGFloat, _ v: CGFloat) -> CGPoint { CGPoint(x: x + u * w, y: y + v * h) }
        var k = Path()
        k.move(to: p(0.06, 1.0))
        k.addLine(to: p(0.96, 1.0))
        k.addQuadCurve(to: p(0.9, 0.86), control: p(0.98, 0.88))
        k.addQuadCurve(to: p(0.86, 0.52), control: p(0.94, 0.68))
        k.addQuadCurve(to: p(0.62, 0.06), control: p(0.86, 0.2))
        k.addLine(to: p(0.56, 0.0))
        k.addLine(to: p(0.46, 0.1))
        k.addQuadCurve(to: p(0.06, 0.42), control: p(0.18, 0.18))
        k.addQuadCurve(to: p(0.12, 0.54), control: p(0.0, 0.52))
        k.addQuadCurve(to: p(0.42, 0.46), control: p(0.3, 0.5))
        k.addQuadCurve(to: p(0.2, 0.78), control: p(0.3, 0.62))
        k.addQuadCurve(to: p(0.12, 0.86), control: p(0.12, 0.8))
        k.addQuadCurve(to: p(0.06, 1.0), control: p(0.04, 0.9))
        k.closeSubpath()
        // Eye as a cut-out.
        k.addPath(Path(ellipseIn: CGRect(x: x + w * 0.4 - 2.2, y: y + h * 0.24 - 1.8, width: 4.4, height: 3.6)))
        return k
    }

    /// A dot grid with three lines and one filled box.
    func dotsAndBoxes() {
        let grid: [CGFloat] = [20, 40, 60, 80]
        // The claimed box: a recessed fill between four dots.
        flat(rect(grid[1], grid[1], 20, 20, r: 3), deep)
        let t: CGFloat = 4.4
        func hLine(_ c: Int, _ r: Int) -> Path { rect(grid[c], grid[r] - t / 2, 20, t, r: t / 2) }
        func vLine(_ c: Int, _ r: Int) -> Path { rect(grid[c] - t / 2, grid[r], t, 20, r: t / 2) }
        // The box's four sides.
        for line in [hLine(1, 1), hLine(1, 2), vLine(1, 1), vLine(2, 1)] { piece(line, paper, depth: 2.2) }
        // Three more lines in play.
        piece(hLine(0, 0), on, depth: 2.2)
        piece(vLine(3, 2), on, depth: 2.2)
        // The last line being placed, lifted and tilted.
        piece(rotate(hLine(2, 3).offsetBy(dx: 0, dy: -5), -10, 70, 75), on, depth: 3.2)
        for x in grid { for y in grid { piece(circle(x, y, 3.8), paper, depth: 2) } }
    }

    /// A 3×3 box where three cells hold chunky numerals built from rounded bars.
    func sudoku() {
        flat(rect(15, 15, 70, 70, r: 10), deep)
        let tile: CGFloat = 20, gap: CGFloat = 3.5
        let start: CGFloat = 50 - (tile * 3 + gap * 2) / 2
        func origin(_ c: Int, _ r: Int) -> CGPoint {
            CGPoint(x: start + CGFloat(c) * (tile + gap), y: start + CGFloat(r) * (tile + gap) - 1.5)
        }
        let lifted = (2, 0)
        for r in 0..<3 {
            for c in 0..<3 where (c, r) != lifted {
                let o = origin(c, r)
                piece(rect(o.x, o.y, tile, tile, r: 4.5), paper, depth: 2.4)
            }
        }
        /// A bar from (x1,y1) to (x2,y2) in tile units (0…1), with round ends.
        func bar(_ o: CGPoint, _ x1: CGFloat, _ y1: CGFloat, _ x2: CGFloat, _ y2: CGFloat) -> Path {
            var line = Path()
            line.move(to: CGPoint(x: o.x + x1 * tile, y: o.y + y1 * tile))
            line.addLine(to: CGPoint(x: o.x + x2 * tile, y: o.y + y2 * tile))
            return line.strokedPath(StrokeStyle(lineWidth: tile * 0.15, lineCap: .round, lineJoin: .round))
        }
        func numeral(_ n: Int, at o: CGPoint) -> Path {
            var p = Path()
            switch n {
            case 1:
                p.addPath(bar(o, 0.54, 0.24, 0.54, 0.76))
                p.addPath(bar(o, 0.54, 0.24, 0.38, 0.36))
            case 4:
                p.addPath(bar(o, 0.36, 0.24, 0.32, 0.56))
                p.addPath(bar(o, 0.32, 0.56, 0.7, 0.56))
                p.addPath(bar(o, 0.6, 0.3, 0.6, 0.76))
            default: // 7
                p.addPath(bar(o, 0.32, 0.26, 0.68, 0.26))
                p.addPath(bar(o, 0.68, 0.26, 0.44, 0.76))
            }
            return p
        }
        flat(numeral(1, at: origin(0, 0)), accent)
        flat(numeral(4, at: origin(1, 1)), accent)
        flat(numeral(7, at: origin(0, 2)), accent)
        // A tile being placed: lifted and tilted, with its numeral.
        let o = origin(lifted.0, lifted.1)
        let lift = CGPoint(x: o.x, y: o.y - 6)
        let centre = (x: o.x + tile / 2, y: o.y + tile / 2 - 6)
        piece(rotate(rect(lift.x, lift.y, tile, tile, r: 4.5), 12, centre.x, centre.y), on, depth: 3.4)
        flat(rotate(numeral(7, at: lift), 12, centre.x, centre.y), deep)
    }

    /// Three falling block shapes, one landing.
    func stackfall() {
        let u: CGFloat = 11.5, gap: CGFloat = 1.3
        func shape(_ cells: [(Int, Int)], at x: CGFloat, _ y: CGFloat, color: Color, tilt: CGFloat = 0, depth: CGFloat = 2.6) {
            let maxC = CGFloat(cells.map(\.0).max() ?? 0) + 1, maxR = CGFloat(cells.map(\.1).max() ?? 0) + 1
            let cx = x + maxC * u / 2, cy = y + maxR * u / 2
            var p = Path()
            for (c, r) in cells {
                p.addPath(rect(x + CGFloat(c) * u + gap / 2, y + CGFloat(r) * u + gap / 2, u - gap, u - gap, r: 2.6))
            }
            piece(rotate(p, tilt, cx, cy), color, depth: depth)
        }
        // The settled floor with a gap.
        let floorY: CGFloat = 80
        shape([(0, 0), (1, 0), (2, 0), (5, 0), (6, 0)], at: 10.5, floorY, color: deep)
        shape([(0, 0), (1, 0)], at: 10.5, floorY - u, color: deep)
        // Landing piece: an L dropping into the gap.
        shape([(0, 0), (0, 1), (1, 1), (2, 1)], at: 10.5 + u * 3, floorY - u * 1.2, color: paper, depth: 3)
        // Falling pieces above, tilted.
        shape([(0, 0), (1, 0), (2, 0), (1, 1)], at: 16, 16, color: on, tilt: -14, depth: 3)
        shape([(1, 0), (2, 0), (0, 1), (1, 1)], at: 56, 32, color: deeper, tilt: 12, depth: 3)
    }

    /// A row of five tiles in three states (hit, near, miss), without letters.
    func wordHunch() {
        let tile: CGFloat = 15, gap: CGFloat = 2.6
        let x0 = 50 - (tile * 5 + gap * 4) / 2
        let rows: [CGFloat] = [24, 43, 62]
        // Empty rows: flat recessed outlines.
        for (i, y) in rows.enumerated() where i != 1 {
            for c in 0..<5 {
                let x = x0 + CGFloat(c) * (tile + gap)
                var outline = rect(x, y, tile, tile, r: 3.6)
                outline.addPath(rect(x + 1.8, y + 1.8, tile - 3.6, tile - 3.6, r: 2.2))
                flat(outline, deep.opacity(0.55), eo: true)
            }
        }
        // The guessed row: hit, miss, near, hit, miss.
        let states: [Color] = [on, deep, paper, on, deep]
        for c in 0..<5 {
            let x = x0 + CGFloat(c) * (tile + gap)
            let y = rows[1]
            if c == 2 {
                // The near tile hops up with a tilt.
                piece(rotate(rect(x, y - 6, tile, tile, r: 3.6), 10, x + tile / 2, y - 6 + tile / 2), states[c], depth: 3.2)
            } else if states[c] == deep {
                flat(rect(x, y + 2, tile, tile, r: 3.6), deeper.opacity(0.6))
            } else {
                piece(rect(x, y, tile, tile, r: 3.6), states[c], depth: 2.6)
            }
        }
        // A small "near" marker dot on the near tile and a bar on hits.
        let nx = x0 + 2 * (tile + gap) + tile / 2
        flat(rotate(circle(nx, rows[1] - 6 + tile / 2, 2.6), 10, nx, rows[1] - 6 + tile / 2), accent)
    }

    /// A tile grid with a flag and one opened region shown as dots.
    func minesweeper() {
        let tile: CGFloat = 16, gap: CGFloat = 2.4
        let start = 50 - (tile * 4 + gap * 3) / 2
        let opened: Set<Int> = [8, 12, 13, 9, 14]
        let counts: [Int: Int] = [8: 1, 9: 2, 13: 1, 14: 3]
        let flagged = 6
        for i in 0..<16 {
            let c = i % 4, r = i / 4
            let x = start + CGFloat(c) * (tile + gap), y = start + CGFloat(r) * (tile + gap) - 2
            if opened.contains(i) {
                flat(rect(x, y + 2, tile, tile, r: 3.4), deep)
                if let n = counts[i] {
                    let dots: [(CGFloat, CGFloat)] = n == 1 ? [(0.5, 0.5)]
                        : n == 2 ? [(0.32, 0.32), (0.68, 0.68)]
                        : [(0.28, 0.72), (0.5, 0.32), (0.72, 0.72)]
                    for (u, v) in dots { flat(circle(x + u * tile, y + 2 + v * tile, 2.1), on) }
                }
            } else if i != flagged {
                piece(rect(x, y, tile, tile, r: 3.4), paper, depth: 2.6)
            }
        }
        // The flagged tile, lifted, with a flag on it.
        let fc = flagged % 4, fr = flagged / 4
        let fx = start + CGFloat(fc) * (tile + gap), fy = start + CGFloat(fr) * (tile + gap) - 6
        let tileP = rotate(rect(fx, fy, tile, tile, r: 3.4), -8, fx + tile / 2, fy + tile / 2)
        piece(tileP, paper, depth: 3.4)
        var flag = Path()
        flag.move(to: CGPoint(x: fx + 6.6, y: fy + 2.6))
        flag.addLine(to: CGPoint(x: fx + 13.6, y: fy + 5.8))
        flag.addLine(to: CGPoint(x: fx + 6.6, y: fy + 9))
        flag.closeSubpath()
        flag.addPath(rect(fx + 5.2, fy + 2.4, 1.8, 10.4, r: 0.9))
        flag.addPath(rect(fx + 3.6, fy + 11.6, 7.6, 2, r: 1))
        piece(rotate(flag, -8, fx + tile / 2, fy + tile / 2), Tokens.Palette.danger, depth: 1)
    }

    /// A letter-block grid with a translucent highlighter stroke across a diagonal.
    func wordSearch() {
        let n = 5
        let tile: CGFloat = 11.6, gap: CGFloat = 3
        let start = 50 - (tile * CGFloat(n) + gap * CGFloat(n - 1)) / 2
        let span = tile * 5 + gap * 4
        piece(rotate(rect(start - 5, start - 5, span + 10, span + 10, r: 9), -4, 50, 50), paper, depth: 3.4)
        for r in 0..<n {
            for c in 0..<n {
                let x = start + CGFloat(c) * (tile + gap), y = start + CGFloat(r) * (tile + gap) - 1
                let block = rotate(rect(x, y, tile, tile, r: 2.6), -4, 50, 50)
                flat(block, paper.mixedWithBlack(0.07, in: context.environment))
                // An abstract glyph stroke instead of a letter.
                let mark = (r * 3 + c * 7) % 3
                let glyph: Path = mark == 0
                    ? rect(x + 3.4, y + tile / 2 - 1.1, tile - 6.8, 2.2, r: 1.1)
                    : mark == 1 ? rect(x + tile / 2 - 1.1, y + 3.2, 2.2, tile - 6.4, r: 1.1)
                    : circle(x + tile / 2, y + tile / 2, 2.1)
                let found = c == r && c <= 3
                flat(rotate(glyph, -4, 50, 50), found ? deeper : accent.opacity(0.6))
            }
        }
        // The highlighter: a translucent marigold pill over the found word.
        let a = start + tile / 2 - 1, b = start + (tile + gap) * 3 + tile / 2 - 1
        let mid = (a + b) / 2
        let len = (b - a) * 2.squareRoot() + tile + 7
        let h = tile + 5
        let pill = rect(mid - len / 2, mid - h / 2, len, h, r: h / 2)
        flat(rotate(rotate(pill, 45, mid, mid), -4, 50, 50), Tokens.Palette.brand.opacity(0.55))
    }

    /// Unknown ids: a simple stack of tiles.
    func fallback() {
        piece(rotate(rect(26, 30, 48, 48, r: 10), -8, 50, 54), paper)
        piece(rotate(rect(34, 22, 32, 32, r: 8), 10, 50, 38), on)
    }
}

// MARK: - Colour mixing

extension Color {
    /// This colour mixed with black by `amount` (0…1) in sRGB, resolved for the
    /// given environment (so light/dark variants are respected).
    func mixedWithBlack(_ amount: Double, in environment: EnvironmentValues) -> Color {
        let r = resolve(in: environment)
        let k = Float(max(0, min(1, 1 - amount)))
        return Color(Color.Resolved(colorSpace: .sRGB, red: r.red * k, green: r.green * k, blue: r.blue * k, opacity: r.opacity))
    }
}
