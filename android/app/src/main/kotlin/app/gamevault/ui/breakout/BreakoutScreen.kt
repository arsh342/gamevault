package app.gamevault.ui.breakout

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.ArcadeAction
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
import app.gamevault.ui.components.TopBarControlPill
import app.gamevault.ui.components.TopBarPause
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

/** Ball-direction codes for the board description (see directionText). */
private const val DIR_IN_PLAY = 0
private const val DIR_UP_RIGHT = 1
private const val DIR_UP_LEFT = 2
private const val DIR_DOWN_RIGHT = 3
private const val DIR_DOWN_LEFT = 4
private const val DIR_UP = 5
private const val DIR_DOWN = 6
private const val DIR_RIGHT = 7
private const val DIR_LEFT = 8

/**
 * The only snapshot fields the chrome (top bar, lives/level pills, pause
 * button, result-sheet trigger) reads, projected by [breakoutChromeState]
 * and deduplicated, so a 16 ms tick that changes none of them does not
 * recompose the screen root — only the board subtree collects the full
 * snapshot flow (see [BreakoutBoardHost]). There is no hasView field:
 * a missing Breakout view keeps the pre-existing defaults below (and in
 * the board), exactly as before.
 */
private data class BreakoutChrome(
    val score: UInt,
    val lives: Int,
    val level: Int,
    val targetLevel: Int,
    val gameOver: Boolean,
    val won: Boolean,
)

private fun ArcadeSnapshot.breakoutChromeState(): BreakoutChrome {
    val breakout = view as? ArcadeView.Breakout
    return BreakoutChrome(
        score = score,
        lives = breakout?.lives?.toInt() ?: 0,
        level = breakout?.level?.toInt() ?: 1,
        targetLevel = breakout?.targetLevel?.toInt() ?: 1,
        gameOver = gameOver,
        won = won,
    )
}

