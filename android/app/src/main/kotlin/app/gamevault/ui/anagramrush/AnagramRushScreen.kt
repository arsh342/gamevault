package app.gamevault.ui.anagramrush

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.ResultLine
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.RulesInfoButton
import app.gamevault.ui.components.TopBarControlPill
import app.gamevault.ui.components.TopBarPause
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The only snapshot fields the chrome (top bar, pills, controls enabled
 * state, result sheet) reads, projected by [anagramChromeState] and
 * deduplicated (the time pill reads whole seconds), so a tick that
 * changes none of them does not recompose the screen root — only the
 * board subtree collects the full snapshot flow (see [AnagramBoardHost]).
 */
private data class AnagramChrome(
    val score: UInt,
    val gameOver: Boolean,
    val hasView: Boolean,
    val timeLeftText: String,
    val solved: Int,
    val targetSolved: Int,
    val streak: Int,
    val hasEntry: Boolean,
    val answer: String,
)

private fun ArcadeSnapshot.anagramChromeState(): AnagramChrome {
    val board = view as? ArcadeView.AnagramRush
    return AnagramChrome(
        score = score,
        gameOver = gameOver,
        hasView = board != null,
        timeLeftText = board?.let { formatTimeLeft(it.timeLeftMs) } ?: "0:00",
        solved = board?.solved?.toInt() ?: 0,
        targetSolved = board?.targetSolved?.toInt() ?: 0,
        streak = board?.streak?.toInt() ?: 0,
        hasEntry = board?.entry?.isNotEmpty() ?: false,
        answer = board?.answer ?: "",
    )
}

