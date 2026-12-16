package app.gamevault.ui.whackamole

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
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
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.min

/**
 * The only snapshot fields the chrome (top bar, pills, result
 * sheet) reads, projected by [whackChromeState] and deduplicated, so a
 * tick that changes none of them (the time pill reads whole seconds) does
 * not recompose the screen root — only the board subtree collects the
 * full snapshot flow (see [WhackBoardHost]).
 */
private data class WhackChrome(
    val score: UInt,
    val won: Boolean,
    val gameOver: Boolean,
    val hasView: Boolean,
    val hits: Int,
    val targetHits: Int,
    val timeLeftText: String,
    val streak: Int,
    val emptyTaps: Int,
)

private fun ArcadeSnapshot.whackChromeState(): WhackChrome {
    val board = view as? ArcadeView.WhackAMole
    return WhackChrome(
        score = score,
        won = won,
        gameOver = gameOver,
        hasView = board != null,
        hits = board?.hits?.toInt() ?: 0,
        targetHits = board?.targetHits?.toInt() ?: 0,
        timeLeftText = board?.let { formatTimeLeft(it.timeLeftMs) } ?: "0:00",
        streak = board?.streak?.toInt() ?: 0,
        emptyTaps = board?.emptyTaps?.toInt() ?: 0,
    )
}

