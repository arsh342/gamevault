package app.gamevault.ui.snake

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.ArcadeDir
import app.gamevault.core.ArcadeSnapshot
import app.gamevault.core.ArcadeView
import app.gamevault.feedback.Feedback
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.ResultLine
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.RulesInfoButton
import app.gamevault.ui.components.TopBarPause
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultIconButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.abs
import dev.oneuiproject.oneui.R as OneUiR

/**
 * The only snapshot fields the chrome (top bar, pills, pause button,
 * result-sheet trigger) reads, projected by [snakeChromeState] and
 * deduplicated, so a 16 ms tick that changes none of them does not
 * recompose the screen root — only the board subtree collects the full
 * snapshot flow (see [SnakeBoardHost]).
 */
private data class SnakeChrome(
    val score: UInt,
    val length: Int,
    val gameOver: Boolean,
    val won: Boolean,
    val aspect: Float,
    val hasView: Boolean,
)

private fun ArcadeSnapshot.snakeChromeState(): SnakeChrome {
    val snake = view as? ArcadeView.Snake
    return SnakeChrome(
        score = score,
        length = snake?.length?.toInt() ?: 0,
        gameOver = gameOver,
        won = won,
        aspect = if (snake != null) {
            snake.width.toInt().coerceAtLeast(1).toFloat() / snake.height.toInt().coerceAtLeast(1).toFloat()
        } else {
            1f
        },
        hasView = snake != null,
    )
}

