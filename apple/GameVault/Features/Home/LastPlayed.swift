import Foundation

/// The last game started: enough to rebuild its setup for "Play again".
struct LastPlayed: Codable, Equatable {
    var gameId: String
    /// "vsai" or "local" (see `PlayMode.storageKey`).
    var mode: String
    var humanSeat: Int
    /// "easy", "medium" or "hard".
    var difficulty: String
    var localNames: [String]
    /// Dots & Boxes board size (absent in data saved before it existed).
    var boardSize: Int?
    /// Puzzle settings are absent in data saved before puzzle sessions existed.
    var puzzleDifficulty: String?
    var puzzleMode: String?
    var wordSearchTheme: String?

    private static let key = "gv.lastPlayed"

    init(setup: GameSetup) {
        gameId = setup.info.id
        mode = setup.mode.storageKey
        humanSeat = setup.humanSeat
        difficulty = setup.difficulty.storageKey
        localNames = setup.localNames
        boardSize = setup.hasBoardSize ? setup.boardSize : nil
        puzzleDifficulty = Self.puzzleLevelKey(setup.puzzleDifficulty)
        puzzleMode = setup.puzzleMode == .twoPlayer ? "twoPlayer" : "solo"
        wordSearchTheme = setup.wordSearchTheme
    }

    private init(gameId: String, mode: String, humanSeat: Int, difficulty: String, localNames: [String],
                 boardSize: Int?, puzzleDifficulty: String?, puzzleMode: String?, wordSearchTheme: String?) {
        self.gameId = gameId
        self.mode = mode
        self.humanSeat = humanSeat
        self.difficulty = difficulty
        self.localNames = localNames
        self.boardSize = boardSize
        self.puzzleDifficulty = puzzleDifficulty
        self.puzzleMode = puzzleMode
        self.wordSearchTheme = wordSearchTheme
    }

    init(from decoder: Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        gameId = try values.decode(String.self, forKey: .gameId)
        mode = try values.decode(String.self, forKey: .mode)
        humanSeat = try values.decode(Int.self, forKey: .humanSeat)
        difficulty = try values.decode(String.self, forKey: .difficulty)
        localNames = try values.decode([String].self, forKey: .localNames)
        boardSize = try values.decodeIfPresent(Int.self, forKey: .boardSize)
        puzzleDifficulty = try values.decodeIfPresent(String.self, forKey: .puzzleDifficulty)
        puzzleMode = try values.decodeIfPresent(String.self, forKey: .puzzleMode)
        wordSearchTheme = try values.decodeIfPresent(String.self, forKey: .wordSearchTheme)
    }

    static func load(from defaults: UserDefaults) -> LastPlayed? {
        guard let data = defaults.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(LastPlayed.self, from: data)
    }

    func save(to defaults: UserDefaults) {
        if let data = try? JSONEncoder().encode(self) { defaults.set(data, forKey: Self.key) }
    }

    /// Rebuilds the setup, keeping only choices the game still offers.
    func setup(info: GameInfo, playerName: String) -> GameSetup {
        var setup = GameSetup(info: info, playerName: playerName)
        if let m = info.modes.first(where: { $0.storageKey == mode }) { setup.mode = m }
        if let d = info.difficulties.first(where: { $0.storageKey == difficulty }) { setup.difficulty = d }
        if info.seatLabels.indices.contains(humanSeat) { setup.humanSeat = humanSeat }
        if localNames.count == setup.localNames.count { setup.localNames = localNames }
        if let boardSize, GameSetup.boardSizes.contains(boardSize) { setup.boardSize = boardSize }
        if let puzzleDifficulty, let level = PuzzleLevel.allCases.first(where: { Self.puzzleLevelKey($0) == puzzleDifficulty }) {
            setup.puzzleDifficulty = level
        }
        if puzzleMode == "twoPlayer" { setup.puzzleMode = .twoPlayer }
        if let wordSearchTheme, ["animals", "food", "space", "sports", "nature", "ocean", "weather", "music"].contains(wordSearchTheme) {
            setup.wordSearchTheme = wordSearchTheme
        }
        return setup
    }

    private static func puzzleLevelKey(_ level: PuzzleLevel) -> String {
        switch level {
        case .easy: "easy"
        case .medium: "medium"
        case .hard: "hard"
        case .expert: "expert"
        }
    }

    /// e.g. "Vs AI · Hard" or "2 players".
    var summary: String {
        if mode == PlayMode.vsAi.storageKey {
            let level = [Difficulty.easy, .medium, .hard].first { $0.storageKey == difficulty }?.title ?? difficulty.capitalized
            return String(localized: "Vs AI · \(level)")
        }
        return mode == PlayMode.local.storageKey ? ModeChip.twoPlayers.title : mode.capitalized
    }
}
