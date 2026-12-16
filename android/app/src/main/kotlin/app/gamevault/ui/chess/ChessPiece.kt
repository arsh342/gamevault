package app.gamevault.ui.chess

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.gamevault.R

/**
 * A chess piece from the Cburnett set (Wikimedia Commons SVG masters,
 * rendered at 512px into `res/drawable-nodpi/chess_{white,black}_*.png`;
 * colours are baked into the artwork, so no runtime tint is applied).
 * Pieces stay crisp at large cells where the previous hand-drawn Canvas
 * silhouettes went muddy. Licence/attribution: see
 * `assets/chess_pieces_license.txt` (BSD 3-clause election).
 *
 * [type] is the FFI piece code low bits: 0 pawn, 1 knight, 2 bishop,
 * 3 rook, 4 queen, 5 king. Unknown types fall back to the king.
 */
@Composable
fun ChessPiece(type: Int, white: Boolean, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(chessPieceRes(type, white)),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier.clearAndSetSemantics {},
    )
}

private fun chessPieceRes(type: Int, white: Boolean): Int =
    if (white) {
        when (type) {
            0 -> R.drawable.chess_white_pawn
            1 -> R.drawable.chess_white_knight
            2 -> R.drawable.chess_white_bishop
            3 -> R.drawable.chess_white_rook
            4 -> R.drawable.chess_white_queen
            else -> R.drawable.chess_white_king
        }
    } else {
        when (type) {
            0 -> R.drawable.chess_black_pawn
            1 -> R.drawable.chess_black_knight
            2 -> R.drawable.chess_black_bishop
            3 -> R.drawable.chess_black_rook
            4 -> R.drawable.chess_black_queen
            else -> R.drawable.chess_black_king
        }
    }
