package app.gamevault.ui.puzzle.sudoku

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.PuzzleAction
import app.gamevault.core.PuzzleLevel
import app.gamevault.core.PuzzleSnapshot
import app.gamevault.core.PuzzleStatus
import app.gamevault.core.PuzzleView
import app.gamevault.feedback.Feedback
import app.gamevault.ui.GameSetup
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.PuzzleResultSheet
import app.gamevault.ui.components.RulesInfoButton
import app.gamevault.ui.components.TopBarControlPill
import app.gamevault.ui.components.TopBarPause
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTextButton
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.puzzle.PuzzleViewModel
import app.gamevault.ui.puzzle.SudokuLogic
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SudokuScreen(
    vm: PuzzleViewModel,
    setup: GameSetup,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val errorText = error?.let { stringResource(it.resId, *it.args.toTypedArray()) }
    val lastRecord by vm.lastRecord.collectAsStateWithLifecycle()
    var selected by remember { mutableIntStateOf(-1) }
    var notesMode by remember { mutableStateOf(false) }
    var showResult by remember { mutableStateOf(false) }
    // Rules sheet pause uses the MANUAL origin, not pauseAuto(): AUTO is
    // reserved for the lifecycle observer (ON_PAUSE/ON_RESUME), whose
    // resumeAuto() must not resume the game behind the still-open sheet
    // after a background/foreground cycle. Manual resume on dismiss
    // restores PLAYING only when the puzzle was PLAYING at open (a manual
    // pause before open is never undone).
    var rulesWasRunning by remember { mutableStateOf(false) }
    val onRulesOpen: () -> Unit = {
        rulesWasRunning = snapshot?.status == PuzzleStatus.PLAYING
        if (rulesWasRunning) vm.pause()
    }
    val onRulesDismiss: () -> Unit = {
        if (rulesWasRunning) vm.resume()
        rulesWasRunning = false
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    // Cell selection is screen-local (digit entry is cued by the VM
    // outcome, notes toggle/pause are shared buttons with their own tick).
    val tactile = LocalTactileFeedback.current

    LaunchedEffect(vm) {
        vm.feedback.collect { event -> feedback.play(event, view) }
    }
    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> vm.resumeAuto()
                Lifecycle.Event.ON_PAUSE -> vm.pauseAuto()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(snapshot?.status, snapshot?.revision) {
        if (snapshot?.status == PuzzleStatus.WON || snapshot?.status == PuzzleStatus.LOST) {
            delay(350)
            showResult = true
        } else {
            showResult = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.sudoku_caption_level, sudokuLevelLabel(setup.puzzleLevel)),
            onClose = onClose,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
            actions = {
                TopBarControlPill(onRestart = vm::restart, onNewSetup = onNewSetup) {
                    RulesInfoButton(onSheetOpen = onRulesOpen, onSheetDismiss = onRulesDismiss)
                    TopBarPause(
                        paused = snapshot?.status == PuzzleStatus.PAUSED,
                        onPause = vm::pause,
                        onResume = vm::resume,
                        enabled = snapshot?.status == PuzzleStatus.PLAYING ||
                            snapshot?.status == PuzzleStatus.PAUSED,
                    )
                }
            },
        )

        val loaded = snapshot
        if (loaded == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(errorText ?: stringResource(R.string.sudoku_preparing))
            }
        } else {
            val state = loaded
            LaunchedEffect(state.moves, state.status) { if (state.moves == 0u) selected = -1 }
            val board = state.view as? PuzzleView.Sudoku
            if (state.status == PuzzleStatus.PAUSED) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(stringResource(R.string.sudoku_paused_title), style = MaterialTheme.typography.headlineSmall)
                    }
                }
            } else if (board != null) {
                BoxWithConstraints(
                    Modifier.weight(1f).fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(horizontal = 12.dp),
                ) {
                    val digitEnabled = selected >= 0 && state.status == PuzzleStatus.PLAYING &&
                        !board.givens.getOrElse(selected) { false }
                    val digitAction: (Int) -> Unit = { digit ->
                        if (selected >= 0) {
                            val row = (selected / 9).toUByte()
                            val col = (selected % 9).toUByte()
                            vm.act(
                                if (notesMode) {
                                    PuzzleAction.SudokuToggleNote(row, col, digit.toUByte())
                                } else {
                                    PuzzleAction.SudokuEnter(row, col, digit.toUByte())
                                },
                            )
                        }
                    }
                    // Side-by-side only when the width affords it: tall
                    // windows need >=600.dp, short windows need the 300.dp
                    // side column + a 280.dp minimum board (>=580.dp).
                    // Narrow short windows use the stacked layout below —
                    // the unweighted side column starved the board there.
                    // Vertical padding (8.dp top/bottom; 4.dp in compact
                    // portrait) is applied inside each branch below, so the
                    // wide thresholds use the same effective height as the
                    // previous outer padding (maxHeight - 16.dp).
                    val contentHeight = (maxHeight - 16.dp).coerceAtLeast(0.dp)
                    val useWide = (maxWidth >= 600.dp && contentHeight >= 520.dp) ||
                        (contentHeight < 520.dp && maxWidth >= 580.dp)
                    val compactPortrait = !useWide && contentHeight < 520.dp
                    // Pad-bottom wins only when its centred square board
                    // beats the side-column board (tall wide windows:
                    // tablet portrait, foldable); height-bound wide
                    // windows keep the side pad, whose board is larger.
                    val usePadBottom = useWide && contentHeight >= 640.dp &&
                        minOf(maxWidth, contentHeight - 192.dp) >
                        minOf((maxWidth - 316.dp).coerceAtLeast(0.dp), contentHeight, 600.dp)
                    val sideColMaxWidth = maxWidth
                    if (usePadBottom) {
                        // Tall wide windows (tablet portrait / foldable):
                        // digit pad on the bottom row (a thumb surface,
                        // not a dock), stats as one slim row above a
                        // square board centred at full width. Rules/Pause
                        // live in the top-bar pill (actions above).
                        Column(
                            Modifier.fillMaxSize().padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            SudokuCompactStats(
                                state,
                                board.maxMistakes.toInt(),
                                vm.elapsedMs,
                                board.remaining,
                                narrow = this@BoxWithConstraints.maxWidth < 340.dp,
                            )
                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                val boardSize = minOf(maxWidth, maxHeight)
                                Box(Modifier.width(boardSize).aspectRatio(1f)) {
                                    SudokuBoard(
                                        board = board,
                                        selected = selected,
                                        enabled = state.status != PuzzleStatus.WON && state.status != PuzzleStatus.LOST,
                                        onCell = { tactile.select(); selected = it },
                                    )
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                (1..9).forEach { digit ->
                                    SudokuDigitButton(digit, digitEnabled, { digitAction(digit) }, Modifier.weight(1f), notesMode = notesMode)
                                }
                            }
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                VaultTextButton(
                                    onClick = { notesMode = !notesMode },
                                    enabled = state.status == PuzzleStatus.PLAYING,
                                ) {
                                    Text(stringResource(if (notesMode) R.string.sudoku_notes_on else R.string.sudoku_notes_off))
                                }
                                VaultTextButton(
                                    onClick = {
                                        if (selected >= 0) {
                                            vm.act(
                                                PuzzleAction.SudokuClear(
                                                    (selected / 9).toUByte(),
                                                    (selected % 9).toUByte(),
                                                ),
                                            )
                                        }
                                    },
                                    enabled = digitEnabled,
                                ) { Text(stringResource(R.string.sudoku_clear)) }
                                VaultTextButton(
                                    onClick = {
                                        if (selected >= 0 && !board.givens.getOrElse(selected) { false }) {
                                            vm.act(
                                                PuzzleAction.SudokuHint(
                                                    (selected / 9).toUByte(),
                                                    (selected % 9).toUByte(),
                                                ),
                                            )
                                        } else {
                                            vm.act(PuzzleAction.SudokuHintAnywhere)
                                        }
                                    },
                                    enabled = state.status == PuzzleStatus.PLAYING,
                                ) { Text(stringResource(R.string.sudoku_hint)) }
                            }
                            errorText?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        }
                    } else if (useWide) {
                        // Wide/short windows (landscape phones, tablets):
                        // board left at full height, stats/digits/actions
                        // in a side column. The stacked layout starved the
                        // board to ~87dp in short landscape windows.
                        Row(
                            Modifier.fillMaxSize().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                val boardWidth = minOf(maxWidth, maxHeight, 600.dp)
                                Box(Modifier.width(boardWidth).aspectRatio(1f)) {
                                    SudokuBoard(
                                        board = board,
                                        selected = selected,
                                        enabled = state.status != PuzzleStatus.WON && state.status != PuzzleStatus.LOST,
                                        onCell = { tactile.select(); selected = it },
                                    )
                                }
                            }
                            Column(
                                Modifier.widthIn(max = minOf(300.dp, sideColMaxWidth * 0.38f)).fillMaxHeight().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SudokuStats(state, board.maxMistakes.toInt(), vm.elapsedMs)
                                SudokuRemainingCounts(board.remaining)
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    (1..9).chunked(3).forEach { rowDigits ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            rowDigits.forEach { digit ->
                                                SudokuDigitButton(digit, digitEnabled, { digitAction(digit) }, Modifier.weight(1f), notesMode = notesMode)
                                            }
                                        }
                                    }
                                }
                                FlowRow(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    VaultTextButton(
                                        onClick = { notesMode = !notesMode },
                                        enabled = state.status == PuzzleStatus.PLAYING,
                                    ) { Text(stringResource(if (notesMode) R.string.sudoku_notes_on else R.string.sudoku_notes_off)) }
                                    VaultTextButton(
                                        onClick = {
                                            if (selected >= 0) {
                                                vm.act(
                                                    PuzzleAction.SudokuClear(
                                                        (selected / 9).toUByte(),
                                                        (selected % 9).toUByte(),
                                                    ),
                                                )
                                            }
                                        },
                                        enabled = digitEnabled,
                                    ) { Text(stringResource(R.string.sudoku_clear)) }
                                    VaultTextButton(
                                        onClick = {
                                            if (selected >= 0 && !board.givens.getOrElse(selected) { false }) {
                                                vm.act(
                                                    PuzzleAction.SudokuHint(
                                                        (selected / 9).toUByte(),
                                                        (selected % 9).toUByte(),
                                                    ),
                                                )
                                            } else {
                                                vm.act(PuzzleAction.SudokuHintAnywhere)
                                            }
                                        },
                                        enabled = state.status == PuzzleStatus.PLAYING,
                                    ) { Text(stringResource(R.string.sudoku_hint)) }
                                }
                                errorText?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    } else if (compactPortrait) {
                        // Short portrait windows: the full chrome (two stat
                        // rows, 48dp+ pad buttons, wrapping action row)
                        // starved the board to ~97dp at 411x457dp. Compact
                        // chrome here: one 16dp stats/counts row, 36dp digit
                        // pad, one 40dp action row, xs (4dp) spacings. The
                        // weighted board box takes all remaining height.
                        val windowWidth = maxWidth
                        val actionTextStyle = if (maxWidth < 320.dp) {
                            MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp)
                        } else {
                            MaterialTheme.typography.labelLarge
                        }
                        Column(
                            Modifier.fillMaxSize().padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            SudokuCompactStats(
                                state,
                                board.maxMistakes.toInt(),
                                vm.elapsedMs,
                                board.remaining,
                                narrow = windowWidth < 340.dp,
                            )
                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                // Portrait fill capped at 1.25 aspect: height
                                // is min(slot, width * 1.25), so short slots
                                // (already below the cap) keep their height.
                                val boardHeight = minOf(maxHeight, maxWidth * 1.25f)
                                Box(Modifier.width(maxWidth).height(boardHeight)) {
                                    SudokuBoard(
                                        board = board,
                                        selected = selected,
                                        enabled = state.status != PuzzleStatus.WON && state.status != PuzzleStatus.LOST,
                                        onCell = { tactile.select(); selected = it },
                                        scaleDigitsToCell = true,
                                    )
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                (1..9).forEach { digit ->
                                    SudokuDigitButton(
                                        digit,
                                        digitEnabled,
                                        { digitAction(digit) },
                                        Modifier.weight(1f),
                                        compact = true,
                                        notesMode = notesMode,
                                    )
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                VaultTextButton(
                                    onClick = { notesMode = !notesMode },
                                    modifier = Modifier.weight(1f).height(40.dp),
                                    enabled = state.status == PuzzleStatus.PLAYING,
                                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                                ) {
                                    Text(stringResource(if (notesMode) R.string.sudoku_notes_on else R.string.sudoku_notes_off), style = actionTextStyle, maxLines = 1)
                                }
                                VaultTextButton(
                                    onClick = {
                                        if (selected >= 0) {
                                            vm.act(
                                                PuzzleAction.SudokuClear(
                                                    (selected / 9).toUByte(),
                                                    (selected % 9).toUByte(),
                                                ),
                                            )
                                        }
                                    },
                                    modifier = Modifier.weight(1f).height(40.dp),
                                    enabled = selected >= 0 && state.status == PuzzleStatus.PLAYING && !board.givens.getOrElse(selected) { false },
                                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                                ) { Text(stringResource(R.string.sudoku_clear), style = actionTextStyle, maxLines = 1) }
                                VaultTextButton(
                                    onClick = {
                                        if (selected >= 0 && !board.givens.getOrElse(selected) { false }) {
                                            vm.act(
                                                PuzzleAction.SudokuHint(
                                                    (selected / 9).toUByte(),
                                                    (selected % 9).toUByte(),
                                                ),
                                            )
                                        } else {
                                            vm.act(PuzzleAction.SudokuHintAnywhere)
                                        }
                                    },
                                    modifier = Modifier.weight(1f).height(40.dp),
                                    enabled = state.status == PuzzleStatus.PLAYING,
                                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                                ) { Text(stringResource(R.string.sudoku_hint), style = actionTextStyle, maxLines = 1) }
                            }
                            errorText?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            SudokuStats(state, board.maxMistakes.toInt(), vm.elapsedMs)
                            SudokuRemainingCounts(board.remaining)
                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                // Portrait fill capped at 1.25 aspect: height
                                // is min(slot, width * 1.25), so tall phones
                                // no longer stretch cells to the full slot
                                // height (wide windows keep the square board
                                // in the branch above).
                                val boardHeight = minOf(maxHeight, maxWidth * 1.25f)
                                Box(Modifier.width(maxWidth).height(boardHeight)) {
                                    SudokuBoard(
                                        board = board,
                                        selected = selected,
                                        enabled = state.status != PuzzleStatus.WON && state.status != PuzzleStatus.LOST,
                                        onCell = { tactile.select(); selected = it },
                                    )
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                (1..9).forEach { digit ->
                                    SudokuDigitButton(digit, digitEnabled, { digitAction(digit) }, Modifier.weight(1f), notesMode = notesMode)
                                }
                            }
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                VaultTextButton(
                                    onClick = { notesMode = !notesMode },
                                    enabled = state.status == PuzzleStatus.PLAYING,
                                ) {
                                    Text(stringResource(if (notesMode) R.string.sudoku_notes_on else R.string.sudoku_notes_off))
                                }
                                VaultTextButton(
                                    onClick = {
                                        if (selected >= 0) {
                                            vm.act(
                                                PuzzleAction.SudokuClear(
                                                    (selected / 9).toUByte(),
                                                    (selected % 9).toUByte(),
                                                ),
                                            )
                                        }
                                    },
                                    enabled = selected >= 0 && state.status == PuzzleStatus.PLAYING && !board.givens.getOrElse(selected) { false },
                                ) { Text(stringResource(R.string.sudoku_clear)) }
                                VaultTextButton(
                                    onClick = {
                                        if (selected >= 0 && !board.givens.getOrElse(selected) { false }) {
                                            vm.act(
                                                PuzzleAction.SudokuHint(
                                                    (selected / 9).toUByte(),
                                                    (selected % 9).toUByte(),
                                                ),
                                            )
                                        } else {
                                            vm.act(PuzzleAction.SudokuHintAnywhere)
                                        }
                                    },
                                    enabled = state.status == PuzzleStatus.PLAYING,
                                ) { Text(stringResource(R.string.sudoku_hint)) }
                                Spacer(Modifier.weight(1f))
                            }
                            errorText?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            } else {
                UnavailableBoard(onClose)
            }
        }
    }

    if (showResult) {
        val resultDetails = stringResource(
            R.string.sudoku_result_details,
            snapshot?.moves?.toInt() ?: 0,
            snapshot?.hints?.toInt() ?: 0,
            ((snapshot?.elapsedMs?.toLong()?.div(1_000) ?: 0L).toInt()),
        ) + (lastRecord?.bestTimeMs?.toLong()?.let { stringResource(R.string.sudoku_result_best_seconds, (it / 1_000).toInt()) } ?: "")
        PuzzleResultSheet(
            gameId = setup.gameId,
            title = stringResource(if (snapshot?.status == PuzzleStatus.WON) R.string.sudoku_result_complete else R.string.sudoku_result_over),
            details = resultDetails,
            onDismiss = { showResult = false },
            onPlayAgain = {
                showResult = false
                vm.restart()
            },
            onNewSetup = {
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
private fun SudokuStats(snapshot: PuzzleSnapshot, maxMistakes: Int, elapsedMsState: StateFlow<Long>) {
    val elapsedMs by elapsedMsState.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.sudoku_mistakes, snapshot.mistakes.toInt(), maxMistakes), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.sudoku_hints_count, snapshot.hints.toInt()), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.sudoku_elapsed_seconds, (elapsedMs / 1_000).toInt()), style = MaterialTheme.typography.titleMedium)
    }
}

