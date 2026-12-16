package app.gamevault.ui.tile2048

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.feedback.Feedback
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.ResultLine
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Move codes, mirroring the core: 0 = Up, 1 = Right, 2 = Down, 3 = Left. */
private const val DIR_UP = 0
private const val DIR_RIGHT = 1
private const val DIR_DOWN = 2
private const val DIR_LEFT = 3

private val ContentMaxWidth = 800.dp
private val SwipeThreshold = 40.dp

/**
 * Direction for a swipe once finger travel reaches [thresholdPx]: the
 * dominant axis decides, or null for a tap/short drag. (Screen y grows
 * downward, so a positive dy is Down.)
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

@Composable
fun Tile2048Screen(
    vm: Tile2048ViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val bestScore by vm.bestScore.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current

    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }

    val board = snapshot.board as? BoardView.Tiles2048
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val cells = board.cells
    val score = board.score.toInt()
    val over = snapshot.result != null
    val playDirection: (Int) -> Unit = { dir -> if (!over) vm.play(dir) }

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
        ScoreHeader(score = score, best = bestScore, modifier = m)
    }
    val boardView: @Composable (Modifier) -> Unit = { m ->
        TileBoard(
            cells = cells,
            enabled = !over,
            onDirection = playDirection,
            modifier = m,
        )
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val dockOnly: @Composable () -> Unit = {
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

                        event.key == Key.DirectionUp -> {
                            playDirection(DIR_UP)
                            true
                        }

                        event.key == Key.DirectionRight -> {
                            playDirection(DIR_RIGHT)
                            true
                        }

                        event.key == Key.DirectionDown -> {
                            playDirection(DIR_DOWN)
                            true
                        }

                        event.key == Key.DirectionLeft -> {
                            playDirection(DIR_LEFT)
                            true
                        }

                        !event.isCtrlPressed && event.key == Key.W -> {
                            playDirection(DIR_UP)
                            true
                        }

                        !event.isCtrlPressed && event.key == Key.D -> {
                            playDirection(DIR_RIGHT)
                            true
                        }

                        !event.isCtrlPressed && event.key == Key.S -> {
                            playDirection(DIR_DOWN)
                            true
                        }

                        !event.isCtrlPressed && event.key == Key.A -> {
                            playDirection(DIR_LEFT)
                            true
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
                    actions = { dockOnly() },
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
                            }
                        }
                    } else if (wide600) {
                        // Wide windows (>=600dp): board fills the whole slot
                        // (rectangular board-fill, like portrait below), so its
                        // width is the full content width instead of being
                        // capped by the slot height / ContentMaxWidth square.
                        // Scores on top, dock in the top-bar pill (actions above).
                        // No bottom controls: swipe (and TalkBack actions on
                        // the board) move the tiles.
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
                            BoxWithConstraints(
                                Modifier.weight(1f).fillMaxWidth().padding(bottom = 24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                val boardSize = minOf(maxWidth, maxHeight, ContentMaxWidth)
                                boardView(Modifier.size(boardSize))
                            }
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
                            BoxWithConstraints(
                                Modifier.weight(1f).fillMaxWidth().padding(bottom = 24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                val boardSize = minOf(maxWidth, maxHeight, ContentMaxWidth)
                                boardView(Modifier.size(boardSize))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showResult) {
        // Score-only result: 2048 has no win to celebrate, so the title is
        // always the score, never the sheet's default win title. New-best
        // detection mirrors the VM's result line ("New best score · N"
        // only when this game beat the recorded best); bestScore itself
        // is raised live by the current score, so it cannot distinguish
        // a tie from a new best.
        ResultSheet(
            gameId = setup.gameId,
            status = snapshot.outcome.resultStatus(),
            titleOverride = if ((resultLine as? ResultLine.Record)?.resId == R.string.result_new_best_score) {
                stringResource(R.string.common_new_best_score)
            } else {
                stringResource(R.string.common_score_value, score)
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

/** Current score (from the board) and best score, as two equal chips. */
@Composable
private fun ScoreHeader(score: Int, best: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        ScoreChip(label = stringResource(R.string.common_score_label), value = score, modifier = Modifier.weight(1f))
        ScoreChip(label = stringResource(R.string.tile2048_best_label), value = best, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ScoreChip(label: String, value: Int, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large,
        color = scheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            Text(value.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * The 4×4 board: rounded tiles on the shared board surface, swipeable.
 *
 * One board-level [detectDragGestures] detector covers the whole surface.
 * The tiles are display-only — [TileCell] has no clickable or pointerInput
 * of its own — so a drag starting on any tile (or empty cell) reaches this
 * detector instead of being consumed by a child. The move fires as soon as
 * the finger has travelled [SwipeThreshold] along the dominant axis, once
 * per gesture, rather than waiting for the finger to lift.
 */
@Composable
private fun TileBoard(
    cells: List<UShort>,
    enabled: Boolean,
    onDirection: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val swipe = Modifier.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        val thresholdPx = SwipeThreshold.toPx()
        var start = Offset.Zero
        var current = Offset.Zero
        var fired = false
        detectDragGestures(
            onDragStart = { offset ->
                start = offset
                current = offset
                fired = false
            },
            onDrag = { change, _ ->
                // Position vs. drag start: true finger travel, including the
                // touch-slop distance detectDragGestures absorbed before
                // reporting the drag (dragAmount sums start after slop).
                current = change.position
                change.consume()
                if (!fired) {
                    directionForDrag(current - start, thresholdPx)?.let { dir ->
                        fired = true
                        onDirection(dir)
                    }
                }
            },
            onDragEnd = {
                if (!fired) {
                    directionForDrag(current - start, thresholdPx)?.let(onDirection)
                }
                fired = false
                start = Offset.Zero
                current = Offset.Zero
            },
            onDragCancel = {
                fired = false
                start = Offset.Zero
                current = Offset.Zero
            },
        )
    }
    val boardDescription = stringResource(R.string.tile2048_a11y_board)
    // TalkBack replacement for the removed on-screen arrow keys: custom
    // actions on the board node, keyed on enabled so they are rebuilt (and
    // dropped) when the game ends, each reusing the same onDirection entry
    // point the swipe detector and hardware arrows/WASD use. No visible UI.
    val moveUpLabel = stringResource(R.string.tile2048_move_up)
    val moveDownLabel = stringResource(R.string.tile2048_move_down)
    val moveLeftLabel = stringResource(R.string.tile2048_move_left)
    val moveRightLabel = stringResource(R.string.tile2048_move_right)
    val moveActions = remember(enabled, onDirection, moveUpLabel, moveDownLabel, moveLeftLabel, moveRightLabel) {
        if (!enabled) {
            emptyList()
        } else {
            listOf(
                CustomAccessibilityAction(moveUpLabel) {
                    onDirection(DIR_UP)
                    true
                },
                CustomAccessibilityAction(moveDownLabel) {
                    onDirection(DIR_DOWN)
                    true
                },
                CustomAccessibilityAction(moveLeftLabel) {
                    onDirection(DIR_LEFT)
                    true
                },
                CustomAccessibilityAction(moveRightLabel) {
                    onDirection(DIR_RIGHT)
                    true
                },
            )
        }
    }
    GameBoardSurface(
        modifier
            .then(swipe)
            .semantics {
                contentDescription = boardDescription
                if (enabled) {
                    customActions = moveActions
                }
            },
    ) {
        val gap = Tokens.Space.s
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val cellWidth = (maxWidth - gap * 3) / 4
            val cellHeight = (maxHeight - gap * 3) / 4
            val cellMin = minOf(cellWidth, cellHeight)
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                repeat(4) { row ->
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        repeat(4) { col ->
                            val value = cells.getOrElse(row * 4 + col) { 0u }.toInt()
                            TileCell(
                                value = value,
                                row = row + 1,
                                col = col + 1,
                                cellMin = cellMin,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One tile: colour ramp by value, pops in when its value changes. */
@Composable
private fun TileCell(value: Int, row: Int, col: Int, modifier: Modifier = Modifier, cellMin: Dp? = null) {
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
    val background = if (value == 0) scheme.surfaceContainerHighest else tileColor(value)
    val description = if (value == 0) {
        stringResource(R.string.tile2048_a11y_cell_empty, row, col)
    } else {
        stringResource(R.string.tile2048_a11y_cell_tile, value, row, col)
    }
    Box(
        modifier
            .graphicsLayer {
                scaleX = pop.value
                scaleY = pop.value
            }
            .clip(RoundedCornerShape(Tokens.Radius.s))
            .background(background)
            // Merge the value Text into the cell description so a tile is
            // one TalkBack stop ("Tile 2 at row 1, column 1"), not two.
            .semantics(mergeDescendants = true) { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (value != 0) {
            // Value tiers preserved; font size scales to the smaller cell
            // dimension (≈0.32×cellMin mid-tier) so tall portrait tiles
            // don't clip wide numbers and short tiles don't overflow.
            val baseStyle = when {
                value < 100 -> MaterialTheme.typography.headlineMedium
                value < 1000 -> MaterialTheme.typography.titleLarge
                else -> MaterialTheme.typography.titleMedium
            }
            val style = if (cellMin != null) {
                val factor = when {
                    value < 100 -> 0.38f
                    value < 1000 -> 0.32f
                    else -> 0.25f
                }
                val fontSize = with(LocalDensity.current) { (cellMin * factor).toSp() }
                baseStyle.copy(fontSize = fontSize, lineHeight = fontSize * 1.15f)
            } else {
                baseStyle
            }
            Text(
                "$value",
                color = onTileColor(background),
                style = style,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

/** Warm ramp: pale creams → orange → red → gold (star gold at 2048). */
private fun tileColor(value: Int): Color = when (value) {
    2 -> Color(0xFFEDE0C8)
    4 -> Color(0xFFE8CFA3)
    8 -> Color(0xFFF2A65A)
    16 -> Color(0xFFF08A3C)
    32 -> Color(0xFFEE6C4D)
    64 -> Color(0xFFE85447)
    128 -> Color(0xFFEDD27A)
    256 -> Color(0xFFEBC84F)
    512 -> Color(0xFFE8B93B)
    1024 -> Color(0xFFE8A91C)
    2048 -> Color(0xFFF2B418)
    else -> Color(0xFF8A5A00)
}

/** Dark text on pale tiles, white on saturated ones (same rule as seat tokens). */
private fun onTileColor(background: Color): Color = if (background.luminance() > 0.45f) Color(0xFF1C1A16) else Color.White
