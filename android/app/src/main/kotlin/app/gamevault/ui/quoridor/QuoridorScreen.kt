package app.gamevault.ui.quoridor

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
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
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.floor

private const val BOARD_SIZE = 9
private const val GROOVE_SIZE = 8

/** Move-code offset for walls; pawn moves are the destination cell (0–80). */
private const val WALL_OFFSET = 128

/**
 * Half-size, in cells, of the square tap zone around each groove
 * intersection reserved for wall-anchor selection. Matches the ghost
 * dead square and the TalkBack anchor box (0.4 × 0.4 cells).
 */
private const val ANCHOR_TAP_HALF_CELLS = 0.20f

@Composable
fun QuoridorScreen(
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

    val board = snapshot.board as? BoardView.Quoridor
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    // FFI contract (candidate BoardView sketch): pawns are the 2 pawn cells
    // by seat; walls are board wall codes (anchor × 2 + orient, orient
    // 0 = horizontal, 1 = vertical); wallsLeft is per seat; lastWall is the
    // last placed board wall code, or −1. Move codes in legalMoves are pawn
    // destinations (0–80) or wall codes offset by WALL_OFFSET (128–255).
    val pawns = board.pawns.map { it.toInt() and 0xFF }
    val walls = board.walls.map { it.toInt() and 0xFFFF }
    val wallsLeft = board.wallsLeft.map { it.toInt() and 0xFF }
    val lastWall = board.lastWall.toInt()
    val legalMoves = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() }
    val legalPawnDestinations = legalMoves.filter { it in 0 until BOARD_SIZE * BOARD_SIZE }.toSet()
    val mover = snapshot.toMove.toInt()
    // The pawn that just moved (when the last move was not a wall): the
    // previous seat's pawn, since turns strictly alternate.
    val lastPawnCell =
        if (lastWall < 0 && snapshot.moveCount.toInt() > 0) pawns.getOrNull(1 - mover) else null

    // Groove anchor chosen for wall placement; two-tap because a groove
    // intersection is the centre of both wall orientations there. Reset
    // whenever the position changes.
    var selectedAnchor by remember(snapshot.revision) { mutableStateOf<Pair<Int, Int>?>(null) }

    val anchor = selectedAnchor
    val moverName = snapshot.seats.getOrNull(mover)?.name ?: stringResource(R.string.common_player)
    val boardDescription = when {
        over -> stringResource(R.string.quoridor_a11y_board_game_over)

        anchor != null -> stringResource(
            R.string.quoridor_a11y_board_anchor,
            moverName,
            anchor.first + 1,
            anchor.second + 1,
        )

        else -> stringResource(R.string.quoridor_a11y_board_to_move, moverName)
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

            else -> {
                val name = snapshot.seats.getOrNull(mover)?.name
                    ?: stringResource(R.string.common_player)
                val left = wallsLeft.getOrElse(mover) { 0 }
                pluralStringResource(R.plurals.quoridor_status_walls_left, left, name, left)
            }
        },
        boardAspectRatio = 1f,
        // Wide chips carry BOTH seats' walls-left (status only ever
        // names the mover's). No single-seat walls string exists, so
        // reuse the status plural's walls segment (after the "·"
        // separator; ja omits the surrounding spaces).
        wideChipDetail = { seat ->
            val walls = wallsLeft.getOrElse(seat) { 0 }
            val seatName = snapshot.seats.getOrNull(seat)?.name.orEmpty()
            val full = pluralStringResource(R.plurals.quoridor_status_walls_left, walls, seatName, walls)
            val segment = full.substringAfter(" · ", full)
            (if (segment == full) full.substringAfter("·", full) else segment).trim()
        },
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
    ) { modifier ->
        // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            QuoridorBoard(
                pawns = pawns,
                walls = walls,
                lastWall = lastWall,
                lastPawnCell = lastPawnCell,
                legalPawnDestinations = legalPawnDestinations,
                legalMoves = legalMoves,
                selectedAnchor = selectedAnchor,
                onAnchorSelected = { selectedAnchor = it },
                humanTurn = humanTurn,
                seatNames = snapshot.seats.map { it.name },
                boardDescription = boardDescription,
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

/** Board square geometry: cell size and the centred 9×9 board origin. */
private data class BoardGeometry(val cell: Float, val originX: Float, val originY: Float)

private fun boardGeometry(width: Float, height: Float): BoardGeometry? {
    if (width <= 0f || height <= 0f) return null
    val cell = minOf(width, height) / BOARD_SIZE
    if (cell <= 0f) return null
    return BoardGeometry(
        cell = cell,
        originX = (width - cell * BOARD_SIZE) / 2f,
        originY = (height - cell * BOARD_SIZE) / 2f,
    )
}

/**
 * The pawn destination cell for a tap, or `null` when the tap is in a
 * wall-anchor zone (within [ANCHOR_TAP_HALF_CELLS] cells of a groove
 * intersection) or outside the board. Every other tap on the board maps
 * to the whole cell containing it, so a legal destination is tappable
 * across its full tile rather than only its central square.
 */
private fun pawnCellForOffset(x: Float, y: Float, width: Float, height: Float): Int? {
    val g = boardGeometry(width, height) ?: return null
    val lx = x - g.originX
    val ly = y - g.originY
    if (lx < 0f || ly < 0f || lx >= g.cell * BOARD_SIZE || ly >= g.cell * BOARD_SIZE) return null
    // Keep groove intersections for wall placement (and for the two-tap
    // ghost-wall flow), even where they fall within an adjacent cell.
    val anchorTol = g.cell * ANCHOR_TAP_HALF_CELLS
    val anchorCol = floor(lx / g.cell + 0.5f).toInt()
    val anchorRow = floor(ly / g.cell + 0.5f).toInt()
    val nearAnchorCol = anchorCol in 1..GROOVE_SIZE && abs(lx - anchorCol * g.cell) <= anchorTol
    val nearAnchorRow = anchorRow in 1..GROOVE_SIZE && abs(ly - anchorRow * g.cell) <= anchorTol
    if (nearAnchorCol && nearAnchorRow) return null
    val col = floor(lx / g.cell).toInt().coerceIn(0, BOARD_SIZE - 1)
    val row = floor(ly / g.cell).toInt().coerceIn(0, BOARD_SIZE - 1)
    return row * BOARD_SIZE + col
}

/**
 * The nearest groove anchor `(row, col)` (each 0–7) to a tap, or `null`
 * outside the board square. The anchor's intersection point is the centre
 * of both walls through it, at ((col + 1) cells, (row + 1) cells).
 */
private fun anchorForOffset(x: Float, y: Float, width: Float, height: Float): Pair<Int, Int>? {
    val g = boardGeometry(width, height) ?: return null
    val lx = x - g.originX
    val ly = y - g.originY
    if (lx < 0f || ly < 0f || lx >= g.cell * BOARD_SIZE || ly >= g.cell * BOARD_SIZE) return null
    val ix = floor(lx / g.cell + 0.5f).toInt().coerceIn(1, GROOVE_SIZE)
    val iy = floor(ly / g.cell + 0.5f).toInt().coerceIn(1, GROOVE_SIZE)
    return (iy - 1) to (ix - 1)
}

/**
 * The wall move code for a tap on one of the two ghost bars at [anchor],
 * or `null` when the tap is on neither bar (or in the small dead square at
 * the intersection centre, where the orientation would be ambiguous).
 */
private fun ghostWallCodeForOffset(
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    anchor: Pair<Int, Int>,
): Int? {
    val g = boardGeometry(width, height) ?: return null
    val (anchorRow, anchorCol) = anchor
    val lineX = g.originX + (anchorCol + 1) * g.cell
    val lineY = g.originY + (anchorRow + 1) * g.cell
    val tol = g.cell * ANCHOR_TAP_HALF_CELLS
    if (abs(x - lineX) <= tol && abs(y - lineY) <= tol) return null
    val base = WALL_OFFSET + (anchorRow * GROOVE_SIZE + anchorCol) * 2
    val onHorizontalBar = abs(y - lineY) <= tol &&
        x >= g.originX + anchorCol * g.cell - tol &&
        x <= g.originX + (anchorCol + 2) * g.cell + tol
    if (onHorizontalBar) return base
    val onVerticalBar = abs(x - lineX) <= tol &&
        y >= g.originY + anchorRow * g.cell - tol &&
        y <= g.originY + (anchorRow + 2) * g.cell + tol
    if (onVerticalBar) return base + 1
    return null
}

@Composable
private fun QuoridorBoard(
    pawns: List<Int>,
    walls: List<Int>,
    lastWall: Int,
    lastPawnCell: Int?,
    legalPawnDestinations: Set<Int>,
    legalMoves: Set<Int>,
    selectedAnchor: Pair<Int, Int>?,
    onAnchorSelected: (Pair<Int, Int>?) -> Unit,
    humanTurn: Boolean,
    seatNames: List<String>,
    boardDescription: String,
    onCode: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val vaultColors = VaultTheme.colors
    val cellColor = scheme.surfaceContainerHighest
    val wallColor = scheme.onSurface
    val primaryColor = scheme.primary
    val tactile = LocalTactileFeedback.current
    // Canvas settles: the pawn that just moved pops in at its new cell,
    // and the wall just placed fades/scales in (alpha), instead of both
    // teleporting. Both snap with Reduce Motion.
    val reduceMotion = LocalReduceMotion.current
    val pawnScales = remember { List(2) { Animatable(1f) } }
    var prevPawns by remember { mutableStateOf(pawns) }
    LaunchedEffect(pawns) {
        val prev = prevPawns
        prevPawns = pawns
        if (!reduceMotion) {
            pawns.forEachIndexed { seat, cell ->
                if (prev.getOrNull(seat) != cell) {
                    pawnScales[seat].snapTo(0.7f)
                    pawnScales[seat].animateTo(1f, VaultMotion.piece())
                }
            }
        }
    }
    val wallPop = remember { Animatable(1f) }
    var prevLastWall by remember { mutableStateOf(lastWall) }
    LaunchedEffect(lastWall) {
        val was = prevLastWall
        prevLastWall = lastWall
        if (lastWall >= 0 && was != lastWall && !reduceMotion) {
            wallPop.snapTo(0.35f)
            wallPop.animateTo(1f, VaultMotion.piece())
        } else {
            wallPop.snapTo(1f)
        }
    }

    BoxWithConstraints(
        modifier
            // One board-level description plus a node per pawn (below);
            // deliberately no node per empty cell or groove.
            .semantics { contentDescription = boardDescription }
            .pointerInput(humanTurn, legalMoves, selectedAnchor) {
                detectTapGestures { offset ->
                    if (!humanTurn) return@detectTapGestures
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val anchor = selectedAnchor
                    if (anchor != null) {
                        val ghost = ghostWallCodeForOffset(offset.x, offset.y, w, h, anchor)
                        if (ghost != null) {
                            if (ghost in legalMoves) {
                                onCode(ghost)
                            } else {
                                tactile.reject()
                            }
                            return@detectTapGestures
                        }
                    }
                    val pawnCell = pawnCellForOffset(offset.x, offset.y, w, h)
                    if (pawnCell != null && pawnCell in legalMoves) {
                        onCode(pawnCell)
                        return@detectTapGestures
                    }
                    if (pawnCell != null) {
                        tactile.reject()
                        return@detectTapGestures
                    }
                    anchorForOffset(offset.x, offset.y, w, h)?.let { anchor ->
                        onAnchorSelected(anchor)
                        tactile.select()
                    }
                }
            },
    ) {
        val cellDp = minOf(maxWidth, maxHeight) / BOARD_SIZE
        val originXDp = (maxWidth - cellDp * BOARD_SIZE) / 2
        val originYDp = (maxHeight - cellDp * BOARD_SIZE) / 2

        Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
            val geometry = boardGeometry(size.width.toFloat(), size.height.toFloat()) ?: return@Canvas
            val cell = geometry.cell
            val originX = geometry.originX
            val originY = geometry.originY
            fun centre(row: Int, col: Int): Offset = Offset(originX + (col + 0.5f) * cell, originY + (row + 0.5f) * cell)
            fun horizontalBar(anchorRow: Int, anchorCol: Int, color: androidx.compose.ui.graphics.Color, width: Float) {
                val y = originY + (anchorRow + 1) * cell
                drawLine(
                    color,
                    Offset(originX + anchorCol * cell, y),
                    Offset(originX + (anchorCol + 2) * cell, y),
                    strokeWidth = width,
                    cap = StrokeCap.Round,
                )
            }
            fun verticalBar(anchorRow: Int, anchorCol: Int, color: androidx.compose.ui.graphics.Color, width: Float) {
                val x = originX + (anchorCol + 1) * cell
                drawLine(
                    color,
                    Offset(x, originY + anchorRow * cell),
                    Offset(x, originY + (anchorRow + 2) * cell),
                    strokeWidth = width,
                    cap = StrokeCap.Round,
                )
            }

            // Cell tiles, inset so the grooves between them stay visible;
            // goal rows tinted in the racing seat's colour.
            val gap = cell * 0.06f
            val corner = CornerRadius(cell * 0.14f, cell * 0.14f)
            for (row in 0 until BOARD_SIZE) {
                for (col in 0 until BOARD_SIZE) {
                    val topLeft = Offset(originX + col * cell + gap, originY + row * cell + gap)
                    val rectSize = Size(cell - gap * 2f, cell - gap * 2f)
                    drawRoundRect(cellColor, topLeft = topLeft, size = rectSize, cornerRadius = corner)
                    val goalColor = when (row) {
                        0 -> vaultColors.seat(1)
                        BOARD_SIZE - 1 -> vaultColors.seat(0)
                        else -> null
                    }
                    if (goalColor != null) {
                        drawRoundRect(
                            goalColor.copy(alpha = 0.18f),
                            topLeft = topLeft,
                            size = rectSize,
                            cornerRadius = corner,
                        )
                    }
                }
            }

            // Legal pawn destinations (dots), behind the pawns.
            if (humanTurn) {
                for (dest in legalPawnDestinations) {
                    if (dest in 0 until BOARD_SIZE * BOARD_SIZE) {
                        drawCircle(
                            primaryColor.copy(alpha = 0.75f),
                            radius = cell * 0.11f,
                            center = centre(dest / BOARD_SIZE, dest % BOARD_SIZE),
                        )
                    }
                }
            }

            // Ghost walls at the selected anchor: bright when that wall is
            // legal for the seat to move, faint when it is not.
            val anchor = selectedAnchor
            if (anchor != null && humanTurn) {
                val (anchorRow, anchorCol) = anchor
                val thick = (cell * 0.20f).coerceAtLeast(1.5f)
                val baseCode = WALL_OFFSET + (anchorRow * GROOVE_SIZE + anchorCol) * 2
                val hColor = if (baseCode in legalMoves) {
                    primaryColor.copy(alpha = 0.60f)
                } else {
                    scheme.onSurfaceVariant.copy(alpha = 0.25f)
                }
                val vColor = if (baseCode + 1 in legalMoves) {
                    primaryColor.copy(alpha = 0.60f)
                } else {
                    scheme.onSurfaceVariant.copy(alpha = 0.25f)
                }
                horizontalBar(anchorRow, anchorCol, hColor, thick)
                verticalBar(anchorRow, anchorCol, vColor, thick)
                drawCircle(
                    primaryColor,
                    radius = cell * 0.10f,
                    center = Offset(originX + (anchorCol + 1) * cell, originY + (anchorRow + 1) * cell),
                )
            }

            // Pawns: seat-coloured discs with an outline (Gomoku stones).
            val pawnRadius = cell * 0.40f
            pawns.forEachIndexed { seat, pawnCell ->
                if (pawnCell in 0 until BOARD_SIZE * BOARD_SIZE) {
                    val centre = centre(pawnCell / BOARD_SIZE, pawnCell % BOARD_SIZE)
                    val pr = pawnRadius * (pawnScales.getOrNull(seat)?.value ?: 1f)
                    drawCircle(vaultColors.seat(seat), radius = pr, center = centre)
                    drawCircle(
                        scheme.onSurfaceVariant,
                        radius = pr,
                        center = centre,
                        style = Stroke(width = (cell * 0.05f).coerceAtLeast(1f)),
                    )
                }
            }

            // Placed walls in the grooves; the last one highlighted.
            val wallWidth = (cell * 0.20f).coerceAtLeast(1.5f)
            for (code in walls) {
                if (code !in 0 until GROOVE_SIZE * GROOVE_SIZE * 2) continue
                val anchorRow = code / 2 / GROOVE_SIZE
                val anchorCol = code / 2 % GROOVE_SIZE
                val color = if (code == lastWall) primaryColor.copy(alpha = wallPop.value) else wallColor
                if (code % 2 == 0) {
                    horizontalBar(anchorRow, anchorCol, color, wallWidth)
                } else {
                    verticalBar(anchorRow, anchorCol, color, wallWidth)
                }
            }

            // Last-move marker ring around the pawn that just moved.
            if (lastPawnCell != null && lastPawnCell in 0 until BOARD_SIZE * BOARD_SIZE) {
                drawCircle(
                    primaryColor,
                    radius = pawnRadius * 1.18f,
                    center = centre(lastPawnCell / BOARD_SIZE, lastPawnCell % BOARD_SIZE),
                    style = Stroke(width = (cell * 0.07f).coerceAtLeast(1f)),
                )
            }
        }

        // A semantics node for each pawn; empty cells and grooves get none.
        pawns.forEachIndexed { seat, pawnCell ->
            if (pawnCell in 0 until BOARD_SIZE * BOARD_SIZE) {
                val row = pawnCell / BOARD_SIZE
                val col = pawnCell % BOARD_SIZE
                val owner = seatNames.getOrElse(seat) {
                    stringResource(R.string.common_seat_number, seat + 1)
                }
                val pawnDesc = stringResource(
                    R.string.quoridor_a11y_pawn,
                    owner,
                    row + 1,
                    col + 1,
                ) + if (pawnCell == lastPawnCell) {
                    ", " + stringResource(R.string.quoridor_a11y_last_move)
                } else {
                    ""
                }
                Box(
                    Modifier
                        .offset(originXDp + cellDp * col, originYDp + cellDp * row)
                        .size(cellDp)
                        .semantics {
                            contentDescription = pawnDesc
                        },
                )
            }
        }

        // TalkBack playability for pawn moves: clickable nodes on the legal
        // destinations. Wall placement gets its own layer below.
        if (humanTurn) {
            for (dest in legalPawnDestinations) {
                if (dest !in 0 until BOARD_SIZE * BOARD_SIZE) continue
                val row = dest / BOARD_SIZE
                val col = dest % BOARD_SIZE
                val emptyDesc = stringResource(
                    R.string.quoridor_a11y_empty_can_move,
                    row + 1,
                    col + 1,
                )
                Box(
                    Modifier
                        .offset(originXDp + cellDp * col, originYDp + cellDp * row)
                        .size(cellDp)
                        .semantics {
                            contentDescription = emptyDesc
                        }
                        .clickable(role = Role.Button) { onCode(dest) },
                )
            }
        }

        // TalkBack wall placement, DotsBoxes-strip style: one invisible
        // semantics box per groove anchor (8x8), centred on the groove
        // intersection the pointer flow selects. Each orientation that is
        // legal right now is a custom action on that anchor, so TalkBack
        // users place walls directly — no anchor tap, ghost-bar tap or
        // orientation toggle needed. Illegal orientations get no action;
        // placed walls stay readable in the label. The boxes are empty
        // and non-clickable, so pointer taps still reach the board's
        // pointerInput below and the sighted layout is unchanged.
        val anchorSize = cellDp * (ANCHOR_TAP_HALF_CELLS * 2f)
        for (anchorRow in 0 until GROOVE_SIZE) {
            for (anchorCol in 0 until GROOVE_SIZE) {
                val wallBase = (anchorRow * GROOVE_SIZE + anchorCol) * 2
                val baseCode = WALL_OFFSET + wallBase
                val canHorizontal = humanTurn && baseCode in legalMoves
                val canVertical = humanTurn && baseCode + 1 in legalMoves
                val wallDesc = stringResource(
                    R.string.quoridor_a11y_wall_anchor,
                    anchorRow + 1,
                    anchorCol + 1,
                ) +
                    (
                        if (wallBase in walls) {
                            ", " + stringResource(R.string.quoridor_a11y_horizontal_wall_placed)
                        } else {
                            ""
                        }
                        ) +
                    (
                        if (wallBase + 1 in walls) {
                            ", " + stringResource(R.string.quoridor_a11y_vertical_wall_placed)
                        } else {
                            ""
                        }
                        )
                val placeHorizontalLabel = stringResource(R.string.quoridor_action_place_horizontal)
                val placeVerticalLabel = stringResource(R.string.quoridor_action_place_vertical)
                Box(
                    Modifier
                        .offset(
                            x = originXDp + cellDp * (anchorCol + 1) - anchorSize / 2,
                            y = originYDp + cellDp * (anchorRow + 1) - anchorSize / 2,
                        )
                        .size(anchorSize)
                        .semantics {
                            contentDescription = wallDesc
                            if (canHorizontal || canVertical) {
                                customActions = buildList {
                                    if (canHorizontal) {
                                        add(
                                            CustomAccessibilityAction(placeHorizontalLabel) {
                                                onCode(baseCode)
                                                true
                                            },
                                        )
                                    }
                                    if (canVertical) {
                                        add(
                                            CustomAccessibilityAction(placeVerticalLabel) {
                                                onCode(baseCode + 1)
                                                true
                                            },
                                        )
                                    }
                                }
                            }
                        },
                )
            }
        }
    }
}
