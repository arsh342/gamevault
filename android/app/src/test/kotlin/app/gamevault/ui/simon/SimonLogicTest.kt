package app.gamevault.ui.simon

import app.gamevault.feedback.FeedbackEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimonLogicTest {
    @Test
    fun padCountsAndTargetsFollowTheCoreLevels() {
        assertEquals(4, SimonViewModel.padCountForLevel(0))
        assertEquals(6, SimonViewModel.padCountForLevel(1))
        assertEquals(8, SimonViewModel.padCountForLevel(2))
        assertEquals(20, SimonViewModel.targetForLevel(0))
        assertEquals(28, SimonViewModel.targetForLevel(1))
        assertEquals(36, SimonViewModel.targetForLevel(2))
        // Out-of-range tiers clamp like the core.
        assertEquals(4, SimonViewModel.padCountForLevel(-1))
        assertEquals(8, SimonViewModel.padCountForLevel(9))
        assertEquals(20, SimonViewModel.targetForLevel(-1))
        assertEquals(36, SimonViewModel.targetForLevel(9))
    }

    @Test
    fun playbackStepsSpeedUpByTierAndIgnoreTierUnderReduceMotion() {
        assertEquals(350L, SimonViewModel.stepMsForLevel(0, reducedMotion = false))
        assertEquals(252L, SimonViewModel.stepMsForLevel(1, reducedMotion = false))
        assertEquals(182L, SimonViewModel.stepMsForLevel(2, reducedMotion = false))
        for (level in 0..2) {
            assertEquals(
                SimonViewModel.REDUCED_STEP_MS,
                SimonViewModel.stepMsForLevel(level, reducedMotion = true),
            )
        }
    }

    @Test
    fun everyPadHasItsOwnTone() {
        val tones = (0..7).map { SimonViewModel.toneForPad(it) }
        assertEquals(8, tones.toSet().size)
        assertEquals(FeedbackEvent.SimonTone0, SimonViewModel.toneForPad(0))
        assertEquals(FeedbackEvent.SimonTone7, SimonViewModel.toneForPad(7))
        assertEquals(FeedbackEvent.SimonTone0, SimonViewModel.toneForPad(99))
    }

    @Test
    fun padRowsAreTwoRowsAscending() {
        assertEquals(listOf(listOf(0, 1), listOf(2, 3)), SimonViewModel.padRows(4))
        assertEquals(listOf(listOf(0, 1, 2), listOf(3, 4, 5)), SimonViewModel.padRows(6))
        assertEquals(listOf(listOf(0, 1, 2, 3), listOf(4, 5, 6, 7)), SimonViewModel.padRows(8))
        for (count in listOf(4, 6, 8)) {
            assertTrue(SimonViewModel.padRows(count).flatten() == (0 until count).toList())
        }
    }
}
