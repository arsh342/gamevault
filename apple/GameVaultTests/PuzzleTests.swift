import Foundation
import Testing
@testable import GameVault

private var sudokuInfo: GameInfo { gameCatalog().first { $0.id == "sudoku" }! }
private var memoryInfo: GameInfo { gameCatalog().first { $0.id == "memory" }! }

@MainActor
@Suite struct PuzzleGameModelTests {
    @Test func startsReadyAndActionsUpdateAuthoritativeSnapshot() throws {
        var now: UInt64 = 1_000
        var setup = GameSetup(info: sudokuInfo, playerName: "A")
        setup.puzzleDifficulty = .easy
        let model = try PuzzleGameModel(setup: setup, store: nil, seed: 4, clock: { now })

        #expect(model.snapshot.status == .ready)
        model.start()
        #expect(model.snapshot.status == .playing)
        guard case let .sudoku(values, givens, _, _, _, _) = model.snapshot.view else {
            Issue.record("expected Sudoku view")
            return
        }
        let index = givens.firstIndex(of: false)!
        let digit = UInt8(values[index] == 0 ? 1 : values[index])
        model.act(.sudokuToggleNote(row: UInt8(index / 9), col: UInt8(index % 9), digit: digit))
        guard case let .sudoku(_, _, _, notes, _, _) = model.snapshot.view else {
            Issue.record("expected Sudoku view after note action")
            return
        }
        #expect(notes[index] & (1 << (digit - 1)) != 0)

        now += 2_500
        model.refresh()
        #expect(model.elapsedSeconds == 2)
        model.stop()
    }

    @Test func pauseResumeAndRestartPreserveSessionContract() throws {
        var now: UInt64 = 10
        var setup = GameSetup(info: memoryInfo, playerName: "A")
        setup.puzzleMode = .twoPlayer
        let model = try PuzzleGameModel(setup: setup, store: nil, seed: 7, clock: { now })
        model.start()
        now += 900
        model.pause()
        #expect(model.isPaused)
        let pausedElapsed = model.snapshot.elapsedMs

        now += 30_000
        model.resume()
        model.refresh()
        #expect(!model.isPaused)
        #expect(model.snapshot.elapsedMs == pausedElapsed)

        model.restart()
        #expect(model.snapshot.status == .playing)
        #expect(model.snapshot.moves == 0)
        model.stop()
    }

    @Test func memorySetupPassesTwoPlayerModeToRust() throws {
        var setup = GameSetup(info: memoryInfo, playerName: "A")
        setup.puzzleMode = .twoPlayer
        let model = try PuzzleGameModel(setup: setup, store: nil, seed: 9)
        #expect(model.snapshot.mode == .twoPlayer)
        model.stop()
    }
}
