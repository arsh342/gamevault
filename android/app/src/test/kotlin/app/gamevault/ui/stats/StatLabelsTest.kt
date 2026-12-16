package app.gamevault.ui.stats

import app.gamevault.core.StatEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatLabelsTest {
    private fun entry(
        bucket: String,
        won: Int = 0,
        lost: Int = 0,
        drawn: Int = 0,
        best: Int = 0,
        current: Int = 0,
    ) = StatEntry(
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
        assertEquals(
            StatLabels.LineData(StatLabels.Title.VsAi("Hard"), StatLabels.Summary.VsAi(3, 1, 2)),
            StatLabels.line(entry("ai:hard", 3, 1, 2), xo),
        )
        assertEquals(
            StatLabels.LineData(StatLabels.Title.VsAi("Easy"), StatLabels.Summary.VsAi(0, 0, 1)),
            StatLabels.line(entry("ai:easy", drawn = 1), xo),
        )
    }

    @Test
    fun twoPlayerLineUsesSeatLabels() {
        assertEquals(
            StatLabels.LineData(
                StatLabels.Title.TwoPlayers,
                StatLabels.Summary.Local("X", 4, "O", 2, 1),
            ),
            StatLabels.line(entry("local", 4, 2, 1), xo),
        )
        assertEquals(
            StatLabels.LineData(
                StatLabels.Title.TwoPlayers,
                StatLabels.Summary.Local("X", 0, "O", 1, 3),
            ),
            StatLabels.line(entry("local", 0, 1, 3), xo),
        )
        assertEquals(
            StatLabels.LineData(
                StatLabels.Title.TwoPlayers,
                StatLabels.Summary.Local("Red", 1, "Yellow", 0, 0),
            ),
            StatLabels.line(entry("local", 1), listOf("Red", "Yellow")),
        )
    }

    @Test
    fun soloLocalBucketUsesPlayedSummaryNotTwoPlayers() {
        // 1-seat solo games (e.g. EmojiGuess) record in the "local" bucket
        // but have no second seat (catalog seatLabels empty/short): render a
        // played count, never fabricated "Player 1 won 0, Player 2 won 1".
        assertEquals(
            StatLabels.Summary.Played(1),
            StatLabels.summary(entry("local", lost = 1), emptyList()),
        )
        assertEquals(
            StatLabels.Summary.Played(3),
            StatLabels.summary(entry("local", won = 2, drawn = 1), listOf("Player 1")),
        )
        assertEquals(
            StatLabels.LineData(StatLabels.Title.Other("Local"), StatLabels.Summary.Played(1)),
            StatLabels.line(entry("local", lost = 1), emptyList()),
        )
    }

    @Test
    fun unknownBucketFallsBackToPlayedCount() {
        assertEquals(
            StatLabels.LineData(StatLabels.Title.Other("Daily"), StatLabels.Summary.Played(2)),
            StatLabels.line(entry("daily", 1, 1), xo),
        )
    }

    @Test
    fun visibleHidesEmptyBucketsAndOrdersThem() {
        val shown =
            StatLabels.visible(
                listOf(entry("local", 1), entry("ai:hard", 1), entry("ai:medium"), entry("ai:easy", lost = 2)),
            )
        assertEquals(listOf("ai:easy", "ai:hard", "local"), shown.map { it.bucket })
    }

    @Test
    fun streakDetail() {
        assertNull(StatLabels.detail(entry("ai:hard", lost = 1)))
        assertNull(StatLabels.detail(entry("local", 3, best = 3)))
        assertEquals(StatLabels.Detail(null, 4), StatLabels.detail(entry("ai:easy", 4, 1, best = 4)))
        assertEquals(StatLabels.Detail(2, 4), StatLabels.detail(entry("ai:easy", 6, best = 4, current = 2)))
    }
}
