package app.gamevault.ui.nonogram

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** Clue numbers per row/column in the board view, mirroring the core's `CLUE_SLOTS`. */
private const val CLUE_SLOTS = 8

/**
 * Nonogram (one-seat turn game): clue gutters around a grid of tappable
 * cells. The Fill/X tool toggle above the board picks the move code —
 * a tap sends the cell index (fill toggle) or 1000 + cell (cross toggle);
 * tap-only in v1, no drag painting.
 */
@Composable
fun NonogramScreen(
    vm: TurnGameViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.Nonogram
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val rows = board.rows.toInt()
    val cols = board.cols.toInt()
    val cells = board.cells.map { it.toInt() }
    val rowClues = board.rowClues.map { it.toInt() }
    val colClues = board.colClues.map { it.toInt() }
    val rowDone = board.rowDone
    val colDone = board.colDone
    val over = snapshot.result != null
    val legalCodes = remember(snapshot.legalMoves) {
        snapshot.legalMoves.map { it.toInt() }.toSet()
    }
    val filled = cells.count { it == 1 }
    val doneLines = rowDone.count { it } + colDone.count { it }
    val statusText = if (snapshot.outcome is GameOutcome.Won) {
        stringResource(R.string.nonogram_status_solved_filled, filled)
    } else {
        stringResource(R.string.nonogram_status_filled_lines, filled, doneLines, rows + cols)
    }

    // The result sheet rises a moment after the solving move lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    // Local tool state (Fill by default); restart keeps the chosen tool.
    var fillTool by remember { mutableStateOf(true) }
    val onCell: (Int) -> Unit = { cell ->
        if (!over) vm.play(if (fillTool) cell else 1000 + cell)
    }
    val playEnabled = !over

    val statusLine: @Composable () -> Unit = {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.large,
        ) {
            Text(
                statusText,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
    val toolControls: @Composable () -> Unit = {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
        ) {
            ToolToggle(
                fillSelected = fillTool,
                enabled = playEnabled,
                onFillTool = { fillTool = true },
                onCrossTool = { fillTool = false },
            )
        }
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val boardView: @Composable (Modifier) -> Unit = { modifier ->
        NonogramBoard(
            rows = rows,
            cols = cols,
            cells = cells,
            rowClues = rowClues,
            colClues = colClues,
            rowDone = rowDone,
            colDone = colDone,
            legalCodes = legalCodes,
            fillTool = fillTool,
            enabled = playEnabled,
            onCell = onCell,
            modifier = modifier,
        )
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.nonogram_caption_size, rows, cols),
            onClose = onClose,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
            showActions = false,
            actions = {
                ActionDock(
                    canUndo = snapshot.canUndo,
                    canRestart = snapshot.moveCount > 0u,
                    onUndo = vm::undo,
                    onRestart = vm::restart,
                    onNewSetup = onNewSetup,
                )
            },
        )
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                )
                .then(if (wide600) Modifier else Modifier.widthIn(max = 600.dp))
                .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 24.dp),
        ) {
            if (maxHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open):
                // board left, status and tools right.
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        // The board composable owns slot sizing: it receives
                        // the whole slot and derives its square cell from it.
                        boardView(Modifier.fillMaxSize())
                    }
                    Column(
                        Modifier.widthIn(max = 340.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        statusLine()
                        toolControls()
                    }
                }
            } else if (wide600) {
                // Wide/tall (e.g. Fold): status and tool toggle share ONE
                // horizontal band above the board instead of stacking above
                // AND below it. The board is square (gutters + grid), so in
                // the stacked anatomy its cell is height-bound by the
                // ~112dp the status (~40dp) + gaps (2x12dp) + tools (48dp)
                // consume, leaving ~half the surplus width as side margins
                // around the felt. The band costs only 48dp + one 12dp gap,
                // returning ~52dp of slot height to the board; the board
                // slot itself already spans the full available width
                // (this screen has no 600/640dp width cap on wide windows —
                // the widthIn(max = 600.dp) above applies only when
                // !wide600). Phone portrait keeps the stacked column below.
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            statusLine()
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            toolControls()
                        }
                    }
                    Box(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        // The board composable owns slot sizing: it receives
                        // the whole slot and derives its square cell from it.
                        boardView(Modifier.fillMaxSize())
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    statusLine()
                    Box(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        // The board composable owns slot sizing: it receives
                        // the whole slot and derives its square cell from it.
                        boardView(Modifier.fillMaxSize())
                    }
                    toolControls()
                }
            }
        }
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            status = when (snapshot.outcome) {
                is GameOutcome.Won -> ResultStatus.WON
                is GameOutcome.Lost -> ResultStatus.LOST
                GameOutcome.Draw -> ResultStatus.DRAW
                GameOutcome.Ongoing -> ResultStatus.GAME_OVER
            },
            line = resultLine ?: if (snapshot.outcome is GameOutcome.Won) {
                SharedResultLine.Record(R.string.result_solved_moves, snapshot.moveCount.toInt())
            } else {
                SharedResultLine.Record(R.string.result_game_complete_moves, snapshot.moveCount.toInt())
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

/** Fill / X tool chips: the selected tool is the primary button. */
@Composable
private fun ToolToggle(
    fillSelected: Boolean,
    enabled: Boolean,
    onFillTool: () -> Unit,
    onCrossTool: () -> Unit,
) {
    val selectedDesc = stringResource(R.string.common_a11y_selected)
    val notSelectedDesc = stringResource(R.string.common_a11y_not_selected)
    Row(
        Modifier.fillMaxWidth().widthIn(max = 400.dp),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
    ) {
        if (fillSelected) {
            VaultButton(
                onClick = onFillTool,
                enabled = enabled,
                modifier = Modifier.weight(1f).semantics { stateDescription = selectedDesc },
            ) { Text(stringResource(R.string.nonogram_tool_fill)) }
        } else {
            VaultTonalButton(
                onClick = onFillTool,
                enabled = enabled,
                modifier = Modifier.weight(1f).semantics { stateDescription = notSelectedDesc },
            ) { Text(stringResource(R.string.nonogram_tool_fill)) }
        }
        if (!fillSelected) {
            VaultButton(
                onClick = onCrossTool,
                enabled = enabled,
                modifier = Modifier.weight(1f).semantics { stateDescription = selectedDesc },
            ) { Text(stringResource(R.string.nonogram_tool_cross)) }
        } else {
            VaultTonalButton(
                onClick = onCrossTool,
                enabled = enabled,
                modifier = Modifier.weight(1f).semantics { stateDescription = notSelectedDesc },
            ) { Text(stringResource(R.string.nonogram_tool_cross)) }
        }
    }
}

/** The clue numbers for one line: its non-zero slots, or `0` for an empty line. */
private fun displayClues(flat: List<Int>, line: Int): List<Int> = (0 until CLUE_SLOTS)
    .map { slot -> flat.getOrElse(line * CLUE_SLOTS + slot) { 0 } }
    .filter { it != 0 }
    .ifEmpty { listOf(0) }

/**
 * The board: a top gutter of stacked column clues, a left gutter of row
 * clues, and the tappable grid.
 *
 * Sizing (single source): this composable receives the whole felt slot
 * ([modifier] is fillMaxSize from the caller) and derives one square cell.
 * Clue gutters are fitted to their actual text at every size, so unused
 * three-cell margins do not make the grid unnecessarily small.
 *
 * Hit math (single source): there is no separate drag/coordinate mapping
 * (tap-only v1). The clickable cells are the laid-out boxes themselves,
 * each `Modifier.size(cell)` at origin
 * boardOrigin + pad + (rowClueW + cols*gap, colClueH + rows*gap) offsets.
 * Visual cell size/origin and hit area are the same layout values, so
 * they cannot drift apart.
 */
@Composable
private fun NonogramBoard(
    rows: Int,
    cols: Int,
    cells: List<Int>,
    rowClues: List<Int>,
    colClues: List<Int>,
    rowDone: List<Boolean>,
    colDone: List<Boolean>,
    legalCodes: Set<Int>,
    fillTool: Boolean,
    enabled: Boolean,
    onCell: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val gap = when {
        cols <= 5 -> 3.dp
        cols <= 10 -> 2.dp
        else -> 1.dp
    }
    // GameBoardSurface insets its content by Tokens.Space.s on every side.
    val surfacePad = Tokens.Space.s
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        // Fit gutters to the widest row clue and tallest column stack.
        // The font scales with the cell (clamped 9..28sp); fixed-point
        // passes account for the gutter size changing with that font.
        val maxRowClueEm = (0 until rows).maxOfOrNull { r ->
            displayClues(rowClues, r).joinToString(" ").fold(0f) { acc, ch ->
                acc + if (ch == ' ') 0.27f else 0.62f
            }
        } ?: 0f
        val maxColClueLines = (0 until cols).maxOfOrNull { c ->
            displayClues(colClues, c).size
        } ?: 1
        fun guttersFor(atCell: Dp): Pair<Dp, Dp> {
            val font = (atCell.value * 0.42f).coerceIn(9f, 28f)
            return (maxRowClueEm * font * 1.15f + 6f).dp to
                (maxColClueLines * 1.25f * font * 1.15f + 6f).dp
        }
        var cell = minOf(
            (maxWidth - surfacePad * 2 - gap * cols) / cols,
            (maxHeight - surfacePad * 2 - gap * rows) / rows,
        ).coerceAtLeast(0.dp)
        var gutters = guttersFor(cell)
        repeat(8) {
            cell = minOf(
                (maxWidth - surfacePad * 2 - gap * cols - gutters.first) / cols,
                (maxHeight - surfacePad * 2 - gap * rows - gutters.second) / rows,
            ).coerceAtLeast(0.dp)
            gutters = guttersFor(cell)
        }
        val rowClueW = gutters.first
        val colClueH = gutters.second
        val contentW = rowClueW + gap * cols + cell * cols
        val contentH = colClueH + gap * rows + cell * rows
        // Clue text scales with the cell (clamped so dense boards stay legible).
        val clueFontSp = (cell.value * 0.42f).coerceIn(9f, 28f).sp
        val clueStyle = MaterialTheme.typography.labelLarge.copy(
            fontSize = clueFontSp,
            lineHeight = (clueFontSp.value * 1.25f).sp,
        )
        val glyphSp = (cell.value * 0.55f).coerceIn(11f, 32f).sp
        GameBoardSurface(Modifier.size(surfacePad * 2 + contentW, surfacePad * 2 + contentH)) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            // Top gutter: column clues stacked vertically, bottom-aligned
            // so the last clue sits next to its column.
            Row(
                Modifier.size(contentW, colClueH),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                Box(Modifier.size(rowClueW, colClueH))
                repeat(cols) { c ->
                    val clues = displayClues(colClues, c)
                    val done = colDone.getOrElse(c) { false }
                    val clueDesc = stringResource(
                        R.string.nonogram_a11y_column_clues,
                        c + 1,
                        clues.joinToString(" "),
                    ) + ", " + stringResource(
                        if (done) R.string.nonogram_a11y_done else R.string.nonogram_a11y_in_progress,
                    )
                    Box(
                        Modifier
                            .size(cell, colClueH)
                            .semantics(mergeDescendants = true) {
                                contentDescription = clueDesc
                            },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom,
                        ) {
                            clues.forEach { clue ->
                                Text(
                                    "$clue",
                                    style = clueStyle,
                                    color = if (done) {
                                        scheme.onSurfaceVariant.copy(alpha = 0.45f)
                                    } else {
                                        scheme.onSurface
                                    },
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            repeat(rows) { r ->
                val rowClueList = displayClues(rowClues, r)
                val done = rowDone.getOrElse(r) { false }
                Row(
                    Modifier.size(contentW, cell),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    val rowClueDesc = stringResource(
                        R.string.nonogram_a11y_row_clues,
                        r + 1,
                        rowClueList.joinToString(" "),
                    ) + ", " + stringResource(
                        if (done) R.string.nonogram_a11y_done else R.string.nonogram_a11y_in_progress,
                    )
                    Box(
                        Modifier
                            .size(rowClueW, cell)
                            .semantics(mergeDescendants = true) {
                                contentDescription = rowClueDesc
                            },
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Text(
                            rowClueList.joinToString(" "),
                            style = clueStyle,
                            color = if (done) {
                                scheme.onSurfaceVariant.copy(alpha = 0.45f)
                            } else {
                                scheme.onSurface
                            },
                            textAlign = TextAlign.End,
                            maxLines = 1,
                        )
                    }
                    repeat(cols) { c ->
                        val idx = r * cols + c
                        val value = cells.getOrElse(idx) { 0 }
                        val label = stringResource(
                            R.string.cell_description,
                            r + 1,
                            c + 1,
                            when (value) {
                                1 -> stringResource(R.string.nonogram_a11y_filled)
                                2 -> stringResource(R.string.nonogram_a11y_cross)
                                else -> stringResource(R.string.cell_empty)
                            },
                        )
                        val code = if (fillTool) idx else 1000 + idx
                        NonogramCell(
                            value = value,
                            label = label,
                            glyphSp = glyphSp,
                            enabled = enabled && code in legalCodes,
                            onClick = { onCell(idx) },
                            modifier = Modifier.size(cell),
                        )
                    }
                }
            }
        }
        }
    }
}

/** One grid cell: filled is a solid block, cross is an × glyph, empty a well. */
@Composable
private fun NonogramCell(
    value: Int,
    label: String,
    glyphSp: TextUnit,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val background = if (value == 1) scheme.onSurface else scheme.surfaceContainerHighest
    // Fill/cross settle: pop when this cell's value changes; seeded so
    // a dealt puzzle does not pop on first composition.
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val cellPop = remember { Animatable(1f) }
    var prevValue by remember { mutableIntStateOf(value) }
    LaunchedEffect(value) {
        val wasValue = prevValue
        prevValue = value
        if (wasValue != value && !reduceMotionNow.value) {
            cellPop.snapTo(0.8f)
            cellPop.animateTo(1f, VaultMotion.piece())
        }
    }
    Box(
        modifier
            .graphicsLayer {
                scaleX = cellPop.value
                scaleY = cellPop.value
            }
            .semantics { contentDescription = label }
            .clip(RoundedCornerShape(2.dp))
            .background(background)
            .then(
                if (value != 1) {
                    Modifier.border(1.dp, scheme.outlineVariant, RoundedCornerShape(2.dp))
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (value == 2) {
            Text(
                "×",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = glyphSp,
                    lineHeight = glyphSp,
                ),
                fontWeight = FontWeight.Bold,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
