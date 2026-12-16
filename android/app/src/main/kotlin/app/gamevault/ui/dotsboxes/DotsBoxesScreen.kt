package app.gamevault.ui.dotsboxes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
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
import app.gamevault.ui.components.Plaques
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.TurnGameLayout
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun DotsBoxesScreen(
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

    val board = snapshot.board as? BoardView.DotsBoxes
    if (board == null) {
        UnavailableBoard(onClose)
        return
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
            else -> ""
        },
        boardAspectRatio = 1f,
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
    ) { modifier ->
        // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            DotsBoard(
                board = board,
                enabled = humanTurn,
                legalLines = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() },
                lastLine = snapshot.lastMove?.toInt(),
                lastLineKey = snapshot.revision,
                seatNames = snapshot.seats.map { it.name },
                modifier = modifier,
                onLine = vm::play,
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

@Composable
private fun DotsBoard(
    board: BoardView.DotsBoxes,
    enabled: Boolean,
    legalLines: Set<Int>,
    lastLine: Int?,
    lastLineKey: ULong,
    seatNames: List<String>,
    modifier: Modifier,
    onLine: (Int) -> Unit,
) {
    val rows = board.rows.toInt()
    val cols = board.cols.toInt()
    val colors = MaterialTheme.colorScheme
    val seatColors = VaultTheme.colors
    val tactile = LocalTactileFeedback.current
    val reduceMotion = LocalReduceMotion.current
    val lastCompleted = remember(board.lastCompleted) { board.lastCompleted.map { it.toInt() }.toSet() }
    // Draw-in for the line just drawn (and a fade for any box it claimed),
    // instead of both popping in fully drawn. Snap with Reduce Motion.
    val lineProgress = remember { Animatable(1f) }
    var prevLastLineKey by remember { mutableStateOf(lastLineKey) }
    LaunchedEffect(lastLine, lastLineKey) {
        val wasKey = prevLastLineKey
        prevLastLineKey = lastLineKey
        if (lastLine == null || wasKey == lastLineKey || reduceMotion) {
            lineProgress.snapTo(1f)
        } else {
            lineProgress.snapTo(0f)
            lineProgress.animateTo(
                1f,
                tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing),
            )
        }
    }
    // legalLines is a pointerInput key below: without it the tap handler
    // keeps the onLine/legal-move closure from an earlier composition
    // (stale validation) because rows/cols/enabled rarely change in
    // local pass-and-play.
    BoxWithConstraints(modifier) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(rows, cols, enabled, legalLines) {
                if (!enabled) return@pointerInput
                detectTapGestures { tap ->
                    val inset = 12.dp.toPx()
                    val spacingX = (size.width - inset * 2) / cols
                    val spacingY = (size.height - inset * 2) / rows
                    val x = (tap.x - inset) / spacingX
                    val y = (tap.y - inset) / spacingY
                    val nearRow = y.roundToInt()
                    val nearCol = x.roundToInt()
                    val horizontalDistance = kotlin.math.abs(y - nearRow)
                    val verticalDistance = kotlin.math.abs(x - nearCol)
                    if (horizontalDistance < 0.14f && verticalDistance < 0.14f) return@detectTapGestures

                    val horizontal = if (horizontalDistance <= 0.5f && nearRow in 0..rows && x >= 0 && x < cols) {
                        nearRow * cols + x.toInt().coerceIn(0, cols - 1)
                    } else {
                        null
                    }
                    val horizontalCount = (rows + 1) * cols
                    val vertical = if (verticalDistance <= 0.5f && nearCol in 0..cols && y >= 0 && y < rows) {
                        horizontalCount + y.toInt().coerceIn(0, rows - 1) * (cols + 1) + nearCol
                    } else {
                        null
                    }
                    val selected = when {
                        horizontal == null -> vertical
                        vertical == null -> horizontal
                        horizontalDistance <= verticalDistance -> horizontal
                        else -> vertical
                    }
                    selected?.let { line ->
                        if (line in legalLines) {
                            onLine(line)
                        } else {
                            tactile.reject()
                        }
                    }
                }
            },
        ) {
            val inset = 12.dp.toPx()
            val spacingX = (size.width - inset * 2) / cols
            val spacingY = (size.height - inset * 2) / rows
            val horizontalCount = (rows + 1) * cols
            val lineWidth = 4.dp.toPx()
            val dotRadius = 5.dp.toPx()

            board.boxes.forEachIndexed { index, owner ->
                if (owner >= 0) {
                    val row = index / cols
                    val col = index % cols
                    // Boxes claimed by the just-drawn line fade in with it;
                    // older claimed boxes are already settled.
                    val boxAlpha = 0.18f * if (index in lastCompleted) lineProgress.value else 1f
                    drawRect(
                        color = seatColors.seat(owner.toInt()).copy(alpha = boxAlpha),
                        topLeft = Offset(inset + col * spacingX + lineWidth, inset + row * spacingY + lineWidth),
                        size = androidx.compose.ui.geometry.Size(spacingX - lineWidth * 2, spacingY - lineWidth * 2),
                    )
                }
            }

            board.lines.forEachIndexed { index, owner ->
                val color = if (owner >= 0) seatColors.seat(owner.toInt()) else colors.outline
                val start: Offset
                val end: Offset
                if (index < horizontalCount) {
                    val row = index / cols
                    val col = index % cols
                    start = Offset(inset + col * spacingX, inset + row * spacingY)
                    end = Offset(start.x + spacingX, start.y)
                } else {
                    val verticalIndex = index - horizontalCount
                    val row = verticalIndex / (cols + 1)
                    val col = verticalIndex % (cols + 1)
                    start = Offset(inset + col * spacingX, inset + row * spacingY)
                    end = Offset(start.x, start.y + spacingY)
                }
                // The just-drawn line draws in from its start point; every
                // other line is already settled (full length). Snap with
                // Reduce Motion (lineProgress is held at 1 there).
                val drawnEnd = if (index == lastLine) {
                    Offset(
                        start.x + (end.x - start.x) * lineProgress.value,
                        start.y + (end.y - start.y) * lineProgress.value,
                    )
                } else {
                    end
                }
                drawLine(color, start, drawnEnd, strokeWidth = if (owner >= 0) lineWidth else 2.dp.toPx(), cap = StrokeCap.Round)
            }
            for (row in 0..rows) {
                for (col in 0..cols) {
                    drawCircle(colors.onSurface, dotRadius, Offset(inset + col * spacingX, inset + row * spacingY))
                }
            }
        }

        // TalkBack layer: one semantics strip per potential line, aligned with
        // the Canvas geometry above (12dp inset, even spacing). Unclaimed
        // lines are clickable buttons on the human turn; claimed lines remain
        // readable review nodes. Without this the board is pointer-only.
        val insetDp = 12.dp
        val spacingXDp = (maxWidth - insetDp * 2) / cols.coerceAtLeast(1)
        val spacingYDp = (maxHeight - insetDp * 2) / rows.coerceAtLeast(1)
        val horizontalCount = (rows + 1) * cols

        for (r in 0..rows) {
            for (c in 0 until cols) {
                val code = r * cols + c
                val owner = board.lines.getOrElse(code) { (-1).toByte() }.toInt()
                val stripH = spacingYDp * 0.35f
                val ownerLabel = if (owner >= 0) {
                    stringResource(R.string.dotsboxes_a11y_drawn_by, seatNames.getOrElse(owner) { stringResource(R.string.common_seat_number, owner + 1) })
                } else {
                    stringResource(R.string.dotsboxes_a11y_empty)
                }
                val canDrawSuffix = if (owner < 0 && enabled) stringResource(R.string.dotsboxes_a11y_can_draw_suffix) else ""
                val lineDescription = stringResource(R.string.dotsboxes_a11y_horizontal_line, r + 1, rows + 1, c + 1, ownerLabel) + canDrawSuffix
                Box(
                    Modifier
                        .offset(x = insetDp + spacingXDp * c, y = insetDp + spacingYDp * r - stripH / 2)
                        .size(spacingXDp, stripH)
                        .semantics {
                            contentDescription = lineDescription
                            // TalkBack activation on a line that cannot be
                            // drawn right now is an illegal attempt: buzz
                            // Reject (pointer taps already reject in the
                            // Canvas handler above).
                            if (enabled && !(owner < 0 && code in legalLines)) {
                                onClick {
                                    tactile.reject()
                                    true
                                }
                            }
                        }
                        .then(
                            if (enabled && owner < 0 && code in legalLines) {
                                Modifier.clickable(role = Role.Button) { onLine(code) }
                            } else {
                                Modifier
                            },
                        ),
                )
            }
        }
        for (r in 0 until rows) {
            for (c in 0..cols) {
                val code = horizontalCount + r * (cols + 1) + c
                val owner = board.lines.getOrElse(code) { (-1).toByte() }.toInt()
                val stripW = spacingXDp * 0.35f
                val ownerLabel = if (owner >= 0) {
                    stringResource(R.string.dotsboxes_a11y_drawn_by, seatNames.getOrElse(owner) { stringResource(R.string.common_seat_number, owner + 1) })
                } else {
                    stringResource(R.string.dotsboxes_a11y_empty)
                }
                val canDrawSuffix = if (owner < 0 && enabled) stringResource(R.string.dotsboxes_a11y_can_draw_suffix) else ""
                val lineDescription = stringResource(R.string.dotsboxes_a11y_vertical_line, c + 1, cols + 1, r + 1, ownerLabel) + canDrawSuffix
                Box(
                    Modifier
                        .offset(x = insetDp + spacingXDp * c - stripW / 2, y = insetDp + spacingYDp * r)
                        .size(stripW, spacingYDp)
                        .semantics {
                            contentDescription = lineDescription
                            // TalkBack activation on a line that cannot be
                            // drawn right now is an illegal attempt: buzz
                            // Reject (pointer taps already reject in the
                            // Canvas handler above).
                            if (enabled && !(owner < 0 && code in legalLines)) {
                                onClick {
                                    tactile.reject()
                                    true
                                }
                            }
                        }
                        .then(
                            if (enabled && owner < 0 && code in legalLines) {
                                Modifier.clickable(role = Role.Button) { onLine(code) }
                            } else {
                                Modifier
                            },
                        ),
                )
            }
        }
    }
}
