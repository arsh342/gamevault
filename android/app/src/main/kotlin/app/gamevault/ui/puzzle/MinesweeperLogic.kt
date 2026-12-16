package app.gamevault.ui.puzzle

import androidx.annotation.StringRes
import app.gamevault.R
import app.gamevault.core.MineCell

/** Presentation helpers for accessible Minesweeper cell descriptions. */
object MinesweeperLogic {
    fun canToggleMark(cell: MineCell): Boolean = cell == MineCell.Hidden || cell == MineCell.Flagged || cell == MineCell.Questioned

    /** A localisable cell description: a string resource plus its arguments, resolved at composition. */
    data class CellDescription(
        @StringRes val resId: Int,
        val args: List<Any>,
    )

    fun cellDescriptionRes(
        row: Int,
        col: Int,
        cell: MineCell,
    ): CellDescription {
        val position = listOf<Any>(row + 1, col + 1)
        return when (cell) {
            MineCell.Hidden -> CellDescription(R.string.minesweeper_cell_hidden, position)

            MineCell.Flagged -> CellDescription(R.string.minesweeper_cell_flag, position)

            MineCell.Questioned -> CellDescription(R.string.minesweeper_cell_question_mark, position)

            is MineCell.Revealed -> {
                if (cell.adjacent.toInt() == 0) {
                    CellDescription(R.string.minesweeper_cell_clear, position)
                } else {
                    CellDescription(R.string.minesweeper_cell_adjacent_mines, position + cell.adjacent.toInt())
                }
            }

            MineCell.Mine -> CellDescription(R.string.minesweeper_cell_mine, position)

            MineCell.Exploded -> CellDescription(R.string.minesweeper_cell_exploded_mine, position)

            MineCell.WrongFlag -> CellDescription(R.string.minesweeper_cell_incorrect_flag, position)
        }
    }
}
