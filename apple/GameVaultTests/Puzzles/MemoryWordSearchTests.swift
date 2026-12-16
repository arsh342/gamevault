import Foundation
import Testing
@testable import GameVault

private var memoryGame: GameInfo { gameCatalog().first { $0.id == "memory" }! }
private var wordSearchGame: GameInfo { gameCatalog().first { $0.id == "wordsearch" }! }

@MainActor
@Suite struct MemorySessionTests {
    /// Face-down cards hide their symbols in Rust snapshots, so tests discover
    /// pairs by flipping and remembering revealed symbols (like a player would).
    private func memoryCards(_ model: PuzzleGameModel) -> (cards: [MemoryCard], player: UInt8, scores: [UInt32], pairsLeft: UInt32, pending: Bool)? {
        guard case let .memory(_, _, cards, player, scores, pairsLeft, pending) = model.snapshot.view else { return nil }
        return (cards, player, scores, pairsLeft, pending)
    }

    @Test func soloFlipUsesRustSymbolsAndTracksPairs() throws {
        var setup = GameSetup(info: memoryGame, playerName: "A")
        setup.puzzleDifficulty = .easy
        let model = try PuzzleGameModel(setup: setup, store: nil, seed: 41)
        model.start()
        var view = try #require(memoryCards(model))
        #expect(view.cards.allSatisfy { $0.symbol == nil && $0.state == .faceDown })

        // Discover a pair like a player: remember every revealed symbol, then
        // flip the known mate when one is face down.
        var known: [Int: UInt8] = [:]
        func record(_ cards: [MemoryCard]) {
            for (i, card) in cards.enumerated() where card.state == .faceUp {
                if let symbol = card.symbol { known[i] = symbol }
            }
        }
        var matchedPair: (Int, Int)? = nil
        var attempts = 0
        while matchedPair == nil && attempts < view.cards.count * 4 {
            attempts += 1
            guard let a = view.cards.indices.first(where: { view.cards[$0].state == .faceDown }) else { break }
            model.act(.memoryFlip(index: UInt8(a)))
            view = try #require(memoryCards(model))
            record(view.cards)
            guard let symbolA = known[a] else { continue }
            if let b = known.first(where: { $0.key != a && $0.value == symbolA && view.cards[$0.key].state == .faceDown })?.key {
                model.act(.memoryFlip(index: UInt8(b)))
                view = try #require(memoryCards(model))
                record(view.cards)
                if view.cards[a].state == .matched { matchedPair = (a, b) }
                continue
            }
            guard let c = view.cards.indices.first(where: { $0 != a && view.cards[$0].state == .faceDown && known[$0] == nil })
                ?? view.cards.indices.first(where: { $0 != a && view.cards[$0].state == .faceDown }) else { break }
            model.act(.memoryFlip(index: UInt8(c)))
            view = try #require(memoryCards(model))
            record(view.cards)
            if view.cards[a].state == .matched { matchedPair = (a, c) }
        }
        let (first, second) = try #require(matchedPair)
        #expect(view.cards[first].state == .matched)
        #expect(view.cards[second].state == .matched)
        #expect(view.scores[0] == 1)
        #expect(view.pairsLeft == UInt32(view.cards.count / 2 - 1))
        #expect(!view.pending)
        model.stop()
    }

