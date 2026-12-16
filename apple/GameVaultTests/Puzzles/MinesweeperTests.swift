import Foundation
import Testing
@testable import GameVault

private var minesweeperInfo: GameInfo { gameCatalog().first { $0.id == "minesweeper" }! }

@MainActor
@Suite struct MinesweeperSessionTests {
    @Test func markAndRevealActionsComeFromPuzzleSession() throws {
        var now: UInt64 = 10
        var setup = GameSetup(info: minesweeperInfo, playerName: "A")
        setup.puzzleDifficulty = .easy
        let model = try PuzzleGameModel(setup: setup, store: nil, seed: 11, clock: { now })
        model.start()

        guard case let .minesweeper(rows, cols, cells, _, _, _) = model.snapshot.view else {
            Issue.record("expected Minesweeper view")
            return
        }
        #expect(rows > 0 && cols > 0)
        model.act(.mineToggleMark(row: 0, col: 0))
        guard case let .minesweeper(_, _, marked, _, _, _) = model.snapshot.view else {
            Issue.record("expected Minesweeper view after marking")
            return
        }
        #expect(marked[0] == .flagged)

        model.act(.mineToggleMark(row: 0, col: 0))
        guard case let .minesweeper(_, _, questioned, _, _, _) = model.snapshot.view else {
            Issue.record("expected Minesweeper view after second mark")
            return
        }
        #expect(questioned[0] == .questioned)

        model.act(.mineToggleMark(row: 0, col: 0))
        model.act(.mineReveal(row: 4, col: 4))
        now += 2_000
        model.refresh()
        #expect(model.snapshot.elapsedMs >= 2_000)
        model.stop()
        #expect(!cells.isEmpty)
    }

    @Test func optionCanDisableQuestionMarksInCoreSetup() throws {
        var setup = GameSetup(info: minesweeperInfo, playerName: "A")
        setup.minesweeperQuestionMarks = false
        let model = try PuzzleGameModel(setup: setup, store: nil, seed: 12)
        model.start()
        model.act(.mineToggleMark(row: 0, col: 0))
        model.act(.mineToggleMark(row: 0, col: 0))
        guard case let .minesweeper(_, _, cells, _, _, _) = model.snapshot.view else {
            Issue.record("expected Minesweeper view")
            return
        }
        #expect(cells[0] == .hidden)
        model.stop()
    }
}

@MainActor
@Suite struct MinesweeperCellPresentationTests {
    @Test func cellLabelsExposeEveryCoreState() {
        #expect(MinesweeperCellPresentation.label(for: .hidden, index: 0) == "Cell 1, hidden")
        #expect(MinesweeperCellPresentation.label(for: .flagged, index: 1) == "Cell 2, flagged")
        #expect(MinesweeperCellPresentation.label(for: .questioned, index: 2) == "Cell 3, questioned")
        #expect(MinesweeperCellPresentation.label(for: .revealed(adjacent: 0), index: 3) == "Cell 4, empty")
        #expect(MinesweeperCellPresentation.label(for: .revealed(adjacent: 4), index: 4) == "Cell 5, 4 adjacent mines")
        #expect(MinesweeperCellPresentation.label(for: .mine, index: 5) == "Cell 6, mine")
        #expect(MinesweeperCellPresentation.label(for: .exploded, index: 6) == "Cell 7, exploded")
        #expect(MinesweeperCellPresentation.label(for: .wrongFlag, index: 7) == "Cell 8, incorrect flag")
    }
}