@Composable
fun WhackamoleScreen(vm: WhackamoleViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val chromeFlow = remember(vm.snapshot) { vm.snapshot.map { it.whackChromeState() }.distinctUntilChanged() }
    // remember{} around the initial read: evaluating vm.snapshot.value in
    // the argument would subscribe this root scope to the raw snapshot
    // flow and recompose it on every tick, defeating the projection.
    val chrome by chromeFlow.collectAsStateWithLifecycle(initialValue = remember(vm.snapshot) { vm.snapshot.value.whackChromeState() })
    val paused by vm.isPaused.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val bestScore by vm.bestScore.collectAsStateWithLifecycle()
    val newBestScore by vm.newBestScore.collectAsStateWithLifecycle()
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
    // countdown/moles would keep running behind it: auto-pause on open
    // and auto-resume on dismiss only when the game was running before
    // open and lifecycle has not paused meanwhile.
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

    val focusRequester = remember { FocusRequester() }
    if (!chrome.hasView) {
        UnavailableBoard(onClose)
        return
    }

    val enabled = !chrome.gameOver && !paused
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            localizedGameName(vm.setup.gameId, vm.setup.gameName),
            stringResource(R.string.whackamole_caption_score_time, chrome.score.toInt(), chrome.timeLeftText),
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
                // left at native (square) aspect, header in a side column.
                val boardWidth = minOf(maxWidth * 0.55f, maxHeight)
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
                        WhackBoardHost(vm.snapshot, enabled, focusRequester, vm::input, Modifier.fillMaxSize())
                    }
                    Column(Modifier.weight(1f).widthIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.CenterVertically) {
                            ScorePill(stringResource(R.string.whackamole_hits_value, chrome.hits, chrome.targetHits), stringResource(R.string.whackamole_hits_label))
                            ScorePill(chrome.timeLeftText, stringResource(R.string.whackamole_time_label))
                            ScorePill(chrome.streak.toString(), stringResource(R.string.whackamole_streak_label))
                        }
                    }
                }
            } else {
                // Header row caps at 640dp independently of the board. There
                // is no control row under the board any more (tap a hole
                // directly), so the weighted board takes the freed height.
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    Row(Modifier.widthIn(max = 640.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        ScorePill(stringResource(R.string.whackamole_hits_value, chrome.hits, chrome.targetHits), stringResource(R.string.whackamole_hits_label))
                        ScorePill(chrome.timeLeftText, stringResource(R.string.whackamole_time_label))
                        ScorePill(chrome.streak.toString(), stringResource(R.string.whackamole_streak_label))
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        // Screen-fill (portrait): the surface fills the whole
                        // weight() slot; the Canvas divides it into per-axis
                        // thirds (cellW x cellH) instead of a square letterbox.
                        Surface(
                            Modifier.fillMaxSize(),
                            shape = RoundedCornerShape(Tokens.Radius.m),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            WhackBoardHost(vm.snapshot, enabled, focusRequester, vm::input, Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }
    if (showResult) {
        // Reaching the target hits before the clock is a legit win (the
        // core sets `won` only then); running the clock out is a score
        // chase — Score/Best, never a win or defeat title.
        ResultSheet(
            gameId = vm.setup.gameId,
            status = if (chrome.won) ResultStatus.WON else ResultStatus.GAME_OVER,
            titleOverride = if (chrome.won) {
                null
            } else if (newBestScore) {
                stringResource(R.string.common_new_best_score)
            } else {
                stringResource(R.string.common_score_value, chrome.score.toInt())
            },
            line = resultLine ?: ResultLine.Record(
                R.string.result_whack_score_best_hits_taps,
                chrome.score.toInt(),
                bestScore,
                chrome.hits,
                chrome.targetHits,
                chrome.emptyTaps,
            ),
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
private fun WhackBoardHost(
    snapshotFlow: StateFlow<ArcadeSnapshot>,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onAction: (ArcadeAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The board subtree is the only collector of the full snapshot flow:
    // every tick recomposes this host (and the Canvas), never the chrome.
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    val board = snapshot.view as? ArcadeView.WhackAMole ?: return
    WhackBoard(board, enabled, focusRequester, onAction, modifier)
}

@Composable
private fun WhackBoard(
    board: ArcadeView.WhackAMole,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onAction: (ArcadeAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Canvas (not 9 Boxes): the board redraws every tick as moles spawn,
    // expire and shrink. Moles are shape-coded, not colour-only: normal
    // moles are plain brown with ears, golden moles are amber with a star
    // notch above the head; ttl_permille drives only the rise animation.
    // Reduce Motion: moles appear at full height with no rise animation.
    // No cursor rectangle or mole timer ring is drawn: the selected cell
    // still exists in core state for keyboard/DPad + TalkBack ("Selected
    // <pos>" in boardDescription), but has no visual marker per owner.
    val reduceMotion = LocalReduceMotion.current
    val hitRingColor = MaterialTheme.colorScheme.primary
    val missColor = MaterialTheme.colorScheme.error
    val description = boardDescription(board)
    // Reused star path: reset and rebuilt per golden mole instead of
    // allocating a fresh native Path per mole per tick.
    val starPath = remember { Path() }
    Canvas(
        modifier
            .padding(3.dp)
            .focusRequester(focusRequester)
            .focusable()
            .semantics { contentDescription = description }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionUp, Key.W -> {
                        onAction(ArcadeAction.Direction(ArcadeDir.UP))
                        true
                    }

                    Key.DirectionDown, Key.S -> {
                        onAction(ArcadeAction.Direction(ArcadeDir.DOWN))
                        true
                    }

                    Key.DirectionLeft, Key.A -> {
                        onAction(ArcadeAction.Direction(ArcadeDir.LEFT))
                        true
                    }

                    Key.DirectionRight, Key.D -> {
                        onAction(ArcadeAction.Direction(ArcadeDir.RIGHT))
                        true
                    }

                    Key.Spacebar, Key.Enter, Key.NumPadEnter -> {
                        onAction(ArcadeAction.Press)
                        true
                    }

                    else -> false
                }
            }
            .pointerInput(enabled, focusRequester) {
                if (!enabled) return@pointerInput
                // Fire on press (finger down), not on tap-up: moles expire
                // fast, and waiting for release cost the player the tap.
                detectTapGestures(onPress = { offset ->
                    // Per-axis thirds of the filled surface (same transform
                    // as drawing, no letterbox offsets): col from x/cellW,
                    // row from y/cellH. Still press-on-down, not tap-up.
                    val cellW = size.width / 3f
                    val cellH = size.height / 3f
                    if (cellW <= 0f || cellH <= 0f) return@detectTapGestures
                    val col = (offset.x / cellW).toInt().coerceIn(0, 2)
                    val row = (offset.y / cellH).toInt().coerceIn(0, 2)
                    onAction(ArcadeAction.TapCell((row * 3 + col).toUByte()))
                    runCatching { focusRequester.requestFocus() }
                })
            },
    ) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        // Screen-fill: per-axis cell thirds, no letterbox. Round things
        // (mole/hit-marker radii) take cellMin so they stay round on a tall field.
        val cellW = size.width / 3f
        val cellH = size.height / 3f
        val cellMin = min(cellW, cellH)
        val lastTapCell = board.lastTapCell.toInt()
        val lastTapResult = board.lastTapResult.toInt()
        for (index in 0 until 9) {
            val row = index / 3
            val col = index % 3
            val cx = (col + 0.5f) * cellW
            val cy = (row + 0.5f) * cellH
            val holeTopLeft = Offset(cx - cellW * 0.34f, cy - cellH * 0.02f)
            val holeSize = Size(cellW * 0.68f, cellH * 0.34f)
            // The hole every cell shows, mole or not.
            drawOval(color = HOLE_COLOR, topLeft = holeTopLeft, size = holeSize)

            val value = board.cells.getOrElse(index) { 0.toByte() }.toInt()
            if (value == 1 || value == 2) {
                val golden = value == 2
                val remaining = board.ttlPermille.getOrElse(index) { 0.toUShort() }.toInt().coerceIn(0, 1000)
                // Rise from the hole over the first quarter of the mole's
                // life; Reduce Motion shows the mole at full height at once.
                val rise = if (reduceMotion) 1f else ((1000 - remaining) / 250f).coerceIn(0f, 1f)
                if (rise > 0f) {
                    val radius = cellMin * 0.26f * rise
                    val bodyCenter = Offset(cx, cy - radius * 0.75f)
                    val bodyColor = if (golden) GOLDEN_COLOR else MOLE_COLOR
                    // Ears first, so the head circle overlaps their bases.
                    drawCircle(bodyColor, radius * 0.36f, Offset(cx - radius * 0.62f, bodyCenter.y - radius * 0.72f))
                    drawCircle(bodyColor, radius * 0.36f, Offset(cx + radius * 0.62f, bodyCenter.y - radius * 0.72f))
                    drawCircle(bodyColor, radius, bodyCenter)
                    // Eyes.
                    drawCircle(DARK_COLOR, radius * 0.11f, Offset(cx - radius * 0.34f, bodyCenter.y - radius * 0.05f))
                    drawCircle(DARK_COLOR, radius * 0.11f, Offset(cx + radius * 0.34f, bodyCenter.y - radius * 0.05f))
                    if (golden) {
                        // Star notch: a filled diamond above the head,
                        // a shape cue on top of the amber colour.
                        starPath.reset()
                        starPath.apply {
                            moveTo(cx, bodyCenter.y - radius * 1.55f)
                            lineTo(cx + radius * 0.45f, bodyCenter.y - radius * 1.05f)
                            lineTo(cx, bodyCenter.y - radius * 0.55f)
                            lineTo(cx - radius * 0.45f, bodyCenter.y - radius * 1.05f)
                            close()
                        }
                        drawPath(starPath, DARK_COLOR)
                    }
                }
            }

            // Last-tap feedback marker (not a timer): a cross for an empty
            // tap, a ring for a hit. Sized by cellMin so the cross stays
            // symmetric and the ring round.
            if (index == lastTapCell && lastTapResult != 0) {
                if (lastTapResult == 3) {
                    val d = cellMin * 0.16f
                    val stroke = 3.dp.toPx()
                    drawLine(missColor, Offset(cx - d, cy - d), Offset(cx + d, cy + d), strokeWidth = stroke)
                    drawLine(missColor, Offset(cx + d, cy - d), Offset(cx - d, cy + d), strokeWidth = stroke)
                } else {
                    drawCircle(hitRingColor, cellMin * 0.36f, Offset(cx, cy), style = Stroke(width = 3.dp.toPx()))
                }
            }
        }
    }
}

private val HOLE_COLOR = Color(0xFF4A3423)
private val MOLE_COLOR = Color(0xFF8A5A33)
private val GOLDEN_COLOR = Color(0xFFFFC247)
private val DARK_COLOR = Color(0xFF2E2118)

private fun formatTimeLeft(timeLeftMs: UInt): String {
    val totalSeconds = (timeLeftMs / 1000u).toInt()
    val seconds = (totalSeconds % 60).toString().padStart(2, '0')
    return "${totalSeconds / 60}:$seconds"
}

@Composable
private fun positionWord(index: Int): String {
    val row = index / 3
    val col = index % 3
    if (index == 4) return stringResource(R.string.whackamole_pos_centre)
    val vertical = stringResource(
        when (row) {
            0 -> R.string.whackamole_pos_top
            1 -> R.string.whackamole_pos_middle
            else -> R.string.whackamole_pos_bottom
        },
    )
    val horizontal = stringResource(
        when (col) {
            0 -> R.string.whackamole_pos_left
            1 -> R.string.whackamole_pos_centre
            else -> R.string.whackamole_pos_right
        },
    )
    return stringResource(R.string.whackamole_pos_combined, vertical, horizontal)
}

@Composable
private fun boardDescription(board: ArcadeView.WhackAMole): String {
    val seconds = (board.timeLeftMs / 1000u).toInt()
    val progress = pluralStringResource(R.plurals.whackamole_seconds_left, seconds, board.hits.toInt(), board.targetHits.toInt(), seconds)
    val moles = board.cells.toList().mapIndexedNotNull { index, value ->
        when (value.toInt()) {
            1 -> stringResource(R.string.whackamole_a11y_mole, positionWord(index))
            2 -> stringResource(R.string.whackamole_a11y_golden_mole, positionWord(index))
            else -> null
        }
    }
    // The keyboard/TalkBack cursor position rides along: without it the
    // description says where the moles are but not which hole is armed.
    val selected = stringResource(R.string.whackamole_a11y_selected, positionWord(board.selectedCell.toInt().coerceIn(0, 8)))
    if (moles.isEmpty()) return stringResource(R.string.whackamole_a11y_no_moles, progress, selected)
    return stringResource(R.string.whackamole_a11y_moles, moles.joinToString(", "), progress, selected)
}
