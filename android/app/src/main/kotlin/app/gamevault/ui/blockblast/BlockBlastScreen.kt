package app.gamevault.ui.blockblast

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.feedback.GameSfx
import app.gamevault.feedback.LocalGameSfx
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.RotateGlyph
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.VaultIconButton
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** Board dimension (8×8), mirroring the core. */
private const val BoardDim = 8

/** Tray sentinel for a used slot, mirroring the core. */
private const val UsedShape = 255

/**
 * Piece shapes as (row, col) offsets — an exact mirror of the core's
 * `SHAPES` table (index + 1 = shape id). The screen needs the geometry to
 * render tray pieces and ghost previews; legality itself always comes
 * from the snapshot's legal moves.
 */
private val BlockShapes: List<List<Pair<Int, Int>>> = listOf(
    listOf(0 to 0),
    listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1),
    listOf(
        0 to 0, 0 to 1, 0 to 2,
        1 to 0, 1 to 1, 1 to 2,
        2 to 0, 2 to 1, 2 to 2,
    ),
    listOf(0 to 0, 0 to 1),
    listOf(0 to 0, 1 to 0),
    listOf(0 to 0, 0 to 1, 0 to 2),
    listOf(0 to 0, 1 to 0, 2 to 0),
    listOf(0 to 0, 0 to 1, 0 to 2, 0 to 3),
    listOf(0 to 0, 1 to 0, 2 to 0, 3 to 0),
    listOf(0 to 0, 0 to 1, 0 to 2, 0 to 3, 0 to 4),
    listOf(0 to 0, 1 to 0, 2 to 0, 3 to 0, 4 to 0),
    listOf(0 to 0, 1 to 0, 1 to 1),
    listOf(0 to 0, 0 to 1, 1 to 1),
    listOf(0 to 1, 1 to 0, 1 to 1),
    listOf(0 to 0, 0 to 1, 1 to 0),
    listOf(0 to 0, 0 to 1, 0 to 2, 1 to 1),
    listOf(0 to 0, 1 to 0, 2 to 0, 2 to 1),
    listOf(0 to 0, 0 to 1, 0 to 2, 1 to 0),
    listOf(0 to 1, 1 to 0, 1 to 1, 1 to 2, 2 to 1),
    listOf(0 to 0, 0 to 1, 0 to 2, 1 to 0, 1 to 1, 1 to 2),
    listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1, 2 to 0, 2 to 1),
)

/** Cell offsets of shape [id] (1-based), empty for an invalid id. */
private fun blockShapeOffsets(id: Int): List<Pair<Int, Int>> = if (id in 1..BlockShapes.size) BlockShapes[id - 1] else emptyList()

/** Rotate move code for [slot], mirroring the core `ROTATE_BASE`. */
private fun rotateCode(slot: Int) = 300 + slot

/** Flip move code for [slot], mirroring the core `FLIP_BASE`. */
private fun flipCode(slot: Int) = 310 + slot

/**
 * Effective cells of shape [id] under [flip] then [rot] quarter-turns —
 * an exact mirror of the core `shape_cells_for`: flip maps
 * `(r, c) -> (r, -c)`, each turn maps `(r, c) -> (c, -r)`, normalised so
 * the minimum row/column are 0. Tray pieces and ghost previews render
 * these cells; the base id (and its colour) never changes.
 */
private fun blockEffectiveOffsets(id: Int, rot: Int, flip: Boolean): List<Pair<Int, Int>> {
    var cells = blockShapeOffsets(id).map { (r, c) -> r to if (flip) -c else c }
    repeat((rot % 4 + 4) % 4) {
        cells = cells.map { (r, c) -> c to -r }
    }
    if (cells.isEmpty()) return cells
    val minRow = cells.minOf { it.first }
    val minCol = cells.minOf { it.second }
    return cells
        .map { (r, c) -> (r - minRow) to (c - minCol) }
        .sortedWith(compareBy({ it.first }, { it.second }))
}

/** Effective cells of the piece in [slot] under its rotation/flip. */
private fun blockSlotOffsets(
    trayIds: List<Int>,
    trayRots: List<Int>,
    trayFlips: List<Boolean>,
    slot: Int,
): List<Pair<Int, Int>> = blockEffectiveOffsets(
    trayIds.getOrElse(slot) { UsedShape },
    trayRots.getOrElse(slot) { 0 },
    trayFlips.getOrElse(slot) { false },
)

