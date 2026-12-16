package app.gamevault.ui.doodlejump

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.ArcadeDir
import app.gamevault.core.ArcadePlatform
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
import dev.oneuiproject.oneui.R as OneUiR
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

// Pause/Resume/steer labels are literals until the integrator adds the
// doodlejump_* strings (spec §C7 item 9); the sim and layout never depend
// on them.
//
// Assumed FFI view (integrator-owned `gv_ffi/src/arcade.rs`, candidate
// sketch `DoodleJump { player_x: u16, player_y: u16, vy: i32,
// camera_y: u32, platforms: Vec<ArcadePlatform>, height: u32 }` with
// `ArcadePlatform { x: u16, y: u32, w: u16, kind: u8 }`):
// `player_x` is the centre permille (wraps), `player_y` is the centre
// permille from the screen top, `vy` is positive = rising, `camera_y` and
// platform `y` are absolute world permille (up positive from the start
// platform), `kind` 0 = normal, 1 = broken.

/**
 * The only snapshot fields the chrome (top bar, pills, steer controls,
 * result-sheet trigger) reads, projected by [doodleChromeState] and
 * deduplicated, so a 16 ms tick that changes none of them does not
 * recompose the screen root — only the board collects the full snapshot
 * flow (see [DoodleBoard]).
 */
private data class DoodleChrome(
    val score: UInt,
    val height: UInt,
    val platformCount: Int,
    val gameOver: Boolean,
)

private fun ArcadeSnapshot.doodleChromeState(): DoodleChrome {
    val view = view as? ArcadeView.DoodleJump
    return DoodleChrome(
        score = score,
        height = view?.height ?: score,
        platformCount = view?.platforms?.size ?: 0,
        gameOver = gameOver,
    )
}

