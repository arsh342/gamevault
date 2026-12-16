package app.gamevault.ui.match3swap

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlin.math.abs
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** Direction codes for a swipe: 0 = Up, 1 = Right, 2 = Down, 3 = Left. */
private const val DIR_UP = 0
private const val DIR_RIGHT = 1
private const val DIR_DOWN = 2
private const val DIR_LEFT = 3

private const val BOARD = 8
private val ContentMaxWidth = 800.dp
private val SwipeThreshold = 24.dp

/**
 * Swap/settle animation budget: swap slide 180 ms + fall/settle 260 ms = 440 ms,
 * inside the 450 ms ([Tokens.Motion.resultDelayMs]) the result sheet waits
 * after the final move, so the sheet is not delayed beyond its existing pause.
 * The 180 ms first phase stays capturable in a mid-swap screenshot.
 */
private const val SWAP_SLIDE_MS = 180
private const val SETTLE_FALL_MS = 260

/** Gem colours by type 0–4 (each also has its own shape, see [GemGlyph]). */
private val GemColors =
    listOf(
        Color(0xFFE5533A), // 0 red
        Color(0xFF2E5BD4), // 1 blue
        Color(0xFF2F9E44), // 2 green
        Color(0xFFF2B418), // 3 amber
        Color(0xFF8549CC), // 4 purple
    )
private val GemNameRes = listOf(
    R.string.common_color_red,
    R.string.common_color_blue,
    R.string.common_color_green,
    R.string.match3swap_gem_amber,
    R.string.common_color_purple,
)

/**
 * Direction for a completed swipe: the dominant axis past [thresholdPx]
 * decides, or null for a tap/short drag. (Screen y grows downward, so a
 * positive dy is Down.)
 */
internal fun directionForDrag(total: Offset, thresholdPx: Float): Int? {
    val x = abs(total.x)
    val y = abs(total.y)
    return when {
        maxOf(x, y) < thresholdPx -> null
        x > y -> if (total.x > 0f) DIR_RIGHT else DIR_LEFT
        else -> if (total.y > 0f) DIR_DOWN else DIR_UP
    }
}

/** The neighbour of [cell] (0–63, row-major on the 8×8 board) in [direction], or null off-board. */
internal fun neighborOf(cell: Int, direction: Int): Int? {
    val row = cell / BOARD
    val col = cell % BOARD
    return when (direction) {
        DIR_UP -> if (row > 0) cell - BOARD else null
        DIR_DOWN -> if (row + 1 < BOARD) cell + BOARD else null
        DIR_LEFT -> if (col > 0) cell - 1 else null
        DIR_RIGHT -> if (col + 1 < BOARD) cell + 1 else null
        else -> null
    }
}

/** Whether [a] and [b] are orthogonally adjacent cells on the 8×8 board. */
private fun cellsAdjacent(a: Int, b: Int): Boolean = neighborOf(a, DIR_UP) == b ||
    neighborOf(a, DIR_DOWN) == b ||
    neighborOf(a, DIR_LEFT) == b ||
    neighborOf(a, DIR_RIGHT) == b

/** Display phase of the board while a forward swap settles (see [swapTransitionFor]). */
private enum class BoardTransitionPhase { Static, Swap, Settle }

/**
 * A detected forward-swap transition, frozen for one revision: the previous
 * board to slide from, each swapped cell's travel in cells (`(dCol, dRow)`),
 * and each settling cell's starting row offset in cells (see
 * [computeFallOffsetsRows]).
 */
internal data class BoardTransition(
    val prevGems: List<Int>,
    val swapDeltas: Map<Int, Pair<Int, Int>>,
    val fallOffsetsRows: Map<Int, Int>,
)

/**
 * The sliding transition for a newly published board, or null to snap straight
 * to it. Animates only a forward move: a previous board exists, Reduce Motion
 * is off, [moveCount] is exactly [prevMoveCount] + 1, and [swappedCells] is a
 * valid adjacent pair. Everything else snaps — first composition (no previous
 * board), undo (moveCount drops), restart (moveCount resets), a process-death
 * restore replay (published once, several moves ahead of the pre-replay
 * board), illegal taps (no revision change, so this is not even recomputed
 * for a new board), and Reduce Motion.
 */