/** Bounding-box (height, width), in cells, of the piece in [slot]. */
private fun blockSlotDims(
    trayIds: List<Int>,
    trayRots: List<Int>,
    trayFlips: List<Boolean>,
    slot: Int,
): Pair<Int, Int> {
    val cells = blockSlotOffsets(trayIds, trayRots, trayFlips, slot)
    val height = cells.maxOfOrNull { it.first + 1 } ?: 0
    val width = cells.maxOfOrNull { it.second + 1 } ?: 0
    return height to width
}

/**
 * Tray row height: unchanged from the pre-button tray (88dp), so the
 * board's size — width-limited on phones, height-limited on wide
 * windows — is identical with or without the orient buttons. The two
 * stacked 40dp buttons plus their 8dp gap fill the same 88dp line.
 */
private val TrayRowHeight = 88.dp

/** Width of the orient-buttons column at the right of the tray row. */
private val OrientColumnWidth = 76.dp

/** How long a just-cleared row/column stays highlighted, in ms. */
private const val ClearedHighlightMs = 900L

private val BlockPalette = listOf(
    Color(0xFFEF5350),
    Color(0xFFAB47BC),
    Color(0xFF5C6BC0),
    Color(0xFF26A69A),
    Color(0xFF66BB6A),
    Color(0xFFFFCA28),
    Color(0xFFFFA726),
    Color(0xFFEC407A),
)

/** Colour for a stamped shape id (ids cycle through the palette). */
private fun blockShapeColor(id: Int): Color = BlockPalette[Math.floorMod(id, BlockPalette.size)]

private val ContentMaxWidth = 800.dp

/**
 * Block Blast (one-seat turn game): tap or drag a tray piece onto the
 * 8×8 board to place it; the ghost preview shows where it would land
 * (green when it fits, red when it does not). Full rows/columns clear.
 */
