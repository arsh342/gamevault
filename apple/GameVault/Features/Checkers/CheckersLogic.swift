import Foundation

/// Checkers board maths for the UI: the core's square numbering and board
/// orientation. Square `s` (0–31) is a dark square on row `s / 4` (row 0 at
/// the top, Black's side) and column `2 * (s % 4) + 1` on even rows or
/// `2 * (s % 4)` on odd rows. No rules live here.
enum CheckersGrid {
    static let size = 8
    static let squareCount = 32

    static func row(of square: Int) -> Int { square / 4 }

    static func column(of square: Int) -> Int {
        let r = row(of: square)
        return 2 * (square % 4) + (r % 2 == 0 ? 1 : 0)
    }

    /// The square number at a board row and column, or nil for a light square.
    static func square(row: Int, column: Int) -> Int? {
        guard (0..<size).contains(row), (0..<size).contains(column) else { return nil }
        guard (row + column) % 2 == 1 else { return nil }
        return row * 4 + column / 2
    }

    /// The square drawn at a display row and column, or nil for a light square.
    static func square(row: Int, column: Int, flipped: Bool) -> Int? {
        let d = displayed(row: row, column: column, flipped: flipped)
        return square(row: d.row, column: d.column)
    }

    /// Where a board cell is drawn. Flipped boards (the person plays Black)
    /// turn 180° so their own pieces sit at the bottom.
    static func displayed(row: Int, column: Int, flipped: Bool) -> (row: Int, column: Int) {
        flipped ? (size - 1 - row, size - 1 - column) : (row, column)
    }

    /// The square's name, files a–h left to right and ranks 1–8 from Red's
    /// side (the bottom when not flipped), e.g. "c3".
    static func name(of square: Int) -> String {
        let files = Array("abcdefgh")
        return "\(files[column(of: square)])\(size - row(of: square))"
    }
}

/// A checkers move being built tap by tap. The core lists every legal move as
/// a whole path (multi-jumps included); a selection is a prefix of those paths.
/// Tapping a square either extends the prefix, finishes a move (when only one
/// move is left), switches to another piece, or is rejected.
struct CheckersSelection: Equatable {
    /// The start square, then the landing squares chosen so far. Empty when
    /// nothing is selected.
    private(set) var prefix: [UInt8] = []

    enum TapResult: Equatable {
        /// A piece was picked up (or another piece was picked instead).
        case selected
        /// A jump was added to the path; more landings are needed.
        case extended
        /// The move is complete: play this code.
        case play(UInt32)
        /// The selected piece was tapped again and put down.
        case deselected
        /// Nothing can happen there.
        case rejected
    }

    var isEmpty: Bool { prefix.isEmpty }
    var selectedSquare: UInt8? { prefix.first }
    /// Where the moving piece currently stands along its path.
    var currentSquare: UInt8? { prefix.last }

    mutating func clear() { prefix = [] }

    /// The squares holding a piece that can move.
    static func movableSquares(_ moves: [CheckersMoveView]) -> Set<UInt8> {
        Set(moves.compactMap { $0.path.first })
    }

    /// The moves that start with the current prefix.
    func candidates(_ moves: [CheckersMoveView]) -> [CheckersMoveView] {
        moves.filter { $0.path.starts(with: prefix) }
    }

    /// The squares the selected piece may land on next.
    func destinations(_ moves: [CheckersMoveView]) -> [UInt8] {
        guard !prefix.isEmpty else { return [] }
        var seen = Set<UInt8>()
        return candidates(moves).compactMap { move in
            let path = Array(move.path)
            guard path.count > prefix.count else { return nil }
            let next = path[prefix.count]
            return seen.insert(next).inserted ? next : nil
        }
    }

    /// The pieces already jumped by the chosen part of the path.
    func capturedSoFar(_ moves: [CheckersMoveView]) -> [UInt8] {
        guard prefix.count > 1, let move = candidates(moves).first else { return [] }
        return Array(Array(move.captured).prefix(prefix.count - 1))
    }

    /// Keeps the selection only if it still matches a legal move.
    mutating func revalidate(_ moves: [CheckersMoveView]) {
        if !prefix.isEmpty && candidates(moves).isEmpty { prefix = [] }
    }

    /// Applies a tap on `square` given the legal moves.
    mutating func tap(_ square: UInt8, moves: [CheckersMoveView]) -> TapResult {
        let movable = Self.movableSquares(moves)
        if prefix.isEmpty {
            guard movable.contains(square) else { return .rejected }
            prefix = [square]
            return .selected
        }
        let extended = prefix + [square]
        let matching = moves.filter { $0.path.starts(with: extended) }
        if !matching.isEmpty {
            if matching.count == 1, let move = matching.first {
                prefix = []
                return .play(move.code)
            }
            prefix = extended
            return .extended
        }
        if prefix.count == 1 && square == prefix[0] {
            prefix = []
            return .deselected
        }
        if movable.contains(square) {
            // Pick another piece (a half-built jump hasn't been played yet).
            prefix = [square]
            return .selected
        }
        return .rejected
    }
}

private extension Data {
    func starts(with prefix: [UInt8]) -> Bool {
        count >= prefix.count && zip(self, prefix).allSatisfy { $0 == $1 }
    }
}