internal fun swapTransitionFor(
    prevGems: List<Int>?,
    prevMoveCount: UInt?,
    finalGems: List<Int>,
    moveCount: UInt,
    swappedCells: Set<Int>,
    clearedCells: Set<Int>,
    reduceMotion: Boolean,
): BoardTransition? {
    if (reduceMotion) return null
    val prev = prevGems ?: return null
    val prevMoves = prevMoveCount ?: return null
    if (prev.size != BOARD * BOARD || finalGems.size != BOARD * BOARD) return null
    if (moveCount != prevMoves + 1u) return null
    val pair = swappedCells.filter { it in 0 until BOARD * BOARD }.sorted()
    if (pair.size != 2) return null
    val a = pair[0]
    val b = pair[1]
    if (!cellsAdjacent(a, b)) return null
    val dCol = b % BOARD - a % BOARD
    val dRow = b / BOARD - a / BOARD
    val deltas = mapOf(a to (dCol to dRow), b to (-dCol to -dRow))
    return BoardTransition(prev, deltas, computeFallOffsetsRows(prev, finalGems, clearedCells))
}

/**
 * Starting row offset (in cells, old row − final row) for each final token in
 * a column that had a clear. Bottom-up occurrence matching: final tokens are
 * visited bottom-first and each consumes the bottom-most still-unmatched
 * previous token of the same gem type in that column (previous tokens sitting
 * on cleared cells were destroyed, so they are not in the pool). A matched
 * token starts drawn at its old row and settles to its final row; an unmatched
 * final token is a refill and starts `(clearedInColumn + 1)` rows above its
 * cell. Columns with no clear contribute nothing (their tokens did not fall —
 * the swapped token there already arrived via the swap slide).
 */
internal fun computeFallOffsetsRows(
    prevGems: List<Int>,
    finalGems: List<Int>,
    clearedCells: Set<Int>,
): Map<Int, Int> {
    if (prevGems.size != BOARD * BOARD || finalGems.size != BOARD * BOARD) return emptyMap()
    val cleared = clearedCells.filter { it in 0 until BOARD * BOARD }.toSet()
    val result = mutableMapOf<Int, Int>()
    for (col in 0 until BOARD) {
        val clearedInColumn = cleared.count { it % BOARD == col }
        if (clearedInColumn == 0) continue
        // Survivor pool by gem type, rows bottom-first (iteration order).
        val pool = mutableMapOf<Int, MutableList<Int>>()
        for (row in BOARD - 1 downTo 0) {
            val cell = row * BOARD + col
            if (cell !in cleared) pool.getOrPut(prevGems[cell]) { mutableListOf() }.add(row)
        }
        for (row in BOARD - 1 downTo 0) {
            val cell = row * BOARD + col
            val rowsForType = pool[finalGems[cell]]
            if (!rowsForType.isNullOrEmpty()) {
                val offsetRows = rowsForType.removeAt(0) - row
                if (offsetRows != 0) result[cell] = offsetRows
            } else {
                result[cell] = -(clearedInColumn + 1)
            }
        }
    }
    return result
}

/**
 * Match-3 Swap (one-seat turn game): an 8×8 gem board. Tap a gem to select
 * it, then tap an orthogonal neighbour to swap (only swaps that make a
 * match count), or swipe a gem toward its neighbour — both send the single
 * swap move `min * 64 + max` through the VM. Cascades resolve in the core;
 * the board's `lastSwapped`/`lastCleared` diffs drive the highlight, and a
 * forward swap animates here only: the two gems slide into each other's
 * cells, then survivors/refills settle (see [swapTransitionFor]).
 */
