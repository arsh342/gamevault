package app.gamevault.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp

/**
 * A crisp vector-drawn die face, replacing the low-resolution dice PNGs
 * (104x120px canvases with ~63px bodies, which blur ~4x when scaled up to
 * e.g. 96dp on a high-density screen). Drawn with [Canvas], so the face,
 * border and pips stay sharp at any size.
 *
 * The palette is fixed on purpose and must not be tokenised: a die is a
 * physical white object in both light and dark themes, so the white body
 * and near-black pips stay the same regardless of the app theme.
 *
 * Semantics are cleared here: callers own the `contentDescription`
 * (die showing N / kept / selected …) on their surrounding box, so this
 * composable must not add its own semantics node.
 */
@Composable
fun DiceFace(face: Int, modifier: Modifier = Modifier) {
    Canvas(modifier.clearAndSetSemantics {}) {
        val extent = size.minDimension
        if (extent <= 0f) return@Canvas
        val corner = CornerRadius(extent * 0.18f, extent * 0.18f)
        // White body, slightly darker at the bottom.
        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color(0xFFFFFFFF), Color(0xFFE9E9EE)),
                startY = 0f,
                endY = size.height,
            ),
            cornerRadius = corner,
        )
        // 1dp edge, inset by half the stroke so it is not clipped.
        val strokeWidth = 1.dp.toPx()
        drawRoundRect(
            color = Color(0xFF000000).copy(alpha = 0.18f),
            topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f),
            size = Size(size.width - strokeWidth, size.height - strokeWidth),
            cornerRadius = corner,
            style = Stroke(width = strokeWidth),
        )
        val pipRadius = extent * 0.09f
        for ((fx, fy) in pipPositions(face.coerceIn(1, 6))) {
            drawCircle(
                color = Color(0xFF17171C),
                radius = pipRadius,
                center = Offset(size.width * fx, size.height * fy),
            )
        }
    }
}

/** Standard pip layouts as (x, y) fractions of the die size. */
private fun pipPositions(face: Int): List<Pair<Float, Float>> {
    val lo = 0.28f
    val mid = 0.5f
    val hi = 0.72f
    return when (face) {
        1 -> listOf(mid to mid)
        2 -> listOf(lo to lo, hi to hi)
        3 -> listOf(lo to lo, mid to mid, hi to hi)
        4 -> listOf(lo to lo, hi to lo, lo to hi, hi to hi)
        5 -> listOf(lo to lo, hi to lo, mid to mid, lo to hi, hi to hi)
        else -> listOf(
            lo to lo, hi to lo,
            lo to mid, hi to mid,
            lo to hi, hi to hi,
        )
    }
}
