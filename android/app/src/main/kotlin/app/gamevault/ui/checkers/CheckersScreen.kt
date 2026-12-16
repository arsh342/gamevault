package app.gamevault.ui.checkers
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.CheckerSquare
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.Piece
import app.gamevault.ui.components.PieceShape
import app.gamevault.ui.components.Plaques
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.StatusLine
import app.gamevault.ui.components.TurnGameLayout
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay

@Composable
fun CheckersScreen(
    vm: TurnGameViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshotState = vm.snapshot.collectAsStateWithLifecycle()
    val scoresState = vm.scores.collectAsStateWithLifecycle()
    val resultLineState = vm.resultLine.collectAsStateWithLifecycle(null)
    val setup = vm.setup
    val over = snapshotState.value.result != null
    val humanTurn = !snapshotState.value.aiToMove && !over

    val view = LocalView.current
    val tactile = LocalTactileFeedback.current
    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }
    val board = snapshotState.value.board as? BoardView.Checkers
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val routes = board.moves.map { move -> move.path.map { it.toInt() } }
    var selectedPath by remember(snapshotState.value.revision) { mutableStateOf(emptyList<Int>()) }

    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshotState.value.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    TurnGameLayout(
        snapshot = snapshotState.value,
        setup = setup,
        scores = scoresState.value,
        status = when {
            over -> finishedStatusText(snapshotState.value, setup.mode == PlayMode.VS_AI, setup.humanSeat)

            snapshotState.value.aiToMove -> stringResource(R.string.status_ai_thinking, stringResource(R.string.ai_name))

            board.mustCapture -> stringResource(R.string.checkers_status_capture_required)

            else -> ""
        },
        boardAspectRatio = 1f,
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
    ) { modifier ->
        Board(
            squares = board.squares,
            routes = routes,
            selectedPath = selectedPath,
            canPlay = humanTurn,
            modifier = modifier,
            onSquare = { square ->
                if (selectedPath.isEmpty()) {
                    if (routes.any { it.firstOrNull() == square }) {
                        selectedPath = listOf(square)
                        tactile.select()
                    } else {
                        tactile.reject()
                    }
                } else {
                    val nextPath = selectedPath + square
                    val matching = board.moves.filter { move ->
                        val path = move.path.map { it.toInt() }
                        path.size >= nextPath.size && path.take(nextPath.size) == nextPath
                    }
                    val complete = matching.firstOrNull { it.path.size == nextPath.size }
                    when {
                        complete != null -> {
                            vm.play(complete.code.toInt())
                            selectedPath = emptyList()
                        }

                        // Intermediate capture steps and re-selection tick
                        // Select; a completed move is left to the VM's Move.
                        matching.isNotEmpty() -> {
                            selectedPath = nextPath
                            tactile.select()
                        }

                        routes.any { it.firstOrNull() == square } -> {
                            selectedPath = listOf(square)
                            tactile.select()
                        }

                        else -> {
                            selectedPath = emptyList()
                            tactile.reject()
                        }
                    }
                }
            },
        )
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            titleOverride = finishedStatusText(snapshotState.value, setup.mode == PlayMode.VS_AI, setup.humanSeat).ifBlank { null },
            status = when (snapshotState.value.result) {
                PlayerResult.WON -> ResultStatus.WON
                PlayerResult.LOST -> ResultStatus.LOST
                PlayerResult.DRAW -> ResultStatus.DRAW
                null -> ResultStatus.GAME_OVER
            },
            line = resultLineState.value,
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
private fun Board(
    squares: List<CheckerSquare>,
    routes: List<List<Int>>,
    selectedPath: List<Int>,
    canPlay: Boolean,
    modifier: Modifier = Modifier,
    onSquare: (Int) -> Unit,
) {
    // Destination set once per recomposition (was rebuilt per cell).
    val origins = routes.mapNotNull { it.firstOrNull() }.toSet()
    val destinations = if (selectedPath.isEmpty()) {
        routes.mapNotNull { it.firstOrNull() }.toSet()
    } else {
        routes.filter { it.take(selectedPath.size) == selectedPath }.mapNotNull { it.getOrNull(selectedPath.size) }.toSet()
    }
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        for (r in 0 until 8) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
            ) {
                for (c in 0 until 8) {
                    val sq = r * 4 + c / 2
                    if ((r + c) % 2 == 1) {
                        val piece = squares.getOrElse(sq) { CheckerSquare.Empty }
                        val checker = piece as? CheckerSquare.Piece
                        val pieceDesc = if (checker == null) {
                            stringResource(R.string.cell_empty)
                        } else {
                            val seatLabel = stringResource(
                                if (checker.seat.toInt() == 0) R.string.checkers_a11y_red else R.string.checkers_a11y_black,
                            )
                            stringResource(
                                if (checker.king) R.string.checkers_a11y_piece_king else R.string.checkers_a11y_piece_man,
                                seatLabel,
                            )
                        }
                        val cellLabel = stringResource(R.string.checkers_a11y_row_col, r + 1, c + 1, pieceDesc) +
                            (if (sq in selectedPath) stringResource(R.string.common_selected_suffix) else "") +
                            (if (sq in destinations) stringResource(R.string.checkers_a11y_suffix_can_move_here) else "")
                        Cell(
                            label = cellLabel,
                            seat = checker?.seat?.toInt(),
                            king = checker?.king == true,
                            selected = sq in selectedPath,
                            destination = sq in destinations,
                            // Only squares a tap actually acts on stay enabled:
                            // move origins/destinations for the current path
                            // step. Other squares keep their label for review
                            // but are not presented as buttons.
                            enabled = canPlay && (sq in destinations || sq in selectedPath || sq in origins),
                            rejectOnTap = canPlay && sq !in destinations && sq !in selectedPath && sq !in origins,
                            onPlay = { onSquare(sq) },
                            modifier = Modifier.weight(1f).aspectRatio(1f),
                        )
                    } else {
                        Box(Modifier.weight(1f).aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainerLow))
                    }
                }
            }
        }
    }
}

