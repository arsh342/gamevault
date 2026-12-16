package app.gamevault.ui.puzzle

import app.gamevault.R
import app.gamevault.core.CardState
import app.gamevault.core.MemoryCard
import app.gamevault.core.PuzzleMode
import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryLogicTest {
    @Test
    fun accessibleDescriptionExplainsHiddenFaceUpAndMatchedCards() {
        val faceDown = MemoryLogic.cardDescriptionRes(0, MemoryCard(null, CardState.FACE_DOWN, null))
        assertEquals(R.string.memory_card_face_down, faceDown.resId)
        assertEquals(listOf<Any>(1), faceDown.args)

        val faceUp = MemoryLogic.cardDescriptionRes(1, MemoryCard(0u, CardState.FACE_UP, null))
        assertEquals(R.string.memory_card_revealed_symbol, faceUp.resId)
        assertEquals(2, faceUp.args[0])
        assertEquals(MemoryLogic.symbol(0u), faceUp.args[1])

        val matched = MemoryLogic.cardDescriptionRes(2, MemoryCard(1u, CardState.MATCHED, 0u))
        assertEquals(R.string.memory_card_matched_symbol, matched.resId)
        assertEquals(3, matched.args[0])
        assertEquals(MemoryLogic.symbol(1u), matched.args[1])
    }

    @Test
    fun twoPlayerMatchedCardNamesThePlayerWhoMatchedIt() {
        val names = listOf("Alice", "Bob")
        val matchedByFirst =
            MemoryLogic.cardDescriptionRes(
                2,
                MemoryCard(1u, CardState.MATCHED, 0u),
                mode = PuzzleMode.TWO_PLAYER,
                names = names,
            )
        assertEquals(R.string.memory_card_matched_symbol_by, matchedByFirst.resId)
        assertEquals(listOf<Any>(3, MemoryLogic.symbol(1u), "Alice"), matchedByFirst.args)

        val matchedBySecond =
            MemoryLogic.cardDescriptionRes(
                4,
                MemoryCard(2u, CardState.MATCHED, 1u),
                mode = PuzzleMode.TWO_PLAYER,
                names = names,
            )
        assertEquals(R.string.memory_card_matched_symbol_by, matchedBySecond.resId)
        assertEquals(listOf<Any>(5, MemoryLogic.symbol(2u), "Bob"), matchedBySecond.args)

        val matchedWithoutSymbol =
            MemoryLogic.cardDescriptionRes(
                0,
                MemoryCard(null, CardState.MATCHED, 1u),
                mode = PuzzleMode.TWO_PLAYER,
                names = names,
            )
        assertEquals(R.string.memory_card_matched_by, matchedWithoutSymbol.resId)
        assertEquals(listOf<Any>(1, "Bob"), matchedWithoutSymbol.args)
    }

    @Test
    fun twoPlayerMatchedCardFallsBackWhenNameOrOwnerMissing() {
        val noName =
            MemoryLogic.cardDescriptionRes(
                2,
                MemoryCard(1u, CardState.MATCHED, 0u),
                mode = PuzzleMode.TWO_PLAYER,
                names = emptyList(),
            )
        assertEquals(R.string.memory_card_matched_symbol, noName.resId)
        assertEquals(listOf<Any>(3, MemoryLogic.symbol(1u)), noName.args)

        val noOwner =
            MemoryLogic.cardDescriptionRes(
                2,
                MemoryCard(1u, CardState.MATCHED, null),
                mode = PuzzleMode.TWO_PLAYER,
                names = listOf("Alice", "Bob"),
            )
        assertEquals(R.string.memory_card_matched_symbol, noOwner.resId)
    }
}
