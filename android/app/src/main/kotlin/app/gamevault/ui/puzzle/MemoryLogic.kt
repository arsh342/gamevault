package app.gamevault.ui.puzzle

import androidx.annotation.StringRes
import app.gamevault.R
import app.gamevault.core.CardState
import app.gamevault.core.MemoryCard
import app.gamevault.core.PuzzleMode

/** Presentation helpers for accessible Memory Match card descriptions. */
object MemoryLogic {
    private val symbols =
        listOf(
            "🍎",
            "🍌",
            "🍇",
            "🍉",
            "🍓",
            "🍒",
            "🍍",
            "🥝",
            "🥥",
            "🥑",
            "🍅",
            "🌽",
            "🥕",
            "🥦",
            "🌶️",
            "🥔",
            "🍋",
            "🍐",
            "🍑",
            "🍊",
            "🫐",
            "🥭",
            "🍈",
            "🫒",
            "🧅",
            "🍄",
            "🍞",
            "🧀",
            "🍆",
            "🥒",
            "🥬",
            "🎃",
        )

    fun symbol(symbol: UByte?): String = symbol?.toInt()?.let(symbols::getOrNull) ?: "?"

    /** A localisable card description: a string resource plus its arguments, resolved at composition. */
    data class CardDescription(
        @StringRes val resId: Int,
        val args: List<Any>,
    )

    fun cardDescriptionRes(
        index: Int,
        card: MemoryCard,
        mode: PuzzleMode = PuzzleMode.SOLO,
        names: List<String> = emptyList(),
    ): CardDescription = when (card.state) {
        CardState.FACE_DOWN -> CardDescription(R.string.memory_card_face_down, listOf(index + 1))

        CardState.FACE_UP -> card.symbol?.let { sym ->
            CardDescription(R.string.memory_card_revealed_symbol, listOf(index + 1, symbol(sym)))
        } ?: CardDescription(R.string.memory_card_revealed, listOf(index + 1))

        CardState.MATCHED -> {
            val ownerName =
                if (mode == PuzzleMode.TWO_PLAYER) {
                    card.matchedBy?.toInt()?.let { owner ->
                        names.getOrNull(owner)?.takeIf { it.isNotBlank() }
                    }
                } else {
                    null
                }
            val sym = card.symbol
            when {
                ownerName != null && sym != null ->
                    CardDescription(
                        R.string.memory_card_matched_symbol_by,
                        listOf(index + 1, symbol(sym), ownerName),
                    )

                ownerName != null ->
                    CardDescription(R.string.memory_card_matched_by, listOf(index + 1, ownerName))

                sym != null ->
                    CardDescription(R.string.memory_card_matched_symbol, listOf(index + 1, symbol(sym)))

                else -> CardDescription(R.string.memory_card_matched, listOf(index + 1))
            }
        }
    }
}
