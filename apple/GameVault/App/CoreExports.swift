// The Rust core's generated Swift API. Re-exported so every file (and the unit
// tests, through `@testable import GameVault`) sees one copy of the static library.
@_exported import GameVaultCore
import SwiftUI

// MARK: - Display text for core enums (presentation only; no rules here)

extension Difficulty {
    var title: String {
        switch self {
        case .easy: String(localized: "Easy")
        case .medium: String(localized: "Medium")
        case .hard: String(localized: "Hard")
        }
    }
}

extension PlayMode {
    var title: String {
        switch self {
        case .vsAi: String(localized: "Vs AI")
        case .local: String(localized: "Two players")
        case .online: String(localized: "Online")
        case .solo: String(localized: "Solo")
        }
    }

    var systemImage: String {
        switch self {
        case .vsAi: "cpu"
        case .local: "person.2.fill"
        case .online: "globe"
        case .solo: "person.fill"
        }
    }
}

extension Theme {
    static let allCases: [Theme] = [.system, .light, .dark]

    var title: String {
        switch self {
        case .system: String(localized: "System")
        case .light: String(localized: "Light")
        case .dark: String(localized: "Dark")
        }
    }

    var colorScheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }
}

extension Mark {
    var label: String {
        switch self {
        case .empty: String(localized: "empty")
        case .x: "X"
        case .o: "O"
        }
    }
}

extension GameInfo {
    var accent: Color { Tokens.accent(for: id) }

    /// SF Symbol shown on the game's card.
    var symbol: String { GameInfo.symbol(for: id) }

    static func symbol(for id: String) -> String {
        switch id {
        case "tictactoe": "number"
        case "fourinarow": "circle.grid.3x3.fill"
        case "ludo": "die.face.5.fill"
        case "checkers": "circle.circle.fill"
        case "memory": "square.on.square.fill"
        case "chess": "crown.fill"
        case "dotsboxes": "square.grid.3x3"
        case "sudoku": "square.grid.3x3.fill"
        case "stackfall": "square.stack.3d.down.forward.fill"
        case "wordhunch": "character.textbox"
        case "minesweeper": "flag.fill"
        case "wordsearch": "magnifyingglass"
        default: "gamecontroller.fill"
        }
    }
}
