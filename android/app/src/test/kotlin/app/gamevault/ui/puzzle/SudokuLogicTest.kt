package app.gamevault.ui.puzzle

import org.junit.Assert.assertEquals
import org.junit.Test

class SudokuLogicTest {
    @Test
    fun decodesPencilNoteMaskIntoDigits() {
        assertEquals(listOf(1, 3, 9), SudokuLogic.notes(0b100000101u.toUShort()))
        assertEquals(emptyList<Int>(), SudokuLogic.notes(0u))
    }

    @Test
    fun decodesRemainingCountsFromGeneratedByteArrayValues() {
        assertEquals(
            listOf(3, 0, 8, 1, 2, 0, 9, 4, 1),
            SudokuLogic.remainingCounts(byteArrayOf(3, 0, 8, 1, 2, 0, 9, 4, 1)),
        )
    }

    @Test
    fun describesCellPositionAndStateForAccessibility() {
        assertEquals(
            SudokuLogic.CellText(app.gamevault.R.string.sudoku_cell_digit_given, 2, 4, 7),
            SudokuLogic.cellDescription(1, 3, 7, true, false, 0u),
        )
        assertEquals(
            SudokuLogic.CellText(app.gamevault.R.string.sudoku_cell_empty, 1, 1),
            SudokuLogic.cellDescription(0, 0, 0, false, false, 0u),
        )
        assertEquals(
            SudokuLogic.CellText(app.gamevault.R.string.sudoku_cell_notes, 3, 2, "2, 5"),
            SudokuLogic.cellDescription(2, 1, 0, false, false, 0b10010u.toUShort()),
        )
        assertEquals(
            SudokuLogic.CellText(app.gamevault.R.string.sudoku_cell_digit_incorrect, 1, 3, 4),
            SudokuLogic.cellDescription(0, 2, 4, false, true, 0u),
        )
        assertEquals(
            SudokuLogic.CellText(app.gamevault.R.string.cell_description, 1, 1, "5"),
            SudokuLogic.cellDescription(0, 0, 5, false, false, 0u),
        )
    }
}
