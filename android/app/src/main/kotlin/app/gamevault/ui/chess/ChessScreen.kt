package app.gamevault.ui.chess
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.ChessMoveView
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayMode
import app.gamevault.feedback.Feedback
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.TurnGameLayout
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultTextButton
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay

@Composable
fun ChessScreen(
    vm: TurnGameViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val tactile = LocalTactileFeedback.current
    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }
    val board = snapshot.board as? BoardView.Chess
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    var selected by remember(snapshot.revision) { mutableStateOf<Int?>(null) }
    var promotionChoices by remember { mutableStateOf<List<ChessMoveView>>(emptyList()) }
    val over = snapshot.result != null
    val humanTurn = !snapshot.aiToMove && !over

    // Stale-highlight guards, applied on every turn hand-back:
    //
    // Selection: only meaningful for the seat to move in the current
    // snapshot. A square with no legal move in `board.moves` (now the
    // opponent's/AI's move list, an empty piece, or game over) is a
    // leftover selection from the previous turn and must not render.
    // `remember(snapshot.revision)` above already resets on each move;
    // this guard makes the hand-back rule explicit in every mode (vs-AI
    // AI->human, local 2P seat A->seat B, undo/restart/restore).
    val effectiveSelected = selected?.takeIf { sel -> board.moves.any { it.from.toInt() == sel } }

    // Last-move tint: `board.lastFrom/lastTo` is the session's most
    // recent move and persists until the next move is played, so passing
    // it through unconditionally left the mover's from/to squares tinted
    // (secondaryContainer) into the next player's turn. Show it only
    // while the board waits on the AI (just after the human moved in
    // vs-AI); when control returns to a human — vs-AI hand-back, or every
    // seat switch in local 2P where `aiToMove` is never true — pass nulls
    // so neither the tint nor its "last move" semantics suffix renders.
    // The human's own live selection (tertiaryContainer) is unaffected.
    val showLastMove = snapshot.aiToMove && !over

    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    TurnGameLayout(
        snapshot = snapshot,
        setup = setup,
        scores = scores,
        status = (
            when {
                over -> finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat)

                snapshot.aiToMove -> stringResource(R.string.status_ai_thinking, stringResource(R.string.ai_name))

                else -> ""
            }
            ) + if (board.inCheck && !over) " · " + stringResource(R.string.chess_in_check) else "",
        boardBorder = false,
        // Wide: no identity chips — the captured row above the board
        // carries both names (plus series scores); reserve its height.
        wideShowChips = false,
        wideHeaderReserve = 28.dp,
        header = { CapturedRow(board, snapshot, scores) },
        boardAspectRatio = 1f,
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
    ) { modifier ->
        // Board files are absolute: force LTR so the board does not mirror in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            ChessBoard(
                squares = board.squares,
                moves = board.moves,
                selected = effectiveSelected,
                lastFrom = if (showLastMove) board.lastFrom?.toInt() else null,
                lastTo = if (showLastMove) board.lastTo?.toInt() else null,
                enabled = humanTurn,
                flipped = setup.humanSeat == 1,
                inCheckKingSquare = if (board.inCheck) {
                    board.squares.indices.firstOrNull { idx ->
                        val code = board.squares[idx].toUByte().toInt()
                        (code shr 7) == snapshot.toMove.toInt() && (code and 7) == 5
                    }
                } else {
                    null
                },
                boardStyle = setup.boardStyle,
                modifier = Modifier.fillMaxSize(),
                onSquare = { square ->
                    val selectedSquare = effectiveSelected
                    val candidateMoves =
                        board.moves.filter { it.from.toInt() == selectedSquare && it.to.toInt() == square }
                    when {
                        // Opening the promotion chooser is selection intent,
                        // not a move yet: one Select tick. (The chooser's
                        // own VaultTextButtons tick themselves via fixH52.)
                        candidateMoves.size > 1 -> {
                            promotionChoices = candidateMoves
                            tactile.select()
                        }

                        candidateMoves.size == 1 -> {
                            vm.play(candidateMoves.single().code.toInt())
                            selected = null
                        }

                        board.moves.any { it.from.toInt() == square } -> {
                            selected = square
                            tactile.select()
                        }

                        // Tapping a square that is neither a legal target
                        // for the selection nor a movable piece: illegal.
                        else -> {
                            selected = null
                            tactile.reject()
                        }
                    }
                },
            )
        }
    }

    if (promotionChoices.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { promotionChoices = emptyList() },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(stringResource(R.string.chess_caption_promote_pawn)) },
            text = {
                Column {
                    promotionChoices.forEach { move ->
                        VaultTextButton(onClick = {
                            vm.play(move.code.toInt())
                            promotionChoices = emptyList()
                            selected = null
                        }) {
                            Text(promotionName(move.promotion.toInt()))
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            titleOverride = finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat).ifBlank { null },
            status = when (snapshot.result) {
                app.gamevault.core.PlayerResult.WON -> ResultStatus.WON
                app.gamevault.core.PlayerResult.LOST -> ResultStatus.LOST
                app.gamevault.core.PlayerResult.DRAW -> ResultStatus.DRAW
                null -> ResultStatus.GAME_OVER
            },
            line = resultLine,
            onDismiss = { showResult = false },
            onPlayAgain = {
                showResult = false
                vm.restart()
            },
            onChangeSetup = {
                showResult = false
                onNewSetup()
            },
            onExit = {
                showResult = false
                onClose()
            },
        )
    }
}

