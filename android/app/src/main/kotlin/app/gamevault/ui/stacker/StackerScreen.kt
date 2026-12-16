package app.gamevault.ui.stacker

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.ArcadeLayer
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
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultIconButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Stacker screen (wave-5 spec §5 + §C8), cloned from StackfallScreen's
 * anatomy: lifecycle pause, responsive BoxWithConstraints layout, one
 * Canvas board, HUD pills, delayed result sheet.
 *
 * Assumed view binding: `snapshot.view as ArcadeView.Stacker` with fields
 * `layers: List<ArcadeLayer{x,w}>`, `movingX/movingW: UShort`,
 * `movingDir: Byte`, `nextLayer/targetLayers/perfectStreak/lastResult: UByte`
 * (permille units; coordinator implements the FFI side).
 *
 * Reduce Motion: there are no pulses, pops, or shimmer to switch off —
 * blocks appear statically and the moving block's direction chevron (a
 * redundant cue; the block itself still moves, that is the gameplay) is
 * the only decorative motion cue suppressed under Reduce Motion.
 */
/**
 * The only snapshot fields the chrome (top bar, pills, controls, result
 * sheet) reads, projected by [stackerChromeState] and deduplicated, so a
 * 16 ms tick that moves only the sliding block does not recompose the
 * screen root — only the board subtree collects the full snapshot flow
 * (see [StackerBoardHost]).
 */
private data class StackerChrome(
    val score: UInt,
    val nextLayer: UByte,
    val targetLayers: UByte,
    val perfectStreak: UByte,
    val gameOver: Boolean,
    val layerCount: Int,
)

private fun ArcadeSnapshot.stackerChromeState(): StackerChrome {
    val stacker = view as? ArcadeView.Stacker
    return StackerChrome(
        score = score,
        nextLayer = stacker?.nextLayer ?: 1.toUByte(),
        targetLayers = stacker?.targetLayers ?: 15.toUByte(),
        perfectStreak = stacker?.perfectStreak ?: 0.toUByte(),
        gameOver = gameOver,
        layerCount = stacker?.layers?.size ?: 0,
    )
}

