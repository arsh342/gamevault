import CoreGraphics
import Foundation
import Testing
@testable import GameVault

private func info(_ id: String) -> GameInfo {
    gameCatalog().first { $0.id == id }!
}

@MainActor
private func localModel(_ id: String, boardSize: Int? = nil) throws -> TurnGameModel {
    var setup = GameSetup(info: info(id), playerName: "A")
    setup.mode = .local
    setup.localNames = ["Ana", "Ben"]
    if let boardSize { setup.boardSize = boardSize }
    return try TurnGameModel(setup: setup, playerName: "A", store: nil, seed: 1, aiMinimumDelay: .zero)
}

// MARK: - Four in a Row

@MainActor
@Suite struct FourInARowTests {
    @Test func columnFromPointer() {
        // 7 columns of 100pt after a 30pt inset on each side.
        let width: CGFloat = 760
        #expect(FourInARowGrid.column(atX: 0, width: width, inset: 30) == 0) // inset belongs to column 1
        #expect(FourInARowGrid.column(atX: 129, width: width, inset: 30) == 0)
        #expect(FourInARowGrid.column(atX: 131, width: width, inset: 30) == 1)
        #expect(FourInARowGrid.column(atX: 380, width: width, inset: 30) == 3)
        #expect(FourInARowGrid.column(atX: 760, width: width, inset: 30) == 6)
        #expect(FourInARowGrid.column(atX: -1, width: width, inset: 30) == nil)
        #expect(FourInARowGrid.column(atX: 761, width: width, inset: 30) == nil)
    }

    @Test func cellNumberingAndPopOrder() {
        #expect(FourInARowGrid.index(row: 0, column: 3) == 3)
        #expect(FourInARowGrid.index(row: 2, column: 1) == 15)
        #expect(FourInARowGrid.row(of: 15) == 2)
        #expect(FourInARowGrid.column(of: 15) == 1)
        // A diagonal arrives in any order and pops left to right.
        #expect(FourInARowGrid.popOrder([24, 0, 16, 8]) == [0, 8, 16, 24])
        // A vertical line pops bottom to top.
        #expect(FourInARowGrid.popOrder([21, 0, 14, 7]) == [0, 7, 14, 21])
    }

    @Test func tapDropsIntoTheColumnAndFullColumnsAreRejected() throws {
        let model = try localModel("fourinarow")
        #expect(model.tap(3))
        guard case let .fourInARow(cells, _, lastRow) = model.snapshot.board else {
            Issue.record("wrong board"); return
        }
        #expect(cells[FourInARowGrid.index(row: 0, column: 3)] == 0)
        #expect(lastRow == 0)
        #expect(model.snapshot.lastMove == 3)
        for _ in 0..<5 { model.play(3) }
        if case let .fourInARow(cells, _, _) = model.snapshot.board {
            #expect(FourInARowGrid.discs(in: 3, cells: cells) == [0, 1, 0, 1, 0, 1])
        }
        #expect(!model.tap(3)) // full: the view shakes it
    }

    @Test func verticalWinHighlightsFourCells() throws {
        let model = try localModel("fourinarow")
        for code: UInt32 in [0, 1, 0, 1, 0, 1, 0] { model.play(code) }
        #expect(model.isOver)
        #expect(model.winningSeat == 0)
        if case let .fourInARow(_, winning, _) = model.snapshot.board {
            #expect(FourInARowGrid.popOrder(Array(winning)) == [0, 7, 14, 21])
        }
    }
}

// MARK: - Checkers

private func move(_ code: UInt32, _ path: [UInt8], captured: [UInt8] = []) -> CheckersMoveView {
    CheckersMoveView(code: code, path: Data(path), captured: Data(captured), crowns: false)
}

@MainActor
@Suite struct CheckersTests {
    @Test func squareNumbering() {
        #expect(CheckersGrid.row(of: 0) == 0)
        #expect(CheckersGrid.column(of: 0) == 1)
        #expect(CheckersGrid.column(of: 4) == 0)
        #expect(CheckersGrid.column(of: 31) == 6)
        #expect(CheckersGrid.square(row: 0, column: 1) == 0)
        #expect(CheckersGrid.square(row: 0, column: 0) == nil) // light square
        #expect(CheckersGrid.square(row: 7, column: 6) == 31)
        for s in 0..<32 {
            #expect(CheckersGrid.square(row: CheckersGrid.row(of: s), column: CheckersGrid.column(of: s)) == s)
        }
        #expect(CheckersGrid.name(of: 0) == "b8")
        #expect(CheckersGrid.name(of: 21) == "c3")
        #expect(CheckersGrid.name(of: 28) == "a1")
        // Flipped, the top-left display square is Red's bottom-right corner.
        #expect(CheckersGrid.square(row: 0, column: 0, flipped: true) == nil)
        #expect(CheckersGrid.square(row: 0, column: 1, flipped: true) == 31)
    }

