package app.gamevault.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import app.gamevault.ui.theme.Tokens

/*
 * Paper-cut drawing: every object is a flat shape with a darker copy of itself
 * (the lip) just below it and a thin white highlight along its top edge. No
 * gradients, no textures (DESIGN_LANGUAGE.md §5–6).
 */

/** Draws [path] as a tactile object: lip [depth] px below, face, then a top-edge highlight. */
fun DrawScope.drawTactile(
    path: Path,
    face: Color,
    lip: Color,
    depth: Float,
    highlight: Boolean = true,
) {
    if (depth > 0f) translate(top = depth) { drawPath(path, lip) }
    drawPath(path, face)
    if (highlight) {
        val h = (depth * 0.28f).coerceIn(1f, 3f)
        val shifted = Path().apply { addPath(path, Offset(0f, h)) }
        val rim = Path().apply { op(path, shifted, PathOperation.Difference) }
        drawPath(rim, Color.White.copy(alpha = Tokens.Tactile.highlightOpacity * 1.6f))
    }
}

fun roundRectPath(
    rect: Rect,
    radius: Float,
): Path = Path().apply { addRoundRect(RoundRect(rect, CornerRadius(radius, radius))) }

fun circlePath(
    center: Offset,
    radius: Float,
): Path = Path().apply { addOval(Rect(center, radius)) }

/** A ring (an O piece): outer circle minus the inner one. */
fun ringPath(
    center: Offset,
    outer: Float,
    inner: Float,
): Path = Path().apply { op(circlePath(center, outer), circlePath(center, inner), PathOperation.Difference) }

/** An X piece: two rounded bars crossed at 45°, as one outline. */
fun crossPath(
    center: Offset,
    size: Float,
    thickness: Float,
): Path {
    val half = size / 2f
    val bar = Rect(center.x - half, center.y - thickness / 2, center.x + half, center.y + thickness / 2)
    val a = roundRectPath(bar, thickness / 2).rotated(45f, center)
    val b = roundRectPath(bar, thickness / 2).rotated(-45f, center)
    return Path().apply { op(a, b, PathOperation.Union) }
}

/** A closed polygon through [points]. */
fun polygonPath(points: List<Offset>): Path = Path().apply {
    moveTo(points[0].x, points[0].y)
    for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
    close()
}

/** Returns a copy of this path rotated by [degrees] around [pivot]. */
fun Path.rotated(
    degrees: Float,
    pivot: Offset,
): Path {
    if (degrees == 0f) return this
    val m =
        Matrix().apply {
            translate(pivot.x, pivot.y)
            rotateZ(degrees)
            translate(-pivot.x, -pivot.y)
        }
    return Path().apply {
        addPath(this@rotated)
        transform(m)
    }
}
