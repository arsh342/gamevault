import Foundation
import Testing
@testable import GameVault

/// A fresh store in a temporary folder.
private func makeStore() throws -> VaultStore {
    let dir = FileManager.default.temporaryDirectory
        .appendingPathComponent("gv-tests-\(UUID().uuidString)", isDirectory: true)
    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    return try VaultStore.open(dir: dir.path)
}

private var ticTacToe: GameInfo {
    gameCatalog().first { $0.id == "tictactoe" }!
}

private func entry(_ bucket: String, won: UInt32 = 0, lost: UInt32 = 0, drawn: UInt32 = 0, bestStreak: UInt32 = 0) -> StatEntry {
    StatEntry(bucket: bucket, played: won + lost + drawn, won: won, lost: lost, drawn: drawn,
              currentStreak: 0, bestStreak: bestStreak, bestTimeMs: nil, bestScore: nil, fewestMoves: nil)
}

@Suite struct CatalogTests {
    @Test func ticTacToeIsListedWithAccent() {
        let info = ticTacToe
        #expect(info.modes.contains(.vsAi))
        #expect(info.modes.contains(.local))
        #expect(info.seatLabels == ["X", "O"])
        #expect(Tokens.gameAccent[info.id] != nil)
        #expect(!coreVersion().isEmpty)
    }
}

@Suite struct StatsFormatterTests {
    @Test func vsAIBucket() {
        let line = StatsFormatter.line(for: entry("ai:hard", won: 3, lost: 1, drawn: 2), seatLabels: ["X", "O"])
        #expect(line == "Vs AI · Hard: 3 won, 1 lost, 2 drawn")
    }

    @Test func localBucket() {
        #expect(StatsFormatter.line(for: entry("local", won: 4, lost: 2, drawn: 1), seatLabels: ["X", "O"])
                == "Two players: X won 4, O won 2, 1 draw")
        #expect(StatsFormatter.line(for: entry("local", won: 0, lost: 0, drawn: 3), seatLabels: ["X", "O"])
                == "Two players: X won 0, O won 0, 3 draws")
    }

    @Test func detailAndOrder() {
        #expect(StatsFormatter.detail(for: entry("ai:easy", won: 1)) == "1 game")
        #expect(StatsFormatter.detail(for: entry("ai:easy", won: 5, lost: 1, bestStreak: 4)) == "6 games · best streak 4")
        let sorted = ["local", "ai:hard", "ai:easy", "ai:medium"].sorted { StatsFormatter.order($0) < StatsFormatter.order($1) }
        #expect(sorted == ["ai:easy", "ai:medium", "ai:hard", "local"])
    }
}

@Suite struct GameSetupTests {
    @Test func vsAIAsO() {
        var setup = GameSetup(info: ticTacToe, playerName: "Ana")
        setup.mode = .vsAi
        setup.humanSeat = 1
        setup.difficulty = .hard
        let seats = setup.seats(playerName: "Ana")
        #expect(seats.count == 2)
        #expect(seats[0].controller == .ai(difficulty: .hard))
        #expect(seats[1] == SeatSetup(name: "Ana", controller: .human))
    }

    @Test func localUsesNamesAndFallsBack() {
        var setup = GameSetup(info: ticTacToe, playerName: "Ana")
        setup.mode = .local
        setup.localNames = ["Ana", "  "]
        let seats = setup.seats(playerName: "Ana")
        #expect(seats.map(\.name) == ["Ana", "Player O"])
        #expect(seats.allSatisfy { $0.controller == .human })
    }
}

@MainActor
@Suite struct TurnGameModelTests {
    private func localGame(store: VaultStore?) throws -> TurnGameModel {
        var setup = GameSetup(info: ticTacToe, playerName: "A")
        setup.mode = .local
        setup.localNames = ["A", "B"]
        return try TurnGameModel(setup: setup, playerName: "A", store: store, seed: 1, aiMinimumDelay: .zero)
    }

