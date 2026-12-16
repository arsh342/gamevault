package app.gamevault.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pattern overlay for a face-down card, die or domino back: diagonal
 * crosshatch lines clipped to a rounded rect, plus a centre diamond emblem
 * (outline with a dot) unless [showEmblem] is false (e.g. behind a stock
 * count). Drawn with [Canvas] over the caller's existing solid back colour
 * and inner border, so it stays crisp at any size and the back keeps its
 * colour identity.
 *
 * Semantics are cleared here: callers own the `contentDescription`
 * (face-down card / opponent die …) on their surrounding surface, so this
 * composable must not add its own semantics node.
 */
@Composable
fun BackPattern(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 7.dp,
    showEmblem: Boolean = true,
) {
    Canvas(modifier.clearAndSetSemantics {}) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas
        val corner = cornerRadius.toPx()
        val clip = Path().apply {
            addRoundRect(RoundRect(0f, 0f, width, height, CornerRadius(corner, corner)))
        }
        val lineColor = Color.White.copy(alpha = 0.12f)
        val lineWidth = 1.dp.toPx()
        val spacing = 10.dp.toPx()
        clipPath(clip) {
            // Diagonal crosshatch: both 45-degree families, 10dp apart.
            var offset = -height
            while (offset < width) {
                drawLine(lineColor, Offset(offset, 0f), Offset(offset + height, height), lineWidth)
                offset += spacing
            }
            offset = 0f
            while (offset < width + height) {
                drawLine(lineColor, Offset(offset, 0f), Offset(offset - height, height), lineWidth)
                offset += spacing
            }
            if (showEmblem) {
                // Centre emblem: diamond outline (~28% of the smaller side)
                // with a filled dot, in white at 0.9 alpha.
                val centreX = width / 2f
                val centreY = height / 2f
                val half = size.minDimension * 0.14f
                val diamond = Path().apply {
                    moveTo(centreX, centreY - half)
                    lineTo(centreX + half, centreY)
                    lineTo(centreX, centreY + half)
                    lineTo(centreX - half, centreY)
                    close()
                }
                drawPath(
                    path = diamond,
                    color = Color.White.copy(alpha = 0.9f),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.9f),
                    radius = size.minDimension * 0.035f,
                    center = Offset(centreX, centreY),
                )
            }
        }
    }
}
