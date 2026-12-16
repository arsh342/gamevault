package app.gamevault.ui.gomoku

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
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
import kotlin.math.roundToInt

private const val BOARD_SIZE = 15

/** Seat 0's stone: dark slate. Seat 1's stone: cream, with this outline. */
private val DarkStone = Color(0xFF2E3440)
private val CreamStone = Color(0xFFF7F0DD)
private val StoneOutline = Color(0xFF4A4035)

@Composable
fun GomokuScreen(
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

    val board = snapshot.board as? BoardView.Gomoku
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    // FFI contract: cells are seat indices (-1 empty), 225 entries in
    // row-major order; lastMove and winningLine are cell indices.
    val cells = board.cells
    val winning = board.winningLine.map { it.toInt() and 0xFFFF }
    val lastMove = board.lastMove?.toInt()
    val legalMoves = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() }
    val boardDescription = if (over) {
        stringResource(R.string.gomoku_a11y_board_game_over)
    } else {
        val moverName = snapshot.seats.getOrNull(snapshot.toMove.toInt())?.name ?: stringResource(R.string.common_player)
        val stones0 = cells.count { it.toInt() == 0 }
        val stones1 = cells.count { it.toInt() == 1 }
        stringResource(R.string.gomoku_a11y_board_status, moverName, stones0, stones1)
    }
    // Last-move narration for the status live region, in the same
    // row/column words the stone's own node uses. The board view exposes
    // lastMove and the stone there names its seat; omitted on the mover's
    // own turn right after they played (turns strictly alternate).
    val lastEventLabel = lastMove?.takeIf { it in cells.indices }?.let { cell ->
        val seat = cells[cell].toInt()
        if (seat < 0 || seat == snapshot.toMove.toInt()) {
            null
        } else {
            val actor = snapshot.seats.getOrNull(seat)?.name ?: stringResource(R.string.default_local_name, seat + 1)
            stringResource(R.string.gomoku_status_played, actor, cell / BOARD_SIZE + 1, cell % BOARD_SIZE + 1)
        }
    }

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

            else -> lastEventLabel?.let { stringResource(R.string.gomoku_status_event_suffix, it) }.orEmpty()
        },
        boardAspectRatio = 1f,
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
    ) { modifier ->
        // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            GomokuBoard(
                cells = cells,
                lastMove = lastMove,
                winningLine = winning,
                legalMoves = legalMoves,
                humanTurn = humanTurn,
                seatNames = snapshot.seats.map { it.name },
                boardDescription = boardDescription,
                onCell = vm::play,
                modifier = modifier,
            )
        }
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

/**
 * The nearest cell (row-major index) to a tap at (`x`, `y`) in a
 * `width`×`height` board area, or `null` for a degenerate area. The
 * intersections sit at the centres of the 15×15 cells, so the nearest
 * intersection to a tap is its cell, clamped to the board edges.
 */
private fun gomokuCellForOffset(x: Float, y: Float, width: Float, height: Float): Int? {
    if (width <= 0f || height <= 0f) return null
    val cell = minOf(width, height) / BOARD_SIZE
    if (cell <= 0f) return null
    val originX = (width - cell * BOARD_SIZE) / 2f
    val originY = (height - cell * BOARD_SIZE) / 2f
    val col = ((x - originX) / cell - 0.5f).roundToInt().coerceIn(0, BOARD_SIZE - 1)
    val row = ((y - originY) / cell - 0.5f).roundToInt().coerceIn(0, BOARD_SIZE - 1)
    return row * BOARD_SIZE + col
}

