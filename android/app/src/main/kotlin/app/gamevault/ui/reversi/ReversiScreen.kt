package app.gamevault.ui.reversi

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.TurnGameLayout
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay

/** Seat 0's disc: near-black, with a pale outline so it reads on a dark well. */
private val BlackDisc = Color(0xFF1C1A16)
private val BlackDiscOutline = Color(0xFF8C8578)

/** Seat 1's disc: cream/white, with a dark outline. */
private val WhiteDisc = Color(0xFFFFFCF5)
private val WhiteDiscOutline = Color(0xFF1C1A16)

@Composable
fun ReversiScreen(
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

    val board = snapshot.board as? BoardView.Reversi
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val cells = board.cells
    val legalMoves = board.legalMoves.map { it.toInt() and 0xFF }
    val lastMove = board.lastMove?.let { it.toInt() and 0xFF }
    val flipped = board.flipped.map { it.toInt() and 0xFF }.toSet()

    TurnGameLayout(
        snapshot = snapshot,
        setup = setup,
        scores = scores,
        status = when {
            over -> finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat)

            snapshot.aiToMove -> stringResource(R.string.common_ai_thinking)

            else -> ""
        },
        boardAspectRatio = 1f,
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
    ) { modifier ->
        ReversiBoard(
            cells = cells,
            legalMoves = legalMoves.toSet(),
            lastMove = lastMove,
            flipped = flipped,
            canPlay = { humanTurn && it.toUInt() in snapshot.legalMoves },
            humanTurn = humanTurn,
            onCell = vm::play,
            modifier = modifier,
        )
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            titleOverride = finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat).ifBlank { null },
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

/** The 8×8 board: a well of tiles, discs as circles, dots on playable cells. */
@Composable
private fun ReversiBoard(
    cells: List<Byte>,
    legalMoves: Set<Int>,
    lastMove: Int?,
    flipped: Set<Int>,
    canPlay: (Int) -> Boolean,
    humanTurn: Boolean,
    onCell: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = 8
    val cols = 8
    Column(
        modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (r in 0 until rows) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                for (c in 0 until cols) {
                    val idx = r * cols + c
                    val cell = cells.getOrElse(idx) { (-1).toByte() }
                    val seat = if (cell >= 0) cell.toInt() else null
                    val playable = canPlay(idx)
                    // The bare positional label: "Row R, column C, empty/black/white",
                    // with ", can move" when this is a legal placement.
                    val stateWord = when (seat) {
                        null -> stringResource(R.string.cell_empty)
                        0 -> stringResource(R.string.common_color_black)
                        else -> stringResource(R.string.common_color_white)
                    }
                    val labelSuffix = when {
                        idx in legalMoves -> ", " + stringResource(R.string.reversi_a11y_can_move)
                        idx == lastMove -> ", " + stringResource(R.string.reversi_a11y_last_move)
                        idx in flipped -> ", " + stringResource(R.string.reversi_a11y_flipped_by_last_move)
                        else -> ""
                    }
                    val label = stringResource(R.string.cell_description, r + 1, c + 1, stateWord) + labelSuffix
                    BoardCell(
                        label = label,
                        seat = seat,
                        isLastMove = idx == lastMove,
                        wasFlipped = idx in flipped,
                        showDot = seat == null && playable,
                        canPlay = playable,
                        humanTurn = humanTurn,
                        onClick = { onCell(idx) },
                        modifier = Modifier.weight(1f).aspectRatio(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun BoardCell(
    label: String,
    seat: Int?,
    isLastMove: Boolean,
    wasFlipped: Boolean,
    showDot: Boolean,
    canPlay: Boolean,
    humanTurn: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val tactile = LocalTactileFeedback.current
    // Pop-settle when a disc lands here or flips to this seat (owner
    // change); snap with Reduce Motion.
    val reduceMotion = LocalReduceMotion.current
    val reduceMotionNow = rememberUpdatedState(reduceMotion)
    val discScale = remember { Animatable(1f) }
    var prevSeat by remember { mutableStateOf(seat) }
    LaunchedEffect(seat) {
        val wasSeat = prevSeat
        prevSeat = seat
        if (reduceMotionNow.value) {
            discScale.snapTo(1f)
        } else if (seat != null && wasSeat != seat) {
            discScale.snapTo(0.7f)
            discScale.animateTo(1f, VaultMotion.piece())
        }
    }
    Surface(
        modifier = modifier
            .semantics { contentDescription = label }
            .clip(RoundedCornerShape(8.dp))
            .then(
                when {
                    canPlay -> Modifier.clickable(role = Role.Button, onClick = onClick)

                    // Illegal tap on the human's turn (occupied cell, or a
                    // cell that flips nothing) buzzes Reject.
                    humanTurn -> Modifier.pointerInput(Unit) {
                        detectTapGestures { tactile.reject() }
                    }

                    else -> Modifier.clickable(enabled = false, role = Role.Button, onClick = onClick)
                },
            ),
        shape = RoundedCornerShape(8.dp),
        color = scheme.surfaceContainerHighest,
        // Empty cells sit on the near-identical board surface in light
        // theme; the outlineVariant border keeps the grid legible.
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when {
                seat != null -> {
                    val fill = if (seat == 0) BlackDisc else WhiteDisc
                    val outline = if (seat == 0) BlackDiscOutline else WhiteDiscOutline
                    Box(
                        Modifier
                            .fillMaxSize(0.82f)
                            .graphicsLayer {
                                scaleX = discScale.value
                                scaleY = discScale.value
                            }
                            .clip(CircleShape)
                            .background(fill)
                            .border(
                                width = when {
                                    isLastMove -> 3.dp
                                    wasFlipped -> 2.dp
                                    else -> 1.dp
                                },
                                color = when {
                                    isLastMove -> scheme.primary
                                    wasFlipped -> scheme.primary.copy(alpha = 0.65f)
                                    else -> outline
                                },
                                shape = CircleShape,
                            ),
                    )
                }

                showDot -> {
                    Box(
                        Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(scheme.primary.copy(alpha = 0.55f)),
                    )
                }
            }
        }
    }
}
