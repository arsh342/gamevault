package app.gamevault.ui.puzzle.wordsearch
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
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
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.puzzle.PuzzleViewModel
import app.gamevault.ui.puzzle.WordSearchLogic
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WordSearchScreen(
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

    val levelLabel = when (setup.puzzleLevel) {
        PuzzleLevel.EASY -> stringResource(R.string.wordsearch_level_easy)
        PuzzleLevel.MEDIUM -> stringResource(R.string.wordsearch_level_medium)
        PuzzleLevel.HARD -> stringResource(R.string.wordsearch_level_hard)
        PuzzleLevel.EXPERT -> stringResource(R.string.common_difficulty_expert)
    }
    val themeId = (snapshot?.view as? PuzzleView.WordSearch)?.theme ?: setup.wordTheme

    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    Column(Modifier.fillMaxSize()) {
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = "$levelLabel · ${wordSearchThemeLabel(themeId)}",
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
                Text(errorText ?: stringResource(R.string.wordsearch_preparing))
            }
        } else {
            val state = loaded
            val board = state.view as? PuzzleView.WordSearch
            if (state.status == PuzzleStatus.PAUSED) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TopBarPause(paused = true, onPause = vm::pause, onResume = vm::resume)
                }
            } else if (board != null) {
                val rows = board.rows.toInt()
                val cols = board.cols.toInt()
                Column(
                    Modifier.weight(1f).fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    WordStats(state, board, vm.elapsedMs)
                    if (!wide600) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            RulesInfoButton(onSheetOpen = onRulesOpen, onSheetDismiss = onRulesDismiss)
                            TopBarPause(
                                paused = state.status == PuzzleStatus.PAUSED,
                                onPause = vm::pause,
                                onResume = vm::resume,
                                enabled = state.status == PuzzleStatus.PLAYING ||
                                    state.status == PuzzleStatus.PAUSED,
                            )
                        }
                    }
                    // FlowRow (not fixed chunks of 4) so long words wrap at
                    // large font scales instead of overflowing the row.
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        board.words.forEach { word ->
                            val found = word.found != null
                            val wordDesc = stringResource(
                                R.string.wordsearch_a11y_word,
                                word.word,
                                stringResource(
                                    if (found) {
                                        R.string.wordsearch_a11y_found
                                    } else {
                                        R.string.wordsearch_a11y_not_found
                                    },
                                ),
                            )
                            Text(
                                word.word,
                                color = if (found) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (found) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.semantics {
                                    contentDescription = wordDesc
                                },
                            )
                        }
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        // Portrait stage (taller than wide): the board fills
                        // the weighted box on both axes — cells are laid out
                        // by weight, the drag mapping splits width/height,
                        // and the found-pill Canvas already uses independent
                        // cellW/cellH. Wider-than-tall stages keep the old
                        // cols/rows-aspect square board.
                        val fillPortraitAxes = maxHeight >= maxWidth
                        val boardWidth = minOf(maxWidth, maxHeight * (cols.toFloat() / rows))
                        Box(
                            if (fillPortraitAxes) {
                                Modifier.fillMaxSize()
                            } else {
                                Modifier.width(boardWidth).aspectRatio(cols.toFloat() / rows)
                            },
                        ) {
                            WordGrid(
                                board = board,
                                enabled = state.status == PuzzleStatus.PLAYING,
                                fillPortraitAxes = fillPortraitAxes,
                                onSelect = { startRow, startCol, endRow, endCol ->
                                    vm.act(
                                        PuzzleAction.WordSelect(
                                            startRow.toUByte(),
                                            startCol.toUByte(),
                                            endRow.toUByte(),
                                            endCol.toUByte(),
                                        ),
                                    )
                                },
                            )
                        }
                    }
                    errorText?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.wordsearch_grid_unavailable),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }

    if (showResult) {
        val movesCount = snapshot?.moves?.toInt() ?: 0
        val elapsedSec = (snapshot?.elapsedMs?.toLong()?.div(1_000) ?: 0L).toInt()
        PuzzleResultSheet(
            gameId = setup.gameId,
            title = stringResource(
                if (snapshot?.status == PuzzleStatus.WON) {
                    R.string.wordsearch_result_complete
                } else {
                    R.string.wordsearch_result_over
                },
            ),
            details = pluralStringResource(
                R.plurals.wordsearch_result_details,
                movesCount,
                movesCount,
                elapsedSec,
            ) + (
                lastRecord?.bestTimeMs?.toLong()?.let {
                    stringResource(R.string.wordsearch_result_best_suffix, (it / 1_000).toInt())
                } ?: ""
                ),
            setupLabel = stringResource(R.string.wordsearch_new_theme),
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

/**
 * Display label for a core Word Search theme id: exact-match the known ids
 * to resources, fall back to capitalising an unknown id.
 */
@Composable
private fun wordSearchThemeLabel(themeId: String?): String = when (themeId) {
    "animals" -> stringResource(R.string.wordsearch_theme_animals)
    "food" -> stringResource(R.string.wordsearch_theme_food)
    "space" -> stringResource(R.string.wordsearch_theme_space)
    "sports" -> stringResource(R.string.wordsearch_theme_sports)
    "nature" -> stringResource(R.string.wordsearch_theme_nature)
    "ocean" -> stringResource(R.string.wordsearch_theme_ocean)
    "weather" -> stringResource(R.string.wordsearch_theme_weather)
    "music" -> stringResource(R.string.wordsearch_theme_music)
    null -> stringResource(R.string.wordsearch_random_theme)
    else -> themeId.replaceFirstChar(Char::uppercase)
}

@Composable
private fun WordStats(snapshot: PuzzleSnapshot, board: PuzzleView.WordSearch, elapsedMsState: StateFlow<Long>) {
    val elapsedMs by elapsedMsState.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            stringResource(
                R.string.wordsearch_words_found,
                board.words.count { it.found != null },
                board.words.size,
            ),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(R.string.wordsearch_seconds, (elapsedMs / 1_000).toInt()),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun WordGrid(
    board: PuzzleView.WordSearch,
    enabled: Boolean,
    fillPortraitAxes: Boolean,
    onSelect: (Int, Int, Int, Int) -> Unit,
) {
    val rows = board.rows.toInt()
    val cols = board.cols.toInt()
    val gapPx = with(LocalDensity.current) { 3.dp.toPx() }
    var dragStart by remember(board) { mutableStateOf<Pair<Int, Int>?>(null) }
    var dragEnd by remember(board) { mutableStateOf<Pair<Int, Int>?>(null) }
    // Two-tap alternative to dragging (tap a cell, then its partner): the
    // drag-only path gave TalkBack / switch users no way to select a word.
    var tapStart by remember(board) { mutableStateOf<Pair<Int, Int>?>(null) }
    val foundCells = remember(board.words, rows, cols) {
        board.words.flatMap { word ->
            word.found?.let { span -> WordSearchLogic.spanIndices(span, rows, cols) }.orEmpty()
        }.toSet()
    }
    // Tap-start selection and non-straight drags are screen-local (only a
    // completed selection reaches the VM, which cues its outcome), so
    // they tick/buzz here. Drag same-cell ends stay silent (a tap).
    val tactile = LocalTactileFeedback.current
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)

    // Portrait: fill the stage box (no cols/rows aspect) so rows/cells
    // stretch on the height axis; landscape keeps the aspect-ratio box.
    BoxWithConstraints(
        if (fillPortraitAxes) {
            Modifier.fillMaxSize()
        } else {
            Modifier.fillMaxWidth().aspectRatio(cols.toFloat() / rows)
        },
    ) {
        // Letter size follows the cell height in portrait (cellH =
        // maxHeight/rows, the axis the fill stretches) instead of the
        // width-only compact test; landscape keeps the width test.
        val compact = if (fillPortraitAxes) {
            maxHeight / rows.coerceAtLeast(1) < 28.dp
        } else {
            maxWidth / cols < 28.dp
        }
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize()
                    .pointerInput(board, enabled) {
                        if (!enabled) return@pointerInput
                        var start: Pair<Int, Int>? = null
                        var end: Pair<Int, Int>? = null
                        detectDragGestures(
                            onDragStart = { offset ->
                                start = WordSearchLogic.gridCell(
                                    offset.x,
                                    offset.y,
                                    size.width.toFloat(),
                                    size.height.toFloat(),
                                    rows,
                                    cols,
                                    gapPx,
                                )
                                end = start
                                dragStart = start
                                dragEnd = end
                            },
                            onDrag = { change, _ ->
                                val cell = WordSearchLogic.gridCell(
                                    change.position.x,
                                    change.position.y,
                                    size.width.toFloat(),
                                    size.height.toFloat(),
                                    rows,
                                    cols,
                                    gapPx,
                                )
                                if (cell != null && start != null) {
                                    end = cell
                                    dragEnd = cell
                                }
                            },
                            onDragEnd = {
                                val first = start
                                val last = end
                                // first == last is a tap, not a selection: the
                                // core counts every select as a move, so a
                                // same-cell "selection" would charge a move
                                // (and a reject buzz) for merely touching one.
                                if (first != null && last != null && first != last) {
                                    if (WordSearchLogic.lineIndices(
                                            first.first,
                                            first.second,
                                            last.first,
                                            last.second,
                                            rows,
                                            cols,
                                        ) != null
                                    ) {
                                        onSelect(first.first, first.second, last.first, last.second)
                                    } else {
                                        tactile.reject()
                                    }
                                }
                                start = null
                                end = null
                                dragStart = null
                                dragEnd = null
                            },
                            onDragCancel = {
                                start = null
                                end = null
                                dragStart = null
                                dragEnd = null
                            },
                        )
                    },
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                repeat(rows) { row ->
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        repeat(cols) { col ->
                            val index = row * cols + col
                            val lineStart = dragStart ?: tapStart
                            val lineEnd = dragEnd ?: tapStart
                            val selected = WordSearchLogic.lineIndices(
                                lineStart?.first ?: -1,
                                lineStart?.second ?: -1,
                                lineEnd?.first ?: -2,
                                lineEnd?.second ?: -2,
                                rows,
                                cols,
                            )?.contains(index) == true
                            val found = index in foundCells
                            // Found-word settle: pop when this cell joins a
                            // found word; seeded false-state per cell so a
                            // restored board does not pop on first frame.
                            val foundPop = remember { Animatable(1f) }
                            var prevFound by remember { mutableStateOf(found) }
                            LaunchedEffect(found) {
                                val wasFound = prevFound
                                prevFound = found
                                if (!wasFound && found && !reduceMotionNow.value) {
                                    foundPop.snapTo(0.75f)
                                    foundPop.animateTo(1f, VaultMotion.piece())
                                }
                            }
                            val letter = board.letters.getOrElse(row) { "" }.getOrNull(col)?.toString() ?: ""
                            val cellDesc = stringResource(
                                R.string.cell_description,
                                row + 1,
                                col + 1,
                                letter,
                            ) + if (found) {
                                ", " + stringResource(R.string.wordsearch_a11y_in_found_word)
                            } else {
                                ""
                            }
                            val cellState = if (tapStart == (row to col)) {
                                stringResource(R.string.wordsearch_a11y_selected_as_start)
                            } else {
                                null
                            }
                            Box(
                                Modifier.weight(1f).fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = foundPop.value
                                        scaleY = foundPop.value
                                    }
                                    .background(
                                    when {
                                        selected -> MaterialTheme.colorScheme.tertiaryContainer

                                        // Found words show through the pill on top.
                                        found -> androidx.compose.ui.graphics.Color.Transparent

                                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                    RoundedCornerShape(6.dp),
                                ).then(
                                    if (!selected && !found) {
                                        Modifier.border(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant,
                                            RoundedCornerShape(6.dp),
                                        )
                                    } else {
                                        Modifier
                                    },
                                ).semantics {
                                    contentDescription = cellDesc
                                    if (cellState != null) {
                                        stateDescription = cellState
                                    }
                                }.clickable(enabled = enabled) {
                                    val cell = row to col
                                    val pending = tapStart
                                    when {
                                        pending == null -> {
                                            tapStart = cell
                                            tactile.select()
                                        }

                                        pending == cell -> {
                                            tapStart = null
                                            tactile.select()
                                        }

                                        else -> {
                                            if (WordSearchLogic.lineIndices(pending.first, pending.second, row, col, rows, cols) != null) {
                                                onSelect(pending.first, pending.second, row, col)
                                            } else {
                                                tactile.reject()
                                            }
                                            tapStart = null
                                        }
                                    }
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    letter,
                                    style = if (compact) {
                                        MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp, lineHeight = 18.sp)
                                    } else {
                                        MaterialTheme.typography.titleMedium
                                    },
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
            // Found-word pills drawn OVER the boxes: one continuous capsule
            // per word (no breaks at cell gaps), colored by direction —
            // horizontal, vertical, diagonal down-right, diagonal down-left.
            Canvas(Modifier.fillMaxSize()) {
                val gap = 3.dp.toPx()
                val cellW = (size.width - gap * (cols - 1)) / cols
                val cellH = (size.height - gap * (rows - 1)) / rows
                fun center(row: Int, col: Int) = Offset(
                    col * (cellW + gap) + cellW / 2,
                    row * (cellH + gap) + cellH / 2,
                )
                board.words.forEach { word ->
                    val span = word.found ?: return@forEach
                    val sr = span.startRow.toInt()
                    val sc = span.startCol.toInt()
                    val er = span.endRow.toInt()
                    val ec = span.endCol.toInt()
                    val dr = er - sr
                    val dc = ec - sc
                    val color = when {
                        dr == 0 -> androidx.compose.ui.graphics.Color(0xFF6BA8FF)
                        dc == 0 -> androidx.compose.ui.graphics.Color(0xFFFFB84D)
                        (dr > 0) == (dc > 0) -> androidx.compose.ui.graphics.Color(0xFF7ED491)
                        else -> androidx.compose.ui.graphics.Color(0xFFC99BFF)
                    }.copy(alpha = 0.45f)
                    drawLine(
                        color = color,
                        start = center(sr, sc),
                        end = center(er, ec),
                        strokeWidth = minOf(cellW, cellH) * 0.85f,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}
