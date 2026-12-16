package app.gamevault.ui.tictactoe

import app.gamevault.core.Difficulty
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.core.RecordUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResultLineTest {
    private fun record(
        bucket: String,
        before: Int,
        after: Int,
    ) = RecordUpdate(
        bucket = bucket,
        streakBefore = before.toUInt(),
        streakAfter = after.toUInt(),
        newBestTime = false,
        newFewestMoves = false,
        bestTimeMs = null,
        fewestMoves = null,
    )

    private val xo = listOf("X", "O")

    @Test
    fun noRecordNoLine() {
        assertNull(resultLine(null, 0, PlayerResult.WON, null, xo))
    }

    @Test
    fun winExtendsStreakAndFlagsANewBest() {
        assertEquals(ResultLine.Streak(1, 2, newBest = true), resultLine(record("ai:hard", 1, 2), 1, PlayerResult.WON, null, xo))
        // Equal to the old best is not a new best; a single win never is.
        assertEquals(ResultLine.Streak(2, 3, newBest = false), resultLine(record("ai:hard", 2, 3), 3, PlayerResult.WON, null, xo))
        assertEquals(ResultLine.Streak(0, 1, newBest = false), resultLine(record("ai:easy", 0, 1), 0, PlayerResult.WON, null, xo))
    }

    @Test
    fun lossEndsAStreakOnlyWhenThereWasOne() {
        assertEquals(ResultLine.StreakEnded(3), resultLine(record("ai:medium", 3, 0), 3, PlayerResult.LOST, null, xo))
        assertNull(resultLine(record("ai:medium", 0, 0), 3, PlayerResult.LOST, null, xo))
    }

    @Test
    fun localGamesNeverShowAStreak() {
        assertNull(resultLine(record("local", 0, 0), 0, null, null, xo))
    }

    @Test
    fun bucketsMatchTheCore() {
        assertEquals("ai:hard", statsBucket(PlayMode.VS_AI, Difficulty.HARD))
        assertEquals("local", statsBucket(PlayMode.LOCAL, Difficulty.HARD))
    }
}