    @Test func twoPlayerMismatchResolvesAndPassesTurn() async throws {
        var setup = GameSetup(info: memoryGame, playerName: "A")
        setup.puzzleMode = .twoPlayer
        let model = try PuzzleGameModel(setup: setup, store: nil, seed: 17)
        model.start()
        var view = try #require(memoryCards(model))
        let total = view.cards.count

        // Flip cards until a mismatch occurs (matches along the way just consume pairs).
        model.act(.memoryFlip(index: 0))
        view = try #require(memoryCards(model))
        var first = 0
        var mismatchPair: (Int, Int)? = nil
        var attempts = 0
        while mismatchPair == nil && attempts < total * 3 {
            attempts += 1
            guard let candidate = view.cards.indices.first(where: { $0 != first && view.cards[$0].state == .faceDown }) else { break }
            model.act(.memoryFlip(index: UInt8(candidate)))
            view = try #require(memoryCards(model))
            if view.pending {
                mismatchPair = (first, candidate)
                break
            }
            // Matched: same player continues with a new first card.
            guard let nextFirst = view.cards.indices.first(where: { view.cards[$0].state == .faceDown }) else { break }
            first = nextFirst
            model.act(.memoryFlip(index: UInt8(first)))
            view = try #require(memoryCards(model))
        }
        let (a, b) = try #require(mismatchPair)
        #expect(view.pending)
        #expect(view.player == 0)
        #expect(view.cards[a].state == .faceUp)
        #expect(view.cards[b].state == .faceUp)

        try await Task.sleep(for: .milliseconds(900))
        view = try #require(memoryCards(model))
        #expect(!view.pending)
        #expect(view.player == 1)
        #expect(view.cards[a].state == .faceDown)
        #expect(view.cards[b].state == .faceDown)
        model.stop()
    }
}

@MainActor
@Suite struct PuzzleRoutePresentationTests {
    @Test func memorySymbolsMapOneToOneToDistinctEmoji() {
        let symbols = (0..<32).map { MemoryCardPresentation.emoji(for: UInt8($0)) }
        #expect(symbols.allSatisfy { $0 != "?" })
        #expect(Set(symbols).count == 32)
        #expect(MemoryCardPresentation.emoji(for: nil) == "?")
        #expect(MemoryCardPresentation.emoji(for: 32) == "?")
    }

    @Test func wordSearchFoundSpanIncludesEveryCellInBothDirections() throws {
        let word = WordView(word: "CAT", found: WordSpan(startRow: 2, startCol: 1, endRow: 0, endCol: 3))
        let board = WordSearchBoardState(rows: 4, cols: 5, letters: [], theme: "animals", words: [word])
        #expect(board.isFound(row: 2, col: 1))
        #expect(board.isFound(row: 1, col: 2))
        #expect(board.isFound(row: 0, col: 3))
        #expect(!board.isFound(row: 1, col: 1))
    }

    @Test func wordSearchPuzzleSetupPassesThemeToRust() throws {
        var setup = GameSetup(info: wordSearchGame, playerName: "A")
        setup.wordSearchTheme = "animals"
        let model = try PuzzleGameModel(setup: setup, store: nil, seed: 73)
        guard case let .wordSearch(_, _, _, theme, _) = model.snapshot.view else {
            Issue.record("expected Word Search view")
            return
        }
        #expect(theme == "animals")
        model.stop()
    }

    @Test func wordSearchSelectionAcceptsEightDirectionsOnly() throws {
        let horizontal = try #require(WordSearchSelection(start: 3, end: 7, cols: 5))
        #expect(horizontal.isStraight)
        let diagonal = try #require(WordSearchSelection(start: 12, end: 0, cols: 5))
        #expect(diagonal.isStraight)
        let bent = try #require(WordSearchSelection(start: 0, end: 7, cols: 5))
        #expect(!bent.isStraight)
        let crossRowSameColumn = try #require(WordSearchSelection(start: 2, end: 7, cols: 5))
        #expect(crossRowSameColumn.isStraight)
        let span = WordView(word: "CAT", found: WordSpan(startRow: 0, startCol: 2, endRow: 2, endCol: 2))
        let board = WordSearchBoardState(rows: 3, cols: 5, letters: [], theme: "animals", words: [span])
        #expect(board.isFound(row: 0, col: 2))
        #expect(board.isFound(row: 1, col: 2))
        #expect(board.isFound(row: 2, col: 2))
        #expect(!board.isFound(row: 1, col: 1))
    }
}