@Composable
private fun CapturedRow(board: BoardView.Chess, snapshot: GameSnapshot, scores: List<Int>) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        CapturedGroup(snapshot.seats.getOrNull(0)?.name ?: stringResource(R.string.chess_caption_white), board.capturedBySeat0, scores.getOrElse(0) { 0 })
        CapturedGroup(snapshot.seats.getOrNull(1)?.name ?: stringResource(R.string.chess_caption_black), board.capturedBySeat1, scores.getOrElse(1) { 0 })
    }
}

@Composable
private fun CapturedGroup(name: String, captured: List<Byte>, score: Int) {
    // The captured pieces are bitmap-drawn (no text), so spell the group
    // out as one merged TalkBack label instead of bare glyphs.
    var captureDescription = stringResource(R.string.chess_a11y_captured, name) + " · $score"
    if (captured.isEmpty()) {
        captureDescription += stringResource(R.string.chess_a11y_none_suffix)
    } else {
        for (code in captured) {
            val c = code.toInt() and 0xFF
            captureDescription += " " + stringResource(
                if (c and 0x80 == 0) R.string.chess_a11y_captured_piece_white else R.string.chess_a11y_captured_piece_black,
                chessPieceName(c),
            )
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = captureDescription },
    ) {
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        // Series score rides the captured row on wide windows (the row
        // replaces the identity chips there); on portrait phones it sits
        // beside the plaques above with the same label.
        Text(
            "· $score",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        captured.sortedByDescending { it.toInt() and 7 }.forEach { code ->
            val c = code.toInt() and 0xFF
            ChessPiece(
                type = c and 7,
                white = c and 0x80 == 0,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
fun ChessBoard(
    squares: List<Byte>,
    moves: List<ChessMoveView>,
    selected: Int?,
    lastFrom: Int?,
    lastTo: Int?,
    enabled: Boolean,
    flipped: Boolean = false,
    inCheckKingSquare: Int? = null,
    modifier: Modifier = Modifier,
    onSquare: (Int) -> Unit,
    boardStyle: String = "classic",
) {
    val lightColor: Color
    val darkColor: Color
    when (boardStyle) {
        "wood" -> {
            lightColor = Color(0xFFF0D9B5)
            darkColor = Color(0xFFB58863)
        }

        "metal" -> {
            lightColor = Color(0xFFE8EDF2)
            darkColor = Color(0xFF9FB3C8)
        }

        "slate" -> {
            lightColor = Color(0xFFC3CEDA)
            darkColor = Color(0xFF7D8CA3)
        }

        else -> {
            lightColor = Color(0xFFEEEED2)
            darkColor = Color(0xFF769656)
        } // chess.com-style cream/green
    }
    val targets = remember(selected, moves) {
        if (selected == null) {
            emptySet()
        } else {
            moves.filter { it.from.toInt() == selected }.map { it.to.toInt() }.toSet()
        }
    }
    Column(
        modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // Rust row 0 is rank 8. White's POV puts rank 8 at the top; flip for Black.
        val rows = if (flipped) 0 until 8 else 7 downTo 0
        val columns = if (flipped) 7 downTo 0 else 0 until 8
        for (row in rows) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (column in columns) {
                    val square = row * 8 + column
                    val piece = squares.getOrElse(square) { (-1).toByte() }.toUByte().toInt()
                    val selectedHere = square == selected
                    val legalTarget = square in targets
                    ChessSquare(
                        piece = piece,
                        inCheckKingSquare = inCheckKingSquare,
                        light = (row + column) % 2 == 1, // a8 and h1 are light squares
                        lightColor = lightColor,
                        darkColor = darkColor,
                        selected = selectedHere,
                        legalTarget = legalTarget,
                        lastMove = square == lastFrom || square == lastTo,
                        enabled = enabled,
                        square = square,
                        onClick = { onSquare(square) },
                        modifier = Modifier.weight(1f).fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChessSquare(
    piece: Int,
    inCheckKingSquare: Int? = null,
    light: Boolean,
    selected: Boolean,
    legalTarget: Boolean,
    lastMove: Boolean,
    enabled: Boolean,
    square: Int,
    onClick: () -> Unit,
    lightColor: Color,
    darkColor: Color,
    modifier: Modifier = Modifier,
) {
    val background = when {
        selected -> MaterialTheme.colorScheme.tertiaryContainer
        square == inCheckKingSquare -> MaterialTheme.colorScheme.errorContainer
        legalTarget -> MaterialTheme.colorScheme.primaryContainer
        lastMove -> MaterialTheme.colorScheme.secondaryContainer
        light -> lightColor
        else -> darkColor
    }
    val coord = "${('a' + square % 8)}${square / 8 + 1}"
    val baseLabel = if (piece == 0xFF) {
        stringResource(R.string.chess_a11y_square_empty_on, coord)
    } else {
        stringResource(
            R.string.chess_a11y_square_piece_on,
            stringResource(if (piece and 0x80 == 0) R.string.common_color_white else R.string.common_color_black),
            chessPieceName(piece),
            coord,
        )
    }
    val label = baseLabel +
        (if (selected) stringResource(R.string.common_selected_suffix) else "") +
        (if (legalTarget) stringResource(R.string.chess_a11y_suffix_can_move_here) else "") +
        (if (lastMove) stringResource(R.string.chess_a11y_suffix_last_move) else "") +
        (if (square == inCheckKingSquare) stringResource(R.string.chess_a11y_suffix_in_check) else "")
    // One bounded scale per square (Tangram pattern): pop-settle when a
    // piece lands/promotes here, a brief pulse when this square becomes
    // the selection. Settle wins over pulse; both snap with Reduce Motion.
    val reduceMotion = LocalReduceMotion.current
    val reduceMotionNow = rememberUpdatedState(reduceMotion)
    val pieceScale = remember { Animatable(1f) }
    var prevPiece by remember { mutableStateOf(piece) }
    var prevSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(piece, selected) {
        val wasPiece = prevPiece
        val wasSelected = prevSelected
        prevPiece = piece
        prevSelected = selected
        if (reduceMotionNow.value) {
            pieceScale.snapTo(1f)
        } else if (piece != 0xFF && wasPiece != piece) {
            pieceScale.snapTo(0.72f)
            pieceScale.animateTo(1f, VaultMotion.piece())
        } else if (selected && !wasSelected) {
            pieceScale.snapTo(1.07f)
            pieceScale.animateTo(1f, tween(Tokens.Motion.quickMs))
        }
    }
    Box(
        modifier
            .background(background, RoundedCornerShape(4.dp))
            .then(
                if (selected) {
                    Modifier.border(
                        2.dp,
                        MaterialTheme.colorScheme.primary,
                        RoundedCornerShape(4.dp),
                    )
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled) { onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (piece != 0xFF) {
            val white = piece and 0x80 == 0
            Box(
                Modifier
                    .fillMaxSize(0.94f)
                    .graphicsLayer {
                        scaleX = pieceScale.value
                        scaleY = pieceScale.value
                    },
            ) {
                ChessPiece(
                    type = piece and 7,
                    white = white,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else if (legalTarget) {
            Box(
                Modifier.size(10.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.65f), RoundedCornerShape(50)),
            )
        }
    }
}

// Filled glyphs for both colours (tinted by seat in ChessSquare), so the
// pieces read as solid carved pieces rather than outline symbols.
fun chessGlyph(piece: Int): String = when (piece and 7) {
    0 -> "♟"
    1 -> "♞"
    2 -> "♝"
    3 -> "♜"
    4 -> "♛"
    5 -> "♚"
    else -> ""
}

@Composable
private fun chessPieceName(piece: Int): String = stringResource(
    when (piece and 7) {
        0 -> R.string.chess_piece_pawn
        1 -> R.string.chess_piece_knight
        2 -> R.string.chess_piece_bishop
        3 -> R.string.chess_piece_rook
        4 -> R.string.chess_piece_queen
        5 -> R.string.chess_piece_king
        else -> R.string.chess_piece_piece
    },
)

@Composable
private fun promotionName(piece: Int): String = stringResource(
    when (piece) {
        1 -> R.string.common_rank_queen
        2 -> R.string.chess_promotion_rook
        3 -> R.string.chess_promotion_bishop
        4 -> R.string.chess_promotion_knight
        else -> R.string.chess_promotion_fallback
    },
)
