package app.gamevault.ui.puzzle

import androidx.annotation.StringRes
import app.gamevault.R

/** Pure presentation helpers for translating Sudoku snapshot values into accessible cell text. */
object SudokuLogic {
    /** A format string resource plus its arguments, resolved at composition. */
    class CellText(@StringRes val resId: Int, vararg val args: Any) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is CellText) return false
            return resId == other.resId && args.contentEquals(other.args)
        }

        override fun hashCode(): Int = 31 * resId + args.contentHashCode()
    }

    fun remainingCounts(values: ByteArray): List<Int> = values.map(Byte::toInt)

    fun notes(mask: UShort): List<Int> = (1..9).filter { digit -> (mask.toInt() and (1 shl (digit - 1))) != 0 }

    fun cellDescription(
        row: Int,
        col: Int,
        value: Int,
        given: Boolean,
        wrong: Boolean,
        noteMask: UShort,
    ): CellText {
        val r = row + 1
        val c = col + 1
        if (value != 0) {
            return when {
                given && wrong -> CellText(R.string.sudoku_cell_digit_given_incorrect, r, c, value)
                given -> CellText(R.string.sudoku_cell_digit_given, r, c, value)
                wrong -> CellText(R.string.sudoku_cell_digit_incorrect, r, c, value)
                else -> CellText(R.string.cell_description, r, c, value.toString())
            }
        }
        val cellNotes = notes(noteMask)
        return if (cellNotes.isEmpty()) {
            CellText(R.string.sudoku_cell_empty, r, c)
        } else {
            CellText(R.string.sudoku_cell_notes, r, c, cellNotes.joinToString())
        }
    }
}
