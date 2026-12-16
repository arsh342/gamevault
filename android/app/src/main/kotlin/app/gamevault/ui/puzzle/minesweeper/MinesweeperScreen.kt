package app.gamevault.ui.puzzle.minesweeper
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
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
import app.gamevault.core.MineCell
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
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.puzzle.MinesweeperLogic
import app.gamevault.ui.puzzle.PuzzleViewModel
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

@Composable
fun MinesweeperScreen(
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
    var selectedCell by remember { mutableIntStateOf(-1) }
    // Rules sheet pause uses the MANUAL origin, not pauseAuto(): AUTO is
    // reserved for the lifecycle observer (ON_PAUSE/ON_RESUME), whose
    // resumeAuto() must not resume the game behind the still-open sheet
    // after a background/foreground cycle. Manual resume on dismiss
    // restores PLAYING only when the puzzle was PLAYING at open.
    var rulesWasRunning by remember { mutableStateOf(false) }
    val onRulesOpen: () -> Unit = {
        rulesWasRunning = snapshot?.status == PuzzleStatus.PLAYING
        if (rulesWasRunning) vm.pause()
    }
    val onRulesDismiss: () -> Unit = {
        if (rulesWasRunning) vm.resume()
        rulesWasRunning = false
    }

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
            delay(350)
            showResult = true
        } else {
            showResult = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(
                if (setup.noGuess) R.string.minesweeper_caption_no_guess else R.string.minesweeper_caption,
                when (setup.puzzleLevel) {
                    PuzzleLevel.EASY -> stringResource(R.string.difficulty_easy)
                    PuzzleLevel.MEDIUM -> stringResource(R.string.difficulty_medium)
                    PuzzleLevel.HARD -> stringResource(R.string.difficulty_hard)
                    PuzzleLevel.EXPERT -> stringResource(R.string.common_difficulty_expert)
                },
            ),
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
                Text(errorText ?: stringResource(R.string.minesweeper_preparing_board))
            }
        } else {
            val state = loaded
            LaunchedEffect(state.moves, state.status) { if (state.moves == 0u) selectedCell = -1 }
            val board = state.view as? PuzzleView.Minesweeper
            if (state.status == PuzzleStatus.PAUSED) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.puzzle_error_paused))
                }
            } else if (board != null) {
                val columns = board.cols.toInt()
                val rows = board.rows.toInt()
                Column(
                    Modifier.weight(1f).fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(start = Tokens.Space.s, end = Tokens.Space.s, top = Tokens.Space.s, bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    MineStats(state, board.minesRemaining, board.noGuessVerified, vm.elapsedMs)
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val boardWidth = minOf(maxWidth, maxHeight * columns.toFloat() / rows.toFloat())
                        val boardHeight = boardWidth * rows.toFloat() / columns.toFloat()
                        Box(Modifier.width(boardWidth).height(boardHeight)) {
                            MineBoard(
                                board = board,
                                selected = selectedCell,
                                questionMarks = setup.questionMarks,
                                enabled = state.status != PuzzleStatus.WON && state.status != PuzzleStatus.LOST,
                                onReveal = { row, col -> vm.act(PuzzleAction.MineReveal(row.toUByte(), col.toUByte())) },
                                onChord = { row, col -> vm.act(PuzzleAction.MineChord(row.toUByte(), col.toUByte())) },
                                onMark = { row, col -> vm.act(PuzzleAction.MineToggleMark(row.toUByte(), col.toUByte())) },
                                onSelect = { selectedCell = it },
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VaultTonalButton(
                            onClick = {
                                if (selectedCell >= 0) {
                                    vm.act(
                                        PuzzleAction.MineChord(
                                            (selectedCell / columns).toUByte(),
                                            (selectedCell % columns).toUByte(),
                                        ),
                                    )
                                }
                            },
                            enabled = selectedCell >= 0 && state.status == PuzzleStatus.PLAYING &&
                                (board.cells.getOrElse(selectedCell) { MineCell.Hidden } as? MineCell.Revealed)
                                    ?.let { it.adjacent > 0u } == true,
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.minesweeper_open_neighbors)) }
                    }
                    errorText?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.minesweeper_board_unavailable), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (showResult) {
        val minesResultTitle = stringResource(
            if (snapshot?.status == PuzzleStatus.WON) R.string.minesweeper_result_title_won else R.string.minesweeper_result_title_lost,
        )
        val minesBestSuffix = lastRecord?.bestTimeMs?.toLong()?.let {
            stringResource(R.string.minesweeper_result_details_best_suffix, it / 1_000)
        } ?: ""
        PuzzleResultSheet(
            gameId = setup.gameId,
            title = minesResultTitle,
            details = stringResource(
                R.string.minesweeper_result_details_moves_time,
                snapshot?.moves?.toInt() ?: 0,
                snapshot?.elapsedMs?.toLong()?.div(1_000) ?: 0,
            ) + minesBestSuffix,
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
private fun MineStats(
    snapshot: PuzzleSnapshot,
    minesRemaining: Int,
    noGuessVerified: Boolean?,
    elapsedMsState: StateFlow<Long>,
) {
    val elapsedMs by elapsedMsState.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.minesweeper_mines_remaining, minesRemaining), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.minesweeper_elapsed_seconds, elapsedMs / 1_000), style = MaterialTheme.typography.titleMedium)
        if (noGuessVerified != null) {
            Text(
                stringResource(if (noGuessVerified) R.string.minesweeper_no_guess_verified else R.string.minesweeper_no_guess_not_verified),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun MineBoard(
    board: PuzzleView.Minesweeper,
    selected: Int,
    questionMarks: Boolean,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    onReveal: (Int, Int) -> Unit,
    onMark: (Int, Int) -> Unit,
    onChord: (Int, Int) -> Unit,
) {
    val rows = board.rows.toInt()
    val cols = board.cols.toInt()
    // Select-only taps (on an already revealed/flagged cell, where no VM
    // action follows) still need one tick; reveal/mark taps are cued by
    // the VM outcome instead, so they must not also tick here.
    val tactile = LocalTactileFeedback.current
    BoxWithConstraints(
        Modifier.fillMaxSize().border(2.dp, MaterialTheme.colorScheme.outline),
    ) {
        val compact = maxWidth / cols < 28.dp
        // Number/glyph font scales by cell height (maxHeight/rows) so it
        // tracks the tall filled cells instead of the old fixed styles.
        val cellHeight = maxHeight / rows.coerceAtLeast(1)
        val numberFontSize = with(LocalDensity.current) { (cellHeight * 0.40f).toSp() }
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            repeat(rows) { row ->
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    repeat(cols) { col ->
                        val index = row * cols + col
                        val cell = board.cells.getOrElse(index) { MineCell.Hidden }
                        MineCellView(
                            row = row,
                            col = col,
                            cell = cell,
                            selected = selected == index,
                            enabled = enabled,
                            onClick = {
                                onSelect(index)
                                if (enabled && (cell == MineCell.Hidden || cell == MineCell.Questioned)) {
                                    onReveal(row, col)
                                } else if (enabled) {
                                    tactile.select()
                                }
                            },
                            onLongClick = {
                                onSelect(index)
                                if (enabled && MinesweeperLogic.canToggleMark(cell)) {
                                    onMark(row, col)
                                } else if (enabled) {
                                    tactile.select()
                                }
                            },
                            onDoubleClick = {
                                if (enabled && cell is MineCell.Revealed) onChord(row, col)
                            },
                            compact = compact,
                            numberFontSize = numberFontSize,
                            modifier = Modifier.weight(1f).fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MineCellView(
    row: Int,
    col: Int,
    cell: MineCell,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDoubleClick: (() -> Unit)? = null,
    compact: Boolean = false,
    numberFontSize: TextUnit? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    // Opened vs unopened must separate in both themes. The old
    // surfaceContainerHigh/Highest pair measured only ~1.02:1 in light
    // (hidden tiles read as blank next to opened empty cells) and
    // ~1.17:1 in dark, and plain surfaceVariant / primaryContainer@55%
    // over surface are still paler than that in light (~1.26:1 / ~1.10:1
    // against surface). So opened cells are plain surface and every
    // unopened tile carries a clearly tinted surface mixed from it:
    // hidden/mine in ONE uniform primary-blue tone at every size (no
    // checkerboard), flagged/wrong-flag in error rose, questioned in
    // tertiary lavender — each distinct from hidden and opened, with
    // the glyph on top and numbers unchanged.
    val background = when {
        selected -> scheme.tertiaryContainer
        cell is MineCell.Revealed -> scheme.surface
        cell == MineCell.Exploded -> scheme.errorContainer
        cell == MineCell.Flagged || cell == MineCell.WrongFlag ->
            lerp(scheme.surface, scheme.error, 0.30f)
        cell == MineCell.Questioned -> lerp(scheme.surface, scheme.tertiary, 0.35f)
        else -> lerp(scheme.surface, scheme.primary, 0.40f)
    }
    val label = when (cell) {
        MineCell.Hidden -> ""
        MineCell.Flagged -> "⚑"
        MineCell.Questioned -> "?"
        is MineCell.Revealed -> if (cell.adjacent.toInt() == 0) "" else cell.adjacent.toString()
        MineCell.Mine -> "●"
        MineCell.Exploded -> "✹"
        MineCell.WrongFlag -> "×"
    }
    // TalkBack double-tap only fires onClick (reveal); the long-press flag
    // and double-tap chord ("Open neighbors") are unreachable that way, so
    // expose them as custom actions on the same merged semantics node.
    val cellSelected = selected
    val showReveal = cell == MineCell.Hidden || cell == MineCell.Questioned
    val showMark = MinesweeperLogic.canToggleMark(cell)
    val markLabel = stringResource(
        if (cell == MineCell.Flagged) R.string.minesweeper_remove_flag_action else R.string.minesweeper_mark_flag_action,
    )
    val revealLabel = stringResource(R.string.minesweeper_reveal_action)
    val openNeighborsLabel = stringResource(R.string.minesweeper_open_neighbors)
    val cellDescriptionData = MinesweeperLogic.cellDescriptionRes(row, col, cell)
    val cellDescription = stringResource(cellDescriptionData.resId, *cellDescriptionData.args.toTypedArray())
    val showChord = ((cell as? MineCell.Revealed)?.adjacent?.toInt() ?: 0) > 0 && onDoubleClick != null
    // Reveal settle: the cell pops when its label changes (hidden ->
    // number/flag/question/mine); seeded with the current label so the
    // dealt board does not pop on first composition. Empty revealed
    // cells keep label "" like hidden ones and simply recolour.
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val cellPop = remember { Animatable(1f) }
    var prevCellLabel by remember { mutableStateOf(label) }
    LaunchedEffect(label) {
        val wasLabel = prevCellLabel
        prevCellLabel = label
        if (wasLabel != label && !reduceMotionNow.value) {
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
            .background(background)
            .then(
                if (cell is MineCell.Revealed) {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                } else {
                    Modifier
                },
            )
            .semantics {
                contentDescription = cellDescription
                this.selected = cellSelected
                if (enabled) {
                    customActions = buildList {
                        if (showReveal) {
                            add(
                                CustomAccessibilityAction(revealLabel) {
                                    onClick()
                                    true
                                },
                            )
                        }
                        if (showMark) {
                            add(
                                CustomAccessibilityAction(markLabel) {
                                    onLongClick()
                                    true
                                },
                            )
                        }
                        if (showChord) {
                            add(
                                CustomAccessibilityAction(openNeighborsLabel) {
                                    onDoubleClick?.invoke()
                                    true
                                },
                            )
                        }
                    }
                }
            }
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick, onDoubleClick = onDoubleClick),
        contentAlignment = Alignment.Center,
    ) {
        if (label.isNotEmpty()) {
            Text(
                label,
                color = when {
                    cell == MineCell.Exploded || cell == MineCell.WrongFlag -> MaterialTheme.colorScheme.error
                    cell is MineCell.Revealed -> mineNumberColor(cell.adjacent.toInt())
                    else -> MaterialTheme.colorScheme.onSurface
                },
                fontWeight = FontWeight.Bold,
                style = when {
                    numberFontSize != null -> MaterialTheme.typography.titleMedium.copy(
                        fontSize = numberFontSize,
                        lineHeight = numberFontSize * 1.15f,
                    )

                    compact -> MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp, lineHeight = 18.sp)

                    else -> MaterialTheme.typography.titleMedium
                },
            )
        }
    }
}

@Composable
private fun mineNumberColor(number: Int) = when (number) {
    1 -> Color(0xFF4C8DFF)
    2 -> Color(0xFF43B581)
    3 -> Color(0xFFF26D6D)
    4 -> Color(0xFFA78BFA)
    5 -> Color(0xFFE8A13C)
    6 -> Color(0xFF3EC6C6)
    7 -> MaterialTheme.colorScheme.onSurface
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
