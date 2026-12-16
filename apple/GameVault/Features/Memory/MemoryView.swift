import SwiftUI

/// Memory Match backed by the Rust PuzzleSession.
struct MemoryView: View {
    @Bindable var model: PuzzleGameModel
    var onChangeSetup: () -> Void = {}

    @Environment(\.hapticsEnabled) private var haptics

    private var state: MemoryBoardState {
        guard case let .memory(rows, cols, cards, currentPlayer, scores, pairsLeft, mismatchPending) = model.snapshot.view else {
            return .empty
        }
        return MemoryBoardState(rows: Int(rows), cols: Int(cols), cards: cards,
                                currentPlayer: Int(currentPlayer), scores: scores.map(Int.init),
                                pairsLeft: Int(pairsLeft), mismatchPending: mismatchPending)
    }

    var body: some View {
        let board = state
        PuzzleGameScreen(model: model, onChangeSetup: onChangeSetup) {
            VStack(spacing: Tokens.Space.m) {
                HStack(spacing: Tokens.Space.m) {
                    scoreLabel(player: 0, score: board.scores.indices.contains(0) ? board.scores[0] : 0,
                               active: board.currentPlayer == 0)
                    if model.setup.puzzleMode == .twoPlayer {
                        scoreLabel(player: 1, score: board.scores.indices.contains(1) ? board.scores[1] : 0,
                                   active: board.currentPlayer == 1)
                    }
                    Spacer(minLength: 0)
                    Text("\(board.pairsLeft) pairs left")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(Tokens.Palette.textSecondary)
                }

                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: Tokens.Space.s), count: max(board.cols, 1)),
                          spacing: Tokens.Space.s) {
                    ForEach(board.cards.indices, id: \.self) { index in
                        MemoryCardView(
                            index: index,
                            card: board.cards[index],
                            enabled: model.acceptsInput && !board.mismatchPending,
                            onTap: { model.act(.memoryFlip(index: UInt8(index))) }
                        )
                    }
                }
                .padding(Tokens.Space.xs)

                if board.mismatchPending {
                    Text("No match — switching turns")
                        .font(.caption)
                        .foregroundStyle(Tokens.Palette.textSecondary)
                        .accessibilityAddTraits(.updatesFrequently)
                }
            }
        }
        .gvHaptic(.selection, trigger: model.feedback?.id, enabled: haptics)
    }

    private func scoreLabel(player: Int, score: Int, active: Bool) -> some View {
        HStack(spacing: Tokens.Space.xs) {
            Text(model.setup.puzzleMode == .solo ? "Pairs" : "P\(player + 1)")
                .font(.caption)
                .foregroundStyle(Tokens.Palette.textSecondary)
            Text("\(score)")
                .font(.headline.monospacedDigit())
                .foregroundStyle(active ? Tokens.Palette.brand : Tokens.Palette.textPrimary)
        }
        .padding(.horizontal, Tokens.Space.s)
        .padding(.vertical, Tokens.Space.xs)
        .background(active ? Tokens.Palette.surfaceRaised : Tokens.Palette.surface, in: Capsule())
        .accessibilityElement(children: .combine)
        .accessibilityLabel(Text("\(model.setup.puzzleMode == .solo ? "Pairs found" : "Player \(player + 1) pairs"), \(score)"))
    }
}

struct MemoryBoardState {
    let rows: Int
    let cols: Int
    let cards: [MemoryCard]
    let currentPlayer: Int
    let scores: [Int]
    let pairsLeft: Int
    let mismatchPending: Bool

    static let empty = MemoryBoardState(rows: 0, cols: 0, cards: [], currentPlayer: 0,
                                        scores: [0, 0], pairsLeft: 0, mismatchPending: false)
}

enum MemoryCardPresentation {
    static func label(for card: MemoryCard, index: Int) -> String {
        switch card.state {
        case .faceDown: "Card \(index + 1), face down"
        case .faceUp: "Card \(index + 1), \(symbol(for: card.symbol))"
        case .matched: "Card \(index + 1), matched"
        }
    }

    private static let symbols: [(name: String, emoji: String)] = [
        ("apple", "🍎"), ("banana", "🍌"), ("grapes", "🍇"), ("watermelon", "🍉"),
        ("strawberry", "🍓"), ("cherries", "🍒"), ("pineapple", "🍍"), ("kiwi", "🥝"),
        ("coconut", "🥥"), ("avocado", "🥑"), ("tomato", "🍅"), ("corn", "🌽"),
        ("carrot", "🥕"), ("broccoli", "🥦"), ("pepper", "🌶️"), ("potato", "🥔"),
        ("lemon", "🍋"), ("pear", "🍐"), ("peach", "🍑"), ("orange", "🍊"),
        ("blueberry", "🫐"), ("mango", "🥭"), ("melon", "🍈"), ("plum", "🫒"),
        ("onion", "🧅"), ("mushroom", "🍄"), ("bread", "🍞"), ("cheese", "🧀"),
        ("eggplant", "🍆"), ("cucumber", "🥒"), ("lettuce", "🥬"), ("pumpkin", "🎃"),
    ]

    static func symbol(for symbol: UInt8?) -> String {
        guard let symbol, symbols.indices.contains(Int(symbol)) else { return "Unknown symbol" }
        return symbols[Int(symbol)].name
    }

    static func emoji(for symbol: UInt8?) -> String {
        guard let symbol, symbols.indices.contains(Int(symbol)) else { return "?" }
        return symbols[Int(symbol)].emoji
    }
}

private struct MemoryCardView: View {
    let index: Int
    let card: MemoryCard
    let enabled: Bool
    let onTap: () -> Void

    private var isFaceUp: Bool { card.state != .faceDown }
    private var isMatched: Bool { card.state == .matched }

    var body: some View {
        Button(action: onTap) {
            ZStack {
                RoundedRectangle(cornerRadius: Tokens.Radius.m)
                    .fill(isMatched ? Tokens.Palette.success.opacity(0.2) : isFaceUp ? Tokens.Palette.surface : Tokens.Palette.surfaceRaised)
                    .overlay {
                        RoundedRectangle(cornerRadius: Tokens.Radius.m)
                            .strokeBorder(isMatched ? Tokens.Palette.success : Tokens.Palette.border, lineWidth: 1)
                    }
                if isFaceUp {
                    Text(symbolText)
                        .font(.title2)
                        .accessibilityHidden(true)
                } else {
                    Image(systemName: "square.grid.2x2.fill")
                        .font(.title3)
                        .foregroundStyle(Tokens.Palette.textTertiary)
                        .accessibilityHidden(true)
                }
            }
            .aspectRatio(1, contentMode: .fit)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled || card.state != .faceDown)
        .accessibilityLabel(Text(MemoryCardPresentation.label(for: card, index: index)))
        .accessibilityHint(Text(card.state == .faceDown ? "Flip this card" : "Card is already showing"))
    }

    private var symbolText: String {
        MemoryCardPresentation.emoji(for: card.symbol)
    }
}
