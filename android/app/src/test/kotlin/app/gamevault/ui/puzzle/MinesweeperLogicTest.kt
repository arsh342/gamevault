package app.gamevault.ui.puzzle

import app.gamevault.R
import app.gamevault.core.MineCell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinesweeperLogicTest {
    @Test
    fun accessibleCellDescriptionNamesCellContents() {
        val hidden = MinesweeperLogic.cellDescriptionRes(1, 2, MineCell.Hidden)
        assertEquals(R.string.minesweeper_cell_hidden, hidden.resId)
        assertEquals(listOf<Any>(2, 3), hidden.args)

        val flag = MinesweeperLogic.cellDescriptionRes(0, 0, MineCell.Flagged)
        assertEquals(R.string.minesweeper_cell_flag, flag.resId)
        assertEquals(listOf<Any>(1, 1), flag.args)

        val adjacent = MinesweeperLogic.cellDescriptionRes(2, 3, MineCell.Revealed(2u))
        assertEquals(R.string.minesweeper_cell_adjacent_mines, adjacent.resId)
        assertEquals(listOf<Any>(3, 4, 2), adjacent.args)

        val exploded = MinesweeperLogic.cellDescriptionRes(0, 1, MineCell.Exploded)
        assertEquals(R.string.minesweeper_cell_exploded_mine, exploded.resId)
        assertEquals(listOf<Any>(1, 2), exploded.args)
    }

    @Test
    fun revealedZeroIsDescribedAsClear() {
        val clear = MinesweeperLogic.cellDescriptionRes(0, 0, MineCell.Revealed(0u))
        assertEquals(R.string.minesweeper_cell_clear, clear.resId)
        assertEquals(listOf<Any>(1, 1), clear.args)
    }

    @Test
    fun hiddenCellCanBeMarkedAndFlaggedCellCanBeUnmarked() {
        assertTrue(MinesweeperLogic.canToggleMark(MineCell.Hidden))
        assertTrue(MinesweeperLogic.canToggleMark(MineCell.Flagged))
    }

    @Test
    fun existingQuestionMarkCanBeClearedEvenWhenQuestionMarksAreDisabled() {
        assertTrue(MinesweeperLogic.canToggleMark(MineCell.Questioned))
        assertFalse(MinesweeperLogic.canToggleMark(MineCell.Revealed(1u)))
    }
}
