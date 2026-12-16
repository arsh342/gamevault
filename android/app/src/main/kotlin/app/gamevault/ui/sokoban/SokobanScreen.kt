package app.gamevault.ui.sokoban

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlin.math.abs
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** Move codes, mirroring the core: 0 = Up, 1 = Right, 2 = Down, 3 = Left. */
private const val DIR_UP = 0
private const val DIR_RIGHT = 1
private const val DIR_DOWN = 2
private const val DIR_LEFT = 3

private val SwipeThreshold = 40.dp

/**
 * Direction for a completed swipe: the dominant axis past [thresholdPx]
 * decides, or null for a tap/short drag. (Screen y grows downward, so a
 * positive dy is Down.) Tile2048 `directionForDrag` pattern.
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
 * Sokoban (one-seat turn game): push every box onto a goal square on an
 * 8-wide warehouse grid. Two input paths reach the same direction
 * codes — swipe on the board, or tap an orthogonally adjacent square
 * (a button with a ", can move" accessibility label); arrow keys/WASD
 * work on the focused board. There is no loss: a box pushed into a
 * corner is escaped with Undo in the dock (stated on screen).
 *
 * No animation is load-bearing: every move renders as a static
 * post-move frame, so Reduce Motion needs no special casing here.
 */
@Composable
fun SokobanScreen(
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

    val board = snapshot.board as? BoardView.Sokoban
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    // BoardView.Sokoban encoding (core §4): walls/goals are row-major
    // Boolean grids of len rows*cols, boxes are the sorted box cells,
    // player is one cell index, moves/pushes are the counters.
    val rows = board.rows.toInt().coerceAtLeast(1)
    val cols = board.cols.toInt().coerceAtLeast(1)
    val boxCells = remember(board.boxes) { board.boxes.map { it.toInt() }.toSet() }
    val player = board.player.toInt()
    val moves = board.moves.toInt()
    val pushes = board.pushes.toInt()
    val over = snapshot.result != null
    val legal = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() }
    // Every steering path (swipe, keys, cell taps) funnels here: legal
    // steps are cued by the VM Move, a wall/box bump buzzes Reject.
    val tactile = LocalTactileFeedback.current
    val playDirection: (Int) -> Unit = { dir ->
        if (!over) {
            if (dir in legal) vm.play(dir) else tactile.reject()
        }
    }
    val aspect = cols.toFloat() / rows

    // The result sheet rises a moment after the last push lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val statusPill: @Composable () -> Unit = {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
            Text(
                pluralStringResource(R.plurals.sokoban_status_pushes_moves, pushes, pushes, moves),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                    .semantics { liveRegion = LiveRegionMode.Polite },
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
    val boardView: @Composable (Modifier) -> Unit = { m ->
        SokobanBoard(
            rows = rows,
            cols = cols,
            walls = board.walls,
            goals = board.goals,
            boxCells = boxCells,
            player = player,
            legal = legal,
            enabled = !over,
            onDirection = playDirection,
            modifier = m,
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

                        event.key == Key.DirectionUp || event.key == Key.W -> {
                            playDirection(DIR_UP)
                            true
                        }

                        event.key == Key.DirectionRight || event.key == Key.D -> {
                            playDirection(DIR_RIGHT)
                            true
                        }

                        event.key == Key.DirectionDown || event.key == Key.S -> {
                            playDirection(DIR_DOWN)
                            true
                        }

                        event.key == Key.DirectionLeft || event.key == Key.A -> {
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
                            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Height-bounded so the (wider than tall) grid
                            // keeps square cells and fits the short side.
                            Box(
                                Modifier.weight(1f).fillMaxHeight(),
                                contentAlignment = Alignment.Center,
                            ) {
                                BoxWithConstraints(contentAlignment = Alignment.Center) {
                                    val boardWidth = minOf(maxWidth, maxHeight * aspect)
                                    boardView(Modifier.width(boardWidth).aspectRatio(aspect))
                                }
                            }
                            Column(
                                Modifier.widthIn(max = 420.dp),
                                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                statusPill()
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
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = Tokens.Space.s),
                                contentAlignment = Alignment.Center,
                            ) {
                                statusPill()
                            }
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                BoxWithConstraints(contentAlignment = Alignment.Center) {
                                    val boardWidth = minOf(maxWidth, maxHeight * aspect)
                                    boardView(Modifier.width(boardWidth).aspectRatio(aspect))
                                }
                            }
                            Spacer(Modifier.height(Tokens.Space.l))
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.m),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = Tokens.Space.s),
                                contentAlignment = Alignment.Center,
                            ) {
                                statusPill()
                            }
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                BoxWithConstraints(contentAlignment = Alignment.Center) {
                                    val boardWidth = minOf(maxWidth, maxHeight * aspect)
                                    boardView(Modifier.width(boardWidth).aspectRatio(aspect))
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
            status = when (snapshot.outcome) {
                is GameOutcome.Won -> ResultStatus.WON
                is GameOutcome.Lost -> ResultStatus.LOST
                GameOutcome.Draw -> ResultStatus.DRAW
                GameOutcome.Ongoing -> ResultStatus.GAME_OVER
            },
            titleOverride = if (snapshot.outcome is GameOutcome.Won) {
                stringResource(R.string.sokoban_result_title_all_boxes_home)
            } else {
                null
            },
            line = resultLine ?: if (snapshot.outcome is GameOutcome.Won) {
                SharedResultLine.Record(R.string.result_all_boxes_home_pushes, pushes)
            } else {
                SharedResultLine.Record(R.string.result_game_complete_pushes, pushes)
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

/** Semantics label for one cell; movable-direction cells append ", can move". */
@Composable
private fun cellDescription(
    isWall: Boolean,
    isGoal: Boolean,
    hasBox: Boolean,
    isPlayer: Boolean,
    canMove: Boolean,
    row: Int,
    col: Int,
): String {
    val base = when {
        isWall -> stringResource(R.string.sokoban_a11y_wall)
        hasBox && isGoal -> stringResource(R.string.sokoban_a11y_box_on_goal, row, col)
        hasBox -> stringResource(R.string.sokoban_a11y_box, row, col)
        isPlayer && isGoal -> stringResource(R.string.sokoban_a11y_you_on_goal, row, col)
        isPlayer -> stringResource(R.string.sokoban_a11y_you, row, col)
        isGoal -> stringResource(R.string.sokoban_a11y_goal, row, col)
        else -> stringResource(R.string.sokoban_a11y_empty, row, col)
    }
    return if (canMove) base + ", " + stringResource(R.string.sokoban_a11y_can_move) else base
}

/**
 * The warehouse grid in [GameBoardSurface], cells square by the caller's
 * aspect-ratio sizing. Swipe anywhere on the board (dominant axis past
 * the threshold steps once); tap an orthogonally adjacent square to
 * step (or push) that way — non-adjacent taps are ignored.
 */
@Composable
private fun SokobanBoard(
    rows: Int,
    cols: Int,
    walls: List<Boolean>,
    goals: List<Boolean>,
    boxCells: Set<Int>,
    player: Int,
    legal: Set<Int>,
    enabled: Boolean,
    onDirection: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val swipe = Modifier.pointerInput(enabled) {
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
                directionForDrag(total, thresholdPx)?.let(onDirection)
                total = Offset.Zero
            },
        )
    }
    val playerRow = player / cols
    val playerCol = player % cols
    GameBoardSurface(modifier.then(swipe)) {
        val gap = 3.dp
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
            repeat(rows) { row ->
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(cols) { col ->
                        val index = row * cols + col
                        val tapDir = when {
                            row == playerRow && col == playerCol - 1 -> DIR_LEFT
                            row == playerRow && col == playerCol + 1 -> DIR_RIGHT
                            col == playerCol && row == playerRow - 1 -> DIR_UP
                            col == playerCol && row == playerRow + 1 -> DIR_DOWN
                            else -> null
                        }
                        SokCell(
                            isWall = walls.getOrElse(index) { false },
                            isGoal = goals.getOrElse(index) { false },
                            hasBox = index in boxCells,
                            isPlayer = index == player,
                            tapDir = tapDir,
                            canMove = tapDir != null && tapDir in legal,
                            enabled = enabled,
                            row = row + 1,
                            col = col + 1,
                            onDirection = onDirection,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }
}

/** Crate colours (warm wood, fixed — not seat colours). */
private val CrateColor = Color(0xFFC08A3E)
private val CrateDark = Color(0xFF7A551F)

/**
 * One square: wall block, goal ring, crate (ring badge when on a goal),
 * or the player disc with its centre dot. Walls merge into a single
 * non-interactive "Wall" node; a square the player can step into (or
 * push into) is a button sending that direction code.
 */
@Composable
private fun SokCell(
    isWall: Boolean,
    isGoal: Boolean,
    hasBox: Boolean,
    isPlayer: Boolean,
    tapDir: Int?,
    canMove: Boolean,
    enabled: Boolean,
    row: Int,
    col: Int,
    onDirection: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    // Push settle: pop only when a box arrives in this cell (player
    // steps are discrete core ticks and stay unadorned). Seeded with
    // hasBox so dealt boxes do not pop at start.
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val boxPop = remember { Animatable(1f) }
    var prevHasBox by remember { mutableStateOf(hasBox) }
    LaunchedEffect(hasBox) {
        val wasHasBox = prevHasBox
        prevHasBox = hasBox
        if (!wasHasBox && hasBox && !reduceMotionNow.value) {
            boxPop.snapTo(0.85f)
            boxPop.animateTo(1f, VaultMotion.piece())
        }
    }
    val description = cellDescription(
        isWall = isWall,
        isGoal = isGoal,
        hasBox = hasBox,
        isPlayer = isPlayer,
        canMove = canMove && !isWall,
        row = row,
        col = col,
    )
    val interactive = Modifier.then(
        if (tapDir != null && canMove && enabled && !isWall) {
            Modifier.clickable(role = Role.Button) { tapDir?.let(onDirection) }
        } else {
            Modifier
        },
    )
    Box(
        modifier
            .clip(RoundedCornerShape(Tokens.Radius.s))
            .background(if (isWall) scheme.inverseSurface else scheme.surfaceContainerHighest)
            // Semantics before the interactive clickable so the description
            // merges into the button node (movable cells) as one TalkBack stop.
            .semantics(mergeDescendants = true) { contentDescription = description }
            .then(interactive),
        contentAlignment = Alignment.Center,
    ) {
        if (!isWall) {
            if (isGoal) {
                // Ring marker on the floor (shape, not colour alone); a
                // little larger under the player so it peeks past the disc.
                Box(
                    Modifier
                        .fillMaxSize(if (isPlayer) 0.80f else 0.64f)
                        .border(BorderStroke(2.5.dp, scheme.primary), CircleShape),
                )
            }
            if (hasBox) {
                Box(
                    Modifier
                        .fillMaxSize(0.82f)
                        .graphicsLayer {
                            scaleX = boxPop.value
                            scaleY = boxPop.value
                        }
                        .clip(RoundedCornerShape(8.dp))
                        .background(CrateColor)
                        .border(BorderStroke(2.dp, CrateDark), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isGoal) {
                        // Ring badge over the crate: this box is home.
                        Box(
                            Modifier
                                .fillMaxSize(0.58f)
                                .clip(CircleShape)
                                .background(CrateColor.copy(alpha = 0.92f))
                                .border(BorderStroke(2.5.dp, scheme.primary), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .fillMaxSize(0.34f)
                                    .clip(CircleShape)
                                    .background(scheme.primary),
                            )
                        }
                    } else {
                        Box(
                            Modifier
                                .fillMaxSize(0.60f)
                                .border(BorderStroke(2.dp, CrateDark), RoundedCornerShape(4.dp)),
                        )
                    }
                }
            }
            if (isPlayer) {
                Box(
                    Modifier
                        .fillMaxSize(0.68f)
                        .clip(CircleShape)
                        .background(scheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .fillMaxSize(0.34f)
                            .clip(CircleShape)
                            .background(scheme.onPrimary),
                    )
                }
            }
        }
    }
}
