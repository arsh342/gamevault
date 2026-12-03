package app.gamevault.ui.stats

import app.gamevault.core.StatEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatLabelsTest {
    private fun entry(bucket: String, won: Int = 0, lost: Int = 0, drawn: Int = 0, best: Int = 0, current: Int = 0) = StatEntry(
        bucket = bucket,
        played = (won + lost + drawn).toUInt(),
        won = won.toUInt(),
        lost = lost.toUInt(),
        drawn = drawn.toUInt(),
        currentStreak = current.toUInt(),
        bestStreak = best.toUInt(),
        bestTimeMs = null,
        bestScore = null,
        fewestMoves = null,
    )

    private val xo = listOf("X", "O")

    @Test
    fun vsAiLine() {
        assertEquals("Vs AI · Hard: 3 won, 1 lost, 2 drawn", StatLabels.line(entry("ai:hard", 3, 1, 2), xo))
        assertEquals("Vs AI · Easy: 0 won, 0 lost, 1 drawn", StatLabels.line(entry("ai:easy", drawn = 1), xo))
    }

    @Test
    fun twoPlayerLineUsesSeatLabelsAndPluralisesDraws() {
        assertEquals("Two players: X won 4, O won 2, 1 draw", StatLabels.line(entry("local", 4, 2, 1), xo))
        assertEquals("Two players: X won 0, O won 1, 3 draws", StatLabels.line(entry("local", 0, 1, 3), xo))
        assertEquals("Two players: Red won 1, Yellow won 0, 0 draws", StatLabels.line(entry("local", 1), listOf("Red", "Yellow")))
    }

    @Test
    fun unknownBucketFallsBackToPlayedCount() {
        assertEquals("Daily: 2 played", StatLabels.line(entry("daily", 1, 1), xo))
    }

    @Test
    fun visibleHidesEmptyBucketsAndOrdersThem() {
        val shown = StatLabels.visible(
            listOf(entry("local", 1), entry("ai:hard", 1), entry("ai:medium"), entry("ai:easy", lost = 2)),
        )
        assertEquals(listOf("ai:easy", "ai:hard", "local"), shown.map { it.bucket })
    }

    @Test
    fun streakDetail() {
        assertNull(StatLabels.detail(entry("ai:hard", lost = 1)))
        assertNull(StatLabels.detail(entry("local", 3, best = 3)))
        assertEquals("Best streak 4", StatLabels.detail(entry("ai:easy", 4, 1, best = 4)))
        assertEquals("Current streak 2 · Best streak 4", StatLabels.detail(entry("ai:easy", 6, best = 4, current = 2)))
    }
}
