package app.gamevault.ui.fifteenpuzzle

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** Swipe/arrow directions (Tile2048 codes); these are gestures, not moves. */
private const val DIR_UP = 0
private const val DIR_RIGHT = 1
private const val DIR_DOWN = 2
private const val DIR_LEFT = 3

private val SwipeThreshold = 40.dp

/**
 * Direction for a completed swipe: the dominant axis past [thresholdPx]
 * decides, or null for a tap/short drag. (Screen y grows downward, so a
 * positive dy is Down.) Mirrors Tile2048's `directionForDrag`.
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

/**
 * Translates a swipe/arrow direction into the core move (the tapped tile
 * position): a swipe in direction D slides the tile adjacent to the blank
 * on the side opposite D into the blank — swipe Left moves the tile right
 * of the blank leftwards, swipe Up moves the tile below the blank upwards,
 * and so on. Null when no tile sits on that side of the blank.
 */
internal fun swipeTilePosition(direction: Int, blankPos: Int): Int? {
    if (blankPos !in 0..15) return null
    return when (direction) {
        DIR_UP -> (blankPos + 4).takeIf { it < 16 }
        DIR_DOWN -> (blankPos - 4).takeIf { it >= 0 }
        DIR_LEFT -> (blankPos + 1).takeIf { blankPos % 4 != 3 }
        DIR_RIGHT -> (blankPos - 1).takeIf { blankPos % 4 != 0 }
        else -> null
    }
}

/**
 * The single tile that slid between two position maps (value → cell index),
 * as tile value to cell delta (`previous − current`, in cells): non-null only
 * when exactly one numbered tile and the blank swapped adjacent cells — a
 * normal slide (or its undo). Restarts/shuffles move many tiles and return
 * null, so the board snaps instead of sending tiles flying across it.
 */
internal fun slideDeltaForMove(
    prevPositions: Map<Int, Int>,
    currPositions: Map<Int, Int>,
): Pair<Int, Offset>? {
    if (prevPositions.size != 16 || currPositions.size != 16) return null
    val changed = currPositions.keys.filter { prevPositions[it] != currPositions[it] }
    if (changed.size != 2) return null
    val tileValue = changed.singleOrNull { it != 0 } ?: return null
    val fromPos = prevPositions[tileValue] ?: return null
    val toPos = currPositions[tileValue] ?: return null
    // The blank must have taken the tile's old cell, and vice versa.
    if (currPositions[0] != fromPos || prevPositions[0] != toPos) return null
    val fromRow = fromPos / 4
    val fromCol = fromPos % 4
    val toRow = toPos / 4
    val toCol = toPos % 4
    if (abs(fromRow - toRow) + abs(fromCol - toCol) != 1) return null
    return tileValue to Offset((fromCol - toCol).toFloat(), (fromRow - toRow).toFloat())
}

/**
 * 15 Puzzle (solo): the 4×4 numbered tiles slide into the blank. Input is a
 * tap on a tile next to the blank, a swipe on the board, or an arrow key —
 * all translated to the core's tapped-position move code (0–15).
 */
