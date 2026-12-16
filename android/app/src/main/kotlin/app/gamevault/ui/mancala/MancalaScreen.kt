package app.gamevault.ui.mancala

import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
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

/** Wooden frame and board colours (a physical Mancala board, fixed in every theme). */
private val WoodFrame = Color(0xFF6E3F16)
private val WoodBoard = Color(0xFFB57E3E)
private val WoodWell = Color(0xFF4A2A0E)
private val WoodRim = Color(0xFF8A5A24)
private val StoneFill = Color(0xFFF3E7C3)
private val StoneShadow = Color(0xFF2E1A06)
private val LastMoveRing = Color(0xFFFFD98A)

/**
 * Where drawn stones sit inside a well, as `(x, y)` fractions in −1..1 of the
 * spread applied by [drawStoneCluster]. A fixed mini-pattern keeps piles
 * deterministic; only the first `cap` entries are ever drawn.
 */
private val StoneOffsets: List<Pair<Float, Float>> = listOf(
    0f to 0f,
    -0.65f to -0.35f,
    0.60f to -0.45f,
    -0.55f to 0.40f,
    0.70f to 0.45f,
    -0.95f to 0f,
    0.95f to -0.05f,
    -0.20f to -0.75f,
    0.25f to 0.80f,
    -0.85f to 0.65f,
    0.85f to 0.75f,
    -0.35f to 0.05f,
    0.35f to -0.10f,
    -0.10f to 0.55f,
    0.10f to -0.55f,
    -0.75f to -0.65f,
    0.75f to -0.75f,
    -0.45f to -0.85f,
    0.45f to 0.85f,
    0f to 0.25f,
)

/** One small pit on the drawn board: its core index, column slot (1–6) and row (0 = top, 1 = bottom). */
private data class PitSpot(val pit: Int, val slot: Int, val row: Int)

/**
 * Pit layout in sowing order around the board. The top row reads right-to-left
 * in core indices (7 is beside seat 0's store, 12 beside seat 1's store), so
 * on screen it runs 12, 11, …, 7 from left to right; the bottom row is seat
 * 0's 0, 1, …, 5 left to right.
 */
private val PitSpots: List<PitSpot> = listOf(
    PitSpot(pit = 12, slot = 1, row = 0),
    PitSpot(pit = 11, slot = 2, row = 0),
    PitSpot(pit = 10, slot = 3, row = 0),
    PitSpot(pit = 9, slot = 4, row = 0),
    PitSpot(pit = 8, slot = 5, row = 0),
    PitSpot(pit = 7, slot = 6, row = 0),
    PitSpot(pit = 0, slot = 1, row = 1),
    PitSpot(pit = 1, slot = 2, row = 1),
    PitSpot(pit = 2, slot = 3, row = 1),
    PitSpot(pit = 3, slot = 4, row = 1),
    PitSpot(pit = 4, slot = 5, row = 1),
    PitSpot(pit = 5, slot = 6, row = 1),
)

/** Stores at the board ends: seat 1's store (13) on the left, seat 0's (6) on the right. `(pit, slot)`. */
private val StoreSpots: List<Pair<Int, Int>> = listOf(13 to 0, 6 to 7)

