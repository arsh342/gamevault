package app.gamevault.ui.flow

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** Move code mirroring the core: clear the in-progress path. */
private const val CLEAR_PATH = 255

/** Board gap between cells; the grid, Canvas pills and drag mapping share it. */
private val FlowGap = 3.dp

/** Fixed pair palette by pair index (spec: defined in the screen file). */
private val FlowPairColors = listOf(
    Color(0xFFE53935), // red
    Color(0xFFFB8C00), // orange
    Color(0xFF43A047), // green
    Color(0xFF1E88E5), // blue
    Color(0xFF8E24AA), // purple
    Color(0xFF00ACC1), // teal (spare; at most 5 pairs are dealt)
)

/** Spoken colour names matching [FlowPairColors], so colour is never the only label. */
private val FlowPairColorNameRes = listOf(
    R.string.common_color_red,
    R.string.common_color_orange,
    R.string.common_color_green,
    R.string.common_color_blue,
    R.string.common_color_purple,
    R.string.common_color_teal,
)

private fun pairColor(pair: Int): Color = FlowPairColors[Math.floorMod(pair, FlowPairColors.size)]

@Composable
private fun pairColorName(pair: Int): String = stringResource(FlowPairColorNameRes[Math.floorMod(pair, FlowPairColorNameRes.size)])

/**
 * Flow (one-seat solo): drag from an endpoint dot to draw its colour's
 * path — sliding into adjoining cells extends it cell-by-cell (slide back
 * onto the cell behind the tip to backtrack, onto the other endpoint to
 * complete). Tap-to-select/extend remains as a fallback. Cells need not
 * all fill — connecting every pair wins.
 */
