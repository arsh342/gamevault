package app.gamevault.ui.fourinarow
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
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
import app.gamevault.ui.components.TurnGameLayout
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay

@Composable
fun FourInARowScreen(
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

    val board = snapshot.board as? BoardView.FourInARow
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val cells = board.cells
    val winning = board.winningCells.map { it.toInt() and 0xFF }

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
        status = when {
            over -> finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat)
            snapshot.aiToMove -> stringResource(R.string.common_ai_thinking)
            else -> ""
        },
        boardAspectRatio = 7f / 6f,
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
    ) { modifier ->
        Board(
            cells = cells,
            winningCells = winning,
            canPlay = { humanTurn && it.toUInt() in snapshot.legalMoves },
            onDrop = vm::play,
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

@Composable
private fun Board(
    cells: List<Byte>,
    winningCells: List<Int>,
    canPlay: (Int) -> Boolean,
    onDrop: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cols = 7
    val rows = 6
    val reduceMotion = LocalReduceMotion.current
    val tactile = LocalTactileFeedback.current
    var prevCells by remember { mutableStateOf<List<Byte>>(emptyList()) }
    val newIndex = cells.indices.lastOrNull { prevCells.getOrElse(it) { (-1).toByte() } < 0 && cells[it] >= 0 }
    val drop = remember { Animatable(0f) }
    // Single effect: captures newIndex from this composition and animates it.
    // (Splitting prevCells/newIndex into two effects cancelled the animation
    // the frame prevCells updated, leaving the disc stuck offset off-cell.)
    LaunchedEffect(cells) {
        val landed = newIndex
        prevCells = cells
        if (landed != null) {
            // The drop is the placement animation, but Reduce Motion
            // replaces the fall with an instant landing.
            if (reduceMotion) {
                drop.snapTo(0f)
            } else {
                drop.snapTo(-1.6f)
                drop.animateTo(0f, tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing))
            }
        }
    }
    // Columns a disc can still drop into this turn (the snapshot's legal
    // moves are exactly those column codes while it is the human's turn).
    val playableColumns = (0 until cols).filter { canPlay(it) }.toSet()
    Column(
        modifier
            .fillMaxSize()
            // One tap handler for the whole board, replacing a clickable
            // on every cell (42 identical TalkBack buttons). A tap drops
            // in its column; the 3dp gaps between cells divide
            // proportionally, within a couple of dp of the cell edges.
            .pointerInput(playableColumns, onDrop) {
                detectTapGestures { offset ->
                    if (size.width > 0) {
                        val col = (offset.x / size.width * cols).toInt().coerceIn(0, cols - 1)
                        if (col in playableColumns) {
                            onDrop(col)
                        } else if (playableColumns.isNotEmpty()) {
                            // Tapping a full column on the human's turn is
                            // an illegal drop: buzz Reject. (No playable
                            // columns means AI turn / game over: no cue.)
                            tactile.reject()
                        }
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (r in rows - 1 downTo 0) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(3.dp),
            ) {
                for (c in 0 until cols) {
                    val idx = r * cols + c
                    val cell = cells.getOrElse(idx) { (-1).toByte() }
                    val isWinning = winningCells.contains(idx)
                    // The lowest empty cell of a playable column: where a
                    // dropped disc lands, and the column's one button.
                    val isLandingCell = c in playableColumns && cell < 0 &&
                        (0 until r).all { cells.getOrElse(it * cols + c) { (-1).toByte() } >= 0 }
                    Cell(
                        // Row is counted from the bottom (r = 0 is the lowest
                        // row), matching how the board is read.
                        label = (
                            when {
                                cell < 0 -> stringResource(R.string.fourinarow_a11y_cell_empty, c + 1, r + 1)
                                isWinning -> stringResource(R.string.fourinarow_a11y_cell_winning, c + 1, r + 1, cell.toInt() + 1)
                                else -> stringResource(R.string.fourinarow_a11y_cell_disc, c + 1, r + 1, cell.toInt() + 1)
                            }
                            ) + if (isLandingCell) stringResource(R.string.fourinarow_a11y_will_land_suffix) else "",
                        seat = if (cell >= 0) cell.toInt() else null,
                        isWinning = isWinning,
                        dropFraction = if (idx == newIndex) drop.value else 0f,
                        isLanding = isLandingCell,
                        dropLabel = stringResource(R.string.fourinarow_a11y_drop_disc, c + 1),
                        onDrop = { onDrop(c) },
                        modifier = Modifier.weight(1f).aspectRatio(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun Cell(
    label: String,
    seat: Int?,
    isWinning: Boolean,
    dropFraction: Float = 0f,
    isLanding: Boolean,
    dropLabel: String,
    onDrop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val color = seat?.let { VaultTheme.colors.seat(it) }
    Box(
        modifier
            // Only the landing cell is focusable/activatable (keyboard
            // Enter/Space, TalkBack double-tap and the custom action all
            // drop into its column); every other cell stays a plain
            // reviewable description. Pointer taps are handled once by
            // the board's pointerInput above.
            .then(
                if (isLanding) {
                    Modifier
                        .focusable()
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.Spacebar, Key.Enter -> {
                                    onDrop()
                                    true
                                }

                                else -> false
                            }
                        }
                } else {
                    Modifier
                },
            )
            .semantics {
                contentDescription = label
                if (isLanding) {
                    role = Role.Button
                    onClick {
                        onDrop()
                        true
                    }
                    customActions = listOf(
                        CustomAccessibilityAction(dropLabel) {
                            onDrop()
                            true
                        },
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(2.dp),
            shape = androidx.compose.foundation.shape.CircleShape,
            color = when {
                isWinning -> MaterialTheme.colorScheme.primaryContainer
                color != null -> color
                else -> MaterialTheme.colorScheme.surfaceContainerHighest
            },
            border = androidx.compose.foundation.BorderStroke(
                if (isWinning) 3.dp else 1.dp,
                if (isWinning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
            ),
        ) {
            if (color != null) {
                Piece(PieceShape.Disc, color, Modifier.offset(y = (dropFraction * 56).dp).fillMaxSize().padding(2.dp))
            }
        }
    }
}