@Composable
private fun Cell(
    label: String,
    seat: Int?,
    king: Boolean,
    selected: Boolean,
    destination: Boolean,
    enabled: Boolean,
    rejectOnTap: Boolean = false,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tactile = LocalTactileFeedback.current
    // One bounded scale per cell (Tangram pattern): pop-settle when a
    // piece lands or is crowned here, pulse once on selection. Settle
    // wins over pulse; both snap with Reduce Motion.
    val reduceMotion = LocalReduceMotion.current
    val reduceMotionNow = rememberUpdatedState(reduceMotion)
    val pieceScale = remember { Animatable(1f) }
    var prevSeat by remember { mutableStateOf(seat) }
    var prevKing by remember { mutableStateOf(king) }
    var prevSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(seat, king, selected) {
        val wasSeat = prevSeat
        val wasKing = prevKing
        val wasSelected = prevSelected
        prevSeat = seat
        prevKing = king
        prevSelected = selected
        if (reduceMotionNow.value) {
            pieceScale.snapTo(1f)
        } else if (seat != null && (wasSeat != seat || (king && !wasKing))) {
            pieceScale.snapTo(0.72f)
            pieceScale.animateTo(1f, VaultMotion.piece())
        } else if (selected && !wasSelected) {
            pieceScale.snapTo(1.07f)
            pieceScale.animateTo(1f, tween(Tokens.Motion.quickMs))
        }
    }
    Box(
        modifier
            .semantics { contentDescription = label }
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.tertiaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                shape = RoundedCornerShape(4.dp),
            )
            .then(
                when {
                    enabled -> Modifier.clickable(onClick = onPlay)

                    // A tap on a square that is not an origin, destination
                    // or path square buzzes Reject instead of nothing.
                    rejectOnTap -> Modifier.pointerInput(Unit) {
                        detectTapGestures { tactile.reject() }
                    }

                    else -> Modifier.clickable(enabled = false, onClick = onPlay)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (destination && seat == null) {
            Box(Modifier.size(12.dp).background(VaultTheme.colors.brand, androidx.compose.foundation.shape.CircleShape))
        }
        if (seat != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(3.dp)
                    .graphicsLayer {
                        scaleX = pieceScale.value
                        scaleY = pieceScale.value
                    },
                contentAlignment = Alignment.Center,
            ) {
                Piece(PieceShape.Disc, VaultTheme.colors.seat(seat), Modifier.fillMaxSize())
                if (king) {
                    Text(
                        "K",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = Color.White,
                            shadow = androidx.compose.ui.graphics.Shadow(
                                color = Color.Black.copy(alpha = 0.55f),
                                offset = androidx.compose.ui.geometry.Offset(0f, 1.5f),
                                blurRadius = 2f,
                            ),
                        ),
                    )
                }
            }
        }
    }
}
