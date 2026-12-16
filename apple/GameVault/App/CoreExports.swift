// The Rust core's generated Swift API. Re-exported so every file (and the unit
// tests, through `@testable import GameVault`) sees one copy of the static library.
@_exported import GameVaultCore
import SwiftUI

// MARK: - Display text for core enums (presentation only; no rules here)

extension PuzzleLevel {
    static let allCases: [PuzzleLevel] = [.easy, .medium, .hard, .expert]


    var title: String {
        switch self {
        case .easy: String(localized: "Easy")
        case .medium: String(localized: "Medium")
        case .hard: String(localized: "Hard")
        case .expert: String(localized: "Expert")
        }
    }
}

extension PuzzleMode {
    var title: String {
        switch self {
        case .solo: String(localized: "Solo")
        case .twoPlayer: String(localized: "Two players")
        }
    }
}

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
    /// The game's print-ink accent.
    var accent: Color { Tokens.accent(for: id) }
}

extension Difficulty {
    /// Stable key used in stats buckets ("ai:hard") and saved UI state.
    var storageKey: String {
        switch self {
        case .easy: "easy"
        case .medium: "medium"
        case .hard: "hard"
        }
    }
}

extension PlayMode {
    /// Stable key for saved UI state.
    var storageKey: String {
        switch self {
        case .vsAi: "vsai"
        case .local: "local"
        case .online: "online"
        case .solo: "solo"
        }
    }
}