    @Test func multiJumpIsBuiltTapByTap() {
        // From 21: a double jump 21→14→7 and a different double 21→14→5,
        // plus a single jump 21→12 (made-up position, only the paths matter).
        let moves = [move(0, [21, 14, 7], captured: [17, 10]),
                     move(1, [21, 14, 5], captured: [17, 9]),
                     move(2, [21, 12], captured: [16]),
                     move(3, [22, 15], captured: [18])]
        var selection = CheckersSelection()
        #expect(CheckersSelection.movableSquares(moves) == [21, 22])
        #expect(selection.tap(3, moves: moves) == .rejected) // not a movable piece
        #expect(selection.tap(21, moves: moves) == .selected)
        #expect(selection.destinations(moves) == [14, 12])
        #expect(selection.tap(14, moves: moves) == .extended)
        #expect(selection.prefix == [21, 14])
        #expect(selection.destinations(moves) == [7, 5])
        #expect(selection.capturedSoFar(moves) == [17])
        #expect(selection.tap(9, moves: moves) == .rejected)
        #expect(selection.tap(5, moves: moves) == .play(1))
        #expect(selection.isEmpty)
    }

    @Test func singleRemainingMovePlaysAtOnceAndReselectWorks() {
        let moves = [move(0, [21, 14, 7], captured: [17, 10]), move(1, [22, 15], captured: [18])]
        var selection = CheckersSelection()
        #expect(selection.tap(21, moves: moves) == .selected)
        // Only one move goes through 14, so the rest of the chain is played.
        #expect(selection.tap(14, moves: moves) == .play(0))
        #expect(selection.tap(21, moves: moves) == .selected)
        #expect(selection.tap(22, moves: moves) == .selected) // switch pieces
        #expect(selection.prefix == [22])
        #expect(selection.tap(22, moves: moves) == .deselected)
        #expect(selection.isEmpty)
    }

    @Test func revalidateDropsStaleSelections() {
        var selection = CheckersSelection()
        _ = selection.tap(21, moves: [move(0, [21, 17])])
        selection.revalidate([move(0, [22, 18])])
        #expect(selection.isEmpty)
    }

    @Test func realOpeningMoveThroughTheModel() throws {
        let model = try localModel("checkers")
        guard case let .checkers(_, mustCapture, moves, _, _) = model.snapshot.board else {
            Issue.record("wrong board"); return
        }
        #expect(!mustCapture)
        // Red (bottom) moves first: every start square is on rows 5–7.
        #expect(CheckersSelection.movableSquares(moves).allSatisfy { CheckersGrid.row(of: Int($0)) == 5 })
        var selection = CheckersSelection()
        let first = try #require(moves.first)
        let path = Array(first.path)
        #expect(selection.tap(path[0], moves: moves) == .selected)
        if case let .play(code) = selection.tap(path[1], moves: moves) {
            model.play(code)
        } else {
            Issue.record("a simple move should play on its destination")
        }
        #expect(model.snapshot.moveCount == 1)
        if case let .checkers(_, _, _, lastPath, _) = model.snapshot.board {
            #expect(Array(lastPath) == path)
        }
    }
}

// MARK: - Dots & Boxes

@MainActor
@Suite struct DotsBoxesTests {
    let grid = DotsGrid(rows: 3, cols: 3)

    @Test func numberingMatchesTheCore() {
        #expect(grid.horizontalCount == 12)
        #expect(grid.lineCount == 24)
        #expect(grid.horizontal(row: 1, col: 2) == 5)
        #expect(grid.vertical(row: 0, col: 0) == 12)
        #expect(grid.vertical(row: 2, col: 3) == 12 + 2 * 4 + 3)
        #expect(grid.sides(ofBox: 4) == [4, 7, 17, 18])
        let line = grid.line(17)
        #expect(line.orientation == .vertical)
        #expect(line.from == (1, 1) && line.to == (2, 1))
        #expect(grid.line(5).from == (1, 2) && grid.line(5).to == (1, 3))
    }

