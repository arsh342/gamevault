package app.gamevault.ui.flappy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.ArcadePipe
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

// Pause/Resume labels are literals until the integrator adds the
// flappy_* strings (spec §C7 item 9); the sim and layout never depend on them.

/**
 * The only snapshot fields the chrome (top bar, speed pill, pause button,
 * result-sheet trigger) reads, projected by [flappyChromeState] and
 * deduplicated, so a 16 ms tick that changes none of them does not
 * recompose the screen root — only the board collects the full snapshot
 * flow (see [FlappyBoard]).
 */
private data class FlappyChrome(
    val score: UInt,
    val speed: Int,
    val gameOver: Boolean,
    val won: Boolean,
)

private fun ArcadeSnapshot.flappyChromeState(): FlappyChrome {
    val view = view as? ArcadeView.Flappy
    return FlappyChrome(
        score = score,
        speed = view?.speed?.toInt() ?: 0,
        gameOver = gameOver,
        won = won,
    )
}

@Composable
fun FlappyScreen(vm: FlappyViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val chromeFlow = remember(vm.snapshot) { vm.snapshot.map { it.flappyChromeState() }.distinctUntilChanged() }
    // remember{} around the initial read: evaluating vm.snapshot.value in
    // the argument would subscribe this root scope to the raw snapshot
    // flow and recompose it on every tick, defeating the projection.
    val chrome by chromeFlow.collectAsStateWithLifecycle(initialValue = remember(vm.snapshot) { vm.snapshot.value.flappyChromeState() })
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
    // ticker would keep running (and the bird falls) behind it:
    // auto-pause on open and auto-resume on dismiss only when the game
    // was running before open and lifecycle has not paused meanwhile.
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
    // Full-screen play field: the top bar and one compact row (rules,
    // speed, pause/resume) sit above a board that fills every remaining
    // pixel edge-to-edge — no card inset, aspect cap or padding around it.
    // There is deliberately no Flap button: tapping anywhere on the board
    // flaps (see FlappyBoard), and Space/Enter/↑/W work too.
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            localizedGameName(vm.setup.gameId, vm.setup.gameName),
            stringResource(R.string.flappy_caption_score_speed, chrome.score.toInt(), chrome.speed),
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
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            FlappyBoard(vm.snapshot, Modifier.fillMaxSize(), onFlap = { vm.flap() })
            Row(
                Modifier.align(Alignment.TopStart).padding(start = Tokens.Space.m, top = Tokens.Space.s),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            ) {
                ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                ScorePill("${chrome.speed}", stringResource(R.string.flappy_speed_label))
            }
        }
    }
    if (showResult) {
        // Score-only result: Flappy has no win state, so never "You win!".
        ResultSheet(
            gameId = vm.setup.gameId,
            status = if (chrome.won) ResultStatus.WON else ResultStatus.LOST,
            titleOverride = if (isNewBestScore) stringResource(R.string.common_new_best_score) else stringResource(R.string.common_score_value, chrome.score.toInt()),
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
private fun ScorePill(value: String, label: String) {
    Surface(shape = RoundedCornerShape(Tokens.Radius.m), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FlappyBoard(
    snapshotFlow: StateFlow<ArcadeSnapshot>,
    modifier: Modifier = Modifier,
    onFlap: () -> Unit,
) {
    // The board is the only collector of the full snapshot flow: every
    // tick recomposes this board (and its Canvas), never the chrome.
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    val view = snapshot.view as? ArcadeView.Flappy
    // Canvas (not Boxes): the board redraws every tick; the logical
    // permille field is stretched to fill this full-size board (independent
    // X/Y scales, circles kept round via the min scale).
    // A tap anywhere on this board (the whole Box) flaps.
    // Reduce Motion (spec §C8): bird tilt and the start-hint bob are the only
    // decoration, so both are suppressed here; gameplay motion is untouched.
    val reduceMotion = LocalReduceMotion.current
    val focusRequester = remember { FocusRequester() }
    // pointerInput(Unit) below never restarts, so it must call the latest
    // lambda through updated state rather than the first composition's copy.
    val currentOnFlap by rememberUpdatedState(onFlap)
    // Reused beak path: reset and rebuilt each draw instead of allocating a
    // fresh native Path per tick.
    val beakPath = remember { Path() }
    val boardDescription = boardSummary(snapshot.score.toInt(), view?.birdY?.toInt() ?: 500, view?.birdVy?.toInt() ?: 0, view?.pipes.orEmpty())
    val birdY = view?.birdY?.toInt() ?: 500
    val birdVy = view?.birdVy?.toInt() ?: 0
    val pipes = view?.pipes.orEmpty()
    Box(
        modifier
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (
                        event.key == Key.Spacebar || event.key == Key.Enter ||
                            event.key == Key.DirectionUp || event.key == Key.W
                        )
                ) {
                    onFlap()
                    true
                } else {
                    false
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    // Consume the down so no ancestor/sibling gesture can
                    // also act on this tap.
                    awaitFirstDown().consume()
                    focusRequester.requestFocus()
                    currentOnFlap()
                }
            }
            .semantics(mergeDescendants = true) {
                contentDescription = boardDescription
                role = Role.Button
                onClick {
                    onFlap()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // Screen-fill: independent per-axis permille scales, no
            // letterbox offsets. X-uses take scaleX, Y-uses take scaleY;
            // radii take the min scale so circles stay round.
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val scaleX = size.width / 1000f
            val scaleY = size.height / 1000f
            val scaleMin = minOf(scaleX, scaleY)
            // Sky fills the whole canvas edge-to-edge; gameplay (pipes,
            // ground, bird) fills it too under the per-axis scales.
            drawRect(
                brush = Brush.verticalGradient(
                    colors = SKY_COLORS,
                    startY = 0f,
                    endY = size.height,
                ),
                topLeft = Offset.Zero,
                size = size,
            )
            // Ground strip along the field's bottom edge (death line),
            // extended to the full canvas width and down to the canvas
            // bottom so no pale sky shows below it.
            val groundY = 964f * scaleY
            drawRect(
                color = Color(0xFF7CB668),
                topLeft = Offset(0f, groundY),
                size = Size(size.width, size.height - groundY),
            )
            val pipeColor = Color(0xFF53B879)
            val pipeCapColor = Color(0xFF3E9963)
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            // Cap lip thickness is vertical (scaleY); its horizontal
            // overhang past the pipe body is scaleX.
            val capHeight = 18f * scaleY
            val capOverhang = 4f * scaleX
            for (pipe in pipes) {
                val x = pipe.x.toInt()
                if (x >= 1000) continue
                val gapTop = (pipe.gapCenter.toInt() - pipe.gapHeight.toInt() / 2).coerceIn(0, 1000)
                val gapBottom = (gapTop + pipe.gapHeight.toInt()).coerceAtMost(1000)
                val px = x * scaleX
                val visibleW = minOf(95f * scaleX, size.width - px)
                if (visibleW <= 0f) continue
                // Top pipe body + lip at the gap opening.
                if (gapTop > 0) {
                    drawRoundRect(
                        color = pipeColor,
                        topLeft = Offset(px, 0f),
                        size = Size(visibleW, gapTop * scaleY),
                        cornerRadius = corner,
                    )
                    val capX = maxOf(0f, px - capOverhang)
                    val capW = minOf(visibleW + 2f * capOverhang, size.width - capX)
                    drawRoundRect(
                        color = pipeCapColor,
                        topLeft = Offset(capX, maxOf(0f, gapTop * scaleY - capHeight)),
                        size = Size(capW, minOf(capHeight, gapTop * scaleY)),
                        cornerRadius = corner,
                    )
                }
                // Bottom pipe body + lip at the gap opening.
                val bottomY = gapBottom * scaleY
                if (gapBottom < 1000) {
                    drawRoundRect(
                        color = pipeColor,
                        topLeft = Offset(px, bottomY),
                        size = Size(visibleW, size.height - bottomY),
                        cornerRadius = corner,
                    )
                    val capX = maxOf(0f, px - capOverhang)
                    val capW = minOf(visibleW + 2f * capOverhang, size.width - capX)
                    drawRoundRect(
                        color = pipeCapColor,
                        topLeft = Offset(capX, bottomY),
                        size = Size(capW, minOf(capHeight, size.height - bottomY)),
                        cornerRadius = corner,
                    )
                }
            }
            // Bird: body + wing + beak + eye, tilted by velocity (UI only).
            // Centre follows the per-axis scales; the radius takes the min
            // scale so the bird stays round on a tall field.
            val cx = 260f * scaleX
            val cy = birdY * scaleY
            val r = 26f * scaleMin
            val tilt = if (reduceMotion) 0f else (birdVy / 950f * 25f).coerceIn(-25f, 25f)
            withTransform({ rotate(tilt, pivot = Offset(cx, cy)) }) {
                drawCircle(color = Color(0xFFFFC247), radius = r, center = Offset(cx, cy))
                drawOval(
                    color = Color(0xFFE69C53),
                    topLeft = Offset(cx - r * 1.05f, cy - r * 0.05f),
                    size = Size(r * 1.35f, r * 0.8f),
                )
                beakPath.reset()
                beakPath.apply {
                    moveTo(cx + r * 0.72f, cy - r * 0.08f)
                    lineTo(cx + r * 1.5f, cy + r * 0.2f)
                    lineTo(cx + r * 0.72f, cy + r * 0.5f)
                    close()
                }
                drawPath(beakPath, Color(0xFFEF6656))
                drawCircle(color = Color.White, radius = r * 0.3f, center = Offset(cx + r * 0.28f, cy - r * 0.32f))
                drawCircle(color = Color(0xFF263238), radius = r * 0.15f, center = Offset(cx + r * 0.36f, cy - r * 0.32f))
            }
        }
    }
}

private val SKY_COLORS = listOf(Color(0xFF7EC8EE), Color(0xFFDFF3FF))

/** Coarse TalkBack summary (spec §6): never a live region at 60 fps. */
@Composable
private fun boardSummary(score: Int, birdY: Int, birdVy: Int, pipes: List<ArcadePipe>): String {
    val where = when {
        birdY < 200 -> stringResource(R.string.flappy_a11y_pos_top)
        birdY < 400 -> stringResource(R.string.flappy_a11y_pos_upper_middle)
        birdY < 600 -> stringResource(R.string.flappy_a11y_pos_middle)
        birdY < 800 -> stringResource(R.string.flappy_a11y_pos_lower_middle)
        else -> stringResource(R.string.flappy_a11y_pos_bottom)
    }
    val motion = when {
        birdVy < -50 -> stringResource(R.string.flappy_a11y_motion_rising)
        birdVy > 50 -> stringResource(R.string.flappy_a11y_motion_falling)
        else -> stringResource(R.string.flappy_a11y_motion_hovering)
    }
    // Single pass, no filtered-list allocation per tick.
    var nearest: ArcadePipe? = null
    var nearestX = Int.MAX_VALUE
    for (pipe in pipes) {
        val x = pipe.x.toInt()
        if (x + 95 > 260 && x < nearestX) {
            nearest = pipe
            nearestX = x
        }
    }
    val nearestPipe = nearest
    val pipeText = when {
        nearestPipe == null -> stringResource(R.string.flappy_a11y_no_pipe_ahead)
        nearestPipe.x.toInt() - 260 < 150 -> stringResource(R.string.flappy_a11y_pipe_close_ahead)
        nearestPipe.x.toInt() - 260 < 400 -> stringResource(R.string.flappy_a11y_pipe_ahead)
        else -> stringResource(R.string.flappy_a11y_pipe_far_ahead)
    }
    return stringResource(R.string.flappy_a11y_summary, score, where, motion, pipeText)
}
