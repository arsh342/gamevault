import CoreGraphics

/// Dots & Boxes board maths for the UI: the core's line and box numbering and
/// the hit-testing that turns a tap or drag into a line. No rules live here.
///
/// Numbering (from the core): horizontal lines first, `r * cols + c` for dot
/// row `r` (0…rows) between dot columns `c` and `c + 1`; then vertical lines,
/// `H + r * (cols + 1) + c` with `H = (rows + 1) * cols`, for box row `r` on
/// dot column `c` (0…cols). Box `(r, c)` is `r * cols + c`.
struct DotsGrid: Equatable {
    let rows: Int
    let cols: Int

    enum Orientation: Equatable { case horizontal, vertical }

    /// A line and the two dots it joins (dot row, dot column).
    struct Line: Equatable {
        let index: Int
        let orientation: Orientation
        let from: (row: Int, col: Int)
        let to: (row: Int, col: Int)

        static func == (a: Line, b: Line) -> Bool { a.index == b.index }
    }

    var horizontalCount: Int { (rows + 1) * cols }
    var lineCount: Int { horizontalCount + rows * (cols + 1) }
    var boxCount: Int { rows * cols }

    func horizontal(row: Int, col: Int) -> Int? {
        guard (0...rows).contains(row), (0..<cols).contains(col) else { return nil }
        return row * cols + col
    }

    func vertical(row: Int, col: Int) -> Int? {
        guard (0..<rows).contains(row), (0...cols).contains(col) else { return nil }
        return horizontalCount + row * (cols + 1) + col
    }

    func line(_ index: Int) -> Line {
        if index < horizontalCount {
            let r = index / cols, c = index % cols
            return Line(index: index, orientation: .horizontal, from: (r, c), to: (r, c + 1))
        }
        let v = index - horizontalCount
        let r = v / (cols + 1), c = v % (cols + 1)
        return Line(index: index, orientation: .vertical, from: (r, c), to: (r + 1, c))
    }

    /// Top, bottom, left and right sides of a box.
    func sides(ofBox box: Int) -> [Int] {
        let r = box / cols, c = box % cols
        let left = horizontalCount + r * (cols + 1) + c
        return [r * cols + c, (r + 1) * cols + c, left, left + 1]
    }

    // MARK: Hit testing

    /// The line nearest a point, given in units of the dot spacing with dot
    /// (0, 0) at the origin. Each box splits into four triangles, one per
    /// side, so every line gets a generous diamond-shaped target over its
    /// middle. Points right on a dot, or well outside the grid, hit nothing.
    func line(atUnit x: CGFloat, _ y: CGFloat) -> Int? {
        let margin: CGFloat = 0.45
        guard x >= -margin, y >= -margin, x <= CGFloat(cols) + margin, y <= CGFloat(rows) + margin else { return nil }
        let dh = abs(y - y.rounded()) // distance to the nearest dot row
        let dv = abs(x - x.rounded()) // distance to the nearest dot column
        if dh < 0.14 && dv < 0.14 { return nil } // on a dot: ambiguous
        let h = horizontal(row: Int(y.rounded()), col: Self.cell(x, count: cols))
        let v = vertical(row: Self.cell(y, count: rows), col: Int(x.rounded()))
        switch (h, v) {
        case let (h?, v?): return dh <= dv ? h : v
        case let (h?, nil): return h
        case let (nil, v?): return v
        default: return nil
        }
    }

    /// The line under a point on a board whose first dot is at `origin` and
    /// whose dots are `spacing` apart.
    func line(at point: CGPoint, origin: CGPoint, spacing: CGFloat) -> Int? {
        guard spacing > 0 else { return nil }
        return line(atUnit: (point.x - origin.x) / spacing, (point.y - origin.y) / spacing)
    }

    /// The line a drag traces: its direction picks horizontal or vertical and
    /// its midpoint picks which one. Short drags count as a tap where they end.
    func line(dragFrom start: CGPoint, to end: CGPoint, origin: CGPoint, spacing: CGFloat) -> Int? {
        guard spacing > 0 else { return nil }
        let dx = end.x - start.x, dy = end.y - start.y
        if (dx * dx + dy * dy).squareRoot() < spacing * 0.3 {
            return line(at: end, origin: origin, spacing: spacing)
        }
        let mx = ((start.x + end.x) / 2 - origin.x) / spacing
        let my = ((start.y + end.y) / 2 - origin.y) / spacing
        if abs(dx) >= abs(dy) {
            guard abs(my - my.rounded()) < 0.5 else { return nil }
            return horizontal(row: Int(my.rounded()), col: Self.cell(mx, count: cols))
        }
        guard abs(mx - mx.rounded()) < 0.5 else { return nil }
        return vertical(row: Self.cell(my, count: rows), col: Int(mx.rounded()))
    }

    /// The box column (or row) a coordinate falls in, clamped to the grid.
    private static func cell(_ value: CGFloat, count: Int) -> Int {
        min(count - 1, max(0, Int(value.rounded(.down))))
    }
}