/**
 * Single-line stats for short portrait windows: mistakes/hints/timer plus
 * the remaining counts inline ("1:9 …"). At narrow widths the counts show
 * only the number (order + semantics carry which digit); the row is one
 * 16dp line (bodySmall) instead of the two stacked stat rows.
 */
@Composable
private fun SudokuCompactStats(
    snapshot: PuzzleSnapshot,
    maxMistakes: Int,
    elapsedMsState: StateFlow<Long>,
    counts: ByteArray,
    narrow: Boolean,
) {
    val elapsedMs by elapsedMsState.collectAsStateWithLifecycle()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.sudoku_compact_stats, snapshot.mistakes.toInt(), maxMistakes, snapshot.hints.toInt(), (elapsedMs / 1_000).toInt()),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (!narrow) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SudokuLogic.remainingCounts(counts).forEachIndexed { index, remaining ->
                    val remainingDescription = stringResource(R.string.sudoku_digit_remaining, index + 1, remaining)
                    Text(
                        stringResource(R.string.sudoku_remaining_value, index + 1, remaining),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.semantics {
                            contentDescription = remainingDescription
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SudokuRemainingCounts(counts: ByteArray) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        SudokuLogic.remainingCounts(counts).forEachIndexed { index, remaining ->
            val remainingDescription = stringResource(R.string.sudoku_digit_remaining, index + 1, remaining)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.semantics {
                    contentDescription = remainingDescription
                },
            ) {
                Text((index + 1).toString(), style = MaterialTheme.typography.labelMedium)
                Text(remaining.toString(), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun sudokuLevelLabel(level: PuzzleLevel): String = stringResource(
    when (level) {
        PuzzleLevel.EASY -> R.string.difficulty_easy
        PuzzleLevel.MEDIUM -> R.string.difficulty_medium
        PuzzleLevel.HARD -> R.string.difficulty_hard
        PuzzleLevel.EXPERT -> R.string.common_difficulty_expert
    },
)

@Composable
private fun SudokuDigitButton(
    digit: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    notesMode: Boolean = false,
) {
    val digitDescription = stringResource(if (notesMode) R.string.sudoku_digit_button_notes else R.string.sudoku_digit_button, digit)
    VaultTonalButton(
        onClick = onClick,
        enabled = enabled,
        shape = androidx.compose.foundation.shape.CircleShape,
        contentPadding = if (compact) {
            PaddingValues(horizontal = 2.dp, vertical = 0.dp)
        } else {
            PaddingValues(horizontal = 2.dp)
        },
        // Compact (short portrait): fixed 36dp height instead of the
        // square aspect-ratio pill (which the 48dp button minimum
        // stretched to ~52dp and starved the board).
        modifier = (if (compact) modifier.height(36.dp) else modifier.aspectRatio(1f)).semantics { contentDescription = digitDescription },
    ) { Text(digit.toString()) }
}

@Composable
private fun SudokuBoard(
    board: PuzzleView.Sudoku,
    selected: Int,
    enabled: Boolean,
    onCell: (Int) -> Unit,
    scaleDigitsToCell: Boolean = false,
) {
    BoxWithConstraints(
        Modifier.fillMaxSize().border(2.dp, MaterialTheme.colorScheme.outline),
    ) {
        val compact = maxWidth / 9 < 36.dp
        // Short-portrait boards can be far smaller than the fixed compact
        // font (16sp in a ~11dp cell clipped at 97dp boards). Scale fonts
        // to the actual cell: digit ≈0.45×min(cellW,cellH), notes
        // ≈0.30×cellH, converted through density so the physical size
        // tracks the cell at any font scale.
        val cellWidth = maxWidth / 9
        val cellHeight = maxHeight / 9
        val digitFontSize = if (scaleDigitsToCell) {
            with(LocalDensity.current) { (minOf(cellWidth, cellHeight) * 0.45f).toSp() }
        } else {
            null
        }
        val notesFontSize = if (scaleDigitsToCell) {
            with(LocalDensity.current) { (cellHeight * 0.30f).toSp() }
        } else {
            null
        }
        val selRow = if (selected >= 0) selected / 9 else -1
        val selCol = if (selected >= 0) selected % 9 else -1
        val selValue = if (selected >= 0) board.values.getOrElse(selected) { 0 }.toInt() else 0
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            for (row in 0..8) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    for (col in 0..8) {
                        val index = row * 9 + col
                        val value = board.values.getOrElse(index) { 0 }.toInt()
                        val notes = board.notes.getOrElse(index) { 0u }.toInt().toUShort()
                        val isPeer = selected >= 0 && (
                            row == selRow || col == selCol ||
                                (row / 3 == selRow / 3 && col / 3 == selCol / 3)
                            )
                        val isSameDigit = selValue != 0 && value == selValue
                        SudokuCell(
                            row = row,
                            col = col,
                            value = value,
                            given = board.givens.getOrElse(index) { false },
                            wrong = board.wrong.getOrElse(index) { false },
                            notes = notes,
                            peer = isPeer,
                            sameDigit = isSameDigit,
                            selected = selected == index,
                            enabled = enabled,
                            onClick = { onCell(index) },
                            compact = compact,
                            digitFontSize = digitFontSize,
                            notesFontSize = notesFontSize,
                            modifier = Modifier.weight(1f).fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SudokuCell(
    row: Int,
    col: Int,
    value: Int,
    given: Boolean,
    wrong: Boolean,
    notes: UShort,
    selected: Boolean,
    peer: Boolean = false,
    sameDigit: Boolean = false,
    enabled: Boolean,
    onClick: () -> Unit,
    compact: Boolean = false,
    digitFontSize: TextUnit? = null,
    notesFontSize: TextUnit? = null,
    modifier: Modifier = Modifier,
) {
    val bg = when {
        selected -> MaterialTheme.colorScheme.tertiaryContainer
        sameDigit -> MaterialTheme.colorScheme.primaryContainer
        peer -> MaterialTheme.colorScheme.surfaceContainerHigh
        (row / 3 + col / 3) % 2 == 0 -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surface
    }
    val borderModifier = when {
        col % 3 == 0 && row % 3 == 0 -> Modifier.border(1.dp, MaterialTheme.colorScheme.outline)
        col % 3 == 0 -> Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant)
        row % 3 == 0 -> Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant)
        else -> Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }
    // Semantics before the clickable so the description and the selected
    // state merge into the cell's button node: TalkBack announces the cell
    // (and "selected" on entry) as one stop instead of two.
    val cellSelected = selected
    val cellText = SudokuLogic.cellDescription(row, col, value, given, wrong, notes)
    val cellDescriptionText = stringResource(cellText.resId, *cellText.args)
    // Entry settle: pop when a digit lands (or is erased); seeded with
    // the current value so givens/dealt digits do not pop on first
    // composition. Notes-mask changes do not pop (tiny pencil marks).
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val cellPop = remember { Animatable(1f) }
    var prevValue by remember { mutableIntStateOf(value) }
    LaunchedEffect(value) {
        val wasValue = prevValue
        prevValue = value
        if (wasValue != value && !reduceMotionNow.value) {
            cellPop.snapTo(0.75f)
            cellPop.animateTo(1f, VaultMotion.piece())
        }
    }
    Box(
        modifier
            .graphicsLayer {
                scaleX = cellPop.value
                scaleY = cellPop.value
            }
            .background(bg).then(borderModifier)
            .semantics {
                contentDescription = cellDescriptionText
                this.selected = cellSelected
            }
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (value != 0) {
            Text(
                value.toString(),
                color = when {
                    wrong -> MaterialTheme.colorScheme.error
                    given -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.primary
                },
                style = when {
                    digitFontSize != null -> MaterialTheme.typography.titleLarge.copy(
                        fontSize = digitFontSize,
                        lineHeight = digitFontSize * 1.15f,
                    )

                    compact -> MaterialTheme.typography.titleLarge.copy(fontSize = 16.sp, lineHeight = 20.sp)

                    else -> MaterialTheme.typography.titleLarge
                },
                fontWeight = if (given) FontWeight.Bold else FontWeight.Normal,
            )
        } else {
            SudokuNotes(notes, compact, notesFontSize)
        }
    }
}

@Composable
private fun SudokuNotes(mask: UShort, compact: Boolean = false, notesFontSize: TextUnit? = null) {
    Column(Modifier.fillMaxSize().padding(2.dp)) {
        for (row in 0..2) {
            Row(Modifier.weight(1f)) {
                for (col in 0..2) {
                    val digit = row * 3 + col + 1
                    Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (mask.toInt() and (1 shl (digit - 1)) != 0) {
                            Text(
                                digit.toString(),
                                style = when {
                                    notesFontSize != null -> MaterialTheme.typography.labelSmall.copy(
                                        fontSize = notesFontSize,
                                        lineHeight = notesFontSize * 1.15f,
                                    )

                                    compact -> MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp)

                                    else -> MaterialTheme.typography.labelSmall
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