@Composable
fun BlockBlastScreen(
    vm: BlockBlastViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val bestScore by vm.bestScore.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val gameSfx = LocalGameSfx.current

    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }

    val board = snapshot.board as? BoardView.BlockBlast
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    // `cells`/`tray`/`trayRot`/`lastCleared` cross UniFFI as signed Bytes
    // of core u8 values, so `and 0xFF` recovers the unsigned byte (tray
    // sentinel 255 would otherwise arrive as -1 and never equal UsedShape).
    val cells = board.cells.map { it.toInt() and 0xFF }
    val trayIds = board.tray.map { it.toInt() and 0xFF }
    val trayRots = board.trayRot.map { it.toInt() and 0xFF }
    val trayFlips = board.trayFlip
    val lastCleared = board.lastCleared.map { it.toInt() and 0xFF }.toSet()
    val score = board.score.toInt()
    val lines = board.lines.toInt()
    val over = snapshot.result != null
    val legal = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() }

    // Interaction state: the selected tray slot and the aimed anchor
    // (raw cell; the effective anchor is clamped so the piece stays on
    // the board — see clampAnchor).
    var selectedSlot by remember { mutableStateOf<Int?>(null) }
    var ghostAnchor by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // Board geometry in root pixels, for mapping tray drags onto cells.
    var boardPos by remember { mutableStateOf(Offset.Zero) }
    var boardPx by remember { mutableStateOf(IntSize.Zero) }
    // Board cell size in dp (≈ board width / 8), so tray glyphs can be
    // sized as a fraction of a board cell instead of a fixed tiny dp.
    // Unspecified until the board has been measured.
    val density = LocalDensity.current
    val boardCellDp = remember(boardPx) {
        if (boardPx.width > 0) {
            (boardPx.width.toFloat() / density.density / BoardDim).dp
        } else {
            Dp.Unspecified
        }
    }

    // Just-cleared highlight is transient: the core reports the cells the
    // last placement cleared, but rendering them indefinitely left the
    // cleared (now empty) row pale-blue forever. Show it only briefly
    // after the placement that cleared it, then drop it.
    val reduceMotion = LocalReduceMotion.current
    var clearedVisible by remember { mutableStateOf(false) }
    LaunchedEffect(snapshot.revision, lastCleared) {
        if (lastCleared.isNotEmpty() && !reduceMotion) {
            clearedVisible = true
            delay(ClearedHighlightMs)
            clearedVisible = false
        } else {
            clearedVisible = false
        }
    }
    val shownLastCleared = if (clearedVisible) lastCleared else emptySet()

    // Any committed board/tray change — a placement (including one that
    // clears lines), an undo, a restart/refill — invalidates the aim: the
    // ghost preview must never survive into a position it was not aimed
    // at. Rotate/flip change neither list, so aiming survives orienting.
    // (The revision effect below separately covers piece exhaustion in
    // case a refill ever deals the identical ids.)
    LaunchedEffect(cells, trayIds) {
        selectedSlot = null
        ghostAnchor = null
    }

    // A placed (or refilled) tray invalidates the old selection.
    LaunchedEffect(snapshot.revision, selectedSlot) {
        val slot = selectedSlot
        if (slot != null && (slot !in trayIds.indices || trayIds[slot] == UsedShape)) {
            selectedSlot = null
            ghostAnchor = null
        }
    }
    LaunchedEffect(over) {
        if (over) {
            selectedSlot = null
            ghostAnchor = null
        }
    }
    // A restart from the top bar (moveCount back to 0) also invalidates the
    // selection/aim: the revision effect above only clears used slots, so
    // a mid-game restart left a ghost preview aimed on the fresh board.
    LaunchedEffect(snapshot.moveCount) {
        if (snapshot.moveCount == 0u) {
            selectedSlot = null
            ghostAnchor = null
        }
    }

    fun clampAnchor(slot: Int, row: Int, col: Int): Pair<Int, Int> {
        val (h, w) = blockSlotDims(trayIds, trayRots, trayFlips, slot)
        val maxRow = (BoardDim - h).coerceAtLeast(0)
        val maxCol = (BoardDim - w).coerceAtLeast(0)
        return row.coerceIn(0, maxRow) to col.coerceIn(0, maxCol)
    }

    fun ghostCells(slot: Int, row: Int, col: Int): List<Int> = blockSlotOffsets(trayIds, trayRots, trayFlips, slot).map { (dr, dc) ->
        (row + dr) * BoardDim + (col + dc)
    }

    /** Effective ghost (cell indices + fits flag), or null when not aiming. */
    val ghost = remember(selectedSlot, ghostAnchor, cells, trayIds, trayRots, trayFlips, over) {
        val slot = selectedSlot
        val anchor = ghostAnchor
        if (slot == null || anchor == null || over || trayIds.getOrElse(slot) { UsedShape } == UsedShape) {
            null
        } else {
            val (r, c) = clampAnchor(slot, anchor.first, anchor.second)
            val indices = ghostCells(slot, r, c)
            val fits = indices.all { it in cells.indices && cells[it] == 0 }
            indices.toSet() to fits
        }
    }

    // Legal placement anchors (row-major cell indices) for the selected
    // tray piece, decoded from the snapshot's legal-move codes
    // (slot * 100 + anchor — the same set tryPlace validates against).
    // The rotate/flip codes (300+/310+) decode to quotient 3 here, so
    // they never pollute the anchor set. While a piece is selected these
    // board cells carry a TalkBack placement action (see BlockCell);
    // with no selection the set is empty and the cells stay review-only
    // descriptions.
    val legalAnchors = remember(selectedSlot, legal, over) {
        val slot = selectedSlot
        if (slot == null || over) {
            emptySet<Int>()
        } else {
            legal.mapNotNull { code -> if (code / 100 == slot) code % 100 else null }.toSet()
        }
    }

    fun tryPlace(slot: Int, row: Int, col: Int, keepAimOnReject: Boolean = false) {
        if (over) return
        val (r, c) = clampAnchor(slot, row, col)
        val code = slot * 100 + r * BoardDim + c
        if (code in legal) {
            vm.play(code)
            gameSfx?.play(GameSfx.Pop)
            selectedSlot = null
            ghostAnchor = null
        } else {
            feedback.play(FeedbackEvent.Reject, view)
            // A tap/semantics commit that misses must not leave the old
            // aim glowing on the board; keyboard aiming keeps its anchor
            // so arrow-key aiming survives a miss.
            if (!keepAimOnReject) ghostAnchor = null
        }
    }

    /** Rotate/flip the selected tray piece in the core (no-op without one). */
    fun orientSelected(code: (Int) -> Int) {
        val slot = selectedSlot ?: return
        if (over || trayIds.getOrElse(slot) { UsedShape } == UsedShape) return
        val move = code(slot)
        if (move in legal) vm.play(move)
    }

    fun anchorFromBoardLocal(offset: Offset): Pair<Int, Int> {
        if (boardPx.width <= 0 || boardPx.height <= 0) return 0 to 0
        val row = (offset.y / (boardPx.height / BoardDim.toFloat())).toInt()
        val col = (offset.x / (boardPx.width / BoardDim.toFloat())).toInt()
        return row to col
    }

    fun anchorFromRoot(slot: Int, root: Offset): Pair<Int, Int> {
        if (boardPx.width <= 0 || boardPx.height <= 0) return 0 to 0
        val (h, w) = blockSlotDims(trayIds, trayRots, trayFlips, slot)
        val fingerRow = ((root.y - boardPos.y) / (boardPx.height / BoardDim.toFloat())).toInt()
        val fingerCol = ((root.x - boardPos.x) / (boardPx.width / BoardDim.toFloat())).toInt()
        // Centre the piece under the finger while dragging.
        return (fingerRow - h / 2) to (fingerCol - w / 2)
    }

    fun selectSlot(slot: Int) {
        if (over || trayIds.getOrElse(slot) { UsedShape } == UsedShape) return
        selectedSlot = slot
        // A fresh selection drops any aim left over from another piece
        // (or an earlier keyboard aim); drag start re-aims immediately.
        ghostAnchor = null
        feedback.play(FeedbackEvent.Select, view)
    }

    // The result sheet rises a moment after the last placement lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val scoreHeader: @Composable (Modifier) -> Unit = { m ->
        ScoreHeader(score = score, lines = lines, best = bestScore, modifier = m)
    }
    val trayRow: @Composable () -> Unit = {
        val orientSlot = selectedSlot
        val canOrient = !over &&
            orientSlot != null &&
            trayIds.getOrElse(orientSlot) { UsedShape } != UsedShape &&
            rotateCode(orientSlot) in legal &&
            flipCode(orientSlot) in legal
        TrayRow(
            trayIds = trayIds,
            trayRots = trayRots,
            trayFlips = trayFlips,
            selectedSlot = selectedSlot,
            enabled = !over,
            boardCellDp = boardCellDp,
            canOrient = canOrient,
            onRotate = { orientSelected(::rotateCode) },
            onFlip = { orientSelected(::flipCode) },
            onSelect = ::selectSlot,
            onDragRoot = { slot, root ->
                selectedSlot = slot
                ghostAnchor = anchorFromRoot(slot, root)
            },
            onDragEnd = { slot ->
                val anchor = ghostAnchor
                ghostAnchor = null
                if (anchor != null) tryPlace(slot, anchor.first, anchor.second)
            },
            onDragCancel = { ghostAnchor = null },
        )
    }
    val boardView: @Composable (Modifier) -> Unit = { m ->
        BlockBoard(
            cells = cells,
            lastCleared = shownLastCleared,
            ghostCells = ghost?.first ?: emptySet(),
            ghostFits = ghost?.second ?: true,
            legalAnchors = legalAnchors,
            enabled = !over,
            onPlaceAnchor = { index ->
                val slot = selectedSlot
                if (slot != null) tryPlace(slot, index / BoardDim, index % BoardDim)
            },
            modifier = m,
            onPlaced = { pos, size ->
                boardPos = pos
                boardPx = size
            },
            onTap = { offset ->
                val slot = selectedSlot
                if (slot != null) {
                    val (r, c) = anchorFromBoardLocal(offset)
                    tryPlace(slot, r, c)
                }
            },
            onDrag = { offset ->
                if (selectedSlot != null) ghostAnchor = anchorFromBoardLocal(offset)
            },
            onDragEnd = {
                val slot = selectedSlot
                val anchor = ghostAnchor
                ghostAnchor = null
                if (slot != null && anchor != null) tryPlace(slot, anchor.first, anchor.second)
            },
            // A cancelled drag (system gesture, finger sliding off) only
            // drops the aim; it must not commit a placement.
            onDragCancel = { ghostAnchor = null },
        )
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val controls: @Composable () -> Unit = {
        ActionDock(
            canUndo = snapshot.canUndo,
            canRestart = snapshot.moveCount > 0u,
            onUndo = vm::undo,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
        )
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(
            Modifier
                .fillMaxSize()
                .focusRequester(focus)
                .focusable()
                // onKeyEvent (bubble), not onPreviewKeyEvent: this handler
                // sits on the screen root, so a preview handler would steal
                // Enter/Space/arrows from focused tray slots and dock/top-bar
                // buttons before they can consume them. Focused elements
                // consume their activation keys first; unconsumed arrows and
                // Ctrl+Z bubble up here.
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    fun firstUnused(): Int? = trayIds.indices.firstOrNull { trayIds[it] != UsedShape }
                    fun aim(row: Int, col: Int) {
                        if (selectedSlot == null) selectedSlot = firstUnused()
                        ghostAnchor = row.coerceIn(0, BoardDim - 1) to col.coerceIn(0, BoardDim - 1)
                    }
                    when {
                        event.isCtrlPressed && event.key == Key.Z -> {
                            vm.undo()
                            true
                        }

                        event.key == Key.DirectionUp -> {
                            val cur = ghostAnchor ?: (3 to 3)
                            aim(cur.first - 1, cur.second)
                            true
                        }

                        event.key == Key.DirectionDown -> {
                            val cur = ghostAnchor ?: (3 to 3)
                            aim(cur.first + 1, cur.second)
                            true
                        }

                        event.key == Key.DirectionLeft -> {
                            val cur = ghostAnchor ?: (3 to 3)
                            aim(cur.first, cur.second - 1)
                            true
                        }

                        event.key == Key.DirectionRight -> {
                            val cur = ghostAnchor ?: (3 to 3)
                            aim(cur.first, cur.second + 1)
                            true
                        }

                        event.key == Key.Enter || event.key == Key.Spacebar -> {
                            val slot = selectedSlot ?: firstUnused()
                            val anchor = ghostAnchor
                            when {
                                slot == null -> true

                                anchor == null -> {
                                    selectedSlot = slot
                                    ghostAnchor = 3 to 3
                                    true
                                }

                                else -> {
                                    tryPlace(slot, anchor.first, anchor.second, keepAimOnReject = true)
                                    true
                                }
                            }
                        }

                        else -> false
                    }
                },
        ) {
            Column(Modifier.fillMaxSize()) {
                GameTopBar(
                    title = localizedGameName(setup.gameId, setup.gameName),
                    caption = stringResource(R.string.mode_solo),
                    onClose = onClose,
                    onRestart = vm::restart,
                    onNewSetup = onNewSetup,
                    showActions = false,
                    actions = { if (wide600) controls() },
                )
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                ) {
                    val availableWidth = maxWidth
                    val availableHeight = maxHeight
                    val landscape = availableWidth > availableHeight * 1.1f
                    if (landscape && !wide600) {
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
                            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val boardSize = minOf(availableHeight - Tokens.Space.m * 2, availableWidth * 0.55f, ContentMaxWidth)
                            boardView(Modifier.size(boardSize))
                            Column(
                                Modifier.widthIn(max = 420.dp).weight(1f, fill = false).fillMaxHeight(),
                                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                scoreHeader(Modifier.fillMaxWidth())
                                trayRow()
                                controls()
                            }
                        }
                    } else if (wide600) {
                        // Wide windows (>=600dp): board centred filling the slot,
                        // scores/status on top, dock in the top-bar pill (actions above).
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.m),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                        ) {
                            scoreHeader(
                                Modifier
                                    .widthIn(max = ContentMaxWidth)
                                    .fillMaxWidth()
                                    .padding(top = Tokens.Space.s),
                            )
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                BoxWithConstraints(contentAlignment = Alignment.Center) {
                                    val boardSize = minOf(maxWidth, maxHeight, ContentMaxWidth)
                                    boardView(Modifier.size(boardSize))
                                }
                            }
                            Box(
                                Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                trayRow()
                            }
                            Spacer(Modifier.height(Tokens.Space.l))
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.m),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            scoreHeader(
                                Modifier
                                    .widthIn(max = ContentMaxWidth)
                                    .fillMaxWidth()
                                    .padding(top = Tokens.Space.s),
                            )
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                BoxWithConstraints(contentAlignment = Alignment.Center) {
                                    val boardSize = minOf(maxWidth, maxHeight, ContentMaxWidth)
                                    boardView(Modifier.size(boardSize))
                                }
                            }
                            Box(
                                Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                trayRow()
                            }
                            controls()
                            Spacer(Modifier.height(Tokens.Space.l))
                        }
                    }
                }
            }
        }
    }

    if (showResult) {
        // Solo score game: a win finish is a score, not a win over anyone.
        // The VM's Record line already encodes the new-best case.
        val newBest = (resultLine as? SharedResultLine.Record)?.resId == R.string.result_block_new_best_lines
        ResultSheet(
            gameId = setup.gameId,
            titleOverride = when (snapshot.outcome) {
                is GameOutcome.Won -> if (newBest) stringResource(R.string.common_new_best_score) else stringResource(R.string.common_score_value, score)
                else -> null
            },
            status = when (snapshot.outcome) {
                is GameOutcome.Won -> ResultStatus.WON
                is GameOutcome.Lost -> ResultStatus.LOST
                GameOutcome.Draw -> ResultStatus.DRAW
                GameOutcome.Ongoing -> ResultStatus.GAME_OVER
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

/** Current score, lines cleared and best score, as three equal chips. */
@Composable
private fun ScoreHeader(score: Int, lines: Int, best: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        ScoreChip(label = stringResource(R.string.common_score_label), value = score, modifier = Modifier.weight(1f))
        ScoreChip(label = stringResource(R.string.blockblast_caption_lines), value = lines, modifier = Modifier.weight(1f))
        ScoreChip(label = stringResource(R.string.blockblast_caption_best), value = best, live = false, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ScoreChip(label: String, value: Int, live: Boolean = true, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        // Best is not a live region: it changes in the same moment as the
        // Score chip, and two polite announcements for one placement queue
        // up and talk over each other.
        modifier = if (live) modifier.semantics { liveRegion = LiveRegionMode.Polite } else modifier,
        shape = MaterialTheme.shapes.large,
        color = scheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            Text("$value", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}

/** The 8×8 board: rounded cells on the shared board surface, tap/drag to aim. */
@Composable
private fun BlockBoard(
    cells: List<Int>,
    lastCleared: Set<Int>,
    ghostCells: Set<Int>,
    ghostFits: Boolean,
    legalAnchors: Set<Int>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onPlaceAnchor: (Int) -> Unit,
    onPlaced: (Offset, IntSize) -> Unit,
    onTap: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    // pointerInput(enabled) does not restart when the screen recomposes
    // with a new snapshot, so the callbacks must be read through updated
    // state — otherwise placements aim/validate against the tray and
    // legal-move set captured when the gesture detector started.
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)
    val tap = Modifier.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        detectTapGestures { offset -> currentOnTap(offset) }
    }
    val drag = Modifier.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        detectDragGestures(
            onDragStart = { offset -> currentOnDrag(offset) },
            onDrag = { change, _ ->
                currentOnDrag(change.position)
                change.consume()
            },
            onDragEnd = { currentOnDragEnd() },
            // Cancel drops the aim only; treating it as drag-end tried to
            // commit whatever cell the clamped ghost happened to sit on.
            onDragCancel = { currentOnDragCancel() },
        )
    }
    GameBoardSurface(modifier) {
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { coordinates ->
                    onPlaced(coordinates.positionInRoot(), coordinates.size)
                }
                .then(tap)
                .then(drag),
        ) {
            val gap = Tokens.Space.xxs
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                repeat(BoardDim) { row ->
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        repeat(BoardDim) { col ->
                            val index = row * BoardDim + col
                            BlockCell(
                                value = cells.getOrElse(index) { 0 },
                                lastCleared = index in lastCleared,
                                ghost = index in ghostCells,
                                ghostFits = ghostFits,
                                row = row + 1,
                                col = col + 1,
                                // Semantics-only placement action: no pointer
                                // handler is added here, so the board's
                                // tap/drag pointerInput above is untouched.
                                onPlace = if (enabled && index in legalAnchors) {
                                    { onPlaceAnchor(index) }
                                } else {
                                    null
                                },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One board cell: shape colour when filled, ghost/last-cleared highlights. */
@Composable
private fun BlockCell(
    value: Int,
    lastCleared: Boolean,
    ghost: Boolean,
    ghostFits: Boolean,
    row: Int,
    col: Int,
    onPlace: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val pop = remember { Animatable(1f) }
    LaunchedEffect(value) {
        if (value != 0 && !reduceMotion) {
            pop.snapTo(0.7f)
            pop.animateTo(1f, tween(Tokens.Motion.quickMs))
        } else {
            pop.snapTo(1f)
        }
    }
    val background = when {
        ghost && ghostFits -> scheme.primary.copy(alpha = 0.6f)
        ghost -> scheme.errorContainer
        lastCleared -> scheme.primaryContainer
        value == 0 -> scheme.surfaceContainerHighest
        else -> blockShapeColor(value)
    }
    val description = when {
        ghost -> stringResource(
            if (ghostFits) R.string.blockblast_a11y_cell_fits else R.string.blockblast_a11y_cell_no_fit,
            row,
            col,
        )

        value == 0 -> stringResource(R.string.blockblast_a11y_cell_empty, row, col)

        else -> stringResource(R.string.blockblast_a11y_cell_filled, row, col)
    }
    val placeSuffix = stringResource(R.string.blockblast_a11y_place_suffix)
    val placeActionLabel = stringResource(R.string.blockblast_a11y_place_action, row, col)
    Box(
        modifier
            .graphicsLayer {
                scaleX = pop.value
                scaleY = pop.value
            }
            .clip(RoundedCornerShape(Tokens.Radius.s))
            .background(background)
            .then(
                if (value == 0 && !ghost && !lastCleared) {
                    Modifier.border(1.dp, scheme.outlineVariant, RoundedCornerShape(Tokens.Radius.s))
                } else {
                    Modifier
                },
            )
            .semantics {
                // A legal anchor for the selected piece becomes a button:
                // the existing cell description gains the placement hint
                // and the onClick action carries the explicit place label.
                // Non-anchor cells (and every cell with no piece selected)
                // keep the plain review-only description.
                contentDescription = if (onPlace != null) {
                    description + placeSuffix
                } else {
                    description
                }
                if (onPlace != null) {
                    role = Role.Button
                    onClick(
                        label = placeActionLabel,
                        action = {
                            onPlace()
                            true
                        },
                    )
                }
            },
    )
}

/**
 * The three tray slots (mini previews of the pieces still to place) plus,
 * in line at their right, the stacked Rotate (top) / Flip (bottom)
 * buttons acting on the selected piece.
 */
@Composable
private fun TrayRow(
    trayIds: List<Int>,
    trayRots: List<Int>,
    trayFlips: List<Boolean>,
    selectedSlot: Int?,
    enabled: Boolean,
    boardCellDp: Dp,
    canOrient: Boolean,
    onRotate: () -> Unit,
    onFlip: () -> Unit,
    onSelect: (Int) -> Unit,
    onDragRoot: (Int, Offset) -> Unit,
    onDragEnd: (Int) -> Unit,
    onDragCancel: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { slot ->
            TraySlot(
                slot = slot,
                shapeId = trayIds.getOrElse(slot) { UsedShape },
                rot = trayRots.getOrElse(slot) { 0 },
                flip = trayFlips.getOrElse(slot) { false },
                boardCellDp = boardCellDp,
                selected = selectedSlot == slot,
                enabled = enabled,
                onSelect = { onSelect(slot) },
                onDragRoot = { root -> onDragRoot(slot, root) },
                onDragEnd = { onDragEnd(slot) },
                onDragCancel = onDragCancel,
                modifier = Modifier.weight(1f).height(TrayRowHeight),
            )
        }
        Column(
            Modifier.width(OrientColumnWidth),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            VaultIconButton(
                onClick = onRotate,
                enabled = canOrient,
                modifier = Modifier.size(40.dp),
                contentDescription = stringResource(R.string.blockblast_rotate),
            ) { RotateGlyph(MaterialTheme.colorScheme.onSurface) }
            VaultIconButton(
                onClick = onFlip,
                enabled = canOrient,
                modifier = Modifier.size(40.dp),
                contentDescription = stringResource(R.string.blockblast_flip),
            ) { FlipGlyph() }
        }
    }
}

/** Two opposing horizontal arrows (flip) glyph, drawn centred. */
@Composable
private fun FlipGlyph() {
    val color = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.size(24.dp)) {
        val strokeWidth = 2.dp.toPx()
        val left = 2.5.dp.toPx()
        val right = size.width - left
        val topY = size.height * 0.34f
        val bottomY = size.height * 0.66f
        val headBack = 6.dp.toPx()
        val headHalf = 3.5.dp.toPx()
        // Top arrow points right, bottom arrow points left (swap mark).
        drawLine(color, Offset(left, topY), Offset(right, topY), strokeWidth, StrokeCap.Round)
        drawPath(
            Path().apply {
                moveTo(right - headBack, topY - headHalf)
                lineTo(right, topY)
                lineTo(right - headBack, topY + headHalf)
            },
            color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawLine(color, Offset(right, bottomY), Offset(left, bottomY), strokeWidth, StrokeCap.Round)
        drawPath(
            Path().apply {
                moveTo(left + headBack, bottomY - headHalf)
                lineTo(left, bottomY)
                lineTo(left + headBack, bottomY + headHalf)
            },
            color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/** One tray piece: tappable to select, draggable onto the board. */
@Composable
private fun TraySlot(
    slot: Int,
    shapeId: Int,
    rot: Int,
    flip: Boolean,
    boardCellDp: Dp,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onDragRoot: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val used = shapeId == UsedShape
    val offsets = blockEffectiveOffsets(shapeId, rot, flip)
    var itemPos by remember { mutableStateOf(Offset.Zero) }
    val description = when {
        used -> stringResource(R.string.blockblast_a11y_piece_used, slot + 1)
        selected -> stringResource(R.string.blockblast_a11y_piece_selected, slot + 1, offsets.size)
        else -> stringResource(R.string.blockblast_a11y_piece, slot + 1, offsets.size)
    }
    // Same stale-callback guard as the board: pointerInput is keyed only
    // on (slot, used, enabled), so a drag that spans a recomposition
    // (selection, rotation, a fresh snapshot) must still read the latest
    // callbacks, not the ones captured when the detector started.
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnDragRoot by rememberUpdatedState(onDragRoot)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)
    val drag = Modifier.pointerInput(slot, used, enabled) {
        if (!enabled || used) return@pointerInput
        detectDragGestures(
            onDragStart = { offset ->
                currentOnSelect()
                currentOnDragRoot(itemPos + offset)
            },
            onDrag = { change, _ ->
                change.consume()
                currentOnDragRoot(itemPos + change.position)
            },
            onDragEnd = { currentOnDragEnd() },
            // Cancel only drops the aim; it must not commit a placement.
            onDragCancel = { currentOnDragCancel() },
        )
    }
    Box(
        modifier
            .onGloballyPositioned { coordinates -> itemPos = coordinates.positionInRoot() }
            .clip(RoundedCornerShape(Tokens.Radius.m))
            .background(if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh)
            .then(if (selected) Modifier.border(2.dp, scheme.primary, RoundedCornerShape(Tokens.Radius.m)) else Modifier)
            .clickable(enabled = enabled && !used) { onSelect() }
            .then(drag)
            .semantics {
                contentDescription = description
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        if (used) {
            Text(
                "—",
                style = MaterialTheme.typography.titleLarge,
                color = scheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
        } else {
            val h = offsets.maxOfOrNull { it.first + 1 } ?: 0
            val w = offsets.maxOfOrNull { it.second + 1 } ?: 0
            val color = blockShapeColor(shapeId)
            // Glyph cells are sized from this slot's bounds (capped at
            // ~0.8 of a board cell once the board is measured) instead of
            // a fixed tiny dp, so pieces fill their slot at any width.
            BoxWithConstraints(contentAlignment = Alignment.Center) {
                val gap = 3.dp
                val padding = 8.dp
                var cell = minOf(
                    (maxWidth - padding * 2 - gap * (w - 1)) / w,
                    (maxHeight - padding * 2 - gap * (h - 1)) / h,
                )
                if (boardCellDp != Dp.Unspecified) {
                    cell = minOf(cell, boardCellDp * 0.8f)
                }
                cell = cell.coerceAtLeast(6.dp)
                Column(
                    verticalArrangement = Arrangement.spacedBy(gap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    repeat(h) { r ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            repeat(w) { c ->
                                val filled = (r to c) in offsets
                                Box(
                                    Modifier
                                        .size(cell)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (filled) color else Color.Transparent),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
