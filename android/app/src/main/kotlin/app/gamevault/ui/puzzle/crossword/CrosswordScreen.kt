package app.gamevault.ui.puzzle.crossword

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.ClueView
import app.gamevault.core.PuzzleAction
import app.gamevault.core.PuzzleLevel
import app.gamevault.core.PuzzleStatus
import app.gamevault.core.PuzzleView
import app.gamevault.feedback.Feedback
import app.gamevault.ui.GameSetup
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.PuzzleResultSheet
import app.gamevault.ui.components.TopBarControlPill
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTextButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.puzzle.PuzzleViewModel
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Crossword: fill the barred grid from the Across/Down clues. Tap a cell
 * (tap again to flip direction), type letters to fill its word. The Rust
 * core owns the grid, clues, solution and timer.
 */
@Composable
fun CrosswordScreen(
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    var showResult by remember { mutableStateOf(false) }
    var checkOn by remember { mutableStateOf(false) }
    var showRevealConfirm by remember { mutableStateOf(false) }
    // Typing/erasing letters has no VM outcome cue (CrosswordSet maps to
    // none in PuzzleViewModel.feedbackFor), so the type/erase funnel
    // ticks here; Hint/Check/Reveal are shared buttons (own tick).
    val tactile = LocalTactileFeedback.current
    var selected by remember { mutableIntStateOf(-1) }
    var acrossSel by remember { mutableStateOf(true) }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(vm) { vm.feedback.collect { event -> feedback.play(event, view) } }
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
            focusManager.clearFocus()
            delay(350)
            showResult = true
        } else {
            showResult = false
        }
    }

    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val state = snapshot
    val board = state?.view as? PuzzleView.Crossword
    val currentClue = remember(board, selected, acrossSel) {
        board?.let { clueFor(it, selected, acrossSel) }
    }
    val requestHint: () -> Unit = requestHint@{
        val activeBoard = board
        if (state?.status == PuzzleStatus.PLAYING && activeBoard != null) {
            fun wrong(i: Int) = !activeBoard.black.getOrElse(i) { false } &&
                activeBoard.entries.getOrElse(i) { 0 } != activeBoard.solution.getOrElse(i) { 0 }
            val clueCells = currentClue?.cells?.map { it.toInt() } ?: emptyList()
            val target = when {
                selected >= 0 && wrong(selected) -> selected
                else -> clueCells.firstOrNull { wrong(it) }
                    ?: (0 until activeBoard.black.size).firstOrNull { wrong(it) }
            } ?: return@requestHint
            vm.act(PuzzleAction.CrosswordHintAt(target.toUShort()))
            clueCells.firstOrNull { it > target }?.let { selected = it }
        }
    }
    Column(Modifier.fillMaxSize()) {
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.crossword_caption_level, crosswordLevelLabel(setup.puzzleLevel)),
            onClose = onClose,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
            actions = {
                TopBarControlPill(onRestart = vm::restart, onNewSetup = onNewSetup) {
                    VaultTextButton(
                        onClick = requestHint,
                        enabled = state?.status == PuzzleStatus.PLAYING,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    ) { Text(stringResource(R.string.crossword_action_hint), maxLines = 1) }
                    VaultTextButton(
                        onClick = { checkOn = !checkOn },
                        enabled = state?.status == PuzzleStatus.PLAYING,
                        contentColor = if (checkOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    ) {
                        Text(
                            stringResource(R.string.crossword_action_check),
                            fontWeight = if (checkOn) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                    VaultTextButton(
                        onClick = { showRevealConfirm = true },
                        enabled = state?.status == PuzzleStatus.PLAYING,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    ) { Text(stringResource(R.string.crossword_action_reveal), maxLines = 1) }
                }
            },
        )
        if (state == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(errorText ?: stringResource(R.string.crossword_status_preparing))
            }
        } else if (state.status == PuzzleStatus.PAUSED) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.puzzle_error_paused))
            }
        } else if (board != null) {
            val width = board.width.toInt()
            val height = board.height.toInt()
            val wrongCells = remember(board, checkOn) {
                if (!checkOn) {
                    emptySet()
                } else {
                    board.entries.indices.filter { i ->
                        board.entries[i].toInt() != 0 &&
                            board.entries[i] != board.solution.getOrElse(i) { 0 }
                    }.toSet()
                }
            }
            val typeLetter: (Char) -> Unit = { letter ->
                val cell = selected
                if (cell >= 0 && state.status == PuzzleStatus.PLAYING) {
                    tactile.select()
                    vm.act(PuzzleAction.CrosswordSet(cell.toUShort(), letter.code.toByte().toUByte()))
                    currentClue?.cells?.firstOrNull { it.toInt() > cell }?.let { selected = it.toInt() }
                }
            }
            val eraseLetter: () -> Unit = {
                val cell = selected
                if (cell >= 0 && state.status == PuzzleStatus.PLAYING) {
                    tactile.select()
                    vm.act(PuzzleAction.CrosswordSet(cell.toUShort(), 0.toUByte()))
                }
            }
            // Keep clue lists usable on short screens, then fit cells to a
            // single square size so the grid stays readable in portrait.
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth()
                    .imePadding()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                val maxBoardWidth = minOf(maxWidth, 600.dp)
                val headerChrome = 48.dp + 20.dp +
                    (if (currentClue != null) 48.dp + 10.dp else 0.dp)
                val maxBoardHeight = if (maxHeight < 600.dp) {
                    minOf(maxHeight * 0.55f, maxHeight - headerChrome - 120.dp)
                        .coerceAtLeast(0.dp)
                } else {
                    maxHeight * 0.72f
                }
                val gridGap = 2.dp
                val cellSize = minOf(
                    (maxBoardWidth - gridGap * (width - 1)) / width,
                    (maxBoardHeight - gridGap * (height - 1)) / height,
                )
                val boardW = cellSize * width + gridGap * (width - 1)
                val boardH = cellSize * height + gridGap * (height - 1)
                if (wide600) {
                    // Wide windows: board left, scrollable clue lists right.
                    val boardW2 = minOf(maxWidth * 0.52f, 800.dp)
                    Row(
                        Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Column(
                            Modifier.width(boardW2).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.crossword_caption_moves, state.moves.toInt()), style = MaterialTheme.typography.titleMedium)
                                CrosswordElapsed(vm.elapsedMs)
                            }
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Box(Modifier.width(boardW2).height(boardH)) {
                                    CrosswordGrid(
                                        board = board,
                                        selected = selected,
                                        currentClue = currentClue,
                                        wrongCells = wrongCells,
                                        enabled = state.status == PuzzleStatus.PLAYING,
                                        onTapCell = { cell ->
                                            if (cell == selected) {
                                                acrossSel = !acrossSel
                                            } else {
                                                selected = cell
                                                acrossSel = board.across.any { c -> cell in c.cells.map { it.toInt() } }
                                            }
                                            runCatching { focusRequester.requestFocus() }
                                        },
                                    )
                                    CrosswordInputField(
                                        enabled = state.status == PuzzleStatus.PLAYING,
                                        focusRequester = focusRequester,
                                        onTypeLetter = typeLetter,
                                        onErase = eraseLetter,
                                    )
                                }
                            }
                            currentClue?.let { clue ->
                                Text(
                                    stringResource(
                                        if (acrossSel) R.string.crossword_caption_current_clue_across else R.string.crossword_caption_current_clue_down,
                                        clue.number.toInt(),
                                        clue.text,
                                    ),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            errorText?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        }
                        ClueLists(
                            board = board,
                            current = currentClue,
                            onPick = { clue, across ->
                                clue.cells.firstOrNull()?.let { selected = it.toInt() }
                                acrossSel = across
                                runCatching { focusRequester.requestFocus() }
                            },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                } else {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.crossword_caption_moves, state.moves.toInt()), style = MaterialTheme.typography.titleMedium)
                            CrosswordElapsed(vm.elapsedMs)
                        }
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Box(Modifier.width(boardW).height(boardH)) {
                                CrosswordGrid(
                                    board = board,
                                    selected = selected,
                                    currentClue = currentClue,
                                    wrongCells = wrongCells,
                                    enabled = state.status == PuzzleStatus.PLAYING,
                                    onTapCell = { cell ->
                                        if (cell == selected) {
                                            acrossSel = !acrossSel
                                        } else {
                                            selected = cell
                                            acrossSel = board.across.any { c -> cell in c.cells.map { it.toInt() } }
                                        }
                                        runCatching { focusRequester.requestFocus() }
                                    },
                                )
                                // Invisible field that owns focus: tapping a cell shows
                                // the system keyboard; typed letters land here.
                                CrosswordInputField(
                                    enabled = state.status == PuzzleStatus.PLAYING,
                                    focusRequester = focusRequester,
                                    onTypeLetter = typeLetter,
                                    onErase = eraseLetter,
                                )
                            }
                        }
                        // Current clue bar.
                        currentClue?.let { clue ->
                            Text(
                                stringResource(
                                    if (acrossSel) R.string.crossword_caption_current_clue_across else R.string.crossword_caption_current_clue_down,
                                    clue.number.toInt(),
                                    clue.text,
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        ClueLists(
                            board = board,
                            current = currentClue,
                            onPick = { clue, across ->
                                clue.cells.firstOrNull()?.let { selected = it.toInt() }
                                acrossSel = across
                                runCatching { focusRequester.requestFocus() }
                            },
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                        errorText?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.crossword_status_unavailable), color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (showRevealConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showRevealConfirm = false },
            title = { Text(stringResource(R.string.crossword_caption_reveal_title)) },
            text = { Text(stringResource(R.string.crossword_hint_reveal_body)) },
            confirmButton = {
                VaultTextButton(
                    onClick = {
                        showRevealConfirm = false
                        vm.act(PuzzleAction.CrosswordReveal)
                    },
                ) { Text(stringResource(R.string.crossword_action_reveal)) }
            },
            dismissButton = {
                VaultTextButton(onClick = { showRevealConfirm = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (showResult) {
        var detailsText = stringResource(
            R.string.crossword_result_details_moves_time,
            snapshot?.moves?.toInt() ?: 0,
            snapshot?.elapsedMs?.toLong()?.div(1_000) ?: 0,
        )
        snapshot?.hints?.toInt()?.takeIf { it > 0 }?.let {
            detailsText += pluralStringResource(R.plurals.crossword_hint, it, it)
        }
        lastRecord?.bestTimeMs?.toLong()?.let {
            detailsText += stringResource(R.string.crossword_result_details_best, it / 1_000)
        }
        PuzzleResultSheet(
            gameId = setup.gameId,
            title = stringResource(
                if (snapshot?.status == PuzzleStatus.WON) R.string.crossword_result_complete_title else R.string.crossword_result_revealed_title,
            ),
            details = detailsText,
            onDismiss = { showResult = false },
            onPlayAgain = {
                showResult = false
                selected = -1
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
private fun CrosswordElapsed(elapsedMsState: StateFlow<Long>) {
    val elapsedMs by elapsedMsState.collectAsStateWithLifecycle()
    Text(
        stringResource(R.string.crossword_caption_elapsed_seconds, elapsedMs / 1_000),
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun crosswordLevelLabel(level: PuzzleLevel): String = when (level) {
    PuzzleLevel.EASY -> stringResource(R.string.difficulty_easy)
    PuzzleLevel.MEDIUM -> stringResource(R.string.difficulty_medium)
    PuzzleLevel.HARD -> stringResource(R.string.difficulty_hard)
    else -> stringResource(R.string.common_difficulty_expert)
}

private fun clueFor(board: PuzzleView.Crossword, cell: Int, across: Boolean): ClueView? {
    if (cell < 0) return null
    val list = if (across) board.across else board.down
    return list.firstOrNull { clue -> clue.cells.any { it.toInt() == cell } }
        ?: (if (across) board.down else board.across)
            .firstOrNull { clue -> clue.cells.any { it.toInt() == cell } }
}

@Composable
private fun CrosswordGrid(
    board: PuzzleView.Crossword,
    selected: Int,
    currentClue: ClueView?,
    wrongCells: Set<Int> = emptySet(),
    enabled: Boolean,
    onTapCell: (Int) -> Unit,
) {
    val width = board.width.toInt()
    val height = board.height.toInt()
    val slotCells = remember(currentClue) { currentClue?.cells?.map { it.toInt() }?.toSet() }
    // Cell taps select locally only (no VM action), so they tick here.
    val tactile = LocalTactileFeedback.current
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Letter font scales by cell height (maxHeight/rows) so glyphs
        // track the tall decoupled cells instead of fixed sp styles.
        val cellHeight = maxHeight / height.coerceAtLeast(1)
        val letterFontSize = with(LocalDensity.current) { (cellHeight * 0.40f).toSp() }
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            repeat(height) { row ->
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(width) { col ->
                        val index = row * width + col
                        val isBlack = board.black.getOrElse(index) { false }
                        val entry = board.entries.getOrElse(index) { 0 }.toInt()
                        val number = board.numbers.getOrElse(index) { 0 }.toInt()
                        val isSelected = index == selected && !isBlack
                        val inSlot = slotCells?.contains(index) == true && !isBlack
                        val cellDesc = stringResource(R.string.crossword_a11y_cell_position, row + 1, col + 1) +
                            (if (number > 0) stringResource(R.string.crossword_a11y_cell_clue_suffix, number) else "") +
                            ", " +
                            (if (entry != 0) entry.toChar().toString() else stringResource(R.string.cell_empty))
                        val incorrectDesc = stringResource(R.string.crossword_a11y_incorrect)
                        val inClueDesc = stringResource(R.string.crossword_a11y_in_current_clue)
                        // Letter settle: pop when this cell's entry changes
                        // (typed, erased, hint/reveal fill); seeded with
                        // the current entry so a dealt grid does not pop.
                        val entryPop = remember { Animatable(1f) }
                        var prevEntry by remember { mutableIntStateOf(entry) }
                        LaunchedEffect(entry) {
                            val wasEntry = prevEntry
                            prevEntry = entry
                            if (wasEntry != entry && !reduceMotionNow.value) {
                                entryPop.snapTo(0.7f)
                                entryPop.animateTo(1f, VaultMotion.piece())
                            }
                        }
                        Box(
                            Modifier.weight(1f).fillMaxSize()
                                .graphicsLayer {
                                    scaleX = entryPop.value
                                    scaleY = entryPop.value
                                }
                                .background(
                                    when {
                                        // Fixed ink: black cells must stay dark in both themes.
                                        isBlack -> androidx.compose.ui.graphics.Color(0xFF0D0C0A)

                                        index in wrongCells -> MaterialTheme.colorScheme.errorContainer

                                        isSelected -> MaterialTheme.colorScheme.primaryContainer

                                        inSlot -> MaterialTheme.colorScheme.secondaryContainer

                                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                    RoundedCornerShape(3.dp),
                                )
                                .then(
                                    when {
                                        isSelected -> Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp))
                                        isBlack -> Modifier
                                        else -> Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(3.dp))
                                    },
                                )
                                .then(
                                    if (isBlack) {
                                        // Black cells are pure grid structure with
                                        // no action: keep them out of the TalkBack
                                        // traversal instead of a stop per cell.
                                        Modifier.clearAndSetSemantics { }
                                    } else {
                                        Modifier
                                            .semantics {
                                                contentDescription = cellDesc
                                                this.selected = isSelected
                                                when {
                                                    index in wrongCells -> stateDescription = incorrectDesc
                                                    inSlot && !isSelected -> stateDescription = inClueDesc
                                                }
                                            }
                                            .clickable(enabled = enabled) { tactile.select(); onTapCell(index) }
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!isBlack) {
                                if (number > 0) {
                                    Text(
                                        number.toString(),
                                        fontSize = 8.sp,
                                        lineHeight = 9.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.align(Alignment.TopStart).padding(start = 2.dp, top = 1.dp),
                                    )
                                }
                                if (entry != 0) {
                                    Text(
                                        entry.toChar().toString(),
                                        style = MaterialTheme.typography.titleLarge.copy(
                                            fontSize = letterFontSize,
                                            lineHeight = letterFontSize * 1.15f,
                                        ),
                                        fontWeight = FontWeight.Bold,
                                        color = if (index in wrongCells) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            androidx.compose.ui.graphics.Color.Unspecified
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClueLists(
    board: PuzzleView.Crossword,
    current: ClueView?,
    onPick: (ClueView, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.crossword_caption_across), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        board.across.forEach { clue ->
            ClueRow(clue, current === clue, stringResource(R.string.crossword_caption_across)) { onPick(clue, true) }
        }
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.crossword_caption_down), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        board.down.forEach { clue ->
            ClueRow(clue, current === clue, stringResource(R.string.crossword_caption_down)) { onPick(clue, false) }
        }
    }
}

@Composable
private fun ClueRow(clue: ClueView, isCurrent: Boolean, direction: String, onClick: () -> Unit) {
    // Clue pick only moves the local selection, so it ticks here.
    val tactile = LocalTactileFeedback.current
    val clueDesc = stringResource(R.string.crossword_a11y_clue, direction, clue.number.toInt(), clue.text)
    Text(
        stringResource(R.string.crossword_caption_clue_entry, clue.number.toInt(), clue.text),
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
        color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth()
            .background(
                if (isCurrent) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                RoundedCornerShape(10.dp),
            )
            .semantics {
                contentDescription = clueDesc
                selected = isCurrent
            }
            .clickable(role = Role.Button) { tactile.select(); onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/**
 * Invisible text field that owns focus so the system keyboard appears when
 * a cell is tapped. It always holds a one-character sentinel: appending a
 * letter types it, deleting back to empty erases. The field is reset after
 * every event, so the keyboard never shows accumulated text.
 */
@Composable
private fun CrosswordInputField(
    enabled: Boolean,
    focusRequester: FocusRequester,
    onTypeLetter: (Char) -> Unit,
    onErase: () -> Unit,
) {
    // Sentinel always held with the cursor after it, so typed letters append.
    val sentinel = remember { TextFieldValue("x", selection = androidx.compose.ui.text.TextRange(1)) }
    var value by remember { mutableStateOf(sentinel) }
    BasicTextField(
        value = value,
        onValueChange = { next ->
            when {
                next.text.length > value.text.length -> {
                    // The inserted letter sits just before the new cursor.
                    val end = next.selection.end.coerceIn(1, next.text.length)
                    next.text[end - 1].uppercaseChar().takeIf { it in 'A'..'Z' }?.let(onTypeLetter)
                    value = sentinel
                }

                next.text.length < value.text.length -> {
                    onErase()
                    value = sentinel
                }

                else -> value = next
            }
        },
        enabled = enabled,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
        singleLine = true,
        // clearAndSetSemantics: keyboard focus still lands here (so typed
        // letters arrive), but TalkBack never stops on this invisible field
        // or reads its one-character sentinel aloud.
        modifier = Modifier.size(1.dp).alpha(0f).clearAndSetSemantics { }.focusRequester(focusRequester),
    )
}
