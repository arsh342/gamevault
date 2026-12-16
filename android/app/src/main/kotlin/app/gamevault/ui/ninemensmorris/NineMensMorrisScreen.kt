package app.gamevault.ui.ninemensmorris

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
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

/** Seat 0's stone: near-black, with a pale outline so it reads on a dark well. */
private val DarkStone = Color(0xFF1C1A16)
private val DarkStoneOutline = Color(0xFF8C8578)

/** Seat 1's stone: cream/white, with a dark outline. */
private val LightStone = Color(0xFFFFFCF5)
private val LightStoneOutline = Color(0xFF1C1A16)

/**
 * `(row, col)` of every point on the 7×7 lattice, in core point order:
 * outer square inset 0, middle inset 1, inner inset 2, each listed
 * clockwise from its top-left corner. Must match `COORDS` in
 * `nine_mens_morris.rs`.
 */
private val PointCoords: List<Pair<Int, Int>> = listOf(
    0 to 0, 0 to 3, 0 to 6, 3 to 6, 6 to 6, 6 to 3, 6 to 0, 3 to 0,
    1 to 1, 1 to 3, 1 to 5, 3 to 5, 5 to 5, 5 to 3, 5 to 1, 3 to 1,
    2 to 2, 2 to 3, 2 to 4, 3 to 4, 4 to 4, 4 to 3, 4 to 2, 3 to 2,
)

/** Segments along the three squares (consecutive points around each). */
private val SquareSegments: List<Pair<Int, Int>> =
    listOf(0, 8, 16).flatMap { base -> (0..7).map { base + it to base + (it + 1) % 8 } }

/** The four spokes joining the side midpoints across the squares. */
private val ConnectorSegments: List<Pair<Int, Int>> = listOf(
    1 to 9,
    9 to 17,
    3 to 11,
    11 to 19,
    5 to 13,
    13 to 21,
    7 to 15,
    15 to 23,
)

private val BoardSegments: List<Pair<Int, Int>> = SquareSegments + ConnectorSegments

/** Landing point of a move code: place/capture point, or a slide's `to`. */
private fun codeDestination(code: Int): Int = when (code) {
    in 0..23 -> code
    in 100 until 1000 -> (code - 100) % 24
    in 1000..1023 -> code - 1000
    else -> -1
}

/** Point a sliding stone leaves, or null for place/capture codes. */
private fun codeSource(code: Int): Int? = if (code in 100 until 1000) (code - 100) / 24 else null

