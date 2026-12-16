package app.gamevault.ui.ultimatetictactoe

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.Piece
import app.gamevault.ui.components.PieceShape
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.TurnGameLayout
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay

/**
 * Ultimate Tic Tac Toe: the shared turn-game anatomy (top bar, plaques,
 * status, dock, board surface, result sheet from `GameComponents`) around
 * a 3×3 meta-grid of 3×3 mini-boards. The sub-board dictated by the last
 * move (or any unfinished board, when `activeBoard` is -1) is highlighted;
 * the others are dimmed and their cells disabled.
 */
@Composable
fun UltimateTicTacToeScreen(
    vm: TurnGameViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val over = snapshot.result != null
    val humanTurn = !snapshot.aiToMove && !over

    val view = LocalView.current
    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }

    // The result sheet rises a moment after the last move lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val board = snapshot.board as? BoardView.UltimateTicTacToe
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val cells = board.cells
    val subResults = board.subResults
    val activeBoard = board.activeBoard.toInt()
    val winningLine = board.winningLine.map { it.toInt() and 0xFF }.toSet()

    val forcedLabel = if (activeBoard in 0..8) stringResource(R.string.ultimatetictactoe_board_label, activeBoard + 1) else stringResource(R.string.ultimatetictactoe_any_board)
    val finishedText = finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat)
    val gameOverText = stringResource(R.string.common_game_over)
    val statusText = when {
        over -> finishedText.ifBlank { gameOverText }
        snapshot.aiToMove -> stringResource(R.string.common_ai_thinking)
        else -> if (activeBoard in 0..8) forcedLabel else ""
    }

    TurnGameLayout(
        snapshot = snapshot,
        setup = setup,
        scores = scores,
        status = statusText,
        boardAspectRatio = 1f,
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
    ) { modifier ->
        UltimateBoard(
            cells = cells,
            subResults = subResults,
            activeBoard = activeBoard,
            winningLine = winningLine,
            canPlay = { humanTurn && it.toUInt() in snapshot.legalMoves },
            humanTurn = humanTurn,
            onCell = vm::play,
            modifier = modifier,
        )
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            titleOverride = finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat)
                .ifBlank { null },
            status = when (snapshot.result) {
                PlayerResult.WON -> ResultStatus.WON
                PlayerResult.LOST -> ResultStatus.LOST
                PlayerResult.DRAW -> ResultStatus.DRAW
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

/** The 3×3 meta-grid: nine mini-boards, each a 3×3 grid of cells. */
@Composable
private fun UltimateBoard(
    cells: List<Byte>,
    subResults: List<Byte>,
    activeBoard: Int,
    winningLine: Set<Int>,
    canPlay: (Int) -> Boolean,
    humanTurn: Boolean,
    onCell: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (metaRow in 0 until 3) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (metaCol in 0 until 3) {
                    val boardIndex = metaRow * 3 + metaCol
                    SubBoard(
                        boardIndex = boardIndex,
                        cells = cells,
                        subResult = subResults.getOrElse(boardIndex) { (-1).toByte() }.toInt(),
                        forced = activeBoard == boardIndex,
                        dimmed = activeBoard in 0..8 && activeBoard != boardIndex &&
                            subResults.getOrElse(boardIndex) { (-1).toByte() }.toInt() == -1,
                        inWinningLine = boardIndex in winningLine,
                        canPlay = canPlay,
                        humanTurn = humanTurn,
                        onCell = onCell,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        }
    }
}

/**
 * One mini-board. A won sub-board shows a big mark over its cells, a drawn
 * one a big "=", and meta-winning sub-boards are highlighted; the dictated
 * board carries a primary border while the others dim.
 */
@Composable
private fun SubBoard(
    boardIndex: Int,
    cells: List<Byte>,
    subResult: Int,
    forced: Boolean,
    dimmed: Boolean,
    inWinningLine: Boolean,
    canPlay: (Int) -> Boolean,
    humanTurn: Boolean,
    onCell: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    // The dictated board changes every turn: fade the dim instead of
    // flipping it instantly (snap with Reduce Motion).
    val dimAlpha by animateFloatAsState(
        targetValue = if (dimmed) 0.45f else 1f,
        animationSpec = if (reduceMotion) snap() else tween(Tokens.Motion.quickMs),
        label = "ultimateDim",
    )
    // Pop-settle once when a sub-board is claimed, so the big mark does
    // not teleport over the mini-cells (snap with Reduce Motion).
    val overlayScale = remember { Animatable(1f) }
    var prevSubResult by remember { mutableStateOf(subResult) }
    LaunchedEffect(subResult) {
        val was = prevSubResult
        prevSubResult = subResult
        if (subResult in 0..2 && was != subResult && !reduceMotion) {
            overlayScale.snapTo(0.7f)
            overlayScale.animateTo(1f, VaultMotion.piece())
        } else {
            overlayScale.snapTo(1f)
        }
    }
    val container = when {
        inWinningLine -> scheme.primaryContainer
        forced -> scheme.surfaceContainerHighest
        else -> scheme.surfaceContainerHigh
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = container,
        border = BorderStroke(
            width = if (inWinningLine || forced) 2.dp else 1.dp,
            color = if (inWinningLine || forced) {
                scheme.primary
            } else {
                scheme.outlineVariant.copy(alpha = 0.55f)
            },
        ),
    ) {
        Box(
            Modifier.fillMaxSize().padding(3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = dimAlpha },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                for (row in 0 until 3) {
                    Row(
                        Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        for (col in 0 until 3) {
                            val inner = row * 3 + col
                            val cellIndex = boardIndex * 9 + inner
                            val seatByte = cells.getOrElse(cellIndex) { (-1).toByte() }.toInt()
                            val seat = if (seatByte >= 0) seatByte else null
                            val playable = canPlay(cellIndex)
                            // "Board B, cell C, empty|X|O[, can move]" — playable
                            // is exactly the core's legal moves, so when a board
                            // is dictated only its cells are enabled/can-move.
                            val markWord = when (seat) {
                                null -> stringResource(R.string.cell_empty)
                                0 -> "X"
                                else -> "O"
                            }
                            val label = stringResource(R.string.ultimatetictactoe_a11y_cell, boardIndex + 1, inner + 1, markWord) + if (playable) {
                                stringResource(R.string.ultimatetictactoe_a11y_can_move_suffix)
                            } else {
                                when {
                                    inWinningLine -> stringResource(R.string.ultimatetictactoe_a11y_winning_suffix)
                                    subResult == 0 -> stringResource(R.string.ultimatetictactoe_a11y_won_by_x_suffix)
                                    subResult == 1 -> stringResource(R.string.ultimatetictactoe_a11y_won_by_o_suffix)
                                    subResult == 2 -> stringResource(R.string.ultimatetictactoe_a11y_drawn_suffix)
                                    else -> ""
                                }
                            }
                            MiniCell(
                                label = label,
                                seat = seat,
                                playable = playable,
                                humanTurn = humanTurn,
                                onClick = { onCell(cellIndex) },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }
            if (subResult == 0 || subResult == 1) {
                Box(
                    Modifier
                        .fillMaxSize(0.84f)
                        .graphicsLayer {
                            scaleX = overlayScale.value
                            scaleY = overlayScale.value
                        }
                        .clip(RoundedCornerShape(8.dp))
                        .background(container.copy(alpha = 0.88f))
                        .clearAndSetSemantics {},
                    contentAlignment = Alignment.Center,
                ) {
                    Piece(
                        shape = if (subResult == 0) PieceShape.X else PieceShape.O,
                        color = VaultTheme.colors.seat(subResult),
                        modifier = Modifier.fillMaxSize(0.78f),
                    )
                }
            } else if (subResult == 2) {
                Box(
                    Modifier
                        .fillMaxSize(0.84f)
                        .graphicsLayer {
                            scaleX = overlayScale.value
                            scaleY = overlayScale.value
                        }
                        .clip(RoundedCornerShape(8.dp))
                        .background(container.copy(alpha = 0.88f))
                        .clearAndSetSemantics {},
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "=",
                        style = MaterialTheme.typography.headlineLarge,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniCell(
    label: String,
    seat: Int?,
    playable: Boolean,
    humanTurn: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(4.dp)
    val reduceMotion = LocalReduceMotion.current
    val tactile = LocalTactileFeedback.current
    // Pop-settle when a mark lands in this cell (Tangram/TicTacToe
    // pattern, keyed on the owner change); snap with Reduce Motion.
    val appear = remember { Animatable(if (seat == null) 0f else 1f) }
    var prevSeat by remember { mutableStateOf(seat) }
    LaunchedEffect(seat) {
        val was = prevSeat
        prevSeat = seat
        when {
            seat == null -> appear.snapTo(0f)
            was != seat -> if (reduceMotion) {
                appear.snapTo(1f)
            } else {
                appear.snapTo(0.65f)
                appear.animateTo(1f, VaultMotion.piece())
            }
        }
    }
    Surface(
        modifier = modifier
            .semantics { contentDescription = label }
            .clip(shape)
            .then(
                when {
                    playable -> Modifier.clickable(role = Role.Button, onClick = onClick)

                    // An illegal tap on the human's turn (filled cell, or a
                    // cell in a board that is not dictated) buzzes Reject
                    // instead of silently doing nothing (TicTacToe pattern).
                    humanTurn -> Modifier.pointerInput(Unit) {
                        detectTapGestures { tactile.reject() }
                    }

                    else -> Modifier.clickable(enabled = false, role = Role.Button, onClick = onClick)
                },
            ),
        shape = shape,
        color = if (playable && seat == null) {
            scheme.primaryContainer.copy(alpha = 0.5f)
        } else {
            scheme.surfaceContainerHighest
        },
        border = if (seat == null) BorderStroke(1.dp, scheme.outlineVariant) else null,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when {
                seat != null -> {
                    Box(
                        Modifier
                            .fillMaxSize(0.7f)
                            .graphicsLayer {
                                val a = appear.value
                                scaleX = a
                                scaleY = a
                                alpha = a.coerceIn(0f, 1f)
                            },
                    ) {
                        Piece(
                            shape = if (seat == 0) PieceShape.X else PieceShape.O,
                            color = VaultTheme.colors.seat(seat),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                playable -> {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(scheme.primary.copy(alpha = 0.55f)),
                    )
                }
            }
        }
    }
}
