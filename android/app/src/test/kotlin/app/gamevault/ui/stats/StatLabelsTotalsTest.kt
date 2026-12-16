package app.gamevault.ui.stats

import app.gamevault.core.StatEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatLabelsTotalsTest {
    private fun entry(
        bucket: String,
        won: Int,
        lost: Int,
        drawn: Int,
    ) = StatEntry(
        bucket = bucket,
        played = (won + lost + drawn).toUInt(),
        won = won.toUInt(),
        lost = lost.toUInt(),
        drawn = drawn.toUInt(),
        currentStreak = 0u,
        bestStreak = 0u,
        bestTimeMs = null,
        bestScore = null,
        fewestMoves = null,
    )

    @Test
    fun totalsSumEveryBucket() {
        assertEquals(Triple(5, 2, 3), StatLabels.totals(listOf(entry("ai:easy", 3, 1, 1), entry("local", 2, 2, 1))))
    }

    @Test
    fun winRateCountsOnlyAiGamesAndRounds() {
        assertEquals(67, StatLabels.aiWinRate(listOf(entry("ai:easy", 2, 1, 0), entry("local", 0, 5, 0))))
        assertNull(StatLabels.aiWinRate(listOf(entry("local", 1, 0, 0))))
    }
}
