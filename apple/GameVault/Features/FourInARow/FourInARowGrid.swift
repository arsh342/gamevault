import CoreGraphics

/// Four in a Row board maths for the UI: the core's cell numbering (row 0 at
/// the bottom) and pointer-to-column mapping. No rules live here.
enum FourInARowGrid {
    static let columns = 7
    static let rows = 6

    /// Cell index as the core numbers it: `row * 7 + column`, row 0 at the bottom.
    static func index(row: Int, column: Int) -> Int { row * columns + column }
    static func row(of index: Int) -> Int { index / columns }
    static func column(of index: Int) -> Int { index % columns }

    /// The seats of the discs in a column, bottom first.
    static func discs(in column: Int, cells: [Int8]) -> [Int] {
        (0..<rows).compactMap { row in
            let i = index(row: row, column: column)
            guard cells.indices.contains(i), cells[i] >= 0 else { return nil }
            return Int(cells[i])
        }
    }

    /// The column under `x` on a board `width` wide whose columns start after
    /// `inset` on each side. Taps on the inset belong to the nearest column;
    /// nil only outside the board.
    static func column(atX x: CGFloat, width: CGFloat, inset: CGFloat = 0) -> Int? {
        guard width > inset * 2, x >= 0, x <= width else { return nil }
        let pitch = (width - inset * 2) / CGFloat(columns)
        let raw = Int(((x - inset) / pitch).rounded(.down))
        return min(columns - 1, max(0, raw))
    }

    /// Winning cells in the order they pop: left to right, then bottom to top.
    static func popOrder(_ cells: [UInt8]) -> [Int] {
        Array(Set(cells.map(Int.init))).sorted {
            (column(of: $0), row(of: $0)) < (column(of: $1), row(of: $1))
        }
    }
}
