package app.gamevault.ui.puzzle

import app.gamevault.core.WordSpan

/** Coordinate helpers for rendering and selecting straight Word Search lines. */
object WordSearchLogic {
    fun gridCell(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        rows: Int,
        cols: Int,
        gap: Float,
    ): Pair<Int, Int>? {
        if (width <= 0f || height <= 0f || rows <= 0 || cols <= 0 || gap < 0f) return null
        if (x < 0f || y < 0f || x >= width || y >= height) return null

        fun index(
            position: Float,
            extent: Float,
            count: Int,
        ): Int? {
            val cellExtent = (extent - gap * (count - 1)) / count
            if (cellExtent <= 0f) return null
            val stride = cellExtent + gap
            val candidate = (position / stride).toInt().coerceIn(0, count - 1)
            if (position - candidate * stride >= cellExtent) return null
            return candidate
        }

        val col = index(x, width, cols) ?: return null
        val row = index(y, height, rows) ?: return null
        return row to col
    }

    fun lineIndices(
        startRow: Int,
        startCol: Int,
        endRow: Int,
        endCol: Int,
        rows: Int,
        cols: Int,
    ): List<Int>? {
        if (rows <= 0 || cols <= 0) return null
        if (startRow !in 0 until rows || endRow !in 0 until rows ||
            startCol !in 0 until cols || endCol !in 0 until cols
        ) {
            return null
        }

        val rowDelta = endRow - startRow
        val colDelta = endCol - startCol
        if (rowDelta == 0 && colDelta == 0) return listOf(startRow * cols + startCol)
        if (rowDelta != 0 && colDelta != 0 && kotlin.math.abs(rowDelta) != kotlin.math.abs(colDelta)) return null

        val steps = maxOf(kotlin.math.abs(rowDelta), kotlin.math.abs(colDelta))
        val rowStep = rowDelta.compareTo(0)
        val colStep = colDelta.compareTo(0)
        return (0..steps).map { step ->
            (startRow + rowStep * step) * cols + startCol + colStep * step
        }
    }

    fun spanIndices(
        span: WordSpan,
        rows: Int,
        cols: Int,
    ): List<Int>? = lineIndices(span.startRow.toInt(), span.startCol.toInt(), span.endRow.toInt(), span.endCol.toInt(), rows, cols)
}