@Composable
fun Match3SwapScreen(
    vm: TurnGameViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current

    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }

    val board = snapshot.board as? BoardView.Match3
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val gems = board.gems.map { it.toInt() }
    val score = board.score.toInt()
    val target = board.target.toInt()
    val movesLeft = board.movesLeft.toInt()
    val over = snapshot.result != null
    val legal = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() }
    val swappedCells = remember(board.lastSwapped) { board.lastSwapped.map { it.toInt() }.toSet() }
    val clearedCells = remember(board.lastCleared) { board.lastCleared.map { it.toInt() }.toSet() }

    // Two-tap selection is UI-local: the core only ever receives completed
    // swaps. A move (or undo/restart, which bumps the revision) clears it.
    var selected by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(snapshot.revision) { selected = null }

    // --- Swap/settle transition (screen-only; the core publishes just the
    // final board). The previous board/moveCount are read during composition
    // to freeze this revision's transition, then recorded in SideEffect —
    // after this composition has read them — so a forward swap's first frame
    // already draws the previous board with the two gems at their origin
    // cells (swapProgress starts at 0 for a new revision), never a one-frame
    // flash of the final board. Any non-forward revision computes no
    // transition and snaps to the final board (see swapTransitionFor).
    val reduceMotion = LocalReduceMotion.current
    var prevGems by remember(vm) { mutableStateOf<List<Int>?>(null) }
    var prevMoveCount by remember(vm) { mutableStateOf<UInt?>(null) }
    val transition =
        remember(vm, snapshot.revision, reduceMotion) {
            swapTransitionFor(prevGems, prevMoveCount, gems, snapshot.moveCount, swappedCells, clearedCells, reduceMotion)
        }
    SideEffect {
        prevGems = gems
        prevMoveCount = snapshot.moveCount
    }
    var settleStartedRevision by remember(vm) { mutableStateOf<ULong?>(null) }
    var finishedRevision by remember(vm) { mutableStateOf<ULong?>(null) }
    val transitionPhase =
        when {
            transition == null || finishedRevision == snapshot.revision -> BoardTransitionPhase.Static
            settleStartedRevision == snapshot.revision -> BoardTransitionPhase.Settle
            else -> BoardTransitionPhase.Swap
        }
    val boardAnimating = transitionPhase != BoardTransitionPhase.Static
    val displayedGems = if (transitionPhase == BoardTransitionPhase.Swap) transition?.prevGems ?: gems else gems
    val swapProgress = remember(vm, snapshot.revision) { Animatable(if (transition != null) 0f else 1f) }
    val settleProgress = remember(vm, snapshot.revision) { Animatable(0f) }
    // Runs concurrently with the result-sheet delay below: swap slide, then
    // fall/settle, ending at ~440 ms — just inside the 450 ms result delay.
    LaunchedEffect(snapshot.revision) {
        transition ?: return@LaunchedEffect
        swapProgress.animateTo(1f, tween(SWAP_SLIDE_MS, easing = LinearOutSlowInEasing))
        settleProgress.snapTo(0f)
        settleStartedRevision = snapshot.revision
        settleProgress.animateTo(1f, tween(SETTLE_FALL_MS, easing = FastOutSlowInEasing))
        finishedRevision = snapshot.revision
    }

    fun attemptSwap(a: Int, b: Int) {
        val code = minOf(a, b) * 64 + maxOf(a, b)
        if (code in legal) vm.play(code)
    }

    fun onCellTap(cell: Int) {
        if (over || boardAnimating) return
        val first = selected
        when {
            first == null -> selected = cell

            first == cell -> selected = null

            cellsAdjacent(first, cell) -> {
                attemptSwap(first, cell)
                // A legal swap clears the selection via the revision effect
                // above; an illegal one reselects the tapped gem instead.
                val code = minOf(first, cell) * 64 + maxOf(first, cell)
                selected = if (code in legal) null else cell
            }

            else -> selected = cell
        }
    }

    fun onCellSwipe(cell: Int, direction: Int) {
        if (over || boardAnimating) return
        val targetCell = neighborOf(cell, direction) ?: return
        attemptSwap(cell, targetCell)
        selected = null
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

    val scoreHeader: @Composable (Modifier) -> Unit = { m ->
        ScoreHeader(
            score = score,
            target = target,
            movesLeft = movesLeft,
            modifier = m,
        )
    }
    val boardView: @Composable (Modifier) -> Unit = { m ->
        GemBoard(
            gems = displayedGems,
            selected = selected,
            swappedCells = swappedCells,
            clearedCells = clearedCells,
            enabled = !over && !boardAnimating,
            phase = transitionPhase,
            swapDeltas = if (transitionPhase == BoardTransitionPhase.Swap) transition?.swapDeltas.orEmpty() else emptyMap(),
            fallOffsetsRows =
                if (transitionPhase == BoardTransitionPhase.Settle) transition?.fallOffsetsRows.orEmpty()
                else emptyMap(),
            swapProgress = swapProgress,
            settleProgress = settleProgress,
            onTap = ::onCellTap,
            onSwipe = ::onCellSwipe,
            modifier = m,
        )
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val controls: @Composable () -> Unit = {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        ) {
            ActionDock(
                canUndo = snapshot.canUndo,
                canRestart = snapshot.moveCount > 0u,
                onUndo = vm::undo,
                onRestart = vm::restart,
                onNewSetup = onNewSetup,
            )
        }
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(
            Modifier
                .fillMaxSize()
                .focusRequester(focus)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (event.isCtrlPressed && event.key == Key.Z) {
                        vm.undo()
                        true
                    } else {
                        false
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
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(
                                WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                            ),
                        ),
                ) {
                    val availableWidth = maxWidth
                    val availableHeight = maxHeight
                    val landscape = availableWidth > availableHeight * 1.1f
                    if (landscape && !wide600) {
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
                            horizontalArrangement =
                            Arrangement.spacedBy(Tokens.Space.xl, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val boardSize =
                                minOf(availableHeight - Tokens.Space.m * 2, availableWidth * 0.55f, ContentMaxWidth)
                            boardView(Modifier.size(boardSize))
                            Column(
                                Modifier.widthIn(max = 420.dp).weight(1f, fill = false).fillMaxHeight(),
                                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                scoreHeader(Modifier.fillMaxWidth())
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
                            controls()
                            Spacer(Modifier.height(Tokens.Space.l))
                        }
                    }
                }
            }
        }
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            status = snapshot.outcome.match3Status(),
            line =
            resultLine
                ?: SharedResultLine.Record(R.string.result_score_target_moves_left, score, target, movesLeft),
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

/** Score, target and moves left as three equal chips. */
@Composable
private fun ScoreHeader(score: Int, target: Int, movesLeft: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        ScoreChip(label = stringResource(R.string.common_score_label), value = score, modifier = Modifier.weight(1f))
        ScoreChip(label = stringResource(R.string.match3swap_target_label), value = target, modifier = Modifier.weight(1f))
        ScoreChip(
            label = stringResource(R.string.match3swap_moves_left_label),
            value = movesLeft,
            danger = movesLeft in 1..5,
            // Live only in the danger zone: announcing every decrement on
            // top of the Score announcement talks over itself; in the last
            // five moves each count is worth hearing.
            live = movesLeft in 1..5,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ScoreChip(label: String, value: Int, danger: Boolean = false, live: Boolean = true, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = if (live) modifier.semantics { liveRegion = LiveRegionMode.Polite } else modifier,
        shape = MaterialTheme.shapes.large,
        color = scheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            Text(
                "$value",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = if (danger) scheme.error else scheme.onSurface,
            )
        }
    }
}

/**
 * The 8×8 board: coloured gem tiles on the shared board surface.
 *
 * [gems] is the board to draw (the previous board during the swap slide, the
 * final board otherwise). Pitch is measured here, inside [GameBoardSurface]'s
 * `Tokens.Space.s` padding: cell = (inner size − 7 × gap) / 8 per axis and
 * pitch = cell + gap ([Tokens.Space.xs] gaps), converted to px for the cells'
 * `graphicsLayer` translations. Moving cells (and their whole row, so a token
 * crossing into the row below is not covered by it) are raised with `zIndex`.
 * Visual offsets only — hit areas stay the grid cells (and are disabled while
 * [phase] is not [BoardTransitionPhase.Static]).
 */
@Composable
private fun GemBoard(
    gems: List<Int>,
    selected: Int?,
    swappedCells: Set<Int>,
    clearedCells: Set<Int>,
    enabled: Boolean,
    phase: BoardTransitionPhase,
    swapDeltas: Map<Int, Pair<Int, Int>>,
    fallOffsetsRows: Map<Int, Int>,
    swapProgress: Animatable<Float, AnimationVector1D>,
    settleProgress: Animatable<Float, AnimationVector1D>,
    onTap: (Int) -> Unit,
    onSwipe: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    GameBoardSurface(modifier) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val gap = Tokens.Space.xs
            val gapPx = with(density) { gap.toPx() }
            val pitchXPx = ((constraints.maxWidth.toFloat() - (BOARD - 1) * gapPx) / BOARD).coerceAtLeast(0f) + gapPx
            val pitchYPx = ((constraints.maxHeight.toFloat() - (BOARD - 1) * gapPx) / BOARD).coerceAtLeast(0f) + gapPx
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                repeat(BOARD) { row ->
                    val rowMoving =
                        (0 until BOARD).any { col ->
                            val cell = row * BOARD + col
                            cell in swapDeltas || cell in fallOffsetsRows ||
                                (phase == BoardTransitionPhase.Settle && cell in swappedCells)
                        }
                    Row(
                        Modifier.weight(1f).zIndex(if (rowMoving) 1f else 0f),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        repeat(BOARD) { col ->
                            val cell = row * BOARD + col
                            val gem = gems.getOrElse(cell) { 0 }
                            val swapDelta = swapDeltas[cell]
                            val fallRows = fallOffsetsRows[cell] ?: 0
                            // A cell is covered by the slide if it travels in
                            // this phase (swap pair, or a falling/refilling
                            // token; the swapped cells stay covered through
                            // settle so the arrived token does not pop-shrink).
                            val coveredBySlide =
                                swapDelta != null || fallRows != 0 ||
                                    (phase == BoardTransitionPhase.Settle && cell in swappedCells)
                            GemCell(
                                gem = gem,
                                cell = cell,
                                row = row + 1,
                                col = col + 1,
                                selected = selected == cell,
                                swapped = cell in swappedCells,
                                cleared = phase != BoardTransitionPhase.Swap && cell in clearedCells,
                                enabled = enabled,
                                slideXPx = (swapDelta?.first ?: 0) * pitchXPx,
                                slideYPx = (swapDelta?.second ?: 0) * pitchYPx,
                                fallYPx = fallRows * pitchYPx,
                                moving = coveredBySlide,
                                suppressPop = coveredBySlide,
                                swapProgress = swapProgress,
                                settleProgress = settleProgress,
                                onTap = onTap,
                                onSwipe = onSwipe,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * One gem: colour + shape by type (shape keeps gems distinguishable without
 * relying on colour alone), pops in when its type changes, and keeps the
 * last move's swap/clear diffs visible until the next move.
 *
 * During a board transition the token is also translated via `graphicsLayer`:
 * [slideXPx]/[slideYPx] is its full swap travel in px, scaled by
 * [swapProgress] (0→1 across the slide), and [fallYPx] is its settle start
 * offset in px, scaled by (1 − [settleProgress]). Both blocks are read in the
 * draw phase, so animating them does not recompose the board. [moving] raises
 * the token above its neighbours; [suppressPop] (captured when [gem] changes)
 * keeps a slide-covered token from also pop-shrinking, while type changes not
 * covered by a slide keep the pop.
 */
@Composable
private fun GemCell(
    gem: Int,
    cell: Int,
    row: Int,
    col: Int,
    selected: Boolean,
    swapped: Boolean,
    cleared: Boolean,
    enabled: Boolean,
    slideXPx: Float = 0f,
    slideYPx: Float = 0f,
    fallYPx: Float = 0f,
    moving: Boolean = false,
    suppressPop: Boolean = false,
    swapProgress: Animatable<Float, AnimationVector1D>,
    settleProgress: Animatable<Float, AnimationVector1D>,
    onTap: (Int) -> Unit,
    onSwipe: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val pop = remember { Animatable(1f) }
    // Keyed on gem only: suppressPop is read as captured when the type change
    // launches this effect (the settle switch), so it neither re-triggers a
    // pop when coverage lifts at settle end nor misses the covered case.
    LaunchedEffect(gem) {
        if (!reduceMotion && !suppressPop) {
            pop.snapTo(0.7f)
            pop.animateTo(1f, tween(Tokens.Motion.quickMs))
        } else {
            pop.snapTo(1f)
        }
    }
    val background = GemColors.getOrElse(gem) { scheme.surfaceContainerHighest }
    val name = GemNameRes.getOrNull(gem)?.let { stringResource(it) } ?: stringResource(R.string.match3swap_gem_fallback)
    val description = stringResource(R.string.match3swap_gem_description, name, row, col) +
        (if (selected) stringResource(R.string.common_selected_suffix) else "")
    // pointerInput(cell, enabled) does not restart when a new snapshot
    // arrives, so the swipe callback is read through updated state —
    // otherwise swaps validate against the legal-move set captured when
    // this cell's detector started (stale after the first cascade).
    val currentOnSwipe by rememberUpdatedState(onSwipe)
    val swipe =
        Modifier.pointerInput(cell, enabled) {
            if (!enabled) return@pointerInput
            val thresholdPx = SwipeThreshold.toPx()
            var total = Offset.Zero
            detectDragGestures(
                onDragStart = { total = Offset.Zero },
                onDrag = { change, dragAmount ->
                    total += dragAmount
                    change.consume()
                },
                onDragEnd = {
                    directionForDrag(total, thresholdPx)?.let { currentOnSwipe(cell, it) }
                    total = Offset.Zero
                },
            )
        }
    Box(
        modifier
            .zIndex(if (moving) 1f else 0f)
            .graphicsLayer {
                scaleX = pop.value
                scaleY = pop.value
                translationX = slideXPx * swapProgress.value
                translationY = slideYPx * swapProgress.value + fallYPx * (1f - settleProgress.value)
            }
            .clip(RoundedCornerShape(Tokens.Radius.s))
            .background(background)
            .then(if (selected || swapped) Modifier.border(3.dp, scheme.primary, RoundedCornerShape(Tokens.Radius.s)) else Modifier)
            .then(swipe)
            .clickable(enabled = enabled) { onTap(cell) }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        // Cells cleared by the last cascade (now showing their refill) keep
        // a brief bright overlay until the next move.
        if (cleared) {
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.28f)))
        }
        GemGlyph(gem = gem, modifier = Modifier.fillMaxSize().padding(Tokens.Space.s))
    }
}

/** Shape glyph per gem type: circle, rounded square, diamond, triangle, hexagon. */
@Composable
private fun GemGlyph(gem: Int, modifier: Modifier = Modifier) {
    val background = GemColors.getOrElse(gem) { Color.Transparent }
    val ink = if (background.luminance() > 0.45f) Color(0xFF1C1A16) else Color.White
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) / 2f
        when (gem) {
            0 -> drawCircle(color = ink, radius = r * 0.82f, center = center)

            1 -> {
                val inset = r * 0.22f
                drawRoundRect(
                    color = ink,
                    topLeft = Offset(inset, inset),
                    size = androidx.compose.ui.geometry.Size(w - inset * 2, h - inset * 2),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(r * 0.38f, r * 0.38f),
                )
            }

            2 -> {
                val path =
                    Path().apply {
                        moveTo(cx, 0f)
                        lineTo(w, cy)
                        lineTo(cx, h)
                        lineTo(0f, cy)
                        close()
                    }
                drawPath(path, ink)
            }

            3 -> {
                val path =
                    Path().apply {
                        moveTo(cx, 0f)
                        lineTo(w, h)
                        lineTo(0f, h)
                        close()
                    }
                drawPath(path, ink)
            }

            else -> {
                // Hexagon (and the fallback for any out-of-range type).
                val path = Path()
                for (i in 0 until 6) {
                    val angle = Math.PI / 3.0 * i - Math.PI / 2.0
                    val x = cx + (r * 0.9f * kotlin.math.cos(angle)).toFloat()
                    val y = cy + (r * 0.9f * kotlin.math.sin(angle)).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                drawPath(path, ink)
            }
        }
    }
}
