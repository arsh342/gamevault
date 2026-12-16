package app.gamevault.ui.puzzle

import org.junit.Assert.assertEquals
import org.junit.Test

class PuzzleClockTest {
    @Test
    fun elapsedClockCanBeInjectedDeterministically() {
        var elapsed = 1_000L
        val clock = { elapsed }

        assertEquals(1_000L, clock())
        elapsed += 1_250L
        assertEquals(2_250L, clock())
    }

    @Test
    fun mismatchDelayMatchesTheRustPuzzleSessionContract() {
        assertEquals(800L, PuzzleViewModel.MISMATCH_VISIBLE_MS)
    }
}