@Composable
fun DoodleJumpScreen(vm: DoodleJumpViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val chromeFlow = remember(vm.snapshot) { vm.snapshot.map { it.doodleChromeState() }.distinctUntilChanged() }
    // remember{} around the initial read: evaluating vm.snapshot.value in
    // the argument would subscribe this root scope to the raw snapshot
    // flow and recompose it on every tick, defeating the projection.
    val chrome by chromeFlow.collectAsStateWithLifecycle(initialValue = remember(vm.snapshot) { vm.snapshot.value.doodleChromeState() })
    val paused by vm.isPaused.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val bestScore by vm.bestScore.collectAsStateWithLifecycle()
    val newBestScore by vm.newBestScore.collectAsStateWithLifecycle()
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
    // ticker would keep running (and the jumper falls) behind it:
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
    val height = chrome.height
    val platformCount = chrome.platformCount
    val enabled = !chrome.gameOver && !paused
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            localizedGameName(vm.setup.gameId, vm.setup.gameName),
            stringResource(R.string.doodlejump_caption_score_height, chrome.score.toInt(), height.toInt()),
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
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
            contentAlignment = Alignment.Center,
        ) {
            if (maxHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open): board
                // left as a tight square card (the logical field is square,
                // so a 3:4 card only wrapped it in empty bands), header/
                // controls in a side column.
                val boardWidth = minOf(maxWidth * 0.55f, maxHeight * (3f / 4f))
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        Modifier.width(boardWidth).aspectRatio(1f),
                        shape = RoundedCornerShape(Tokens.Radius.m),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        DoodleBoard(
                            vm.snapshot,
                            enabled,
                            onSteer = { vm.steerTo(it) },
                            onKey = { dir, pressed -> vm.key(dir, pressed) },
                            Modifier.fillMaxSize(),
                        )
                    }
                    Column(Modifier.weight(1f).widthIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.CenterVertically) {
                            ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                            ScorePill("$height", stringResource(R.string.doodlejump_height_label))
                            ScorePill("$platformCount", stringResource(R.string.doodlejump_platforms_label))
                        }
                        SteerControls(enabled, onKey = { dir, pressed -> vm.key(dir, pressed) })
                    }
                }
            } else {
                // Header/controls cap at 480dp independently of the board.
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    Row(Modifier.widthIn(max = 640.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                        ScorePill("$height", stringResource(R.string.doodlejump_height_label))
                        ScorePill("$platformCount", stringResource(R.string.doodlejump_platforms_label))
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        // Screen-fill (portrait): the surface fills the whole
                        // weight() slot; the Canvas stretches the logical
                        // permille field per-axis to match.
                        Surface(
                            Modifier.fillMaxSize(),
                            shape = RoundedCornerShape(Tokens.Radius.m),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            DoodleBoard(
                                vm.snapshot,
                                enabled,
                                onSteer = { vm.steerTo(it) },
                                onKey = { dir, pressed -> vm.key(dir, pressed) },
                                Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Box(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                        SteerControls(enabled, onKey = { dir, pressed -> vm.key(dir, pressed) })
                    }
                }
            }
        }
    }
    if (showResult) {
        // Endless height chase (the core never sets `won`): Score/Best
        // only, never a win title.
        ResultSheet(
            gameId = vm.setup.gameId,
            status = ResultStatus.GAME_OVER,
            titleOverride = if (newBestScore) stringResource(R.string.common_new_best_score) else stringResource(R.string.common_score_value, chrome.score.toInt()),
            line = resultLine ?: ResultLine.Record(R.string.result_score_best, chrome.score.toInt(), bestScore),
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
private fun SteerControls(
    enabled: Boolean,
    onKey: (ArcadeDir, Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HoldButton(OneUiR.drawable.ic_oui_arrow_left, ArcadeDir.LEFT, enabled, onKey)
        HoldButton(OneUiR.drawable.ic_oui_arrow_right, ArcadeDir.RIGHT, enabled, onKey)
    }
}

/** One 104x56dp pill steer button: the arrow [Icon] is centred in a Box
 *  with no padding, so the glyph cannot drift off-centre with font metrics
 *  the way a Text glyph did (the LiarsDice stepper fix). */
@Composable
private fun HoldButton(iconRes: Int, dir: ArcadeDir, enabled: Boolean, onKey: (ArcadeDir, Boolean) -> Unit) {
    val description = if (dir == ArcadeDir.LEFT) stringResource(R.string.doodlejump_a11y_steer_left) else stringResource(R.string.doodlejump_a11y_steer_right)
    val interactionSource = remember { MutableInteractionSource() }
    // Touch and keyboard activation already pulse through the interaction
    // collector (Press on down, Release on up), and clickable's onClick
    // fired a second true/false pair right after Release. TalkBack
    // activation emits no interactions, so onClick pulses only when no
    // interaction press preceded it. (The Press is emitted on down, well
    // before the up that triggers onClick, so the flag is settled by then.)
    var interactionPressSeen by remember { mutableStateOf(false) }
    LaunchedEffect(interactionSource, enabled) {
        if (!enabled) return@LaunchedEffect
        try {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        interactionPressSeen = true
                        onKey(dir, true)
                    }

                    is PressInteraction.Release -> onKey(dir, false)

                    is PressInteraction.Cancel -> {
                        interactionPressSeen = false
                        onKey(dir, false)
                    }
                }
            }
        } finally {
            interactionPressSeen = false
            onKey(dir, false)
        }
    }
    Box(
        Modifier.width(104.dp).height(56.dp)
            .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    if (!interactionPressSeen) {
                        onKey(dir, true)
                        onKey(dir, false)
                    }
                    interactionPressSeen = false
                },
            )
            .semantics {
                role = Role.Button
                contentDescription = description
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

@Composable
private fun DoodleBoard(
    snapshotFlow: StateFlow<ArcadeSnapshot>,
    enabled: Boolean,
    onSteer: (xPermille: Int) -> Unit,
    onKey: (ArcadeDir, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The board is the only collector of the full snapshot flow: every
    // tick recomposes this board (and its Canvas), never the chrome.
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    val view = snapshot.view as? ArcadeView.DoodleJump
    // Canvas (not Boxes): the board redraws every tick; the logical
    // permille field fills this surface under independent X/Y scales
    // (square in the landscape branch, stretched tall in portrait).
    // Reduce Motion (spec §C8): the jumper tilt is the only decoration, so
    // it is suppressed here; gameplay motion is untouched.
    val reduceMotion = LocalReduceMotion.current
    val focusRequester = remember { FocusRequester() }
    val boardDescription = boardSummary(snapshot.score.toInt(), view?.playerX?.toInt() ?: 500, view?.playerY?.toInt() ?: 980, view?.vy?.toInt() ?: 0, view?.cameraY?.toLong() ?: 0L, view?.platforms.orEmpty())
    val playerX = view?.playerX?.toInt() ?: 500
    val playerY = view?.playerY?.toInt() ?: 980
    val vy = view?.vy?.toInt() ?: 0
    val cameraY = view?.cameraY?.toLong() ?: 0L
    val platforms = view?.platforms.orEmpty()
    Box(
        modifier
            .focusRequester(focusRequester)
            .focusable()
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
                        onSteer(permilleX(offset.x, size.width, size.height))
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        onSteer(permilleX(change.position.x, size.width, size.height))
                    },
                )
            }
            .semantics(mergeDescendants = true) {
                contentDescription = boardDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            // Screen-fill: independent per-axis permille scales, no
            // letterbox. px() is X (scaleX), py() is Y (scaleY); radii
            // take the min scale so they stay round.
            val scaleX = size.width / 1000f
            val scaleY = size.height / 1000f
            val scaleMin = minOf(scaleX, scaleY)
            fun px(permille: Float) = permille * scaleX
            fun py(permille: Float) = permille * scaleY

            // Graph-paper sky over the whole surface.
            drawRect(
                brush = Brush.verticalGradient(
                    colors = SKY_COLORS,
                    startY = 0f,
                    endY = size.height,
                ),
                topLeft = Offset.Zero,
                size = size,
            )
            val gridColor = Color(0xFF9DB8C4).copy(alpha = 0.35f)
            var grid = 100f
            while (grid < 1000f) {
                drawLine(gridColor, Offset(px(grid), 0f), Offset(px(grid), size.height), strokeWidth = 1f)
                drawLine(gridColor, Offset(0f, py(grid)), Offset(size.width, py(grid)), strokeWidth = 1f)
                grid += 100f
            }

            // Platforms: screen-top permille = 1000 - (y - cameraY). Normal
            // platforms are green with a light top edge; broken ones are
            // brown with a crack (shape, not colour alone).
            val corner = CornerRadius(6.dp.toPx(), 6.dp.toPx())
            val crackStroke = 2.dp.toPx()
            val highlightInset = 3.dp.toPx()
            val thickness = 20f * scaleY
            for (platform in platforms) {
                val screenTop = 1000f - (platform.y.toLong() - cameraY).toFloat()
                if (screenTop < -20f || screenTop > 1020f) continue
                val x = platform.x.toInt().toFloat()
                val w = platform.w.toInt().toFloat()
                val broken = platform.kind.toInt() == 1
                drawRoundRect(
                    color = if (broken) Color(0xFFB07A45) else Color(0xFF53B879),
                    topLeft = Offset(px(x), py(screenTop)),
                    size = Size(w * scaleX, thickness),
                    cornerRadius = corner,
                )
                if (broken) {
                    val crackColor = Color(0xFF5D3A1A)
                    val midX = px(x + w * 0.5f)
                    val topY = py(screenTop)
                    drawLine(
                        crackColor,
                        Offset(midX - w * 0.18f * scaleX, topY + thickness * 0.15f),
                        Offset(midX + w * 0.05f * scaleX, topY + thickness * 0.55f),
                        strokeWidth = crackStroke,
                    )
                    drawLine(
                        crackColor,
                        Offset(midX + w * 0.05f * scaleX, topY + thickness * 0.55f),
                        Offset(midX + w * 0.22f * scaleX, topY + thickness * 0.9f),
                        strokeWidth = crackStroke,
                    )
                } else {
                    drawLine(
                        color = Color(0xFFB9F0CC),
                        start = Offset(px(x) + highlightInset, py(screenTop) + crackStroke),
                        end = Offset(px(x + w) - highlightInset, py(screenTop) + crackStroke),
                        strokeWidth = crackStroke,
                    )
                }
            }

            // Jumper: body + belly + eye + feet, tilted by velocity (UI
            // only). Drawn at -1000/0/+1000 permille offsets so the
            // wrap-around reads visually at the edges.
            val tilt = if (reduceMotion) 0f else (-vy / 1050f * 18f).coerceIn(-18f, 18f)
            for (offsetPermille in JUMPER_OFFSETS) {
                val cx = px(playerX + offsetPermille)
                if (cx < -60f * scaleX || cx > size.width + 60f * scaleX) continue
                val cy = py(playerY.toFloat())
                val r = 30f * scaleMin
                withTransform({ rotate(tilt, pivot = Offset(cx, cy)) }) {
                    drawOval(
                        color = Color(0xFF263238),
                        topLeft = Offset(cx - r * 0.75f, cy + r * 0.72f),
                        size = Size(r * 0.55f, r * 0.32f),
                    )
                    drawOval(
                        color = Color(0xFF263238),
                        topLeft = Offset(cx + r * 0.25f, cy + r * 0.72f),
                        size = Size(r * 0.55f, r * 0.32f),
                    )
                    drawCircle(color = Color(0xFFFFC247), radius = r, center = Offset(cx, cy))
                    drawOval(
                        color = Color(0xFFFFE3A3),
                        topLeft = Offset(cx - r * 0.55f, cy + r * 0.1f),
                        size = Size(r * 1.1f, r * 0.75f),
                    )
                    drawCircle(color = Color.White, radius = r * 0.34f, center = Offset(cx + r * 0.32f, cy - r * 0.3f))
                    drawCircle(color = Color(0xFF263238), radius = r * 0.17f, center = Offset(cx + r * 0.42f, cy - r * 0.3f))
                }
            }
        }
    }
}

