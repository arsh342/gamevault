package app.gamevault.ui.reactionsprint

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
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
import app.gamevault.core.ArcadeAction
import app.gamevault.core.ArcadeSnapshot
import app.gamevault.core.ArcadeView
import app.gamevault.core.ReactionPhase
import app.gamevault.feedback.Feedback
import app.gamevault.ui.components.GameTopBar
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

// Reduce Motion: there is deliberately no pulse/scale animation on the Go
// flash (the colour+text swap is the stimulus, and animating it would corrupt
// the measured reaction time), so there is no motion to switch off here.

/**
 * The only snapshot fields the chrome (top bar, pills, result
 * sheet) reads, projected by [reactionChromeState] and deduplicated, so a
 * tick that changes none of them does not recompose the screen root —
 * only the board collects the full snapshot flow (see [ReactionBoard]).
 */
private data class ReactionChrome(
    val score: UInt,
    val gameOver: Boolean,
    val hasView: Boolean,
    val round: UByte?,
    val totalRounds: UByte?,
    val bestReactionMs: UInt?,
)

private fun ArcadeSnapshot.reactionChromeState(): ReactionChrome {
    val rview = view as? ArcadeView.ReactionSprint
    return ReactionChrome(
        score = score,
        gameOver = gameOver,
        hasView = rview != null,
        round = rview?.round,
        totalRounds = rview?.totalRounds,
        bestReactionMs = rview?.bestReactionMs,
    )
}

