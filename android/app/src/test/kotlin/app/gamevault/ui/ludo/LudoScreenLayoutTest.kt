package app.gamevault.ui.ludo

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test

class LudoScreenLayoutTest {
    @Test
    fun rotatedBoardOverlaysUseVisualBoundsInsteadOfTransformedOrigin() {
        val visualCenter = Offset(350f, 550f)
        val sidePx = 500f

        val topLeft = boardTopLeftFromCenter(visualCenter, sidePx)

        assertEquals(100f, topLeft.x, 0f)
        assertEquals(300f, topLeft.y, 0f)
    }
}
