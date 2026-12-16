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

    @Test func tapsReportIllegalMovesAndSessionScoresCount() throws {
        let model = try localGame(store: nil)
        #expect(model.tap(4))
        #expect(!model.tap(4)) // occupied: the view shakes the cell
        for code: UInt32 in [3, 0, 5, 8] { model.play(code) }
        #expect(model.resultTitle == "A wins")
        #expect(model.winningSeat == 0)
        #expect(model.sessionWins == [1, 0])
        #expect(model.resultSummary?.line == "This session: A 1 · B 0")
        #expect(model.tap(1)) // game over: ignored quietly, no shake
        model.restart()
        #expect(model.resultSummary == nil)
        #expect(model.sessionWins == [1, 0])
    }

    @Test func feedbackKinds() throws {
        let model = try localGame(store: nil)
        let start = model.snapshot
        model.play(0)
        #expect(TurnGameModel.feedbackKind(from: start, to: model.snapshot) == .move)
        #expect(TurnGameModel.feedbackKind(from: model.snapshot, to: start) == nil)
    }
}

@Suite struct WordHunchMoveTests {
    @Test func encodesFiveLetterWordsWithoutOverflow() throws {
        // The core contract is five letters (variable lengths are descoped: the
        // shared u32 packing cannot hold seven letters — see word_hunch.rs).
        for word in ["APPLE", "BRAVE", "ZZZZZ"] {
            let code = try #require(WordHunchMove.code(for: word))
            #expect(WordHunchMove.word(for: code) == word)
        }
        #expect(WordHunchMove.code(for: "TREE") == nil)
        #expect(WordHunchMove.code(for: "PUZZLE") == nil)
        #expect(WordHunchMove.code(for: "ANOTHER") == nil)
    }

    @Test func rejectsInvalidWordsAndMalformedCodes() {
        #expect(WordHunchMove.code(for: "CAT") == nil)
        #expect(WordHunchMove.code(for: "NOT VALID") == nil)
        #expect(WordHunchMove.word(for: UInt32.max) == nil)
    }

    @Test func rejectsMoveCodesOutsideTheCoreDictionary() throws {
        let code = try #require(WordHunchMove.code(for: "ZZZZZ"))
        #expect(!WordHunchMove.isValid(code, length: 5, words: ["APPLE", "BRAVE"]))
    }
}

@Suite struct ShelfTests {
    @Test func listsAllTwelveGamesAndOnlyImplementedOnesArePlayable() {
        let entries = ShelfEntry.entries(catalog: gameCatalog())
        #expect(entries.count == 12)
        #expect(Set(entries.map(\.id)).count == 12)
        let playable = Set(entries.filter(\.isPlayable).map(\.id))
        #expect(playable.isSuperset(of: ["tictactoe", "fourinarow", "checkers", "dotsboxes", "chess", "ludo", "sudoku", "minesweeper", "memory", "wordsearch"]))
        #expect(playable.contains("wordhunch"))
        #expect(playable.contains("stackfall"))
        // Every game has a cover colour.
        #expect(entries.allSatisfy { Tokens.gameAccent[$0.id] != nil && Tokens.gameOnAccent[$0.id] != nil })
        // Shelves follow the design: 6 board games, 3 puzzles, 2 word games, 1 arcade.
        #expect(Shelf.allCases.map { s in entries.filter { $0.game.shelf == s }.count } == [6, 3, 2, 1])
    }

    @Test func catalogGamesNotInTheTableStillAppear() {
        var info = ticTacToe
        info.id = "newgame"
        info.category = .puzzle
        let entries = ShelfEntry.entries(catalog: [info], implemented: ["newgame"])
        let extra = entries.first { $0.id == "newgame" }
        #expect(extra?.isPlayable == true)
        #expect(extra?.game.shelf == .puzzles)
        #expect(entries.first { $0.id == "tictactoe" }?.isPlayable == false)
    }

    @Test func playableModesBecomeChips() {
        let entry = ShelfEntry.entries(catalog: gameCatalog()).first { $0.id == "tictactoe" }
        #expect(entry?.modeChips.map(\.title) == ["Vs AI", "2 players"])
    }
}

@Suite struct LastPlayedTests {
    @Test func roundTripsPuzzleSetupAndDefaultsOlderData() throws {
        let defaults = try #require(UserDefaults(suiteName: "gv-tests-\(UUID().uuidString)"))
        var setup = GameSetup(info: gameCatalog().first { $0.id == "memory" }!, playerName: "Ana")
        setup.puzzleDifficulty = .hard
        setup.puzzleMode = .twoPlayer
        LastPlayed(setup: setup).save(to: defaults)
        let rebuilt = try #require(LastPlayed.load(from: defaults)).setup(info: setup.info, playerName: "Ana")
        #expect(rebuilt.puzzleDifficulty == .hard)
        #expect(rebuilt.puzzleMode == .twoPlayer)

        let oldJSON = Data(#"{"gameId":"tictactoe","mode":"local","humanSeat":0,"difficulty":"medium","localNames":["Ana","Player 2"],"boardSize":null}"#.utf8)
        let old = try JSONDecoder().decode(LastPlayed.self, from: oldJSON)
        let oldSetup = old.setup(info: ticTacToe, playerName: "Ana")
        #expect(oldSetup.puzzleDifficulty == .medium)
        #expect(oldSetup.puzzleMode == .solo)
        #expect(oldSetup.wordSearchTheme == nil)
    }

    @Test func roundTripsThroughDefaults() throws {
        let defaults = try #require(UserDefaults(suiteName: "gv-tests-\(UUID().uuidString)"))
        var setup = GameSetup(info: ticTacToe, playerName: "Ana")
        setup.mode = .vsAi
        setup.difficulty = .hard
        setup.humanSeat = 1
        LastPlayed(setup: setup).save(to: defaults)
        let loaded = try #require(LastPlayed.load(from: defaults))
        #expect(loaded.summary == "Vs AI · Hard")
        let rebuilt = loaded.setup(info: ticTacToe, playerName: "Ana")
        #expect(rebuilt.mode == .vsAi)
        #expect(rebuilt.difficulty == .hard)
        #expect(rebuilt.humanSeat == 1)
    }
}

@MainActor
@Suite struct AppModelTests {
    @Test func settingsPersistAndStatsReset() throws {
        let store = try makeStore()
        let app = AppModel(store: store, defaults: try #require(UserDefaults(suiteName: "gv-tests-\(UUID().uuidString)")))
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

        #expect(app.allStats().first { $0.gameId == "tictactoe" }?.entries.contains { $0.bucket == "local" } == true)

        try app.resetAllStats()
        #expect(app.statsRevision == 2)
        #expect(!app.stats(for: .ticTacToe).contains { $0.played > 0 })
    }
}