    @Test func tapsHitTheNearestLine() {
        // Middle of the top-left box's top side.
        #expect(grid.line(atUnit: 0.5, 0.05) == grid.horizontal(row: 0, col: 0))
        // Generous: well off the line but still nearer it than any other.
        #expect(grid.line(atUnit: 0.5, 0.3) == grid.horizontal(row: 0, col: 0))
        #expect(grid.line(atUnit: 0.5, 0.7) == grid.horizontal(row: 1, col: 0))
        #expect(grid.line(atUnit: 0.2, 0.5) == grid.vertical(row: 0, col: 0))
        #expect(grid.line(atUnit: 2.85, 1.5) == grid.vertical(row: 1, col: 3))
        // Just outside the grid still reaches the edge lines.
        #expect(grid.line(atUnit: 1.5, -0.3) == grid.horizontal(row: 0, col: 1))
        #expect(grid.line(atUnit: 3.3, 2.5) == grid.vertical(row: 2, col: 3))
        // On a dot, or far outside: nothing.
        #expect(grid.line(atUnit: 1.02, 0.98) == nil)
        #expect(grid.line(atUnit: 5, 1) == nil)
        // Points convert from board coordinates.
        #expect(grid.line(at: CGPoint(x: 20 + 50, y: 20 + 100 * 2), origin: CGPoint(x: 20, y: 20), spacing: 100)
                == grid.horizontal(row: 2, col: 0))
    }

    @Test func dragsFollowTheLine() {
        let o = CGPoint.zero
        // Drag along the second dot row from column 1 to 2.
        #expect(grid.line(dragFrom: CGPoint(x: 110, y: 104), to: CGPoint(x: 190, y: 96), origin: o, spacing: 100)
                == grid.horizontal(row: 1, col: 1))
        // Drag down the right edge.
        #expect(grid.line(dragFrom: CGPoint(x: 296, y: 210), to: CGPoint(x: 305, y: 290), origin: o, spacing: 100)
                == grid.vertical(row: 2, col: 3))
        // A tiny drag is a tap where it ends.
        #expect(grid.line(dragFrom: CGPoint(x: 50, y: 4), to: CGPoint(x: 52, y: 6), origin: o, spacing: 100)
                == grid.horizontal(row: 0, col: 0))
    }

    @Test func boardSizeReachesTheCoreAndClosingABoxGoesAgain() throws {
        let model = try localModel("dotsboxes", boardSize: 3)
        guard case let .dotsBoxes(rows, cols, lines, _, _, _) = model.snapshot.board else {
            Issue.record("wrong board"); return
        }
        #expect(rows == 3 && cols == 3)
        #expect(lines.count == 24)
        // Seat 0 draws top, left and right of box 0; seat 1 closes it with the bottom.
        let sides = grid.sides(ofBox: 0)
        model.play(UInt32(sides[0])); model.play(UInt32(sides[2])); model.play(UInt32(sides[3]))
        #expect(model.snapshot.toMove == 1)
        model.play(UInt32(sides[1]))
        #expect(model.snapshot.toMove == 1) // closed a box: same player again
        if case let .dotsBoxes(_, _, _, boxes, scores, lastCompleted) = model.snapshot.board {
            #expect(boxes[0] == 1)
            #expect(Array(scores) == [0, 1])
            #expect(Array(lastCompleted) == [0])
        }
    }

    @Test func boardSizeIsRememberedForPlayAgain() throws {
        let defaults = try #require(UserDefaults(suiteName: "gv-tests-\(UUID().uuidString)"))
        var setup = GameSetup(info: info("dotsboxes"), playerName: "Ana")
        #expect(setup.boardSize == 4)
        setup.boardSize = 6
        #expect(setup.boardOptions == BoardOptions(rows: 6, cols: 6))
        LastPlayed(setup: setup).save(to: defaults)
        let rebuilt = try #require(LastPlayed.load(from: defaults)).setup(info: info("dotsboxes"), playerName: "Ana")
        #expect(rebuilt.boardSize == 6)
        // Other games take no size.
        #expect(GameSetup(info: info("checkers"), playerName: "Ana").boardOptions == BoardOptions())
    }
}