@Composable
fun FlowScreen(
    vm: TurnGameViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.Flow
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val rows = board.rows.toInt().coerceAtLeast(1)
    val cols = board.cols.toInt().coerceAtLeast(1)
    val pairCount = board.pairCount.toInt().coerceAtLeast(0)
    // FFI contract: endpoints flat [pair0a, pair0b, pair1a, …]; owner is the
    // pair index per cell (-1 empty, endpoints included); selected -1 = none.
    val owner = board.owner.map { it.toInt() }
    val selected = board.selected.toInt()
    val completed = board.completed
    val completedCount = completed.count { it }
    val endpointsByCell: Map<Int, Int> = mutableMapOf<Int, Int>().apply {
        for (pair in 0 until pairCount) {
            board.endpoints.getOrNull(2 * pair)?.toInt()?.let { put(it, pair) }
            board.endpoints.getOrNull(2 * pair + 1)?.toInt()?.let { put(it, pair) }
        }
    }
    val legal = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() }
    val over = snapshot.result != null
    val statusText = stringResource(R.string.flow_status_connected, completedCount, pairCount)

    // The result sheet rises a moment after the board finishes.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val tactile = LocalTactileFeedback.current
    // Live legality straight from the VM StateFlow: vm.play() publishes
    // synchronously, so this is current mid-drag even before recomposition.
    val isLegalCell: (Int) -> Boolean = remember(vm) {
        { cell -> cell.toUInt() in vm.snapshot.value.legalMoves }
    }
    val tapCell: (Int) -> Unit = { cell ->
        if (!over) {
            // Drags are pre-filtered to legal cells by the board, so an
            // illegal cell reaching here is a discrete tap to buzz.
            if (isLegalCell(cell)) vm.play(cell) else tactile.reject()
        }
    }
    val clearPath: () -> Unit = { if (!over && selected != -1) vm.play(CLEAR_PATH) }

    val statusLine: @Composable () -> Unit = {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.large,
        ) {
            Text(
                statusText,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
    val clearButton: @Composable () -> Unit = {
        VaultTonalButton(
            onClick = clearPath,
            enabled = !over && selected != -1,
        ) {
            Text(stringResource(R.string.flow_clear_path))
        }
    }
    val dock: @Composable () -> Unit = {
        ActionDock(
            canUndo = snapshot.canUndo,
            canRestart = snapshot.moveCount > 0u,
            onUndo = vm::undo,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
        )
    }
    val boardView: @Composable (Modifier) -> Unit = { modifier ->
        FlowBoard(
            rows = rows,
            cols = cols,
            owner = owner,
            selected = selected,
            completed = completed,
            endpointsByCell = endpointsByCell,
            legalMoves = legal,
            isLegal = isLegalCell,
            enabled = !over,
            onCell = tapCell,
            modifier = modifier,
        )
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.flow_caption, rows, cols),
            onClose = onClose,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
            showActions = false,
            actions = { if (wide600) dock() },
        )
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                )
                .then(if (wide600) Modifier else Modifier.widthIn(max = 600.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (maxHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open):
                // board left, status and controls right.
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        BoxWithConstraints(contentAlignment = Alignment.Center) {
                            val boardSize = minOf(maxWidth, maxHeight)
                            boardView(Modifier.size(boardSize))
                        }
                    }
                    Column(
                        Modifier.widthIn(max = 340.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        statusLine()
                        clearButton()
                        if (!wide600) dock()
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    statusLine()
                    // Portrait: the board surface fills the weighted stage,
                    // but FlowBoard centres a square board in it (square
                    // cells; the limiting axis sets the cell size, the
                    // other letterboxes inside the surface).
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        boardView(Modifier.fillMaxSize())
                    }
                    clearButton()
                    if (!wide600) dock()
                }
            }
        }
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            status = when (snapshot.result) {
                PlayerResult.WON -> ResultStatus.WON
                PlayerResult.LOST -> ResultStatus.LOST
                PlayerResult.DRAW -> ResultStatus.DRAW
                null -> ResultStatus.GAME_OVER
            },
            line = resultLine ?: if (snapshot.result == PlayerResult.WON) {
                SharedResultLine.Record(R.string.result_flow_all_connected_moves, snapshot.moveCount.toInt())
            } else {
                SharedResultLine.Record(R.string.result_game_over_moves, snapshot.moveCount.toInt())
            },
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
 * The grid: endpoint rings/dots, legal-move dots, and pill paths drawn on
 * a Canvas beneath the cells. Dragging slides cell-to-cell and streams
 * that cell's tap code as soon as it is legal (see [isLegal]); per-cell
 * clickable stays as the tap fallback.
 *
 * Cells are square everywhere: one centred board box, sized from a single
 * [cellDp] derived from the slot's limiting axis, is the only geometry —
 * the grid lays out inside it, the Canvas pills use the same cell size in
 * px, and drag hit-testing maps into that same box (see [flowCellAtSquare]).
 * For the core's square boards (rows == cols) the box is square; the
 * letterboxed remainder of the slot shows the board surface behind it.
 */
