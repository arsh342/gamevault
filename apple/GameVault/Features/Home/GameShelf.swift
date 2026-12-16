import SwiftUI

/// Home's shelves, in display order (DESIGN_LANGUAGE.md §7).
enum Shelf: String, CaseIterable, Identifiable {
    case board, puzzles, words, arcade

    var id: String { rawValue }

    var title: String {
        switch self {
        case .board: String(localized: "Board games")
        case .puzzles: String(localized: "Puzzles")
        case .words: String(localized: "Words")
        case .arcade: String(localized: "Arcade")
        }
    }

    /// The shelf for a core category (for games the local table doesn't list yet).
    init(category: GameCategory) {
        if category == .puzzle {
            self = .puzzles
        } else if category == .word {
            self = .words
        } else if category == .arcade {
            self = .arcade
        } else {
            self = .board
        }
    }
}

/// A mode chip on a game card.
enum ModeChip: Hashable {
    case vsAI, twoPlayers, solo, daily, online

    var title: String {
        switch self {
        case .vsAI: String(localized: "Vs AI")
        case .twoPlayers: String(localized: "2 players")
        case .solo: String(localized: "Solo")
        case .daily: String(localized: "Daily")
        case .online: String(localized: "Online")
        }
    }

    init?(mode: PlayMode) {
        if mode == .vsAi {
            self = .vsAI
        } else if mode == .local {
            self = .twoPlayers
        } else if mode == .solo {
            self = .solo
        } else if mode == .online {
            self = .online
        } else {
            return nil
        }
    }
}

/// One game on the shelf. The app knows all twelve games up front so the shelf
/// is complete; a game becomes playable when the core's catalog lists its id.
struct ShelfGame: Identifiable, Hashable {
    let id: String
    let name: String
    let tagline: String
    let shelf: Shelf
    /// The modes planned for the game, shown until the core lists it.
    let plannedModes: [ModeChip]

    static let all: [ShelfGame] = [
        ShelfGame(id: "tictactoe", name: String(localized: "Tic Tac Toe"), tagline: String(localized: "Three in a row wins"),
                  shelf: .board, plannedModes: [.vsAI, .twoPlayers]),
        ShelfGame(id: "fourinarow", name: String(localized: "Four in a Row"), tagline: String(localized: "Drop discs, connect four"),
                  shelf: .board, plannedModes: [.vsAI, .twoPlayers]),
        ShelfGame(id: "checkers", name: String(localized: "Checkers"), tagline: String(localized: "Jump, capture, crown"),
                  shelf: .board, plannedModes: [.vsAI, .twoPlayers]),
        ShelfGame(id: "chess", name: String(localized: "Chess"), tagline: String(localized: "The classic battle of wits"),
                  shelf: .board, plannedModes: [.vsAI, .twoPlayers]),
        ShelfGame(id: "ludo", name: String(localized: "Ludo"), tagline: String(localized: "Race your pawns home"),
                  shelf: .board, plannedModes: [.vsAI, .twoPlayers]),
        ShelfGame(id: "dotsboxes", name: String(localized: "Dots & Boxes"), tagline: String(localized: "Close a box, go again"),
                  shelf: .board, plannedModes: [.vsAI, .twoPlayers]),
        ShelfGame(id: "sudoku", name: String(localized: "Sudoku"), tagline: String(localized: "Every row, column and box"),
                  shelf: .puzzles, plannedModes: [.solo, .daily]),
        ShelfGame(id: "minesweeper", name: String(localized: "Minesweeper"), tagline: String(localized: "Clear the field, flag the mines"),
                  shelf: .puzzles, plannedModes: [.solo, .daily]),
        ShelfGame(id: "memory", name: String(localized: "Memory Match"), tagline: String(localized: "Find every matching pair"),
                  shelf: .puzzles, plannedModes: [.solo, .twoPlayers]),
        ShelfGame(id: "wordhunch", name: String(localized: "WordHunch"), tagline: String(localized: "Guess the word in six"),
                  shelf: .words, plannedModes: [.solo, .daily]),
        ShelfGame(id: "wordsearch", name: String(localized: "Word Search"), tagline: String(localized: "Spot the hidden words"),
                  shelf: .words, plannedModes: [.solo, .daily]),
        ShelfGame(id: "stackfall", name: String(localized: "Stackfall"), tagline: String(localized: "Stack blocks, clear lines"),
                  shelf: .arcade, plannedModes: [.solo]),
    ]

    static func named(_ id: String) -> ShelfGame? { all.first { $0.id == id } }

    /// A shelf entry for a game the core lists but this table doesn't know yet.
    init(info: GameInfo) {
        id = info.id
        name = info.name
        tagline = info.tagline
        shelf = Shelf(category: info.category)
        plannedModes = info.modes.compactMap(ModeChip.init(mode:))
    }

    private init(id: String, name: String, tagline: String, shelf: Shelf, plannedModes: [ModeChip]) {
        self.id = id
        self.name = name
        self.tagline = tagline
        self.shelf = shelf
        self.plannedModes = plannedModes
    }
}

/// A game on Home: its shelf entry and, when the core has it, its catalog info.
struct ShelfEntry: Identifiable, Hashable {
    let game: ShelfGame
    let info: GameInfo?

