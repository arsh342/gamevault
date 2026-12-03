package app.gamevault.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.gamevault.ui.theme.VaultTheme

/** Piece shapes. Seat colour is always paired with one of these (§3). */
enum class PieceShape { X, O, Disc }

/**
 * A game piece with lip and highlight (§5 "Piece"). Placement motion lives in
 * the board, which knows when a piece is new.
 */
@Composable
fun Piece(
    shape: PieceShape,
    color: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val lip = VaultTheme.colors.lip(color)
    Canvas(
        modifier.then(
            if (contentDescription != null) {
                Modifier.semantics { this.contentDescription = contentDescription }
            } else {
                Modifier.clearAndSetSemantics {}
            },
        ),
    ) { drawPiece(shape, color, lip) }
}

/** Draws a piece filling the smaller side of the draw area, lip included. */
fun DrawScope.drawPiece(shape: PieceShape, face: Color, lip: Color, center: Offset = this.center, extent: Float = size.minDimension) {
    val depth = (extent * 0.07f).coerceAtLeast(1.5f)
    val c = Offset(center.x, center.y - depth / 2)
    when (shape) {
        PieceShape.X -> drawTactile(crossPath(c, extent * 0.9f, extent * 0.26f), face, lip, depth)
        PieceShape.O -> drawTactile(ringPath(c, extent * 0.4f, extent * 0.2f), face, lip, depth)
        PieceShape.Disc -> {
            drawTactile(circlePath(c, extent * 0.42f), face, lip, depth)
            // A pressed groove ring, like a real checker.
            drawPath(ringPath(c, extent * 0.3f, extent * 0.25f), lip.copy(alpha = 0.55f))
        }
    }
}