@Composable
private fun GomokuBoard(
    cells: List<Byte>,
    lastMove: Int?,
    winningLine: List<Int>,
    legalMoves: Set<Int>,
    humanTurn: Boolean,
    seatNames: List<String>,
    boardDescription: String,
    onCell: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val gridColor = scheme.onSurfaceVariant.copy(alpha = 0.65f)
    val hoshiColor = scheme.onSurfaceVariant
    val primary = scheme.primary
    val winningSet = winningLine.toSet()
    val tactile = LocalTactileFeedback.current
    // Settle for the just-placed stone only (the Canvas draws every stone;
    // scaling just the last one keeps the cost at one Animatable and
    // reads as the stone landing). Snap with Reduce Motion.
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val stonePop = remember { Animatable(1f) }
    var prevLastMove by remember { mutableStateOf(lastMove) }
    LaunchedEffect(lastMove) {
        val was = prevLastMove
        prevLastMove = lastMove
        if (lastMove != null && was != lastMove && !reduceMotionNow.value) {
            stonePop.snapTo(0.65f)
            stonePop.animateTo(1f, VaultMotion.piece())
        } else {
            stonePop.snapTo(1f)
        }
    }

    BoxWithConstraints(
        modifier
            // One board-level description plus a node per stone (below);
            // deliberately no node per empty cell.
            .semantics { contentDescription = boardDescription }
            .pointerInput(humanTurn, legalMoves) {
                detectTapGestures { offset ->
                    if (!humanTurn) return@detectTapGestures
                    val cell = gomokuCellForOffset(
                        offset.x,
                        offset.y,
                        size.width.toFloat(),
                        size.height.toFloat(),
                    ) ?: return@detectTapGestures
                    // A tap on an occupied intersection is illegal: buzz
                    // Reject (a legal tap is left to the VM's Move cue).
                    if (cell in legalMoves) {
                        onCell(cell)
                    } else {
                        tactile.reject()
                    }
                }
            },
    ) {
        val cellDp = minOf(maxWidth, maxHeight) / BOARD_SIZE
        val originXDp = (maxWidth - cellDp * BOARD_SIZE) / 2
        val originYDp = (maxHeight - cellDp * BOARD_SIZE) / 2

        Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
            val cell = minOf(size.width, size.height) / BOARD_SIZE
            if (cell <= 0f) return@Canvas
            val originX = (size.width - cell * BOARD_SIZE) / 2f
            val originY = (size.height - cell * BOARD_SIZE) / 2f
            fun centre(row: Int, col: Int): Offset = Offset(originX + (col + 0.5f) * cell, originY + (row + 0.5f) * cell)

            val lineWidth = (cell * 0.045f).coerceAtLeast(1f)
            // Grid lines across the intersections, with a heavier border.
            for (i in 0 until BOARD_SIZE) {
                drawLine(gridColor, centre(0, i), centre(BOARD_SIZE - 1, i), strokeWidth = lineWidth)
                drawLine(gridColor, centre(i, 0), centre(i, BOARD_SIZE - 1), strokeWidth = lineWidth)
            }
            val first = centre(0, 0)
            val last = centre(BOARD_SIZE - 1, BOARD_SIZE - 1)
            drawRect(
                gridColor,
                topLeft = first,
                size = Size(last.x - first.x, last.y - first.y),
                style = Stroke(width = (cell * 0.08f).coerceAtLeast(1f)),
            )
            // Star points (hoshi).
            for (r in listOf(3, 7, 11)) {
                for (c in listOf(3, 7, 11)) {
                    drawCircle(hoshiColor, radius = cell * 0.09f, center = centre(r, c))
                }
            }

            val stoneRadius = cell * 0.42f
            // Winning-stone halos, drawn behind the stones.
            for (index in winningLine) {
                if (index in cells.indices) {
                    drawCircle(
                        primary.copy(alpha = 0.30f),
                        radius = stoneRadius * 1.22f,
                        center = centre(index / BOARD_SIZE, index % BOARD_SIZE),
                    )
                }
            }
            // Stones: seat 0 dark slate, seat 1 cream with an outline.
            for (index in cells.indices) {
                val seat = cells[index].toInt()
                if (seat < 0) continue
                val centre = centre(index / BOARD_SIZE, index % BOARD_SIZE)
                val fill = if (seat == 0) DarkStone else CreamStone
                val r = if (index == lastMove) stoneRadius * stonePop.value else stoneRadius
                drawCircle(fill, radius = r, center = centre)
                drawCircle(
                    StoneOutline,
                    radius = r,
                    center = centre,
                    style = Stroke(width = (cell * 0.05f).coerceAtLeast(1f)),
                )
            }
            // The winning stroke itself, when the highlighted cells form a
            // straight line (a single run, overlines included).
            val sorted = winningLine.sorted()
            if (sorted.size >= 5) {
                val step = sorted[1] - sorted[0]
                val straight = step > 0 && (1 until sorted.size).all { sorted[it] - sorted[it - 1] == step }
                if (straight) {
                    val a = centre(sorted.first() / BOARD_SIZE, sorted.first() % BOARD_SIZE)
                    val b = centre(sorted.last() / BOARD_SIZE, sorted.last() % BOARD_SIZE)
                    val distance = (b - a).getDistance()
                    if (distance > 0f) {
                        val dir = (b - a) / distance
                        drawLine(
                            primary.copy(alpha = 0.9f),
                            a - dir * (cell * 0.3f),
                            b + dir * (cell * 0.3f),
                            strokeWidth = cell * 0.16f,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
            // Last-move marker ring.
            if (lastMove != null && lastMove in cells.indices && cells[lastMove] >= 0) {
                drawCircle(
                    primary,
                    radius = stoneRadius * 1.12f,
                    center = centre(lastMove / BOARD_SIZE, lastMove % BOARD_SIZE),
                    style = Stroke(width = (cell * 0.07f).coerceAtLeast(1f)),
                )
            }
        }

        // A semantics node for each stone placed; empty cells get none.
        for (index in cells.indices) {
            val seat = cells[index].toInt()
            if (seat < 0) continue
            val row = index / BOARD_SIZE
            val col = index % BOARD_SIZE
            val suffix = (if (index in winningSet) stringResource(R.string.gomoku_a11y_winning_stone_suffix) else "") +
                (if (index == lastMove) stringResource(R.string.gomoku_a11y_last_move_suffix) else "")
            val ownerLabel = seatNames.getOrElse(seat) { stringResource(R.string.common_seat_number, seat + 1) }
            val stoneDescription = stringResource(R.string.gomoku_a11y_stone, ownerLabel, row + 1, col + 1, suffix)
            Box(
                Modifier
                    .offset(originXDp + cellDp * col, originYDp + cellDp * row)
                    .size(cellDp)
                    .semantics {
                        contentDescription = stoneDescription
                    },
            )
        }

        // TalkBack playability: the board is pointer-driven, so give every
        // legal empty intersection its own clickable semantics node. Without
        // this a TalkBack user can review stones but can never place one.
        if (humanTurn) {
            for (cell in legalMoves) {
                if (cell !in cells.indices || cells[cell] >= 0) continue
                val row = cell / BOARD_SIZE
                val col = cell % BOARD_SIZE
                val emptyDescription = stringResource(R.string.gomoku_a11y_empty_can_move, row + 1, col + 1)
                Box(
                    Modifier
                        .offset(originXDp + cellDp * col, originYDp + cellDp * row)
                        .size(cellDp)
                        .semantics {
                            contentDescription = emptyDescription
                        }
                        .clickable(role = Role.Button) { onCell(cell) },
                )
            }
        }
    }
}