@Composable
fun MancalaScreen(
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

    val board = snapshot.board as? BoardView.Mancala
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val pits = board.pits
    val lastMove = board.lastMove?.let { it.toInt() and 0xFF }
    val legalPits = snapshot.legalMoves.map { it.toInt() and 0xFF }.toSet()

    // The last stone landed in its mover's store, so the same seat moves
    // again: the owner of the last-move pit is still the seat to move.
    val lastMover = lastMove?.let { pit ->
        when (pit) {
            in 0..5 -> 0
            in 7..12 -> 1
            else -> null
        }
    }
    val extraTurn = !over && lastMover != null && lastMover == snapshot.toMove.toInt()

    TurnGameLayout(
        snapshot = snapshot,
        setup = setup,
        scores = scores,
        status = when {
            over -> finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat)

            snapshot.aiToMove -> stringResource(R.string.common_ai_thinking)

            else -> {
                val name = snapshot.seats.getOrNull(snapshot.toMove.toInt())?.name ?: stringResource(R.string.common_player)
                if (extraTurn) {
                    stringResource(R.string.mancala_status_to_move_again, name)
                } else {
                    ""
                }
            }
        },
        boardAspectRatio = 2f,
        boardBorder = false,
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
    ) { modifier ->
        // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            MancalaBoard(
                pits = pits,
                lastMove = lastMove,
                legalPits = if (humanTurn) legalPits else emptySet(),
                humanTurn = humanTurn,
                canPlay = { humanTurn && it in legalPits },
                onPit = vm::play,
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
 * The wooden Mancala board, drawn on Canvas: a frame, two rows of six pit
 * wells and a store well at each end, with stones clustered in every well
 * (capped at 12 drawn stones per pit, 20 per store). Transparent boxes over
 * the wells carry the tap targets and the per-pit semantics, exactly aligned
 * with the drawn wells by sharing the same slot fractions. Legal pits glow
 * and pulse on the human turn (a steady ring instead with Reduce Motion).
 */
@Composable
private fun MancalaBoard(
    pits: List<Byte>,
    lastMove: Int?,
    legalPits: Set<Int>,
    humanTurn: Boolean,
    canPlay: (Int) -> Boolean,
    onPit: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val glowColor = MaterialTheme.colorScheme.primary
    val reduceMotion = LocalReduceMotion.current
    val tactile = LocalTactileFeedback.current
    // Stone settle: a sow redistributes stones across several wells at
    // once, so every well whose count changed pop-settles (the wells the
    // sow touched), keyed on the pits change. Snap with Reduce Motion.
    val pitPop = remember { Animatable(1f) }
    var prevPits by remember { mutableStateOf(pits) }
    var settlePits by remember { mutableStateOf<Set<Int>>(emptySet()) }
    LaunchedEffect(pits) {
        val changed = pits.indices.filter { prevPits.getOrElse(it) { 0.toByte() } != pits.getOrElse(it) { 0.toByte() } }.toSet()
        prevPits = pits
        settlePits = changed
        if (changed.isNotEmpty() && !reduceMotion) {
            pitPop.snapTo(0.82f)
            pitPop.animateTo(1f, VaultMotion.piece())
        } else {
            pitPop.snapTo(1f)
        }
    }
    val pulse by rememberInfiniteTransition(label = "mancalaLegalPulse").animateFloat(
        initialValue = 0.35f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "mancalaLegalPulse",
    )
    // pulse is read inside the Canvas draw block below (draw phase), not
    // here in composition, so the 60fps pulse does not recompose the board.

    BoxWithConstraints(modifier.fillMaxSize()) {
        // Geometry in dp for the tap/semantics overlays; the Canvas below
        // recomputes the identical fractions in px from its own size.
        val frame = minOf(maxWidth, maxHeight) * 0.06f
        val innerWidth = maxWidth - frame * 2
        val innerHeight = maxHeight - frame * 2
        val slotWidth = innerWidth / 8
        val pitRowHeight = innerHeight / 2
        val pitWidth = slotWidth * 0.94f
        val pitHeight = pitRowHeight * 0.94f
        val storeWidth = slotWidth * 0.86f
        val storeHeight = innerHeight * 0.92f

        Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
            val framePx = minOf(size.width, size.height) * 0.06f
            val innerLeft = framePx
            val innerTop = framePx
            val innerWPx = size.width - framePx * 2f
            val innerHPx = size.height - framePx * 2f
            val slotWPx = innerWPx / 8f
            val pitRowHPx = innerHPx / 2f
            val pitWPx = slotWPx * 0.94f
            val pitHPx = pitRowHPx * 0.94f
            val storeWPx = slotWPx * 0.86f
            val storeHPx = innerHPx * 0.92f
            val corner = minOf(size.width, size.height) * 0.14f
            val strokeUnit = minOf(size.width, size.height) * 0.015f

            // Wooden frame and board surface.
            drawRoundRect(
                color = WoodFrame,
                topLeft = Offset(0f, 0f),
                size = size,
                cornerRadius = CornerRadius(corner, corner),
            )
            drawRoundRect(
                color = WoodBoard,
                topLeft = Offset(innerLeft, innerTop),
                size = Size(innerWPx, innerHPx),
                cornerRadius = CornerRadius(corner * 0.7f, corner * 0.7f),
            )
            drawRoundRect(
                color = WoodWell,
                topLeft = Offset(innerLeft, innerTop),
                size = Size(innerWPx, innerHPx),
                cornerRadius = CornerRadius(corner * 0.7f, corner * 0.7f),
                style = Stroke(width = framePx * 0.35f),
            )
            // A faint groove between the two rows of pits.
            drawLine(
                WoodWell.copy(alpha = 0.35f),
                Offset(innerLeft + slotWPx, innerTop + pitRowHPx),
                Offset(innerLeft + slotWPx * 7f, innerTop + pitRowHPx),
                strokeWidth = strokeUnit,
            )

            val storeCenters = StoreSpots.associate { (pit, slot) ->
                pit to Offset(innerLeft + slotWPx * (slot + 0.5f), innerTop + innerHPx * 0.5f)
            }
            val pitCenters = PitSpots.associate { spot ->
                spot.pit to Offset(
                    innerLeft + slotWPx * (spot.slot + 0.5f),
                    innerTop + pitRowHPx * (spot.row + 0.5f),
                )
            }

            // Wells: stores spanning both rows, then the twelve small pits.
            for ((_, center) in storeCenters) {
                drawWell(center, storeWPx, storeHPx)
            }
            for (spot in PitSpots) {
                drawWell(pitCenters.getValue(spot.pit), pitWPx, pitHPx)
            }

            // The pit the last move was sown from keeps a pale ring.
            val lastCenter = lastMove?.let { pitCenters[it] }
            if (lastCenter != null) {
                val pad = strokeUnit * 2.5f
                drawOval(
                    color = LastMoveRing,
                    topLeft = Offset(lastCenter.x - pitWPx / 2f - pad, lastCenter.y - pitHPx / 2f - pad),
                    size = Size(pitWPx + pad * 2f, pitHPx + pad * 2f),
                    style = Stroke(width = strokeUnit * 1.6f),
                )
            }

            // Legal pits glow and pulse on the human turn.
            val glowAlpha = if (reduceMotion) 0.8f else pulse
            for (pit in legalPits) {
                val center = pitCenters[pit] ?: continue
                val pad = strokeUnit * 2.5f
                drawOval(
                    color = glowColor.copy(alpha = glowAlpha * 0.22f),
                    topLeft = Offset(center.x - pitWPx / 2f - pad, center.y - pitHPx / 2f - pad),
                    size = Size(pitWPx + pad * 2f, pitHPx + pad * 2f),
                )
                drawOval(
                    color = glowColor.copy(alpha = glowAlpha),
                    topLeft = Offset(center.x - pitWPx / 2f - pad, center.y - pitHPx / 2f - pad),
                    size = Size(pitWPx + pad * 2f, pitHPx + pad * 2f),
                    style = Stroke(width = strokeUnit * 1.8f),
                )
            }

            // Stones, clustered in each well (capped for performance).
            // Wells changed by the last sow pop-settle via pitPop.
            for ((pit, center) in storeCenters) {
                val count = pits.getOrElse(pit) { 0 }.toInt() and 0xFF
                drawStoneCluster(center, storeWPx, storeHPx, count, cap = 20, isStore = true, scale = if (pit in settlePits) pitPop.value else 1f)
            }
            for (spot in PitSpots) {
                val count = pits.getOrElse(spot.pit) { 0 }.toInt() and 0xFF
                drawStoneCluster(
                    pitCenters.getValue(spot.pit),
                    pitWPx,
                    pitHPx,
                    count,
                    cap = 12,
                    isStore = false,
                    scale = if (spot.pit in settlePits) pitPop.value else 1f,
                )
            }
        }

        // Store overlays: semantics only (stores are never tapped).
        for ((pit, slot) in StoreSpots) {
            val count = pits.getOrElse(pit) { 0 }.toInt() and 0xFF
            val centerX = frame + slotWidth * (slot + 0.5f)
            val centerY = frame + innerHeight * 0.5f
            val storeDescription = storeLabel(pit, count)
            Box(
                Modifier
                    .offset(x = centerX - storeWidth / 2, y = centerY - storeHeight / 2)
                    .size(storeWidth, storeHeight)
                    .semantics { contentDescription = storeDescription }
                    .then(
                        // Stores are never sowable: a tap on the human's
                        // turn is an illegal attempt (Reject buzz).
                        if (humanTurn) {
                            Modifier.pointerInput(pit) { detectTapGestures { tactile.reject() } }
                        } else {
                            Modifier
                        },
                    ),
            )
        }

        // Pit overlays: tap targets over the drawn wells.
        for (spot in PitSpots) {
            val count = pits.getOrElse(spot.pit) { 0 }.toInt() and 0xFF
            val centerX = frame + slotWidth * (spot.slot + 0.5f)
            val centerY = frame + pitRowHeight * (spot.row + 0.5f)
            val pitDescription = pitLabel(
                pit = spot.pit,
                count = count,
                legal = spot.pit in legalPits,
                last = spot.pit == lastMove,
            )
            Box(
                Modifier
                    .offset(x = centerX - pitWidth / 2, y = centerY - pitHeight / 2)
                    .size(pitWidth, pitHeight)
                    .semantics {
                        contentDescription = pitDescription
                    }
                    .clip(RoundedCornerShape(50))
                    .then(
                        when {
                            canPlay(spot.pit) -> Modifier.clickable(role = Role.Button, onClick = { onPit(spot.pit) })

                            // A tap on a pit that cannot be sown (opponent
                            // pit, empty own pit) on the human's turn buzzes
                            // Reject instead of silently doing nothing.
                            humanTurn -> Modifier.pointerInput(spot.pit) {
                                detectTapGestures { tactile.reject() }
                            }

                            else -> Modifier.clickable(enabled = false, role = Role.Button, onClick = { onPit(spot.pit) })
                        },
                    ),
            )
        }
    }
}