@Composable
fun AnagramRushScreen(vm: AnagramRushViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val chromeFlow = remember(vm.snapshot) { vm.snapshot.map { it.anagramChromeState() }.distinctUntilChanged() }
    // remember{} around the initial read: evaluating vm.snapshot.value in
    // the argument would subscribe this root scope to the raw snapshot
    // flow and recompose it on every tick, defeating the projection.
    val chrome by chromeFlow.collectAsStateWithLifecycle(initialValue = remember(vm.snapshot) { vm.snapshot.value.anagramChromeState() })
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
    // countdown would keep running behind it: auto-pause on open and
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

    if (!chrome.hasView) {
        UnavailableBoard(onClose)
        return
    }
    val enabled = !chrome.gameOver && !paused
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        GameTopBar(
            localizedGameName(vm.setup.gameId, vm.setup.gameName),
            stringResource(R.string.anagramrush_caption_score_time, chrome.score, chrome.timeLeftText),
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
            Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()
                .padding(start = Tokens.Space.m, end = Tokens.Space.m, top = Tokens.Space.s, bottom = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (maxHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open): board
                // left, header/controls in a side column (Stackfall layout).
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        Modifier.weight(1f).fillMaxHeight(),
                        shape = RoundedCornerShape(Tokens.Radius.m),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        AnagramBoardHost(vm.snapshot, enabled, vm::input, Modifier.fillMaxSize())
                    }
                    Column(Modifier.widthIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.CenterVertically) {
                            ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                            ScorePill("${chrome.solved}/${chrome.targetSolved}", stringResource(R.string.anagramrush_caption_solved_label))
                            ScorePill(chrome.timeLeftText, stringResource(R.string.anagramrush_caption_time_label))
                            ScorePill("${chrome.streak}", stringResource(R.string.anagramrush_caption_streak_label))
                        }
                        AnagramControls(chrome.hasEntry, enabled, vm::input)
                    }
                }
            } else {
                // The board is a tile row, not a Canvas (§12 exception: nothing
                // moves between inputs except the countdown), so the stage
                // wraps its content and the columns cap at 480dp.
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    Row(Modifier.widthIn(max = 640.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        ScorePill("${chrome.score}", stringResource(R.string.common_score_label))
                        ScorePill("${chrome.solved}/${chrome.targetSolved}", stringResource(R.string.anagramrush_caption_solved_label))
                        ScorePill(chrome.timeLeftText, stringResource(R.string.anagramrush_caption_time_label))
                        ScorePill("${chrome.streak}", stringResource(R.string.anagramrush_caption_streak_label))
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Surface(
                            Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                            shape = RoundedCornerShape(Tokens.Radius.m),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            AnagramBoardHost(vm.snapshot, enabled, vm::input, Modifier.fillMaxWidth())
                        }
                    }
                    Box(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                        AnagramControls(chrome.hasEntry, enabled, vm::input)
                    }
                }
            }
        }
    }
    if (showResult) {
        // Score chase: Score/Best only, never a win title.
        ResultSheet(
            gameId = vm.setup.gameId,
            status = ResultStatus.GAME_OVER,
            titleOverride = if (newBestScore) stringResource(R.string.common_new_best_score) else stringResource(R.string.common_score_value_str, chrome.score),
            line = resultLine ?: if (chrome.answer.isNotEmpty()) {
                ResultLine.Record(
                    R.string.result_anagram_score_best_answer,
                    chrome.score.toInt(),
                    bestScore,
                    chrome.solved,
                    chrome.targetSolved,
                    chrome.answer.uppercase(),
                )
            } else {
                ResultLine.Record(R.string.result_anagram_score_best, chrome.score.toInt(), bestScore, chrome.solved, chrome.targetSolved)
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
private fun ScorePill(value: String, label: String) {
    Surface(shape = RoundedCornerShape(Tokens.Radius.m), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// Reduce Motion: no animations exist to disable — tiles swap statically
// between frames (§12).
@Composable
private fun AnagramBoardHost(
    snapshotFlow: StateFlow<ArcadeSnapshot>,
    enabled: Boolean,
    onAction: (ArcadeAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The board subtree is the only collector of the full snapshot flow:
    // tick publishes recompose this host (and the tiles), never the chrome.
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    val board = snapshot.view as? ArcadeView.AnagramRush ?: return
    AnagramBoard(board, enabled, onAction, modifier)
}

@Composable
private fun AnagramBoard(
    board: ArcadeView.AnagramRush,
    enabled: Boolean,
    onAction: (ArcadeAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val tactile = LocalTactileFeedback.current
    val boardDesc = boardDescription(board)
    Column(
        modifier
            .focusRequester(focusRequester)
            .focusable()
            .semantics { contentDescription = boardDesc }
            // onKeyEvent (bubble), not onPreviewKeyEvent: a preview handler
            // on this container would steal Enter/Space from a focused tile
            // (submitting instead of selecting it). Letters are unconsumed
            // by tiles and bubble up here; focused-tile activation is
            // consumed by the tile first.
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || !enabled) return@onKeyEvent false
                // Keyboard letters reverse-map to tiles: the first unused
                // tile showing that letter (§12).
                val letter = letterForKey(event.key)
                if (letter != null) {
                    val usedTiles = board.entryTiles.map { it.toInt() }.toSet()
                    val index = board.tiles.indices.firstOrNull { it !in usedTiles && board.tiles[it] == letter }
                    return@onKeyEvent if (index != null) {
                        // Letter taps have no VM outcome cue until submit
                        // solves/misses, so the key tap ticks here.
                        tactile.select()
                        onAction(ArcadeAction.TapCell(index.toUByte()))
                        true
                    } else {
                        false
                    }
                }
                when (event.key) {
                    Key.Enter, Key.NumPadEnter -> {
                        if (board.entry.isNotEmpty()) {
                            onAction(ArcadeAction.Press)
                            true
                        } else {
                            false
                        }
                    }

                    // Backspace re-taps the last entry tile, truncating it.
                    Key.Backspace -> {
                        val last = board.entryTiles.lastOrNull()
                        if (last != null) {
                            tactile.select()
                            onAction(ArcadeAction.TapCell(last.toUByte()))
                            true
                        } else {
                            false
                        }
                    }

                    Key.Escape -> {
                        tactile.select()
                        onAction(ArcadeAction.Direction(ArcadeDir.UP))
                        true
                    }

                    else -> false
                }
            }
            .padding(Tokens.Space.l),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.l, Alignment.CenterVertically),
    ) {
        EntryTray(board)
        TilesRow(board, enabled, focusRequester, onAction)
    }
}

@Composable
private fun EntryTray(board: ArcadeView.AnagramRush) {
    Row(
        Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (slot in 0 until board.wordLength.toInt()) {
            val letter = board.entry.getOrNull(slot)
            val filled = letter != null
            // Typed-letter pop: settle when this slot's letter changes.
            val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
            val slotPop = remember { Animatable(1f) }
            var prevSlotLetter by remember { mutableStateOf(letter) }
            LaunchedEffect(letter) {
                val wasLetter = prevSlotLetter
                prevSlotLetter = letter
                if (wasLetter != letter && !reduceMotionNow.value) {
                    slotPop.snapTo(0.7f)
                    slotPop.animateTo(1f, VaultMotion.piece())
                }
            }
            Box(
                Modifier.weight(1f).aspectRatio(1f)
                    .graphicsLayer {
                        scaleX = slotPop.value
                        scaleY = slotPop.value
                    }
                    .background(
                    if (filled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                    RoundedCornerShape(Tokens.Radius.m),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    letter?.uppercaseChar()?.toString() ?: "—",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (filled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TilesRow(
    board: ArcadeView.AnagramRush,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onAction: (ArcadeAction) -> Unit,
) {
    val tactile = LocalTactileFeedback.current
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    Row(
        Modifier.widthIn(max = 640.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        board.tiles.forEachIndexed { index, letter ->
            val usedAt = board.entryTiles.indexOf(index.toByte())
            val used = usedAt >= 0
            // Used/unused settle when the tile enters or leaves the entry.
            val tilePop = remember { Animatable(1f) }
            var prevUsed by remember { mutableStateOf(used) }
            LaunchedEffect(used) {
                val wasUsed = prevUsed
                prevUsed = used
                if (wasUsed != used && !reduceMotionNow.value) {
                    tilePop.snapTo(0.8f)
                    tilePop.animateTo(1f, VaultMotion.piece())
                }
            }
            val tileDesc = stringResource(
                if (used) R.string.anagramrush_a11y_letter_used else R.string.anagramrush_a11y_letter_unused,
                letter.uppercaseChar().toString(),
                index + 1,
            )
            // A used chip is dimmed AND carries its entry-order number
            // badge — shape/number, not colour alone (§12).
            Box(
                Modifier.weight(1f).aspectRatio(1f)
                    .graphicsLayer {
                        scaleX = tilePop.value
                        scaleY = tilePop.value
                    }
                    .background(
                    if (used) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.primaryContainer,
                    RoundedCornerShape(Tokens.Radius.m),
                ).clickable(enabled = enabled, role = Role.Button) {
                    tactile.select()
                    focusRequester.requestFocus()
                    onAction(ArcadeAction.TapCell(index.toUByte()))
                }.semantics {
                    contentDescription = tileDesc
                },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    letter.uppercaseChar().toString(),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (used) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimaryContainer,
                )
                if (used) {
                    Text(
                        "${usedAt + 1}",
                        Modifier.align(Alignment.TopEnd).padding(4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun AnagramControls(
    hasEntry: Boolean,
    enabled: Boolean,
    onAction: (ArcadeAction) -> Unit,
) {
    val clearEntryDesc = stringResource(R.string.anagramrush_a11y_clear_entry)
    val submitEntryDesc = stringResource(R.string.anagramrush_a11y_submit_entry)
    val skipWordDesc = stringResource(R.string.anagramrush_action_skip_word)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.CenterVertically) {
        VaultTonalButton(
            onClick = { onAction(ArcadeAction.Direction(ArcadeDir.UP)) },
            enabled = enabled && hasEntry,
            modifier = Modifier.weight(1f).heightIn(min = 56.dp).semantics { contentDescription = clearEntryDesc },
        ) { Text(stringResource(R.string.anagramrush_action_clear)) }
        VaultButton(
            onClick = { onAction(ArcadeAction.Press) },
            enabled = enabled && hasEntry,
            modifier = Modifier.weight(1.2f).heightIn(min = 56.dp).semantics { contentDescription = submitEntryDesc },
        ) { Text(stringResource(R.string.anagramrush_action_submit)) }
        VaultTonalButton(
            onClick = { onAction(ArcadeAction.Direction(ArcadeDir.DOWN)) },
            enabled = enabled,
            modifier = Modifier.weight(1f).heightIn(min = 56.dp).semantics { contentDescription = skipWordDesc },
        ) { Text(stringResource(R.string.anagramrush_action_skip_word), maxLines = 1) }
    }
}

private fun letterForKey(key: Key): Char? = when (key) {
    Key.A -> 'a'
    Key.B -> 'b'
    Key.C -> 'c'
    Key.D -> 'd'
    Key.E -> 'e'
    Key.F -> 'f'
    Key.G -> 'g'
    Key.H -> 'h'
    Key.I -> 'i'
    Key.J -> 'j'
    Key.K -> 'k'
    Key.L -> 'l'
    Key.M -> 'm'
    Key.N -> 'n'
    Key.O -> 'o'
    Key.P -> 'p'
    Key.Q -> 'q'
    Key.R -> 'r'
    Key.S -> 's'
    Key.T -> 't'
    Key.U -> 'u'
    Key.V -> 'v'
    Key.W -> 'w'
    Key.X -> 'x'
    Key.Y -> 'y'
    Key.Z -> 'z'
    else -> null
}

private fun formatTimeLeft(timeLeftMs: UInt): String {
    val totalSeconds = (timeLeftMs / 1000u).toInt()
    val seconds = (totalSeconds % 60).toString().padStart(2, '0')
    return "${totalSeconds / 60}:$seconds"
}

@Composable
private fun boardDescription(board: ArcadeView.AnagramRush): String {
    val seconds = (board.timeLeftMs / 1000u).toInt()
    // The current entry rides along: without it a TalkBack user focusing
    // the board hears the clock but not what they have typed so far.
    val entryText = if (board.entry.isEmpty()) {
        stringResource(R.string.anagramrush_a11y_entry_empty)
    } else {
        stringResource(R.string.anagramrush_a11y_entry, board.entry.uppercase())
    }
    return stringResource(
        R.string.anagramrush_a11y_board_description,
        board.wordLength.toInt(),
        board.solved.toInt(),
        board.targetSolved.toInt(),
        seconds,
        entryText,
    )
}