@Composable
private fun FlowBoard(
    rows: Int,
    cols: Int,
    owner: List<Int>,
    selected: Int,
    completed: List<Boolean>,
    endpointsByCell: Map<Int, Int>,
    legalMoves: Set<Int>,
    isLegal: (Int) -> Boolean,
    enabled: Boolean,
    onCell: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // pointerInput keys stay stable (rows/cols only): keying on the legal
    // set would relaunch the detector on every streamed move and kill the
    // drag. Latest callbacks are read via rememberUpdatedState instead;
    // isLegal itself reads the VM StateFlow, current synchronously after
    // each play() even before recomposition.
    val onCellState = rememberUpdatedState(onCell)
    val isLegalState = rememberUpdatedState(isLegal)
    val enabledState = rememberUpdatedState(enabled)
    val paths = remember(rows, cols, owner, selected, completed, endpointsByCell, legalMoves) {
        reconstructFlowPaths(rows, cols, owner, endpointsByCell, selected, completed, legalMoves)
    }
    GameBoardSurface(modifier) {
        // Single source of board geometry: cellDp from the slot's limiting
        // axis (for the core's square boards, where rows == cols == n,
        // cell = (min(slotW, slotH) - gap * (cols - 1)) / cols), and the
        // centred board box sized from it. The grid, the Canvas pills and
        // drag hit-testing all live inside that box, so they cannot
        // disagree — see flowCellAtSquare.
        BoxWithConstraints(
            Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val n = maxOf(rows, cols, 1)
            val cellDp = ((minOf(maxWidth, maxHeight) - FlowGap * (n - 1)) / n).coerceAtLeast(0.dp)
            Box(
                Modifier
                    .size(
                        width = cellDp * cols + FlowGap * (cols - 1).coerceAtLeast(0),
                        height = cellDp * rows + FlowGap * (rows - 1).coerceAtLeast(0),
                    )
                    .pointerInput(rows, cols) {
                        val gapPx = FlowGap.toPx()
                        var lastCell: Int? = null
                        fun sendIfLegal(cell: Int?) {
                            if (cell != null && enabledState.value && isLegalState.value(cell)) {
                                onCellState.value(cell)
                            }
                        }
                        fun cellAt(x: Float, y: Float): Int? = flowCellAtSquare(
                            x,
                            y,
                            size.width.toFloat(),
                            size.height.toFloat(),
                            rows,
                            cols,
                            gapPx,
                        )
                        detectDragGestures(
                            onDragStart = { offset ->
                                // Starting on a legal cell (an endpoint selects
                                // its pair) sends its tap code immediately.
                                lastCell = cellAt(offset.x, offset.y)
                                sendIfLegal(lastCell)
                            },
                            onDrag = { change, _ ->
                                val cell = cellAt(change.position.x, change.position.y)
                                if (cell != null && cell != lastCell) {
                                    lastCell = cell
                                    sendIfLegal(cell)
                                }
                                change.consume()
                            },
                            onDragEnd = { lastCell = null },
                            onDragCancel = { lastCell = null },
                        )
                    },
            ) {
                // Pill paths UNDER the cell grid (WordSearch style): opaque
                // empty tiles hide the Canvas where no path runs, transparent
                // path/endpoint cells and the 3.dp gaps let the pill show
                // through unbroken, and endpoint circles in the grid sit on
                // top of the pill ends.
                Canvas(Modifier.fillMaxSize()) {
                    val gap = FlowGap.toPx()
                    // Same cell on both axes: this box's size derives from
                    // the one cellDp above, so width and height agree.
                    val cellPx = (size.width - gap * (cols - 1)) / cols
                    fun center(cell: Int) = Offset(
                        (cell % cols) * (cellPx + gap) + cellPx / 2f,
                        (cell / cols) * (cellPx + gap) + cellPx / 2f,
                    )
                    val strokeWidth = cellPx * 0.55f
                    paths.forEachIndexed { pair, path ->
                        if (path.size < 2) return@forEachIndexed
                        val color = pairColor(pair).copy(
                            alpha = if (completed.getOrElse(pair) { false }) 1f else 0.75f,
                        )
                        val pill = Path().apply {
                            val first = center(path.first())
                            moveTo(first.x, first.y)
                            for (cell in path.drop(1)) {
                                val p = center(cell)
                                lineTo(p.x, p.y)
                            }
                        }
                        drawPath(
                            pill,
                            color,
                            style = Stroke(
                                width = strokeWidth,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                }
                Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(FlowGap),
                ) {
                    for (r in 0 until rows) {
                        Row(
                            Modifier.weight(1f).fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(FlowGap),
                        ) {
                            for (c in 0 until cols) {
                                val idx = r * cols + c
                                FlowCell(
                                    label = cellLabel(
                                        row = r,
                                        col = c,
                                        pair = owner.getOrElse(idx) { -1 },
                                        endpointPair = endpointsByCell[idx],
                                    ),
                                    pair = owner.getOrElse(idx) { -1 },
                                    isEndpoint = endpointsByCell.containsKey(idx),
                                    isSelected = owner.getOrElse(idx) { -1 } == selected && selected != -1,
                                    isCompleted = owner.getOrElse(idx) { -1 }
                                        .takeIf { it >= 0 }
                                        ?.let { completed.getOrElse(it) { false } } == true,
                                    showDot = idx in legalMoves,
                                    canPlay = enabled && idx in legalMoves,
                                    onClick = { onCell(idx) },
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Map a pointer position inside the square-cell board box to a cell index,
 * or null outside the board / in a gap. One cell size for both axes,
 * derived from the board width — matching the grid layout and the Canvas
 * pills, which are sized from the same cell (see FlowBoard). The board
 * height is derived from that same cell size, so a y inside the box can
 * only land on a row or its trailing gap.
 */
private fun flowCellAtSquare(
    x: Float,
    y: Float,
    boardWidth: Float,
    boardHeight: Float,
    rows: Int,
    cols: Int,
    gapPx: Float,
): Int? {
    if (boardWidth <= 0f || boardHeight <= 0f || rows <= 0 || cols <= 0 || gapPx < 0f) return null
    if (x < 0f || y < 0f || x >= boardWidth || y >= boardHeight) return null
    val cellPx = (boardWidth - gapPx * (cols - 1)) / cols
    if (cellPx <= 0f) return null
    val stride = cellPx + gapPx
    fun index(position: Float, count: Int): Int? {
        val candidate = (position / stride).toInt()
        if (candidate !in 0 until count) return null
        if (position - candidate * stride >= cellPx) return null // in a gap
        return candidate
    }
    val col = index(x, cols) ?: return null
    val row = index(y, rows) ?: return null
    return row * cols + col
}

private fun flowNeighbours(cell: Int, rows: Int, cols: Int): List<Int> {
    if (cols <= 0 || rows <= 0 || cell !in 0 until rows * cols) return emptyList()
    val r = cell / cols
    val c = cell % cols
    return buildList {
        if (r > 0) add(cell - cols)
        if (r + 1 < rows) add(cell + cols)
        if (c > 0) add(cell - 1)
        if (c + 1 < cols) add(cell + 1)
    }
}

/**
 * A Hamiltonian path over [allowed] starting at [start] (ending at
 * [mustEnd] when given) following orthogonal adjacency, or null. The FFI
 * board view carries no drawn-path order (owner per cell only), so order
 * is reconstructed; Warnsdorff ordering keeps the search near-linear on
 * these simple path cell sets.
 */
private fun flowHamiltonianPath(
    start: Int,
    mustEnd: Int?,
    allowed: Set<Int>,
    rows: Int,
    cols: Int,
): List<Int>? {
    if (start !in allowed) return null
    if (allowed.size == 1) {
        return if (mustEnd == null || mustEnd == start) listOf(start) else null
    }
    val visited = mutableSetOf(start)
    val path = mutableListOf(start)
    fun dfs(): Boolean {
        if (path.size == allowed.size) return mustEnd == null || path.last() == mustEnd
        val nexts = flowNeighbours(path.last(), rows, cols)
            .filter { it in allowed && it !in visited }
            .sortedBy { next ->
                flowNeighbours(next, rows, cols).count { it in allowed && it !in visited }
            }
        for (next in nexts) {
            visited += next
            path += next
            if (dfs()) return true
            path.removeAt(path.lastIndex)
            visited -= next
        }
        return false
    }
    return if (dfs()) path.toList() else null
}

/**
 * True when [path] fits the selected pair's legal moves: the cell behind
 * its tip is legal (backtrack) and no other path cell is.
 */
private fun flowPathConsistentWithLegal(path: List<Int>, legalMoves: Set<Int>): Boolean {
    if (path.size < 2) return true
    val prev = path[path.size - 2]
    return prev in legalMoves && path.none { it in legalMoves && it != prev }
}

/**
 * Drawn cells per pair, in path order. BoardView.Flow exposes owner per
 * cell (endpoints included even when untouched) but no path order, so:
 * completed pairs walk endpoint-to-endpoint over their owned cells; the
 * selected pair walks from its start endpoint over owned cells minus the
 * untouched far endpoint (the start is chosen by legal-move consistency);
 * untouched pairs stay empty.
 */
private fun reconstructFlowPaths(
    rows: Int,
    cols: Int,
    owner: List<Int>,
    endpointsByCell: Map<Int, Int>,
    selected: Int,
    completed: List<Boolean>,
    legalMoves: Set<Int>,
): List<List<Int>> = completed.indices.map { pair ->
    val pairEndpoints = endpointsByCell.filterValues { it == pair }.keys.toList()
    if (pairEndpoints.size != 2) {
        emptyList()
    } else {
        val owned = owner.indices.filter { owner[it] == pair }.toSet()
        when {
            completed[pair] ->
                flowHamiltonianPath(pairEndpoints[0], pairEndpoints[1], owned, rows, cols)
                    ?: emptyList()

            selected == pair -> {
                val candidates = pairEndpoints.mapNotNull { start ->
                    val other = pairEndpoints.first { it != start }
                    flowHamiltonianPath(start, null, owned - other, rows, cols)
                }
                candidates.firstOrNull { flowPathConsistentWithLegal(it, legalMoves) }
                    ?: candidates.firstOrNull()
                    ?: emptyList()
            }

            else -> emptyList()
        }
    }
}

/** "Row r, column c, {colour} endpoint|path" or "…, empty" (1-based, house style). */
@Composable
private fun cellLabel(row: Int, col: Int, pair: Int, endpointPair: Int?): String = when {
    endpointPair != null -> stringResource(R.string.flow_a11y_cell_endpoint, row + 1, col + 1, pairColorName(endpointPair))
    pair >= 0 -> stringResource(R.string.flow_a11y_cell_path, row + 1, col + 1, pairColorName(pair))
    else -> stringResource(R.string.flow_a11y_cell_empty, row + 1, col + 1)
}

@Composable
private fun FlowCell(
    label: String,
    pair: Int,
    isEndpoint: Boolean,
    isSelected: Boolean,
    isCompleted: Boolean,
    showDot: Boolean,
    canPlay: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val color = if (pair >= 0) pairColor(pair) else null
    // Endpoint pulse only: the path itself is the Canvas pill beneath
    // the grid (scaling this cell would desync from it), so the dot
    // pops when its endpoint becomes selected or its path completes.
    val highlighted = isSelected || isCompleted
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val dotPop = remember { Animatable(1f) }
    var prevHighlighted by remember { mutableStateOf(highlighted) }
    LaunchedEffect(highlighted) {
        val wasHighlighted = prevHighlighted
        prevHighlighted = highlighted
        if (!wasHighlighted && highlighted && !reduceMotionNow.value) {
            dotPop.snapTo(0.8f)
            dotPop.animateTo(1f, VaultMotion.piece())
        }
    }
    val cellState = when {
        isCompleted -> stringResource(R.string.flow_a11y_completed)
        isSelected -> stringResource(R.string.common_a11y_selected)
        canPlay && isEndpoint -> stringResource(R.string.flow_a11y_tap_to_select_colour)
        canPlay -> stringResource(R.string.flow_a11y_tap_to_extend_path)
        else -> stringResource(R.string.common_a11y_not_selected)
    }
    Box(
        modifier
            .semantics {
                contentDescription = label
                stateDescription = cellState
            }
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    // Selected endpoint keeps its tint; other path cells
                    // are transparent so the Canvas pill beneath the grid
                    // shows through (empty cells stay opaque tiles).
                    color != null && isSelected && !isCompleted && isEndpoint ->
                        color.copy(alpha = 0.22f)

                    pair >= 0 -> Color.Transparent

                    else -> scheme.surfaceContainerHighest
                },
            )
            .then(
                if (pair < 0) {
                    Modifier.border(1.dp, scheme.outlineVariant, RoundedCornerShape(8.dp))
                } else {
                    Modifier
                },
            )
            .clickable(enabled = canPlay, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        when {
            color != null && isEndpoint -> {
                // Ring + centre dot (with the pair letter) so endpoints are
                // distinct shapes, not colour alone. Capped by the cell's
                // min dimension so the circles stay round (cells are
                // square, so min == cell).
                BoxWithConstraints(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(minOf(maxWidth, maxHeight) * 0.88f)
                            .graphicsLayer {
                                scaleX = dotPop.value
                                scaleY = dotPop.value
                            }
                            .clearAndSetSemantics {}
                            .clip(CircleShape)
                            .background(color)
                            .border(3.dp, Color.White, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize(0.42f)
                                .clip(CircleShape)
                                .background(Color.White),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                ('A' + pair).toString(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF1C1A16),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            pair >= 0 -> {
                // Path cell: nothing drawn here — the Canvas pill beneath
                // the grid shows through this transparent cell.
            }

            showDot -> {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(scheme.primary.copy(alpha = 0.55f)),
                )
            }
        }
    }
}