@Composable
fun ReactionSprintScreen(vm: ReactionSprintViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val chromeFlow = remember(vm.snapshot) { vm.snapshot.map { it.reactionChromeState() }.distinctUntilChanged() }
    // remember{} around the initial read: evaluating vm.snapshot.value in
    // the argument would subscribe this root scope to the raw snapshot
    // flow and recompose it on every tick, defeating the projection.
    val chrome by chromeFlow.collectAsStateWithLifecycle(initialValue = remember(vm.snapshot) { vm.snapshot.value.reactionChromeState() })
    val paused by vm.isPaused.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val bestScore by vm.bestScore.collectAsStateWithLifecycle()
    val newBestScore by vm.newBestScore.collectAsStateWithLifecycle()
    val hostView = LocalView.current
    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, hostView) }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    var showResult by remember { mutableStateOf(false) }
    // Only auto-resume when the pause came from the lifecycle (background),
    // never override a pause the player chose themselves.
    var lifecyclePaused by remember { mutableStateOf(false) }
    val pausedNow by rememberUpdatedState(paused)
    // The rules sheet is modal but the activity stays STARTED, so the
    // round clock would keep running behind it: auto-pause on open and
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
    val caption = if (chrome.hasView) {
        stringResource(
            R.string.reactionsprint_caption_score_round,
            chrome.score.toInt(),
            chrome.round?.toInt() ?: 0,
            chrome.totalRounds?.toInt() ?: 0,
        )
    } else {
        stringResource(R.string.common_score_value, chrome.score.toInt())
    }
    val controlsEnabled = !chrome.gameOver && !paused
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(localizedGameName(vm.setup.gameId, vm.setup.gameName), caption, onClose, vm::restart, onNewSetup, actions = {
            TopBarControlPill(onRestart = vm::restart, onNewSetup = onNewSetup) {
                RulesInfoButton(onSheetOpen = onRulesOpen, onSheetDismiss = onRulesDismiss)
                if (paused || !chrome.gameOver) {
                    TopBarPause(paused = paused, onPause = vm::pause, onResume = vm::resume)
                }
            }
        })
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
            contentAlignment = Alignment.Center,
        ) {
            if (maxHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open): board
                // left, header/controls in a side column (Stackfall layout).
                val boardWidth = minOf(maxWidth * 0.55f, maxHeight * (4f / 3f))
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        Modifier.width(boardWidth).aspectRatio(4f / 3f),
                        shape = RoundedCornerShape(Tokens.Radius.m),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        ReactionBoard(vm.snapshot, controlsEnabled, { vm.input(ArcadeAction.Press) }, Modifier.fillMaxSize())
                    }
                    Column(Modifier.weight(1f).widthIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.CenterVertically) {
                            RoundPill(chrome.round, chrome.totalRounds)
                            BestPill(chrome.bestReactionMs)
                            ScorePill(chrome.score.toString(), stringResource(R.string.common_score_label))
                        }
                    }
                }
            } else {
                // Header caps at 480dp independently of the board width.
                // The board itself has no core aspect need (phase colour +
                // centred text/disc), so its weight(1f) Surface fills the
                // whole slot below the header row to the bottom of the
                // padded area — tapping anywhere on it is the reaction
                // press, so there is no bottom tap button (or dead band
                // where one was).
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    Row(Modifier.widthIn(max = 640.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        RoundPill(chrome.round, chrome.totalRounds)
                        BestPill(chrome.bestReactionMs)
                        ScorePill(chrome.score.toString(), stringResource(R.string.common_score_label))
                    }
                    Surface(
                        Modifier.weight(1f).fillMaxWidth(),
                        shape = RoundedCornerShape(Tokens.Radius.m),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        ReactionBoard(vm.snapshot, controlsEnabled, { vm.input(ArcadeAction.Press) }, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
    if (showResult) {
        val bestMs = chrome.bestReactionMs
        // Score chase (finishing all rounds is always a win in the core):
        // never a win title — Score, or New best score! on a new record.
        ResultSheet(
            gameId = vm.setup.gameId,
            status = ResultStatus.GAME_OVER,
            titleOverride = if (newBestScore) {
                stringResource(R.string.common_new_best_score)
            } else {
                stringResource(R.string.common_score_value, chrome.score.toInt())
            },
            line = resultLine ?: if (bestMs != null) {
                ResultLine.Record(R.string.result_reaction_score_best_ms, chrome.score.toInt(), bestScore, bestMs.toInt())
            } else {
                ResultLine.Record(R.string.result_score_best, chrome.score.toInt(), bestScore)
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

@Composable
private fun RoundPill(round: UByte?, totalRounds: UByte?) {
    ScorePill(
        if (round != null && totalRounds != null) {
            stringResource(R.string.reactionsprint_round_value, round.toInt(), totalRounds.toInt())
        } else {
            "—"
        },
        stringResource(R.string.reactionsprint_label_round),
    )
}

@Composable
private fun BestPill(best: UInt?) {
    ScorePill(
        if (best != null) stringResource(R.string.reactionsprint_ms_value, best.toInt()) else "—",
        stringResource(R.string.reactionsprint_label_best),
    )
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
private fun ReactionBoard(
    snapshotFlow: StateFlow<ArcadeSnapshot>,
    enabled: Boolean,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The board is the only collector of the full snapshot flow: phase
    // changes recompose this board, never the chrome.
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    val rview = snapshot.view as? ArcadeView.ReactionSprint
    val focusRequester = remember { FocusRequester() }
    val phase = rview?.phase ?: ReactionPhase.WAITING
    val lastReaction = rview?.lastReactionMs
    val best = rview?.bestReactionMs
    // Phase is never carried by colour alone: each phase also swaps its text
    // (and the board's spoken description follows the phase).
    val description = when (phase) {
        ReactionPhase.WAITING -> stringResource(R.string.reactionsprint_a11y_waiting)

        ReactionPhase.GO -> stringResource(R.string.reactionsprint_a11y_tap_now)

        ReactionPhase.RESULT -> if (lastReaction != null) {
            stringResource(R.string.reactionsprint_a11y_reaction_ms, lastReaction.toInt())
        } else {
            stringResource(R.string.reactionsprint_too_soon)
        }

        ReactionPhase.DONE -> stringResource(R.string.reactionsprint_a11y_done)
    }
    val background = when (phase) {
        ReactionPhase.WAITING -> Color(0xFFFFC247)

        // amber
        ReactionPhase.GO -> Color(0xFF53B879)

        // green
        ReactionPhase.RESULT, ReactionPhase.DONE -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val foreground = if (phase == ReactionPhase.RESULT || phase == ReactionPhase.DONE) {
        MaterialTheme.colorScheme.onSurface
    } else {
        Color(0xFF1F1F1F)
    }
    Box(
        modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Spacebar, Key.Enter -> {
                        if (enabled) onPress()
                        true
                    }

                    else -> false
                }
            }
            // The board Surface is the tap target, anywhere on it.
            .pointerInput(enabled) {
                awaitEachGesture {
                    // Consume the down so no ancestor/sibling gesture can
                    // also act on this tap.
                    awaitFirstDown().consume()
                    if (enabled) {
                        focusRequester.requestFocus()
                        onPress()
                    }
                }
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = description
                // TalkBack double-tap activation (the board claims Button
                // role, so it must actually be activatable).
                onClick {
                    if (enabled) {
                        onPress()
                        true
                    } else {
                        false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(background)
            // Static centre disc: a shape cue alongside the colour swap.
            if (phase == ReactionPhase.WAITING || phase == ReactionPhase.GO) {
                drawCircle(
                    color = foreground.copy(alpha = 0.15f),
                    radius = size.minDimension * 0.18f,
                )
            }
        }
        Column(
            Modifier.padding(Tokens.Space.m),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            when (phase) {
                ReactionPhase.WAITING -> {
                    Text(stringResource(R.string.reactionsprint_waiting), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = foreground)
                    if (rview != null) {
                        Text(
                            stringResource(
                                R.string.reactionsprint_round_of,
                                rview.round.toInt(),
                                rview.totalRounds.toInt(),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = foreground,
                        )
                    }
                }

                ReactionPhase.GO -> {
                    Text(stringResource(R.string.reactionsprint_tap_exclaim), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = foreground)
                    Text(stringResource(R.string.reactionsprint_now), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = foreground)
                }

                ReactionPhase.RESULT -> {
                    if (lastReaction != null) {
                        Text(
                            stringResource(R.string.reactionsprint_ms_value, lastReaction.toInt()),
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold,
                            color = foreground,
                        )
                    } else {
                        Text(stringResource(R.string.reactionsprint_too_soon), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = foreground)
                    }
                    if (best != null) {
                        Text(
                            stringResource(R.string.reactionsprint_best_ms, best.toInt()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                ReactionPhase.DONE -> {
                    Text(stringResource(R.string.reactionsprint_done_exclaim), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = foreground)
                    if (best != null) {
                        Text(
                            stringResource(
                                R.string.reactionsprint_done_best_points,
                                best.toInt(),
                                snapshot.score.toInt(),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
