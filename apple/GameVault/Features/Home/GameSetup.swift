import Foundation

/// What the player chose in the setup sheet. Turns into the core's seats.
struct GameSetup: Hashable {
    var info: GameInfo
    var mode: PlayMode
    /// Seat the person plays against the AI (Tic Tac Toe: 0 = X, moves first).
    var humanSeat: Int = 0
    var difficulty: Difficulty = .medium
    /// One name per seat for local play.
    var localNames: [String]
    /// Dots & Boxes only: boxes per side, 3–6.
    var boardSize: Int = GameSetup.defaultBoardSize
    /// Puzzle games only: maps to the Rust PuzzleLevel contract.
    var puzzleDifficulty: PuzzleLevel = .medium
    /// Memory Match only: solo or two-player local play.
    var puzzleMode: PuzzleMode = .solo
    /// Minesweeper only: safe board generation and mark-cycle option.
    var noGuessMinesweeper: Bool = false
    var minesweeperQuestionMarks: Bool = true
    /// Word Search only: optional Rust theme id.
    var wordSearchTheme: String?

    static let defaultBoardSize = 4
    static let boardSizes = [3, 4, 5, 6]

    /// True when the game takes a board size (Dots & Boxes).
    var hasBoardSize: Bool { info.kind == .dotsBoxes }

    /// Extra options for the core session: the board size where the game has one.
    var boardOptions: BoardOptions {
        guard hasBoardSize else { return BoardOptions(rows: nil, cols: nil) }
        let size = UInt8(min(max(boardSize, 3), 6))
        return BoardOptions(rows: size, cols: size)
    }

    init(info: GameInfo, playerName: String) {
        self.info = info
        self.mode = info.modes.first ?? .local
        self.difficulty = info.difficulties.contains(.medium) ? .medium : (info.difficulties.first ?? .easy)
        self.puzzleDifficulty = .medium
        self.puzzleMode = .solo
        let seatCount = max(Int(info.minPlayers), info.seatLabels.count)
        var names = [playerName.isEmpty ? String(localized: "Player 1") : playerName]
        for i in 1..<seatCount {
            names.append(String(localized: "Player \(i + 1)"))
        }
        self.localNames = names
    }

    /// The seats to start the core session with.
    func seats(playerName: String) -> [SeatSetup] {
        let count = localNames.count
        switch mode {
        case .vsAi:
            let me = playerName.trimmingCharacters(in: .whitespaces)
            return (0..<count).map { seat in
                seat == humanSeat
                    ? SeatSetup(name: me.isEmpty ? String(localized: "You") : me, controller: .human)
                    : SeatSetup(name: String(localized: "AI"), controller: .ai(difficulty: difficulty))
            }
        default:
            return localNames.enumerated().map { index, name in
                let trimmed = name.trimmingCharacters(in: .whitespaces)
                let label = info.seatLabels.indices.contains(index) ? info.seatLabels[index] : "\(index + 1)"
                return SeatSetup(name: trimmed.isEmpty ? String(localized: "Player \(label)") : trimmed, controller: .human)
            }
        }
    }
}