    var id: String { game.id }
    var isPlayable: Bool { info != nil }
    var name: String { info?.name ?? game.name }

    var modeChips: [ModeChip] {
        guard let info else { return game.plannedModes }
        var chips = info.modes.compactMap(ModeChip.init(mode:))
        if game.plannedModes.contains(.daily), !chips.contains(.daily) { chips.append(.daily) }
        return chips
    }

    /// Games this app has a screen for. A game is playable only when the core's
    /// catalog lists it and its id is here; everything else is "Coming soon".
    static let implementedIds: Set<String> = ["tictactoe", "fourinarow", "checkers", "dotsboxes", "chess", "ludo", "sudoku", "minesweeper", "memory", "wordsearch", "wordhunch", "stackfall"]

    /// Every game in shelf order, matched against the core's catalog by id.
    static func entries(catalog: [GameInfo], implemented: Set<String> = implementedIds) -> [ShelfEntry] {
        func playable(_ id: String) -> GameInfo? {
            implemented.contains(id) ? catalog.first { $0.id == id } : nil
        }
        var entries = ShelfGame.all.map { game in
            ShelfEntry(game: game, info: playable(game.id))
        }
        for info in catalog where !entries.contains(where: { $0.id == info.id }) {
            entries.append(ShelfEntry(game: ShelfGame(info: info), info: playable(info.id)))
        }
        return entries
    }
}

/// Short "How to play" notes, keyed by game id.
enum HowToPlay {
    static func rules(for id: String) -> [String] {
        switch id {
        case "tictactoe":
            [
                String(localized: "Players take turns placing X and O on a 3×3 grid. X goes first."),
                String(localized: "Get three of your pieces in a row, column or diagonal to win."),
                String(localized: "If the grid fills up with no line, it's a draw."),
                String(localized: "On a keyboard, press 1–9 to play a cell, reading left to right, top to bottom."),
            ]
        case "fourinarow":
            [
                String(localized: "Players take turns dropping a disc into one of the seven columns. Red goes first."),
                String(localized: "The disc falls to the lowest free space in that column."),
                String(localized: "Connect four of your discs in a row, column or diagonal to win."),
                String(localized: "If the board fills up with no line, it's a draw."),
                String(localized: "On a keyboard, press 1–7 to drop into a column."),
            ]
        case "checkers":
            [
                String(localized: "Move one piece diagonally forward onto a free dark square. Red goes first."),
                String(localized: "Jump over an opponent's piece to capture it. If you can capture, you must."),
                String(localized: "Keep jumping with the same piece while you can: tap each landing square in turn."),
                String(localized: "A piece that reaches the far row is crowned king and can move backwards too."),
                String(localized: "You win when your opponent has no pieces or no moves left."),
            ]
        case "dotsboxes":
            [
                String(localized: "Players take turns drawing a line between two neighbouring dots."),
                String(localized: "Draw the fourth side of a box to claim it, then go again."),
                String(localized: "When every line is drawn, the player with more boxes wins."),
                String(localized: "Tap between two dots or drag along a line to draw it."),
            ]
        case "ludo":
            [
                String(localized: "Each player has 4 pawns. Roll a 6 to leave your home base."),
                String(localized: "Move your pawns around the track by the die value."),
                String(localized: "Land on an opponent to send them back home. Safe squares protect you."),
                String(localized: "Roll a 6, capture, or reach home to roll again."),
                String(localized: "Exact roll needed to finish in your home column."),
            ]
        case "chess":
            [
                String(localized: "White moves first. Each piece moves in its own pattern."),
                String(localized: "Capture the opponent's king to win (checkmate)."),
                String(localized: "En passant, castling and pawn promotion are all supported."),
                String(localized: "Draws by 50-move rule, threefold repetition or insufficient material."),
            ]
        case "memory":
            [
                String(localized: "Flip two cards at a time to find matching pairs."),
                String(localized: "A match keeps your turn; a miss passes it."),
                String(localized: "Solo: fewest moves wins. Two-player: most pairs wins."),
            ]
        case "minesweeper":
            [
                String(localized: "Tap to open a cell. The first tap is always safe."),
                String(localized: "Numbers show adjacent mines. Flag cells you think are mines."),
                String(localized: "Open all non-mine cells to win. Opening a mine loses."),
            ]
        case "sudoku":
            [
                String(localized: "Fill every row, column and 3×3 box with digits 1–9."),
                String(localized: "Three mistakes lose the game. Hints are unlimited."),
                String(localized: "Every puzzle has exactly one solution."),
            ]
        case "wordhunch":
            [
                String(localized: "Guess the secret word in 6 tries."),
                String(localized: "Green = correct letter, correct place. Yellow = right letter, wrong place."),
                String(localized: "Only real words from the dictionary are accepted."),
            ]
        case "wordsearch":
            [
                String(localized: "Drag across a straight line of letters to find a word."),
                String(localized: "Words run in 8 directions, forwards or backwards."),
                String(localized: "Find all the words to win."),
            ]
        case "stackfall":
            [
                String(localized: "Drop blocks into the well to fill horizontal lines."),
                String(localized: "Cleared lines score points and raise your level."),
                String(localized: "Hold left/right to slide faster (DAS/ARR). Lock delay after landing."),
            ]
        default:
            [String(localized: "Rules for this game are on their way.")]
        }
    }
}