@Composable
fun NineMensMorrisScreen(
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

    val board = snapshot.board as? BoardView.NineMensMorris
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val points = board.points
    val boardPhase = board.phase.toInt()
    val boardMustCapture = board.mustCapture
    val boardLastMove = board.lastMove?.toInt()
    val hand0 = board.hand.getOrNull(0)?.toInt() ?: 0
    val hand1 = board.hand.getOrNull(1)?.toInt() ?: 0
    val name0 = setup.names.getOrElse(0) { stringResource(R.string.default_local_name, 1) }
    val name1 = setup.names.getOrElse(1) { stringResource(R.string.default_local_name, 2) }
    val onBoard0 = points.count { it.toInt() == 0 }
    val onBoard1 = points.count { it.toInt() == 1 }
    val toMove = snapshot.toMove.toInt()
    val toMoveName = snapshot.seats.getOrNull(toMove)?.name ?: stringResource(R.string.common_player)
    val reduceMotion = LocalReduceMotion.current

    TurnGameLayout(
        snapshot = snapshot,
        setup = setup,
        scores = scores,
        status = when {
            over -> finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat)

            snapshot.aiToMove -> stringResource(R.string.common_ai_thinking)

            boardMustCapture -> stringResource(R.string.ninemensmorris_must_capture, toMoveName)

            else -> ""
        },
        boardAspectRatio = 1f,
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
        // Wide: the header count-line is deleted; its per-seat stone
        // counts fold into the identity chips (name + stones + score).
        // Stones are the in-hand count while placing (mirroring the
        // header's global switch), else the on-board count. The
        // mancala_stones plural supplies the single-seat wording (no
        // morris-specific single-seat string exists); portrait keeps
        // the precise header wording above the board.
        wideShowHeader = false,
        wideChipDetail = { seat ->
            val stones = if (hand0 > 0 || hand1 > 0) {
                if (seat == 0) hand0 else hand1
            } else {
                if (seat == 0) onBoard0 else onBoard1
            }
            pluralStringResource(R.plurals.mancala_stones, stones, stones)
        },
        header = {
            // Stones still in hand while placing, stones on the board after.
            val text = if (hand0 > 0 || hand1 > 0) {
                stringResource(R.string.ninemensmorris_hand_to_place, name0, hand0, name1, hand1)
            } else {
                stringResource(R.string.ninemensmorris_stones_on_board, name0, onBoard0, name1, onBoard1)
            }
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) { modifier ->
        // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            MorrisBoard(
                points = points,
                mustCapture = boardMustCapture,
                lastMoveCode = boardLastMove,
                legalCodes = snapshot.legalMoves.map { it.toInt() }.toSet(),
                humanTurn = humanTurn,
                toMoveSeat = toMove,
                seatNames = listOf(name0, name1),
                reduceMotion = reduceMotion,
                moveCountKey = snapshot.moveCount.toInt(),
                onCode = vm::play,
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
 * The Morris board drawn on a [Canvas]: three squares and their midpoint
 * connectors, stones as circles, dots on legal destination points, a ring
 * on stones that can move, a lifted circle on the selected stone, and a
 * pulsing ring on capture targets while a mill capture is owed. Tap targets
 * are invisible boxes over the points, with per-point semantics.
 *
 * Tap flow (driven by the legal move codes, so it is phase-agnostic):
 * a capture code while a capture is owed; otherwise a slide code from the
 * selected stone; otherwise a place code on an empty point; tapping an own
 * stone that can move selects it (tapping it again deselects).
 */
@Composable
private fun MorrisBoard(
    points: List<Byte>,
    mustCapture: Boolean,
    lastMoveCode: Int?,
    legalCodes: Set<Int>,
    humanTurn: Boolean,
    toMoveSeat: Int,
    seatNames: List<String>,
    reduceMotion: Boolean,
    moveCountKey: Int,
    onCode: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme

    var selected by remember { mutableStateOf<Int?>(null) }
    // Any successful move (or undo/restart) starts a fresh selection.
    LaunchedEffect(moveCountKey) { selected = null }

    val tactile = LocalTactileFeedback.current
    // Bounded pops in the Canvas below: the stone at the last move's
    // destination settles in, and a newly selected stone pulses once
    // (on top of its existing lifted draw). Both snap with Reduce Motion.
    val destPoint = lastMoveCode?.let { codeDestination(it) }?.takeIf { it in 0..23 }
    val destPop = remember { Animatable(1f) }
    var prevDestPoint by remember { mutableStateOf(destPoint) }
    LaunchedEffect(destPoint) {
        val was = prevDestPoint
        prevDestPoint = destPoint
        if (destPoint != null && was != destPoint && !reduceMotion) {
            destPop.snapTo(0.7f)
            destPop.animateTo(1f, VaultMotion.piece())
        } else {
            destPop.snapTo(1f)
        }
    }
    val selPop = remember { Animatable(1f) }
    LaunchedEffect(selected) {
        if (selected != null && !reduceMotion) {
            selPop.snapTo(1.09f)
            selPop.animateTo(1f, tween(Tokens.Motion.quickMs))
        } else {
            selPop.snapTo(1f)
        }
    }

    // Non-capture codes only: place points and slide destinations/sources.
    val destinations = remember(legalCodes) {
        legalCodes.filter { it < 1000 }.map { codeDestination(it) }.filter { it in 0..23 }.toSet()
    }
    val sources = remember(legalCodes) {
        legalCodes.mapNotNull { codeSource(it) }.toSet()
    }
    val captureTargets = remember(legalCodes) {
        legalCodes.filter { it >= 1000 }.map { codeDestination(it) }.filter { it in 0..23 }.toSet()
    }
    val selectedDestinations = remember(legalCodes, selected) {
        val sel = selected
        if (sel == null) {
            emptySet()
        } else {
            legalCodes.filter { codeSource(it) == sel }.map { codeDestination(it) }.toSet()
        }
    }
    val visibleDestinations = if (selected != null) selectedDestinations else destinations

    val pulseTransition = rememberInfiniteTransition(label = "capturePulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "capturePulse",
    )
    // captureAlpha/captureScale are derived inside the Canvas draw block
    // below (draw phase) so the infinite pulse does not recompose the
    // whole board every frame, even when no capture is owed.

    fun ownerOf(point: Int): Int = points.getOrElse(point) { (-1).toByte() }.toInt()

    val handlePoint: (Int) -> Unit = { point ->
        if (humanTurn) {
            if (mustCapture) {
                val code = 1000 + point
                if (code in legalCodes) {
                    onCode(code)
                } else {
                    tactile.reject()
                }
            } else {
                val sel = selected
                val slideCode = if (sel != null) 100 + sel * 24 + point else -1
                if (sel != null && slideCode in legalCodes) {
                    onCode(slideCode)
                    selected = null
                } else if (ownerOf(point) == -1 && point in legalCodes) {
                    onCode(point)
                } else if (ownerOf(point) == toMoveSeat && point in sources) {
                    selected = if (sel == point) null else point
                    tactile.select()
                } else {
                    selected = null
                    tactile.reject()
                }
            }
        }
    }

    BoxWithConstraints(modifier) {
        val side = minOf(maxWidth, maxHeight)
        val unit = side / 7.4f
        val pad = unit * 0.7f
        val tap = unit * 0.98f

        Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
            val u = size.minDimension / 7.4f
            val p0 = u * 0.7f
            val stoneRadius = u * 0.40f
            fun px(point: Int): Offset {
                val (row, col) = PointCoords[point]
                return Offset(p0 + col * u, p0 + row * u)
            }

            // Squares and connectors.
            for ((a, b) in BoardSegments) {
                drawLine(
                    color = scheme.onSurfaceVariant.copy(alpha = 0.75f),
                    start = px(a),
                    end = px(b),
                    strokeWidth = u * 0.06f,
                    cap = StrokeCap.Round,
                )
            }

            // Dots on legal destinations for the human turn.
            if (humanTurn && !mustCapture) {
                for (point in visibleDestinations) {
                    drawCircle(
                        color = scheme.primary.copy(alpha = 0.55f),
                        radius = u * 0.14f,
                        center = px(point),
                    )
                }
                // Ring on each stone that can slide (until one is selected).
                if (selected == null) {
                    for (point in sources) {
                        drawCircle(
                            color = scheme.primary.copy(alpha = 0.45f),
                            radius = stoneRadius + u * 0.07f,
                            center = px(point),
                            style = Stroke(width = u * 0.045f),
                        )
                    }
                }
            }

            // Stones; the selected one lifts (raised and slightly larger).
            for (point in 0 until minOf(24, points.size)) {
                val owner = ownerOf(point)
                if (owner !in 0..1) continue
                val base = px(point)
                val isSelected = point == selected
                val center = if (isSelected) Offset(base.x, base.y - u * 0.20f) else base
                val popFactor = when {
                    point == destPoint -> destPop.value
                    isSelected -> selPop.value
                    else -> 1f
                }
                val radius = (if (isSelected) stoneRadius * 1.1f else stoneRadius) * popFactor
                if (isSelected) {
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.18f),
                        radius = radius,
                        center = Offset(base.x, base.y + u * 0.06f),
                    )
                }
                val fill = if (owner == 0) DarkStone else LightStone
                val outline = if (owner == 0) DarkStoneOutline else LightStoneOutline
                drawCircle(color = fill, radius = radius, center = center)
                drawCircle(
                    color = outline,
                    radius = radius,
                    center = center,
                    style = Stroke(width = if (isSelected) u * 0.07f else u * 0.045f),
                )
                if (isSelected) {
                    drawCircle(
                        color = scheme.primary,
                        radius = radius + u * 0.09f,
                        center = center,
                        style = Stroke(width = u * 0.06f),
                    )
                }
            }

            // Where the last move landed.
            val lastPoint = lastMoveCode?.let { codeDestination(it) }?.takeIf { it in 0..23 }
            if (lastPoint != null) {
                drawCircle(
                    color = scheme.primary.copy(alpha = 0.85f),
                    radius = stoneRadius + u * 0.11f,
                    center = px(lastPoint),
                    style = Stroke(width = u * 0.06f),
                )
            }

            // Pulsing rings on the stones that may be captured.
            val captureAlpha = if (reduceMotion) 0.85f else pulse
            val captureScale = if (reduceMotion) 1.18f else 1.08f + 0.28f * pulse
            if (mustCapture) {
                for (point in captureTargets) {
                    drawCircle(
                        color = scheme.primary.copy(alpha = captureAlpha),
                        radius = stoneRadius * captureScale + u * 0.05f,
                        center = px(point),
                        style = Stroke(width = u * 0.07f),
                    )
                }
            }
        }

        // Invisible tap targets with per-point semantics, over the canvas.
        for (point in 0 until minOf(24, points.size)) {
            val (row, col) = PointCoords[point]
            val owner = ownerOf(point)
            val isSelected = point == selected
            val canMove = !mustCapture && humanTurn && (
                (owner == -1 && point in visibleDestinations) ||
                    (owner == toMoveSeat && point in sources)
                )
            // Enabled only where a tap does something: a capture target, a
            // placement point (its own code is legal), a slide destination
            // of the selected stone, or a stone that can be (de)selected.
            val tappable = humanTurn && (
                (mustCapture && point in captureTargets) ||
                    (
                        !mustCapture && (
                            (selected != null && point in selectedDestinations) ||
                                (selected == null && owner == -1 && point in legalCodes) ||
                                point in sources ||
                                isSelected
                            )
                        )
                )
            val isLastPoint = lastMoveCode?.let { codeDestination(it) } == point
            val seatName0 = seatNames.getOrElse(0) { stringResource(R.string.common_seat_number, 1) }
            val seatName1 = seatNames.getOrElse(1) { stringResource(R.string.common_seat_number, 2) }
            val pointLabel = when (owner) {
                -1 -> stringResource(R.string.ninemensmorris_point_empty, point + 1)
                0 -> stringResource(R.string.ninemensmorris_point_stone, point + 1, seatName0)
                else -> stringResource(R.string.ninemensmorris_point_stone, point + 1, seatName1)
            } + when {
                isSelected -> stringResource(R.string.common_selected_suffix)
                mustCapture && point in captureTargets -> stringResource(R.string.ninemensmorris_can_capture_suffix)
                canMove -> stringResource(R.string.ninemensmorris_can_move_suffix)
                else -> ""
            } + (if (isLastPoint) stringResource(R.string.ninemensmorris_last_move_suffix) else "")
            Box(
                Modifier
                    .offset(x = pad + unit * col - tap / 2, y = pad + unit * row - tap / 2)
                    .size(tap)
                    .semantics { contentDescription = pointLabel }
                    .clip(CircleShape)
                    .then(
                        when {
                            tappable -> Modifier.clickable(role = Role.Button) { handlePoint(point) }

                            // A tap on a point that does nothing right now
                            // (not a source, destination or capture target)
                            // buzzes Reject on the human's turn.
                            humanTurn -> Modifier.pointerInput(Unit) {
                                detectTapGestures { tactile.reject() }
                            }

                            else -> Modifier.clickable(enabled = false, role = Role.Button) { handlePoint(point) }
                        },
                    ),
            )
        }
    }
}