@Composable
fun SnakeScreen(vm: SnakeViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val chromeFlow = remember(vm.snapshot) { vm.snapshot.map { it.snakeChromeState() }.distinctUntilChanged() }
    // remember{} around the initial read: evaluating vm.snapshot.value in
    // the argument would subscribe this root scope to the raw snapshot
    // flow and recompose it on every tick, defeating the projection.
    val chrome by chromeFlow.collectAsStateWithLifecycle(initialValue = remember(vm.snapshot) { vm.snapshot.value.snakeChromeState() })
    val paused by vm.isPaused.collectAsStateWithLifecycle()
    val bestScore by vm.bestScore.collectAsStateWithLifecycle()
    val newBest by vm.newBest.collectAsStateWithLifecycle()
    val view = LocalView.current
    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    var showResult by remember { mutableStateOf(false) }
    // Only auto-resume when the pause came from the lifecycle (background),
    // never override a pause the player chose themselves.
    var lifecyclePaused by remember { mutableStateOf(false) }
    val pausedNow by rememberUpdatedState(paused)
    // The rules sheet is modal but the activity stays STARTED, so the
    // ticker would keep running behind it: auto-pause on open and
    // auto-resume on dismiss only when the game was running before open
    // and lifecycle has not paused meanwhile (never undo a manual or
    // lifecycle pause the player/background caused).
    var rulesWasRunning by remember { mutableStateOf(false) }
    val onRulesOpen: () -> Unit = {
        rulesWasRunning = !paused && !lifecyclePaused
        if (rulesWasRunning) vm.pauseAuto()
    }
    val onRulesDismiss: () -> Unit = {
        if (rulesWasRunning && !lifecyclePaused) vm.resumeAuto()
        rulesWasRunning = false
    }
    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (lifecyclePaused) {
                        lifecyclePaused = false
                        vm.resume()
                    }
                }

                Lifecycle.Event.ON_STOP -> {
                    if (!pausedNow) {
                        lifecyclePaused = true
                        vm.pause()
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.pause()
        }
    }
    LaunchedEffect(chrome.gameOver) {
        if (chrome.gameOver) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    if (!chrome.hasView) {
        UnavailableBoard(onClose)
        return
    }
    val length = chrome.length
    val controlsEnabled = !chrome.gameOver && !paused
    val boardAspect = chrome.aspect

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            localizedGameName(vm.setup.gameId, vm.setup.gameName),
            stringResource(R.string.snake_caption_score_length, chrome.score.toInt(), length),
            onClose,
            vm::restart,
            onNewSetup,
            showActions = false,
            actions = {
                SnakeHeaderPill(
                    paused = paused,
                    gameOver = chrome.gameOver,
                    onPause = vm::pause,
                    onResume = vm::resume,
                    onRestart = vm::restart,
                    onNewSetup = onNewSetup,
                    onRulesOpen = onRulesOpen,
                    onRulesDismiss = onRulesDismiss,
                )
            },
        )
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
            contentAlignment = Alignment.Center,
        ) {
            if (maxHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open): board
                // fills its slot (capped at 65% of the width, full height)
                // and the side column's top row holds the score pill and
                // the top-right actions pill. Steering is by drag on the
                // board (no on-screen pad).
                val availableWidth = if (wide600) maxWidth else maxWidth * 0.65f
                val boardWidth = minOf(availableWidth, maxHeight * boardAspect)
                val boardHeight = boardWidth / boardAspect
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = if (wide600) Arrangement.Center else Arrangement.spacedBy(Tokens.Space.xl),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        Modifier.width(boardWidth).height(boardHeight),
                        shape = RoundedCornerShape(Tokens.Radius.m),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        SnakeBoardHost(vm.snapshot, controlsEnabled, vm::turn, Modifier.fillMaxSize())
                    }
                    if (!wide600) {
                        Column(
                            Modifier.weight(1f).widthIn(max = 340.dp).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                                ScorePill(length.toString(), stringResource(R.string.snake_label_length))
                            }
                        }
                    }
                }
            } else {
                // No on-screen pad: the board Surface fills the whole
                // weighted area below the header row (the Canvas scales
                // each axis independently, so cells stretch to fill it
                // rather than letterboxing a square board).
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    if (!wide600) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                            ScorePill(length.toString(), stringResource(R.string.snake_label_length))
                        }
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val boardWidth = minOf(maxWidth, maxHeight * boardAspect)
                        val boardHeight = boardWidth / boardAspect
                        Surface(
                            Modifier.width(boardWidth).height(boardHeight),
                            shape = RoundedCornerShape(Tokens.Radius.m),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            SnakeBoardHost(vm.snapshot, controlsEnabled, vm::turn, Modifier.fillMaxSize())
                        }
                        if (wide600) {
                            Box(Modifier.align(Alignment.TopStart).padding(Tokens.Space.s)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                                    ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                                    ScorePill(length.toString(), stringResource(R.string.snake_label_length))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showResult) {
        // Score-only result: Snake has no win to celebrate, so the title is
        // always the score, never the sheet's default win title.
        ResultSheet(
            gameId = vm.setup.gameId,
            status = if (chrome.won) ResultStatus.WON else ResultStatus.LOST,
            titleOverride = if (newBest) {
                stringResource(R.string.common_new_best_score)
            } else {
                stringResource(R.string.common_score_value, chrome.score.toInt())
            },
            line = ResultLine.Record(R.string.result_snake_score_best_length, chrome.score.toInt(), bestScore, length),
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
private fun ScorePill(value: String, label: String) {
    Surface(shape = RoundedCornerShape(Tokens.Radius.m), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Top-right header pill: a surfaceContainerHigh circle cluster (6dp
 * inset, tonal=false icon buttons, in the GameTopBar/ActionDock pill
 * language) — ℹ️ (RulesInfoButton) first, then pause/resume, restart and
 * new setup. Gathers the former header-row pause button and the hidden
 * GameTopBar actions into one place, so no action is duplicated.
 */
@Composable
private fun SnakeHeaderPill(
    paused: Boolean,
    gameOver: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRestart: () -> Unit,
    onNewSetup: () -> Unit,
    onRulesOpen: () -> Unit,
    onRulesDismiss: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            RulesInfoButton(onSheetOpen = onRulesOpen, onSheetDismiss = onRulesDismiss)
            TopBarPause(
                paused = paused,
                onPause = onPause,
                onResume = onResume,
                enabled = paused || !gameOver,
            )
            VaultIconButton(
                onClick = onRestart,
                tonal = false,
                contentDescription = stringResource(R.string.restart),
            ) {
                Icon(
                    painterResource(id = OneUiR.drawable.ic_oui_restart),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            VaultIconButton(
                onClick = onNewSetup,
                tonal = false,
                contentDescription = stringResource(R.string.menu_new_setup),
            ) {
                Icon(
                    painterResource(id = R.drawable.ic_tune),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun SnakeBoardHost(
    snapshotFlow: StateFlow<ArcadeSnapshot>,
    enabled: Boolean,
    onTurn: (ArcadeDir) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The board subtree is the only collector of the full snapshot flow:
    // every tick recomposes this host (and the Canvas), never the chrome.
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    val snake = snapshot.view as? ArcadeView.Snake ?: return
    val w = snake.width.toInt().coerceAtLeast(1)
    val headPacked = snake.body.firstOrNull()?.toInt() ?: 0
    val hx = headPacked % w
    val hy = headPacked / w
    val foodPacked = snake.food.toInt()
    val dx = foodPacked % w - hx
    val dy = foodPacked / w - hy
    val relativeParts = listOfNotNull(
        when {
            dx > 0 -> stringResource(R.string.snake_a11y_food_right)
            dx < 0 -> stringResource(R.string.snake_a11y_food_left)
            else -> null
        },
        when {
            dy > 0 -> stringResource(R.string.snake_a11y_food_below)
            dy < 0 -> stringResource(R.string.snake_a11y_food_above)
            else -> null
        },
    )
    val relative = relativeParts.joinToString("-")
        .ifEmpty { stringResource(R.string.snake_a11y_food_here) }
    val boardDescription = stringResource(
        R.string.snake_a11y_board_description,
        snapshot.score.toInt(),
        snake.length.toInt(),
        stringResource(dirWordRes(snake.dir)),
        relative,
    )
    SnakeBoard(snake, boardDescription, enabled, onTurn, modifier)
}

@Composable
private fun SnakeBoard(
    view: ArcadeView.Snake,
    description: String,
    enabled: Boolean,
    onTurn: (ArcadeDir) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Canvas (not a grid of Boxes): the board redraws on every step.
    // Positions snap per step — there is no interpolation to disable, which
    // is also why Reduce Motion needs no animation switch here (no pulsing
    // food ring either; the static ring below is dropped under Reduce Motion).
    val reduceMotion = LocalReduceMotion.current
    val width = view.width.toInt().coerceAtLeast(1)
    val height = view.height.toInt().coerceAtLeast(1)
    val cells = remember(view.body, width) {
        view.body.map { packedUnsigned ->
            val packed = packedUnsigned.toInt()
            (packed % width) to (packed / width)
        }
    }
    // Reused body path: reset and rebuilt each draw instead of allocating a
    // fresh native Path (and a centres list) per tick.
    val bodyPath = remember { Path() }
    val foodPacked = view.food.toInt()
    val foodCell = (foodPacked % width) to (foodPacked / width)
    val bodyColor = MaterialTheme.colorScheme.primary
    val headColor = MaterialTheme.colorScheme.secondary
    val onHead = MaterialTheme.colorScheme.onSecondary
    val foodColor = Color(0xFFEF6656)
    val leafColor = Color(0xFF53B879)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    // TalkBack steering: keyed on enabled so the actions are rebuilt (and
    // dropped) when controls turn off; each action reuses the swipe/keyboard
    // onTurn entry point (vm.turn, which itself drops turns when paused or
    // game over). Single-finger drag conflicts with explore-by-touch, so
    // TalkBack users steer via these custom actions instead of swiping.
    val moveUpLabel = stringResource(R.string.snake_action_move_up)
    val moveDownLabel = stringResource(R.string.snake_action_move_down)
    val moveLeftLabel = stringResource(R.string.snake_action_move_left)
    val moveRightLabel = stringResource(R.string.snake_action_move_right)
    val steeringActions = remember(enabled, onTurn, moveUpLabel, moveDownLabel, moveLeftLabel, moveRightLabel) {
        if (!enabled) {
            emptyList()
        } else {
            listOf(
                CustomAccessibilityAction(moveUpLabel) {
                    onTurn(ArcadeDir.UP)
                    true
                },
                CustomAccessibilityAction(moveDownLabel) {
                    onTurn(ArcadeDir.DOWN)
                    true
                },
                CustomAccessibilityAction(moveLeftLabel) {
                    onTurn(ArcadeDir.LEFT)
                    true
                },
                CustomAccessibilityAction(moveRightLabel) {
                    onTurn(ArcadeDir.RIGHT)
                    true
                },
            )
        }
    }

    Canvas(
        modifier
            .padding(3.dp)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val dir = when (event.key) {
                    Key.DirectionUp, Key.W -> ArcadeDir.UP
                    Key.DirectionDown, Key.S -> ArcadeDir.DOWN
                    Key.DirectionLeft, Key.A -> ArcadeDir.LEFT
                    Key.DirectionRight, Key.D -> ArcadeDir.RIGHT
                    else -> null
                }
                if (dir != null && enabled) {
                    onTurn(dir)
                    true
                } else {
                    false
                }
            }
            .semantics {
                contentDescription = description
                if (enabled) {
                    customActions = steeringActions
                }
            }
            .pointerInput(focusRequester) {
                detectTapGestures(onTap = { runCatching { focusRequester.requestFocus() } })
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val thresholdPx = 24.dp.toPx()
                var total = Offset.Zero
                detectDragGestures(
                    onDragStart = {
                        total = Offset.Zero
                        runCatching { focusRequester.requestFocus() }
                    },
                    onDrag = { change, dragAmount ->
                        total += dragAmount
                        change.consume()
                        // Fire on every threshold crossing and restart the
                        // accumulator, so one continuous drag can steer
                        // repeatedly (e.g. an L-turn in a single swipe). The
                        // core turn queue rejects same/reverse turns and caps
                        // pending turns, so over-firing is harmless.
                        val dir = directionForSwipe(total, thresholdPx)
                        if (dir != null) {
                            onTurn(dir)
                            total = Offset.Zero
                        }
                    },
                    onDragEnd = { total = Offset.Zero },
                    onDragCancel = { total = Offset.Zero },
                )
            },
    ) {
        // The host fits the logical board's aspect ratio, preserving square
        // grid cells and keeping round details circular.
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val cellW = size.width / width
        val cellH = size.height / height
        val minCell = minOf(cellW, cellH)
        // Empty-cell well: the Surface behind this Canvas is
        // surfaceContainerHighest; outlineVariant grid lines keep the
        // cells readable in the light theme.
        val gridStroke = maxOf(1f, 0.5.dp.toPx())
        for (i in 1 until width) {
            val x = i * cellW
            drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = gridStroke)
        }
        for (j in 1 until height) {
            val y = j * cellH
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = gridStroke)
        }

        // Food: filled circle with a leaf notch (shape, not colour alone).
        val foodCenter = Offset(
            (foodCell.first + 0.5f) * cellW,
            (foodCell.second + 0.5f) * cellH,
        )
        if (!reduceMotion) {
            drawCircle(
                color = foodColor,
                radius = minCell * 0.42f,
                center = foodCenter,
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
        drawCircle(color = foodColor, radius = minCell * 0.32f, center = foodCenter)
        drawLine(
            color = leafColor,
            start = foodCenter + Offset(minCell * 0.08f, -minCell * 0.24f),
            end = foodCenter + Offset(minCell * 0.22f, -minCell * 0.44f),
            strokeWidth = 2.dp.toPx(),
        )

        // Body: one continuous pill through the cell centres in head-first
        // order (no per-cell squares, so no gaps at turns). Stroke width is
        // 78% of the smaller cell axis; round caps/joins keep corners and
        // ends seamless.
        val strokeWidth = minCell * 0.78f
        if (cells.size == 1) {
            // A moveTo-only path draws nothing; paint the lone segment.
            val (hx, hy) = cells.first()
            drawCircle(
                color = bodyColor,
                radius = strokeWidth / 2f,
                center = Offset((hx + 0.5f) * cellW, (hy + 0.5f) * cellH),
            )
        } else if (cells.isNotEmpty()) {
            bodyPath.reset()
            cells.forEachIndexed { index, (x, y) ->
                val cx = (x + 0.5f) * cellW
                val cy = (y + 0.5f) * cellH
                if (index == 0) bodyPath.moveTo(cx, cy) else bodyPath.lineTo(cx, cy)
            }
            drawPath(
                path = bodyPath,
                color = bodyColor,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
        cells.firstOrNull()?.let { (hx0, hy0) ->
            val center = Offset((hx0 + 0.5f) * cellW, (hy0 + 0.5f) * cellH)
            // Head end in the secondary accent: a disc of the same diameter
            // as the stroke, so it reads as the round-capped pill end.
            drawCircle(color = headColor, radius = strokeWidth / 2f, center = center)
            // Eyes toward the current heading.
            val (fwdX, fwdY) = when (view.dir) {
                ArcadeDir.UP -> 0f to -1f
                ArcadeDir.DOWN -> 0f to 1f
                ArcadeDir.LEFT -> -1f to 0f
                ArcadeDir.RIGHT -> 1f to 0f
            }
            for (side in EYE_SIDES) {
                val eye = center + Offset(
                    fwdX * minCell * 0.16f - fwdY * side * minCell * 0.18f,
                    fwdY * minCell * 0.16f + fwdX * side * minCell * 0.18f,
                )
                drawCircle(color = onHead, radius = minCell * 0.075f, center = eye)
            }
        }
    }
}

/** Dominant-axis direction for a swipe past [thresholdPx], or null. */
private fun directionForSwipe(total: Offset, thresholdPx: Float): ArcadeDir? {
    val x = abs(total.x)
    val y = abs(total.y)
    return when {
        maxOf(x, y) < thresholdPx -> null
        x > y -> if (total.x > 0f) ArcadeDir.RIGHT else ArcadeDir.LEFT
        else -> if (total.y > 0f) ArcadeDir.DOWN else ArcadeDir.UP
    }
}

private val EYE_SIDES = floatArrayOf(-1f, 1f)

private fun dirWordRes(dir: ArcadeDir): Int = when (dir) {
    ArcadeDir.UP -> R.string.snake_dir_up
    ArcadeDir.DOWN -> R.string.snake_dir_down
    ArcadeDir.LEFT -> R.string.snake_dir_left
    ArcadeDir.RIGHT -> R.string.snake_dir_right
}