@Composable
fun StackerScreen(vm: StackerViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val chromeFlow = remember(vm.snapshot) { vm.snapshot.map { it.stackerChromeState() }.distinctUntilChanged() }
    // remember{} around the initial read: evaluating vm.snapshot.value in
    // the argument would subscribe this root scope to the raw snapshot
    // flow and recompose it on every tick, defeating the projection.
    val chrome by chromeFlow.collectAsStateWithLifecycle(initialValue = remember(vm.snapshot) { vm.snapshot.value.stackerChromeState() })
    val paused by vm.isPaused.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val bestScore by vm.bestScore.collectAsStateWithLifecycle()
    val newBestScore by vm.newBestScore.collectAsStateWithLifecycle()
    val reduceMotion = LocalReduceMotion.current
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
    val narrowWindow = LocalWindowInfo.current.containerDpSize.width < 300.dp
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        if (narrowWindow) {
            // At < 300dp wide the shared bar leaves the title column only
            // ~38dp between the back and actions pills, so the title and
            // score caption truncate mid-word. The narrow bar therefore
            // drops the visible title/caption entirely (back + actions
            // only; the header row below already carries Layer/Perfect/
            // Pause and the board semantics carry layer/score) and keeps
            // title+caption as semantics on the bar container.
            StackerNarrowTopBar(
                localizedGameName(vm.setup.gameId, vm.setup.gameName),
                stringResource(R.string.stacker_caption_score_layer, chrome.score.toInt(), chrome.nextLayer.toInt(), chrome.targetLayers.toInt()),
                onClose,
                vm::restart,
                onNewSetup,
                onRulesOpen,
                onRulesDismiss,
            )
        } else {
            GameTopBar(
                localizedGameName(vm.setup.gameId, vm.setup.gameName),
                stringResource(R.string.stacker_caption_score_layer, chrome.score.toInt(), chrome.nextLayer.toInt(), chrome.targetLayers.toInt()),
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
        }
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.s),
            contentAlignment = Alignment.Center,
        ) {
            if (narrowWindow) {
                // Narrow windows (< 300dp wide, e.g. 206dp): keep the stacked
                // portrait anatomy at any height instead of squeezing the
                // side column of the short-window row. The board is the
                // weighted child between the compact header row and the
                // unweighted controls, so the controls' height is reserved
                // first and Place always stays visible above the bottom;
                // the board flexes into what remains. Header pills and the
                // Pause/Resume button share the width equally and shrink
                // with ellipsis rather than overflowing.
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ScorePill(
                            "${chrome.score}",
                            stringResource(R.string.common_score_label),
                            modifier = Modifier.weight(1f),
                            compact = true,
                        )
                        ScorePill(
                            stringResource(R.string.stacker_layer_value, chrome.nextLayer.toInt(), chrome.targetLayers.toInt()),
                            stringResource(R.string.stacker_layer_label),
                            modifier = Modifier.weight(1f),
                            compact = true,
                        )
                        ScorePill(
                            chrome.perfectStreak.toInt().toString(),
                            stringResource(R.string.stacker_perfect_streak_label),
                            modifier = Modifier.weight(1f),
                            compact = true,
                        )
                        if (paused || !chrome.gameOver) {
                            TopBarPause(
                                paused = paused,
                                onPause = vm::pause,
                                onResume = vm::resume,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(
                                    horizontal = Tokens.Space.s,
                                    vertical = Tokens.Space.s,
                                ),
                            )
                        }
                    }
                    Surface(
                        Modifier.weight(1f).fillMaxWidth(),
                        shape = RoundedCornerShape(Tokens.Radius.m),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        StackerBoardHost(
                            snapshotFlow = vm.snapshot,
                            reduceMotion = reduceMotion,
                            enabled = enabled,
                            onPlace = vm::press,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    StackerControls(
                        enabled = enabled,
                        nextLayer = chrome.nextLayer,
                        onPlace = vm::press,
                        compact = true,
                    )
                }
            } else if (maxHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open): board
                // left at native aspect, header/controls in a side column.
                val boardWidth = minOf(maxWidth * 0.55f, maxHeight * (3f / 4f))
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        Modifier.width(boardWidth).aspectRatio(3f / 4f),
                        shape = RoundedCornerShape(Tokens.Radius.m),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        StackerBoardHost(
                            snapshotFlow = vm.snapshot,
                            reduceMotion = reduceMotion,
                            enabled = enabled,
                            onPlace = vm::press,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Column(Modifier.weight(1f).widthIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.CenterVertically) {
                            ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                            ScorePill(stringResource(R.string.stacker_layer_value, chrome.nextLayer.toInt(), chrome.targetLayers.toInt()), stringResource(R.string.stacker_layer_label))
                            ScorePill(chrome.perfectStreak.toInt().toString(), stringResource(R.string.stacker_perfect_streak_label))
                        }
                        if (narrowWindow && (paused || !chrome.gameOver)) {
                            TopBarPause(paused = paused, onPause = vm::pause, onResume = vm::resume, modifier = Modifier.fillMaxWidth())
                        }
                        StackerControls(enabled = enabled, nextLayer = chrome.nextLayer, onPlace = vm::press)
                    }
                }
            } else {
                // Portrait: the tower canvas takes the full available width
                // and every pixel of weighted height left after the compact
                // header/controls (no width cap, no fixed aspect starving it).
                // Captured here: maxWidth/maxHeight are BoxWithConstraintsScope
                // members and cannot be read from inside the ColumnScope below.
                val wideBoardWidth = minOf(maxWidth, maxHeight * 0.75f)
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                        ScorePill(stringResource(R.string.stacker_layer_value, chrome.nextLayer.toInt(), chrome.targetLayers.toInt()), stringResource(R.string.stacker_layer_label))
                        ScorePill(chrome.perfectStreak.toInt().toString(), stringResource(R.string.stacker_perfect_streak_label))
                        if (narrowWindow && (paused || !chrome.gameOver)) {
                            TopBarPause(paused = paused, onPause = vm::pause, onResume = vm::resume)
                        }
                    }
                    Surface(
                        Modifier.weight(1f).then(if (wide600) Modifier.width(wideBoardWidth) else Modifier.fillMaxWidth()),
                        shape = RoundedCornerShape(Tokens.Radius.m),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        StackerBoardHost(
                            snapshotFlow = vm.snapshot,
                            reduceMotion = reduceMotion,
                            enabled = enabled,
                            onPlace = vm::press,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    StackerControls(enabled = enabled, nextLayer = chrome.nextLayer, onPlace = vm::press)
                }
            }
        }
    }
    if (showResult) {
        // Endless score chase: Score/Best only, never a "You win!" title.
        ResultSheet(
            gameId = vm.setup.gameId,
            status = ResultStatus.GAME_OVER,
            titleOverride = if (newBestScore) stringResource(R.string.common_new_best_score) else stringResource(R.string.common_score_value, chrome.score.toInt()),
            line = resultLine ?: ResultLine.Record(R.string.result_score_best_layers, chrome.score.toInt(), bestScore, chrome.layerCount),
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

/**
 * Narrow-window top bar (< 300dp wide): back pill + actions pill only.
 * The visible title/caption column is dropped at this width — at 206dp
 * wide, back(48) + actions(104) + pads/gaps(16) leave it only 38dp, so
 * both lines truncated mid-word. The title and caption are kept for
 * screen readers as heading + content-description semantics on the bar
 * container (descendants not merged, so the back/restart/new-setup
 * buttons keep their own semantics and labels).
 */
@Composable
private fun StackerNarrowTopBar(
    title: String,
    caption: String,
    onClose: () -> Unit,
    onRestart: () -> Unit,
    onNewSetup: () -> Unit,
    onRulesOpen: () -> Unit,
    onRulesDismiss: () -> Unit,
) {
    val topBarDescription = stringResource(R.string.stacker_a11y_topbar, title, caption)
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(64.dp)
            .semantics {
                heading()
                contentDescription = topBarDescription
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 6.dp,
        ) {
            VaultIconButton(onClick = onClose, tonal = false, contentDescription = stringResource(R.string.back)) {
                Icon(
                    painterResource(dev.oneuiproject.oneui.R.drawable.ic_oui_back),
                    null,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 6.dp,
        ) {
            Row(Modifier.padding(4.dp)) {
                RulesInfoButton(onSheetOpen = onRulesOpen, onSheetDismiss = onRulesDismiss)
                VaultIconButton(onClick = onRestart, tonal = false, contentDescription = stringResource(R.string.restart)) {
                    Icon(
                        painterResource(dev.oneuiproject.oneui.R.drawable.ic_oui_restart),
                        null,
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                VaultIconButton(onClick = onNewSetup, tonal = false, contentDescription = stringResource(R.string.menu_new_setup)) {
                    Icon(
                        painterResource(R.drawable.ic_tune),
                        null,
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun ScorePill(value: String, label: String, modifier: Modifier = Modifier, compact: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(Tokens.Radius.m),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Column(
            Modifier.padding(
                horizontal = if (compact) Tokens.Space.s else Tokens.Space.m,
                vertical = if (compact) Tokens.Space.xs else Tokens.Space.s,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                value,
                style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = if (compact) 1 else Int.MAX_VALUE,
                softWrap = !compact,
                overflow = if (compact) TextOverflow.Ellipsis else TextOverflow.Clip,
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (compact) 1 else Int.MAX_VALUE,
                softWrap = !compact,
                overflow = if (compact) TextOverflow.Ellipsis else TextOverflow.Clip,
            )
        }
    }
}

@Composable
private fun StackerBoardHost(
    snapshotFlow: StateFlow<ArcadeSnapshot>,
    reduceMotion: Boolean,
    enabled: Boolean,
    onPlace: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The board subtree is the only collector of the full snapshot flow:
    // every tick recomposes this host (and the Canvas), never the chrome.
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    val stacker = snapshot.view as? ArcadeView.Stacker ?: return
    val layers = stacker.layers
    val movingX = stacker.movingX
    val movingW = stacker.movingW
    val movingDir = stacker.movingDir
    val dirWord = stringResource(if (movingDir < 0) R.string.stacker_a11y_dir_left else R.string.stacker_a11y_dir_right)
    val boardDescription = if (snapshot.gameOver) {
        stringResource(R.string.stacker_a11y_game_over, snapshot.score.toInt(), pluralStringResource(R.plurals.stacker_layers_stacked, layers.size, layers.size))
    } else {
        stringResource(R.string.stacker_a11y_layer_sliding, stacker.nextLayer.toInt(), stacker.targetLayers.toInt(), dirWord, movingW.toInt())
    }
    StackerBoard(
        layers = layers,
        movingX = movingX,
        movingW = movingW,
        movingDir = movingDir,
        lastResult = stacker.lastResult,
        showMoving = !snapshot.gameOver,
        reduceMotion = reduceMotion,
        enabled = enabled,
        boardDescription = boardDescription,
        onPlace = onPlace,
        modifier = modifier,
    )
}

@Composable
private fun StackerBoard(
    layers: List<ArcadeLayer>,
    movingX: UShort,
    movingW: UShort,
    movingDir: Byte,
    lastResult: UByte,
    showMoving: Boolean,
    reduceMotion: Boolean,
    enabled: Boolean,
    boardDescription: String,
    onPlace: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Canvas (not one Box per layer): the board redraws every tick.
    // Tap anywhere, Space/Enter/Up on the focused board, all place the block;
    // the board takes focus on first tap (spec §C8 keyboard).
    val focusRequester = remember { FocusRequester() }
    val movingColor = MaterialTheme.colorScheme.primary
    Box(
        modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Spacebar, Key.Enter, Key.DirectionUp -> {
                        if (enabled) onPlace()
                        true
                    }

                    else -> false
                }
            }
            .pointerInput(enabled) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    focusRequester.requestFocus()
                    if (enabled) onPlace()
                }
            }
            .semantics {
                role = Role.Button
                contentDescription = boardDescription
                if (!enabled) disabled()
                onClick {
                    if (enabled) {
                        onPlace()
                        true
                    } else {
                        false
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize().padding(3.dp)) {
            // Scrolling window of the last ~10 layers, anchored at the bottom
            // (top of a short stack sits low; the moving slot is on top).
            val slots = 10
            val slotH = size.height / slots
            val gapPx = slotH * 0.18f
            val blockH = slotH - gapPx
            val radius = 3.dp.toPx()
            val bottomIndex = if (showMoving) {
                maxOf(0, layers.size - (slots - 1))
            } else {
                maxOf(0, layers.size - slots)
            }
            for (index in layers.indices) {
                if (index < bottomIndex) continue
                val layer = layers[index]
                val slotFromBottom = (index - bottomIndex).toFloat()
                val xPx = layer.x.toFloat() / 1000f * size.width
                val wPx = layer.w.toFloat() / 1000f * size.width
                val yTop = size.height - (slotFromBottom + 1) * slotH + gapPx / 2
                drawRoundRect(
                    color = towerColor(index),
                    topLeft = Offset(xPx, yTop),
                    size = Size(wPx, blockH),
                    cornerRadius = CornerRadius(radius, radius),
                )
                if (index == layers.lastIndex && lastResult == 2.toUByte()) {
                    // Perfect mark: a shape, not colour alone.
                    drawCircle(
                        color = Color.White,
                        radius = blockH * 0.22f,
                        center = Offset(xPx + wPx / 2, yTop + blockH / 2),
                    )
                }
            }
            if (showMoving) {
                val slotFromBottom = (layers.size - bottomIndex).toFloat()
                val xPx = movingX.toFloat() / 1000f * size.width
                val wPx = movingW.toFloat() / 1000f * size.width
                val yTop = size.height - (slotFromBottom + 1) * slotH + gapPx / 2
                drawRoundRect(
                    color = movingColor,
                    topLeft = Offset(xPx, yTop),
                    size = Size(wPx, blockH),
                    cornerRadius = CornerRadius(radius, radius),
                )
                if (!reduceMotion) {
                    // Leading-edge chevron: direction cue beyond raw position.
                    val dirSign = if (movingDir < 0) -1f else 1f
                    val edgeX = if (movingDir < 0) xPx else xPx + wPx
                    val tipX = edgeX + dirSign * blockH * 0.35f
                    val midY = yTop + blockH / 2
                    val chevron = Path().apply {
                        moveTo(tipX, midY)
                        lineTo(tipX - dirSign * blockH * 0.5f, midY - blockH * 0.25f)
                        lineTo(tipX - dirSign * blockH * 0.5f, midY + blockH * 0.25f)
                        close()
                    }
                    drawPath(chevron, Color.White)
                }
            }
        }
        if (lastResult == 2.toUByte() && layers.isNotEmpty()) {
            Text(
                stringResource(R.string.stacker_perfect),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = Tokens.Space.s),
            )
        }
    }
}

@Composable
private fun StackerControls(
    enabled: Boolean,
    nextLayer: UByte,
    onPlace: () -> Unit,
    compact: Boolean = false,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s), verticalAlignment = Alignment.CenterVertically) {
        VaultButton(
            onClick = onPlace,
            enabled = enabled,
            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            contentPadding = if (compact) {
                PaddingValues(horizontal = Tokens.Space.s, vertical = Tokens.Space.s)
            } else {
                ButtonDefaults.ContentPadding
            },
        ) {
            if (compact) {
                Text(
                    stringResource(R.string.stacker_place_layer, nextLayer.toInt()),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(stringResource(R.string.stacker_place_layer, nextLayer.toInt()))
            }
        }
    }
}

private fun towerColor(layerIndex: Int): Color = when (layerIndex % 10) {
    1 -> Color(0xFFFFC247)
    2 -> Color(0xFF4B83E6)
    3 -> Color(0xFFEF6656)
    4 -> Color(0xFF53B879)
    5 -> Color(0xFFB17DDB)
    6 -> Color(0xFFE69C53)
    7 -> Color(0xFF8A9DAA)
    8 -> Color(0xFFE563B8)
    9 -> Color(0xFF2FD4C4)
    else -> Color(0xFF35B7D5)
}