/**
 * Permille x for a Canvas pixel x under the per-axis fill transform
 * (Breakout-style): pixel -> logical units via scaleX, logical -> permille.
 * The logical field is itself 0..1000 wide, so this is px/scaleX clamped.
 * [height] is kept for signature parity with the call sites; x is
 * independent of it now.
 */
private fun permilleX(pxValue: Float, width: Int, height: Int): Int {
    val scaleX = width / 1000f
    if (scaleX <= 0f) return 500
    return ((pxValue / scaleX) / 1000f * 1000f).roundToInt().coerceIn(0, 1000)
}

private val SKY_COLORS = listOf(Color(0xFFFDF6E3), Color(0xFFDFF3FF))
private val JUMPER_OFFSETS = floatArrayOf(-1000f, 0f, 1000f)

/** Coarse TalkBack summary: never a live region at 60 fps. */
@Composable
private fun boardSummary(
    score: Int,
    playerX: Int,
    playerY: Int,
    vy: Int,
    cameraY: Long,
    platforms: List<ArcadePlatform>,
): String {
    val where = when {
        playerY < 200 -> stringResource(R.string.doodlejump_a11y_pos_top)
        playerY < 400 -> stringResource(R.string.doodlejump_a11y_pos_upper_middle)
        playerY < 600 -> stringResource(R.string.doodlejump_a11y_pos_middle)
        playerY < 800 -> stringResource(R.string.doodlejump_a11y_pos_lower_middle)
        else -> stringResource(R.string.doodlejump_a11y_pos_bottom)
    }
    val motion = when {
        vy > 50 -> stringResource(R.string.doodlejump_a11y_motion_rising)
        vy < -50 -> stringResource(R.string.doodlejump_a11y_motion_falling)
        else -> stringResource(R.string.doodlejump_a11y_motion_hovering)
    }
    // Nearest platform below the jumper on screen (smallest screen-top
    // greater than the jumper), with wrap-aware horizontal offset.
    // Single pass, no Pair/list allocations per tick.
    var below: ArcadePlatform? = null
    var belowScreenTop = Long.MAX_VALUE
    for (platform in platforms) {
        val screenTop = 1000L - (platform.y.toLong() - cameraY)
        if (screenTop > playerY && screenTop < belowScreenTop) {
            below = platform
            belowScreenTop = screenTop
        }
    }
    val belowPlatform = below
    val belowText = when (belowPlatform) {
        null -> stringResource(R.string.doodlejump_a11y_no_platform_below)

        else -> {
            val centre = belowPlatform.x.toInt() + belowPlatform.w.toInt() / 2
            var dx = centre - playerX
            if (dx > 500) dx -= 1000
            if (dx < -500) dx += 1000
            val side = when {
                dx < -150 -> stringResource(R.string.doodlejump_a11y_side_left)
                dx > 150 -> stringResource(R.string.doodlejump_a11y_side_right)
                else -> stringResource(R.string.doodlejump_a11y_side_below_you)
            }
            stringResource(R.string.doodlejump_a11y_platform_side, side)
        }
    }
    return stringResource(R.string.doodlejump_a11y_summary, score, where, motion, belowText)
}