/** A pit well: a dark oval with a lighter wooden rim. */
private fun DrawScope.drawWell(center: Offset, wellWidth: Float, wellHeight: Float) {
    val topLeft = Offset(center.x - wellWidth / 2f, center.y - wellHeight / 2f)
    val wellSize = Size(wellWidth, wellHeight)
    drawOval(color = WoodWell, topLeft = topLeft, size = wellSize)
    drawOval(
        color = WoodRim,
        topLeft = topLeft,
        size = wellSize,
        style = Stroke(width = minOf(wellWidth, wellHeight) * 0.05f),
    )
}

/**
 * A cluster of stones inside a well: at most [cap] stones are drawn (in the
 * fixed [StoneOffsets] pattern), each a pale disc with a shadow and highlight.
 * Stores spread their stones further vertically than pits do.
 */
private fun DrawScope.drawStoneCluster(
    center: Offset,
    wellWidth: Float,
    wellHeight: Float,
    count: Int,
    cap: Int,
    isStore: Boolean,
    scale: Float = 1f,
) {
    val drawn = minOf(count, cap).coerceAtLeast(0)
    if (drawn == 0) return
    val radius = minOf(wellWidth, wellHeight) * (if (isStore) 0.17f else 0.16f) * scale
    val xSpread = wellWidth * (if (isStore) 0.28f else 0.32f)
    val ySpread = wellHeight * (if (isStore) 0.40f else 0.32f)
    for (i in 0 until drawn) {
        val (dx, dy) = StoneOffsets[i % StoneOffsets.size]
        val stoneCenter = Offset(center.x + dx * xSpread, center.y + dy * ySpread)
        drawCircle(
            color = StoneShadow,
            center = Offset(stoneCenter.x + radius * 0.18f, stoneCenter.y + radius * 0.24f),
            radius = radius,
        )
        drawCircle(color = StoneFill, center = stoneCenter, radius = radius)
        drawCircle(
            color = Color.White.copy(alpha = 0.5f),
            center = Offset(stoneCenter.x - radius * 0.3f, stoneCenter.y - radius * 0.32f),
            radius = radius * 0.3f,
        )
    }
}

/**
 * TalkBack label for a small pit. Pits are numbered 1–12 in board order
 * (seat 0's pits 1–6, then seat 1's 7–12, stores excluded), so every pit has
 * a unique number. The owning seat is spelled out so the two identical rows
 * are distinguishable, plus stone count, legal-sow and last-move state.
 */
@Composable
private fun pitLabel(pit: Int, count: Int, legal: Boolean, last: Boolean): String {
    val number = if (pit < 6) pit + 1 else pit
    val seat = if (pit < 6) 1 else 2
    val stones = pluralStringResource(R.plurals.mancala_stones, count, count)
    return stringResource(R.string.mancala_pit_description, number, seat, stones) +
        (if (legal) stringResource(R.string.mancala_pit_can_sow_suffix) else "") +
        (if (last) stringResource(R.string.mancala_pit_last_move_suffix) else "")
}

/** TalkBack label for a store (6 = seat 1's, bottom-right; 13 = seat 2's, top-left). */
@Composable
private fun storeLabel(pit: Int, count: Int): String {
    val seat = if (pit == 6) 1 else 2
    val stones = pluralStringResource(R.plurals.mancala_stones, count, count)
    return stringResource(R.string.mancala_store_description, seat, stones)
}
