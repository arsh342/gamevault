package app.gamevault.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/** Piece shapes. Seat colour is always paired with one of these (§3). */
enum class PieceShape { X, O, Disc }

/**
 * A flat 2D game mark in its seat colour (DESIGN_LANGUAGE.md §9: no lip on
 * Android). Placement motion lives in the board, which knows when a piece is new.
 */
@Composable
fun Piece(
    shape: PieceShape,
    color: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    Canvas(
        modifier.then(
            if (contentDescription != null) {
                Modifier.semantics { this.contentDescription = contentDescription }
            } else {
                Modifier.clearAndSetSemantics {}
            },
        ),
    ) { drawPiece(shape, color) }
}

/** Draws a flat piece filling the smaller side of the draw area. */
fun DrawScope.drawPiece(shape: PieceShape, color: Color) {
    val extent = size.minDimension
    val c = center
    when (shape) {
        PieceShape.X -> drawPath(crossPath(c, extent * 0.9f, extent * 0.24f), color)
        PieceShape.O -> drawPath(ringPath(c, extent * 0.42f, extent * 0.22f), color)
        PieceShape.Disc -> drawPath(circlePath(c, extent * 0.42f), color)
    }
}