    @Test func localWinRecordsStatsAndFeedback() throws {
        let store = try makeStore()
        let model = try localGame(store: store)
        var finished = 0
        model.onFinished = { finished += 1 }

        #expect(model.statusText == "A's turn (X)")
        // X: 0, 1, 2 (top row); O: 3, 4.
        for code: UInt32 in [0, 3, 1, 4] { model.play(code) }
        #expect(model.feedback?.kind == .move)
        #expect(model.canUndo)
        model.play(2)

        #expect(model.isOver)
        #expect(model.snapshot.result == .won)
        #expect(model.feedback?.kind == .victory)
        #expect(model.statusText == "A wins!")
        #expect(finished == 1)
        if case let .ticTacToe(_, line) = model.snapshot.board {
            #expect(Array(line) == [0, 1, 2])
        } else {
            Issue.record("wrong board")
        }
        let local = store.stats(game: .ticTacToe).first { $0.bucket == "local" }
        #expect(local?.won == 1)

        // Moves after the end are ignored; restart clears the board.
        model.play(5)
        #expect(model.snapshot.moveCount == 5)
        model.restart()
        #expect(model.snapshot.moveCount == 0)
        #expect(!model.isOver)
    }

    @Test func illegalTapsAreIgnoredAndUndoWorks() throws {
        let model = try localGame(store: nil)
        model.play(4)
        let revision = model.snapshot.revision
        model.play(4) // occupied
        model.play(42) // not a cell
        #expect(model.snapshot.revision == revision)
        model.undo()
        #expect(model.snapshot.moveCount == 0)
        #expect(!model.canUndo)
    }

    @Test func aiMovesFirstWhenPlayerIsO() async throws {
        var setup = GameSetup(info: ticTacToe, playerName: "Me")
        setup.mode = .vsAi
        setup.humanSeat = 1
        setup.difficulty = .easy
        let model = try TurnGameModel(setup: setup, playerName: "Me", store: nil, seed: 7, aiMinimumDelay: .zero)
        #expect(model.isAIThinking)
        #expect(!model.acceptsInput)
        #expect(model.statusText == "AI is thinking…")
        model.play(0) // not our turn: ignored
        model.start()
        await model.waitForAI()
        #expect(model.snapshot.moveCount == 1)
        #expect(model.acceptsInput)
        #expect(model.statusText == "Your turn")

        // Our move, then the AI replies.
        let move = model.snapshot.legalMoves[0]
        model.play(move)
        await model.waitForAI()
        #expect(model.snapshot.moveCount == 3)
    }

    @Test func restartWhileAIThinksDropsItsMove() async throws {
        var setup = GameSetup(info: ticTacToe, playerName: "Me")
        setup.mode = .vsAi
        setup.difficulty = .hard
        let model = try TurnGameModel(setup: setup, playerName: "Me", store: nil, seed: 3, aiMinimumDelay: .milliseconds(200))
        model.play(4)
        #expect(model.isAIThinking)
        // The core doesn't offer undo while the AI is to move.
        #expect(!model.canUndo)
        model.restart()
        await model.waitForAI()
        try await Task.sleep(for: .milliseconds(300))
        #expect(model.snapshot.moveCount == 0)
        #expect(model.acceptsInput)
    }

    @Test func feedbackKinds() throws {
        let model = try localGame(store: nil)
        let start = model.snapshot
        model.play(0)
        #expect(TurnGameModel.feedbackKind(from: start, to: model.snapshot) == .move)
        #expect(TurnGameModel.feedbackKind(from: model.snapshot, to: start) == nil)
    }
}

@MainActor
@Suite struct AppModelTests {
    @Test func settingsPersistAndStatsReset() throws {
        let store = try makeStore()
        let app = AppModel(store: store)
        app.settings.theme = .dark
        app.settings.sound = false
        app.settings.playerName = "Zed"
        #expect(store.settings() == AppSettings(theme: .dark, sound: false, haptics: true, playerName: "Zed"))

        // Finish a local game so there is something to reset.
        var setup = GameSetup(info: ticTacToe, playerName: "Zed")
        setup.mode = .local
        let model = try TurnGameModel(setup: setup, playerName: "Zed", store: store, seed: 1)
        model.onFinished = { app.gameFinished() }
        for code: UInt32 in [0, 3, 1, 4, 2] { model.play(code) }
        #expect(app.statsRevision == 1)
        #expect(app.stats(for: .ticTacToe).contains { $0.played > 0 })

        try app.resetAllStats()
        #expect(app.statsRevision == 2)
        #expect(!app.stats(for: .ticTacToe).contains { $0.played > 0 })
    }
}
