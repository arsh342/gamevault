package app.gamevault.ui.puzzle

import app.gamevault.core.WordSpan
import org.junit.Assert.assertEquals
import org.junit.Test

class WordSearchLogicTest {
    @Test
    fun selectsCellsAlongRowsColumnsAndBothDiagonals() {
        assertEquals(listOf(5, 6, 7), WordSearchLogic.lineIndices(1, 1, 1, 3, rows = 4, cols = 4))
        assertEquals(listOf(1, 5, 9), WordSearchLogic.lineIndices(0, 1, 2, 1, rows = 4, cols = 4))
        assertEquals(listOf(0, 5, 10), WordSearchLogic.lineIndices(0, 0, 2, 2, rows = 4, cols = 4))
        assertEquals(listOf(3, 6, 9), WordSearchLogic.lineIndices(0, 3, 2, 1, rows = 4, cols = 4))
    }

    @Test
    fun rejectsNonStraightAndOutOfBoundsSelections() {
        assertEquals(null, WordSearchLogic.lineIndices(0, 0, 2, 1, rows = 4, cols = 4))
        assertEquals(null, WordSearchLogic.lineIndices(0, 0, 4, 0, rows = 4, cols = 4))
    }

    @Test
    fun dragOffsetMapsToCellInsideGridWhenThereAreNoGaps() {
        assertEquals(0 to 0, WordSearchLogic.gridCell(0f, 0f, 400f, 400f, 10, 10, 0f))
        assertEquals(5 to 5, WordSearchLogic.gridCell(220f, 220f, 400f, 400f, 10, 10, 0f))
    }

    @Test
    fun dragOffsetAccountsForInterCellGaps() {
        assertEquals(0 to 1, WordSearchLogic.gridCell(42f, 10f, 410f, 410f, 10, 10, 1f))
        assertEquals(9 to 9, WordSearchLogic.gridCell(409f, 409f, 410f, 410f, 10, 10, 1f))
    }

    @Test
    fun foundSpanUsesTheSameRowMajorIndexing() {
        assertEquals(listOf(5, 10, 15), WordSearchLogic.spanIndices(WordSpan(1u, 1u, 3u, 3u), rows = 4, cols = 4))
    }
}