@Composable
fun FifteenPuzzleScreen(
    vm: FifteenPuzzleViewModel,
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

    val board = snapshot.board as? BoardView.FifteenPuzzle
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val tiles = board.tiles
    val moves = board.moves.toInt()
    val over = snapshot.result != null
    val blankPos = tiles.indexOfFirst { it.toInt() == 0 }.takeIf { it >= 0 } ?: 15
    val legal = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() }

    // True for the ~160 ms a tile is sliding into the blank: every play path
    // (tile tap, board swipe, arrow keys — all funneled through tapTile) is
    // ignored until the board reports the slide finished.
    var slideAnimating by remember { mutableStateOf(false) }
    val tactile = LocalTactileFeedback.current
    val tapTile: (Int) -> Unit = { pos ->
        if (!over && !slideAnimating) {
            // Legal slides are cued by the VM Move; a tap on a tile that
            // cannot slide is the rejected-move buzz. Taps landing during
            // a slide stay silent (ignored by design, ~160 ms window).
            if (pos in legal) vm.play(pos) else tactile.reject()
        }
    }
    val swipeDirection: (Int) -> Unit = { dir ->
        if (!over) swipeTilePosition(dir, blankPos)?.let(tapTile)
    }

    // The result sheet rises a moment after the last slide lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val movesPill: @Composable (Modifier) -> Unit = { m ->
        MovesPill(moves = moves, modifier = m)
    }
    val boardView: @Composable (Modifier, Boolean) -> Unit = { m, fillPortraitAxes ->
        // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            PuzzleBoard(
                tiles = tiles.map { it.toUByte() },
                blankPos = blankPos,
                legal = legal,
                enabled = !over,
                animating = slideAnimating,
                revision = snapshot.revision,
                onTileTap = tapTile,
                onSlideStarted = { slideAnimating = true },
                onSlideFinished = { slideAnimating = false },
                fillPortraitAxes = fillPortraitAxes,
                modifier = m,
            )
        }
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
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        event.isCtrlPressed && event.key == Key.Z -> {
                            vm.undo()
                            true
                        }

                        // Arrow keys map the same way as swipes.
                        event.key == Key.DirectionUp -> {
                            swipeDirection(DIR_UP)
                            true
                        }

                        event.key == Key.DirectionRight -> {
                            swipeDirection(DIR_RIGHT)
                            true
                        }

                        event.key == Key.DirectionDown -> {
                            swipeDirection(DIR_DOWN)
                            true
                        }

                        event.key == Key.DirectionLeft -> {
                            swipeDirection(DIR_LEFT)
                            true
                        }

                        else -> false
                    }
                },
        ) {
            Column(Modifier.fillMaxSize()) {
                GameTopBar(
                    title = localizedGameName(setup.gameId, setup.gameName),
                    caption = stringResource(R.string.chip_solo),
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
                            val boardSize = minOf(availableHeight - Tokens.Space.m * 2, availableWidth * 0.55f)
                            boardView(Modifier.size(boardSize), false)
                            Column(
                                Modifier.widthIn(max = 420.dp).weight(1f, fill = false).fillMaxHeight(),
                                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                movesPill(Modifier)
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
                            movesPill(
                                Modifier.padding(top = Tokens.Space.s, bottom = Tokens.Space.s),
                            )
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                BoxWithConstraints(contentAlignment = Alignment.Center) {
                                    val boardSize = minOf(maxWidth, maxHeight, 800.dp)
                                    boardView(Modifier.size(boardSize), false)
                                }
                            }
                            Spacer(Modifier.height(Tokens.Space.l))
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.m),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            movesPill(
                                Modifier.padding(top = Tokens.Space.s, bottom = Tokens.Space.s),
                            )
                            // Portrait: fill the weighted stage on both axes
                            // (PuzzleBoard splits cell/pitch per axis);
                            // landscape above keeps its square board.
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                boardView(Modifier.fillMaxSize(), true)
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
            status = fifteenResultStatus(snapshot.outcome),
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

/** Solo outcome → the shared result sheet's status. */
private fun fifteenResultStatus(outcome: GameOutcome): ResultStatus = when (outcome) {
    is GameOutcome.Won -> ResultStatus.WON
    is GameOutcome.Lost -> ResultStatus.LOST
    GameOutcome.Draw -> ResultStatus.DRAW
    GameOutcome.Ongoing -> ResultStatus.GAME_OVER
}

/**
 * Live move count as one centered pill — "Moves" beside the bold number,
 * announced politely on change. Wraps its content; the parent columns
 * center it horizontally over the board (portrait) / beside it (landscape).
 */
@Composable
private fun MovesPill(moves: Int, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        shape = CircleShape,
        color = scheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.padding(horizontal = Tokens.Space.l, vertical = Tokens.Space.s),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.fifteenpuzzle_moves_label), style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant)
            Text("$moves", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * The 4×4 board: numbered tiles on the shared board surface, tappable
 * where they can slide and swipeable as a whole. A swipe is translated to
 * the tile on the opposite side of the blank (see [swipeTilePosition]).
 *
 * Tiles are laid out in one flat box (same cell bounds, row-major order and
 * tap targets as a weighted grid) so a sliding tile can be lifted above the
 * blank well it passes over, whichever direction it travels. When a single
 * tile slides into the blank, [PuzzleTile] animates its offset from the old
 * cell to the new one; board input stays disabled (see [animating]) until
 * that finishes. [onSlideStarted]/[onSlideFinished] report the slide to the
 * screen, which also gates taps/swipes/arrow keys through `tapTile`.
 */
@Composable
private fun PuzzleBoard(
    tiles: List<UByte>,
    blankPos: Int,
    legal: Set<Int>,
    enabled: Boolean,
    animating: Boolean,
    revision: ULong,
    onTileTap: (Int) -> Unit,
    onSlideStarted: () -> Unit,
    onSlideFinished: () -> Unit,
    fillPortraitAxes: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val inputEnabled = enabled && !animating

    // Previous cell of every tile value (0 = blank), for slide detection.
    // Updated in SideEffect — after this composition has read it — so the
    // delta below describes the move that produced the current tiles.
    var prevPositions by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    val currPositions = remember(tiles) {
        tiles.withIndex().associate { it.value.toInt() to it.index }
    }
    val slide = if (reduceMotion) null else slideDeltaForMove(prevPositions, currPositions)
    SideEffect {
        if (slide != null) onSlideStarted()
        prevPositions = currPositions
    }
    // A revision with no slide (restart, first frame, Reduce Motion) must
    // still clear a flag left set by a slide it interrupted.
    LaunchedEffect(revision) {
        if (slide == null) onSlideFinished()
    }

    val swipe = Modifier.pointerInput(inputEnabled, blankPos, legal) {
        if (!inputEnabled) return@pointerInput
        val thresholdPx = SwipeThreshold.toPx()
        var total = Offset.Zero
        detectDragGestures(
            onDragStart = { total = Offset.Zero },
            onDrag = { change, dragAmount ->
                total += dragAmount
                change.consume()
            },
            onDragEnd = {
                directionForDrag(total, thresholdPx)?.let { dir ->
                    swipeTilePosition(dir, blankPos)?.let { pos ->
                        if (pos in legal) onTileTap(pos)
                    }
                }
                total = Offset.Zero
            },
        )
    }
    GameBoardSurface(modifier.then(swipe)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val gapPx = with(density) { Tokens.Space.s.toPx() }
            // Independent axes: in a square (landscape) board cellWPx ==
            // cellHPx and pitchXPx == pitchYPx, exactly as before; in
            // portrait the board fills the stage so cells are taller
            // than wide and each axis pitches by its own cell size.
            val cellWPx = ((constraints.maxWidth.toFloat() - 3 * gapPx) / 4f).coerceAtLeast(0f)
            val cellHPx = ((constraints.maxHeight.toFloat() - 3 * gapPx) / 4f).coerceAtLeast(0f)
            val pitchXPx = cellWPx + gapPx
            val pitchYPx = cellHPx + gapPx
            val gridWPx = cellWPx * 4 + gapPx * 3
            val gridHPx = cellHPx * 4 + gapPx * 3
            val originXPx = ((constraints.maxWidth - gridWPx) / 2f).coerceAtLeast(0f)
            val originYPx = ((constraints.maxHeight - gridHPx) / 2f).coerceAtLeast(0f)
            val cellW = with(density) { cellWPx.toDp() }
            val cellH = with(density) { cellHPx.toDp() }
            // Portrait only: scale the number with the (taller) cell
            // height — ≈0.3×cellH, capped at 40.dp and by width so
            // two-digit tiles always fit — converted through density
            // so the physical size tracks the cell at any font scale.
            // Landscape keeps the fixed headlineMedium style.
            val numberStyle: TextStyle = if (fillPortraitAxes) {
                val scaled = with(density) { minOf(cellH * 0.30f, cellW * 0.45f, 40.dp).toSp() }
                MaterialTheme.typography.headlineMedium.copy(
                    fontSize = scaled,
                    lineHeight = (scaled.value * 1.286f).sp,
                )
            } else {
                MaterialTheme.typography.headlineMedium
            }
            repeat(16) { pos ->
                val row = pos / 4
                val col = pos % 4
                val value = tiles.getOrElse(pos) { 0.toUByte() }.toInt()
                val deltaCells = if (slide != null && slide.first == value) {
                    slide.second
                } else {
                    Offset.Zero
                }
                PuzzleTile(
                    value = value,
                    row = row + 1,
                    col = col + 1,
                    canSlide = enabled && pos in legal,
                    inputEnabled = inputEnabled,
                    slideDeltaCells = deltaCells,
                    cellPitchXPx = pitchXPx,
                    cellPitchYPx = pitchYPx,
                    numberStyle = numberStyle,
                    slideRevision = revision,
                    onSlideFinished = onSlideFinished,
                    onClick = { onTileTap(pos) },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset {
                            IntOffset(
                                (originXPx + col * pitchXPx).roundToInt(),
                                (originYPx + row * pitchYPx).roundToInt(),
                            )
                        }
                        .size(cellW, cellH),
                )
            }
        }
    }
}

/**
 * One numbered tile (or the blank well); movable tiles ring and respond to taps.
 *
 * When this tile just slid into the blank, [slideDeltaCells] is its travel
 * in cells (old cell − new cell) for [slideRevision]; the tile starts drawn
 * that far back and animates the offset to zero. The delta is frozen per
 * revision (the board recomputes it to zero once it records the new cells,
 * mid-animation) and the animatable starts at 1 during composition, so the
 * first frame is already at the old cell — no snap-then-jump. Under Reduce
 * Motion the board passes no delta and the tile snaps.
 */
@Composable
private fun PuzzleTile(
    value: Int,
    row: Int,
    col: Int,
    canSlide: Boolean,
    inputEnabled: Boolean,
    slideDeltaCells: Offset,
    cellPitchXPx: Float,
    cellPitchYPx: Float,
    numberStyle: TextStyle,
    slideRevision: ULong,
    onSlideFinished: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val frozenDelta = remember(slideRevision) { slideDeltaCells }
    val slides = frozenDelta != Offset.Zero && cellPitchXPx > 0f && cellPitchYPx > 0f && !reduceMotion
    val slideAnim = remember(slideRevision) { Animatable(if (slides) 1f else 0f) }
    LaunchedEffect(slideRevision) {
        if (!slides) {
            slideAnim.snapTo(0f)
        } else {
            slideAnim.animateTo(0f, tween(Tokens.Motion.quickMs))
            onSlideFinished()
        }
    }
    val shape = RoundedCornerShape(Tokens.Radius.s)
    val baseDescription = if (value == 0) {
        stringResource(R.string.fifteenpuzzle_a11y_blank, row, col)
    } else {
        stringResource(R.string.fifteenpuzzle_a11y_tile, value, row, col)
    }
    val description = if (canSlide) stringResource(R.string.fifteenpuzzle_a11y_can_slide, baseDescription) else baseDescription
    val background = if (value == 0) scheme.surfaceContainerHighest else tileColor(value)
    var tileModifier = modifier
        .zIndex(if (slides) 1f else 0f)
        .graphicsLayer {
            translationX = frozenDelta.x * cellPitchXPx * slideAnim.value
            translationY = frozenDelta.y * cellPitchYPx * slideAnim.value
        }
        .clip(shape)
        .background(background)
        .semantics { contentDescription = description }
    if (canSlide) {
        tileModifier = tileModifier.border(2.dp, scheme.primary, shape)
        // The ring/description stay while a slide runs; only the tap target
        // is withdrawn (the screen's tapTile gate drops the tap regardless).
        if (inputEnabled) {
            tileModifier = tileModifier.clickable(enabled = true, role = Role.Button, onClick = onClick)
        }
    }
    Box(
        tileModifier,
        contentAlignment = Alignment.Center,
    ) {
        if (value != 0) {
            Text(
                "$value",
                color = onTileColor(background),
                style = numberStyle,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

/** One neutral warm ramp for tile numbers 1–15 (bands of three). */
private fun tileColor(value: Int): Color = when (value) {
    in 1..3 -> Color(0xFFEDE0C8)
    in 4..6 -> Color(0xFFE8CFA3)
    in 7..9 -> Color(0xFFF2A65A)
    in 10..12 -> Color(0xFFF08A3C)
    in 13..15 -> Color(0xFFEE6C4D)
    else -> Color(0xFF8A5A00)
}

/** Dark text on pale tiles, white on saturated ones (Tile2048 rule). */
private fun onTileColor(background: Color): Color = if (background.luminance() > 0.45f) Color(0xFF1C1A16) else Color.White