@Composable
fun BreakoutScreen(vm: BreakoutViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val chromeFlow = remember(vm.snapshot) { vm.snapshot.map { it.breakoutChromeState() }.distinctUntilChanged() }
    // remember{} around the initial read: evaluating vm.snapshot.value in
    // the argument would subscribe this root scope to the raw snapshot
    // flow and recompose it on every tick, defeating the projection.
    val chrome by chromeFlow.collectAsStateWithLifecycle(initialValue = remember(vm.snapshot) { vm.snapshot.value.breakoutChromeState() })
    val paused by vm.isPaused.collectAsStateWithLifecycle()
    val bestScore by vm.bestScore.collectAsStateWithLifecycle()
    val isNewBestScore by vm.isNewBestScore.collectAsStateWithLifecycle()
    val localView = LocalView.current
    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, localView) }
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
    // and lifecycle has not paused meanwhile.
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
    val enabled = !chrome.gameOver && !paused
    fun pointer(xPermille: Int, yPermille: Int) = vm.input(ArcadeAction.Pointer(xPermille.toUShort(), yPermille.toUShort()))
    // Full-width, maximal-height play field: the top bar and one compact
    // row (rules, lives/level, pause/resume) sit above a board that fills
    // every remaining pixel — no card inset, aspect cap or padding around
    // it. There are deliberately no on-screen ←/→ or Launch buttons:
    // drag/tapping the board steers the paddle and a tap launches a
    // resting ball (see BreakoutBoard); ←/→/Space keys work too.
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            localizedGameName(vm.setup.gameId, vm.setup.gameName),
            stringResource(R.string.breakout_caption_score_level_lives, chrome.score, chrome.level, chrome.targetLevel, chrome.lives),
            onClose,
            vm::restart,
            onNewSetup,

            actions = {
                TopBarControlPill(onRestart = vm::restart, onNewSetup = onNewSetup) {
                    RulesInfoButton(onSheetOpen = onRulesOpen, onSheetDismiss = onRulesDismiss)
                    if (paused || !chrome.gameOver) {
                        TopBarPause(paused = paused, onPause = vm::pause, onResume = vm::resume)
                    }
                }
            },
        )
        if (!wide600) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                    ScorePill("${chrome.lives}", stringResource(R.string.breakout_caption_lives), announce = true)
                    ScorePill("${chrome.level}/${chrome.targetLevel}", stringResource(R.string.breakout_caption_level))
                }
            }
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            BreakoutBoardHost(
                snapshotFlow = vm.snapshot,
                enabled = enabled,
                onPointer = { x, y -> pointer(x, y) },
                onLaunch = { vm.input(ArcadeAction.Press) },
                onKey = { dir, pressed -> vm.input(ArcadeAction.Key(dir, pressed)) },
                modifier = Modifier.fillMaxSize(),
            )
            if (wide600) {
                Row(Modifier.align(Alignment.TopEnd).padding(Tokens.Space.m), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                    ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                    ScorePill("${chrome.lives}", stringResource(R.string.breakout_caption_lives), announce = true)
                    ScorePill("${chrome.level}/${chrome.targetLevel}", stringResource(R.string.breakout_caption_level))
                }
            }
        }
    }
    if (showResult) {
        // Score-only result: never "You win!", even on a cleared final level.
        ResultSheet(
            gameId = vm.setup.gameId,
            status = if (chrome.won) ResultStatus.WON else ResultStatus.LOST,
            titleOverride = if (isNewBestScore) stringResource(R.string.common_new_best_score) else stringResource(R.string.common_score_value_str, chrome.score),
            line = ResultLine.Record(R.string.result_score_best, chrome.score.toInt(), bestScore),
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
private fun ScorePill(value: String, label: String, announce: Boolean = false) {
    // Lives changes rarely (ball lost / restart), so a polite live region
    // there announces the loss without any per-tick chatter.
    Surface(
        shape = RoundedCornerShape(Tokens.Radius.m),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
    ) {
        Column(Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BreakoutBoardHost(
    snapshotFlow: StateFlow<ArcadeSnapshot>,
    enabled: Boolean,
    onPointer: (xPermille: Int, yPermille: Int) -> Unit,
    onLaunch: () -> Unit,
    onKey: (ArcadeDir, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The board subtree is the only collector of the full snapshot flow:
    // every tick recomposes this host (and the Canvas), never the chrome.
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    val view = snapshot.view as? ArcadeView.Breakout
    BreakoutBoard(
        snapshot = snapshot,
        view = view,
        enabled = enabled,
        onPointer = onPointer,
        onLaunch = onLaunch,
        onKey = onKey,
        modifier = modifier,
    )
}

@Composable
private fun BreakoutBoard(
    snapshot: ArcadeSnapshot,
    view: ArcadeView.Breakout?,
    enabled: Boolean,
    onPointer: (xPermille: Int, yPermille: Int) -> Unit,
    onLaunch: () -> Unit,
    onKey: (ArcadeDir, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Canvas (not Boxes): the ball redraws every tick. Logical field 800x1000
    // scaled independently per axis into this full-size board (see Canvas).
    // Reduce Motion (spec §C8): no ball trail and no brick-pop animation; the
    // ball/paddle motion itself is gameplay and is never slowed.
    val reduceMotion = LocalReduceMotion.current
    val focusRequester = remember { FocusRequester() }
    val paddleColor = MaterialTheme.colorScheme.primary
    val ballColor = MaterialTheme.colorScheme.onSurface
    // Hoisted out of the per-tick draw loop (was copied per trail point).
    val trailColor = ballColor.copy(alpha = 0.30f)
    val brickCornerPx = with(LocalDensity.current) { 4.dp.toPx() }
    val boardBg = MaterialTheme.colorScheme.surfaceContainerHighest

    val ballX = view?.ballX?.toInt() ?: 400
    val ballY = view?.ballY?.toInt() ?: 941
    val ballStuck = view?.ballStuck ?: true
    val paddleX = view?.paddleX?.toInt() ?: 400
    val paddleW = view?.paddleW?.toInt() ?: 145
    val cols = (view?.brickCols?.toInt() ?: 10).coerceAtLeast(1)
    val rows = (view?.brickRows?.toInt() ?: 5).coerceAtLeast(1)
    val bricks = view?.bricks ?: ByteArray(0)
    val lives = view?.lives?.toInt() ?: 0
    val level = view?.level?.toInt() ?: 1
    val target = view?.targetLevel?.toInt() ?: 1

    // Ball trail: previous snapshot centres in logical units (presentation
    // state only). Cleared whenever the ball is stuck (launch, lost ball,
    // restart) and never built under Reduce Motion.
    val trail = remember { mutableStateListOf<Offset>() }
    var lastBall by remember { mutableStateOf<Offset?>(null) }
    var ballDirection by remember { mutableIntStateOf(DIR_IN_PLAY) }
    LaunchedEffect(ballX, ballY, ballStuck, snapshot.gameOver) {
        val pos = Offset(ballX.toFloat(), ballY.toFloat())
        if (ballStuck || snapshot.gameOver) {
            trail.clear()
        } else {
            lastBall?.let { prev -> ballDirection = directionText(prev, pos, ballDirection) }
            if (!reduceMotion) {
                trail.add(pos)
                while (trail.size > 6) trail.removeAt(0)
            }
        }
        lastBall = pos
    }

    val bricksLeft = bricks.sumOf { brick -> brick.toInt() }
    val directionLabel = stringResource(
        when (ballDirection) {
            DIR_UP_RIGHT -> R.string.breakout_a11y_moving_up_right
            DIR_UP_LEFT -> R.string.breakout_a11y_moving_up_left
            DIR_DOWN_RIGHT -> R.string.breakout_a11y_moving_down_right
            DIR_DOWN_LEFT -> R.string.breakout_a11y_moving_down_left
            DIR_UP -> R.string.breakout_a11y_moving_up
            DIR_DOWN -> R.string.breakout_a11y_moving_down
            DIR_RIGHT -> R.string.breakout_a11y_moving_right
            DIR_LEFT -> R.string.breakout_a11y_moving_left
            else -> R.string.breakout_a11y_in_play
        },
    )
    val ballText = if (ballStuck) {
        stringResource(R.string.breakout_a11y_ball_on_paddle)
    } else {
        stringResource(R.string.breakout_a11y_ball_direction, directionLabel)
    }
    val description = stringResource(R.string.breakout_a11y_board_description, level, target, bricksLeft, lives, ballText)

    Canvas(
        modifier
            .focusRequester(focusRequester)
            .focusable()
            .semantics { contentDescription = description }
            .onKeyEvent { event ->
                if (!enabled) {
                    false
                } else {
                    when (event.type) {
                        KeyEventType.KeyDown -> when (event.key) {
                            Key.DirectionLeft, Key.A -> {
                                onKey(ArcadeDir.LEFT, true)
                                true
                            }

                            Key.DirectionRight, Key.D -> {
                                onKey(ArcadeDir.RIGHT, true)
                                true
                            }

                            // Repeat launches are no-ops in the core while the
                            // ball is in flight, so key repeat is harmless here.
                            Key.DirectionUp, Key.W, Key.Spacebar, Key.Enter -> {
                                onLaunch()
                                true
                            }

                            else -> false
                        }

                        KeyEventType.KeyUp -> when (event.key) {
                            Key.DirectionLeft, Key.A -> {
                                onKey(ArcadeDir.LEFT, false)
                                true
                            }

                            Key.DirectionRight, Key.D -> {
                                onKey(ArcadeDir.RIGHT, false)
                                true
                            }

                            Key.DirectionUp, Key.W, Key.Spacebar, Key.Enter -> true

                            else -> false
                        }

                        else -> false
                    }
                }
            }
            .pointerInput(enabled, focusRequester) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = { offset ->
                        runCatching { focusRequester.requestFocus() }
                        onPointer(permilleX(offset.x, size.width, size.height), permilleY(offset.y, size.width, size.height))
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        onPointer(
                            permilleX(change.position.x, size.width, size.height),
                            permilleY(change.position.y, size.width, size.height),
                        )
                    },
                )
            }
            .pointerInput(enabled, focusRequester) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = { offset ->
                        runCatching { focusRequester.requestFocus() }
                        onPointer(permilleX(offset.x, size.width, size.height), permilleY(offset.y, size.width, size.height))
                    },
                    onTap = { onLaunch() },
                )
            },
    ) {
        // Independent axis scaling: the 800x1000 logical field fills the
        // whole canvas (no letterbox void below the paddle). permilleX/Y
        // below invert exactly these transforms, so drawing and pointer
        // input stay consistent.
        val scaleX = size.width / 800f
        val scaleY = size.height / 1000f
        if (scaleX <= 0f || scaleY <= 0f) return@Canvas
        fun lx(units: Int) = units * scaleX
        fun ly(units: Int) = units * scaleY

        // Board background fills the whole canvas edge-to-edge.
        drawRect(color = boardBg, topLeft = Offset.Zero, size = size)

        // Bricks: core layout (margin x 16, top 80, 69x24, gap 8, pitch 32).
        // Row band is a shade step; presence/absence is the game signal.
        val corner = CornerRadius(brickCornerPx, brickCornerPx)
        for (row in 0 until rows) {
            val top = ly(80 + row * 32)
            for (col in 0 until cols) {
                val alive = bricks.getOrElse(row * cols + col) { 0 }.toInt() != 0
                if (!alive) continue
                drawRoundRect(
                    color = brickColor(row),
                    topLeft = Offset(lx(16 + col * 77), top),
                    size = Size(69f * scaleX, 24f * scaleY),
                    cornerRadius = corner,
                )
            }
        }

        // Static trail (suppressed under Reduce Motion): previous centres.
        if (!reduceMotion) {
            for (p in trail) {
                drawCircle(
                    color = trailColor,
                    radius = 10f * scaleX,
                    center = Offset(p.x * scaleX, p.y * scaleY),
                )
            }
        }

        // Paddle: y centre 960, height 18 (core layout).
        drawRoundRect(
            color = paddleColor,
            topLeft = Offset(lx(paddleX - paddleW / 2), ly(951)),
            size = Size(paddleW * scaleX, 18f * scaleY),
            cornerRadius = corner,
        )

        // Ball (radius 10 units, from scaleX so it stays a circle), drawn
        // over the trail's oldest point.
        drawCircle(
            color = ballColor,
            radius = 10f * scaleX,
            center = Offset(lx(ballX), ly(ballY)),
        )
    }
}

/**
 * Permille x for a Canvas pixel x: the exact inverse of the drawing
 * transform `lx(u) = u * (width / 800)`, so a tap/drag lands on the logical
 * position drawn under the finger. ([height] no longer participates.)
 */
private fun permilleX(px: Float, width: Int, height: Int): Int {
    val scaleX = width / 800f
    if (scaleX <= 0f) return 500
    return ((px / scaleX) / 800f * 1000f).roundToInt().coerceIn(0, 1000)
}

/**
 * Permille y for a Canvas pixel y: the exact inverse of the drawing
 * transform `ly(u) = u * (height / 1000)`. ([width] no longer participates.)
 */
private fun permilleY(py: Float, width: Int, height: Int): Int {
    val scaleY = height / 1000f
    if (scaleY <= 0f) return 500
    return ((py / scaleY) / 1000f * 1000f).roundToInt().coerceIn(0, 1000)
}

/** Coarse ball direction code for the board description, from snapshot deltas. */
private fun directionText(prev: Offset, now: Offset, fallback: Int): Int {
    val dx = now.x - prev.x
    val dy = now.y - prev.y
    val threshold = 2f
    return when {
        dx > threshold && dy < -threshold -> DIR_UP_RIGHT
        dx < -threshold && dy < -threshold -> DIR_UP_LEFT
        dx > threshold && dy > threshold -> DIR_DOWN_RIGHT
        dx < -threshold && dy > threshold -> DIR_DOWN_LEFT
        dy < -threshold -> DIR_UP
        dy > threshold -> DIR_DOWN
        dx > threshold -> DIR_RIGHT
        dx < -threshold -> DIR_LEFT
        else -> fallback
    }
}

private val BRICK_COLORS = listOf(
    Color(0xFFEF6656),
    Color(0xFFE69C53),
    Color(0xFFFFC247),
    Color(0xFF53B879),
    Color(0xFF35B7D5),
    Color(0xFF4B83E6),
    Color(0xFFB17DDB),
    Color(0xFFE563B8),
)

private fun brickColor(row: Int): Color = BRICK_COLORS[(row % 8 + 8) % 8]
