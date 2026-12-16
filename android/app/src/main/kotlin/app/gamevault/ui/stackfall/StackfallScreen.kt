package app.gamevault.ui.stackfall
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.StackfallControl
import app.gamevault.core.StackfallPiece
import app.gamevault.core.StackfallSnapshot
import app.gamevault.feedback.Feedback
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.RotateGlyph
import app.gamevault.ui.components.ResultLine
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.RulesInfoButton
import app.gamevault.ui.components.TopBarControlPill
import app.gamevault.ui.components.TopBarPause
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The only snapshot fields the chrome (top bar, pills, next-piece preview,
 * controls enabled-state, result-sheet trigger) reads, projected by
 * [stackfallChromeState] and deduplicated, so a 16 ms tick that changes
 * none of them does not recompose the screen root — only the board
 * collects the full snapshot flow (see [StackfallBoard]).
 */
private data class StackfallChrome(
    val score: UInt,
    val level: UByte,
    val lines: UInt,
    val next: StackfallPiece?,
    val gameOver: Boolean,
)

private fun StackfallSnapshot.stackfallChromeState(): StackfallChrome = StackfallChrome(
    score = score,
    level = level,
    lines = lines,
    next = next,
    gameOver = gameOver,
)

@Composable
fun StackfallScreen(vm: StackfallViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val chromeFlow = remember(vm.snapshot) { vm.snapshot.map { it.stackfallChromeState() }.distinctUntilChanged() }
    // remember{} around the initial read: evaluating vm.snapshot.value in
    // the argument would subscribe this root scope to the raw snapshot
    // flow and recompose it on every tick, defeating the projection.
    val chrome by chromeFlow.collectAsStateWithLifecycle(initialValue = remember(vm.snapshot) { vm.snapshot.value.stackfallChromeState() })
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
    // ticker/gravity would keep running behind it: auto-pause on open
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
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        GameTopBar(localizedGameName(vm.setup.gameId, vm.setup.gameName), stringResource(R.string.stackfall_caption_score_level, chrome.score.toInt(), chrome.level.toInt()), onClose, vm::restart, onNewSetup, actions = {
            TopBarControlPill(onRestart = vm::restart, onNewSetup = onNewSetup) {
                RulesInfoButton(onSheetOpen = onRulesOpen, onSheetDismiss = onRulesDismiss)
                // Pause is hidden at game over unless the game is paused.
                if (paused) {
                    TopBarPause(paused = true, onPause = vm::pause, onResume = vm::resume)
                } else if (!chrome.gameOver) {
                    TopBarPause(paused = false, onPause = vm::pause, onResume = vm::resume)
                }
            }
        })
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().padding(vertical = Tokens.Space.xs),
            contentAlignment = Alignment.Center,
        ) {
            if (maxHeight < 600.dp && maxWidth > maxHeight) {
                // Short-wide slots (<600dp high and landscape: landscape
                // phones ~411dp, tablet landscape ~500dp): board LEFT with
                // SQUARE cells bound by the full slot height
                // (cell = slotH/20, boardW = cell*11, boardH = slotH), and
                // the plaques + controls in the remaining-width column to
                // its right. The previous height-bound rectangular-cell
                // fit (aspect up to 1.5 plus a 55% width cap) collapsed
                // at short heights: slotH ~430dp gave cellH ~22dp capped
                // by width to a tiny cellW, leaving a narrow portrait
                // panel ~1/3 of the width centred on tablet landscape.
                // Square cells keep the well undistorted and full-height
                // (tablet landscape cell ~21dp; a landscape phone's
                // ~340dp slot gives ~17dp — the physical limit of fitting
                // 20 rows in that height). The landscape guard keeps
                // short-but-portrait windows on the tall branch below.
                // The well is 11 cols x 20 rows.
                val cell = maxHeight / 20f
                val boardHeight = cell * 20f
                val boardWidth = cell * 11f
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        Modifier.width(boardWidth).height(boardHeight),
                        shape = RoundedCornerShape(Tokens.Radius.m),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        StackfallBoard(vm.snapshot, Modifier.fillMaxSize(), 1f)
                    }
                    Column(Modifier.weight(1f).widthIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                            ScorePill(pluralStringResource(R.plurals.stackfall_lines, chrome.lines.toInt(), chrome.lines.toInt()), stringResource(R.string.stackfall_lines_label))
                            ScorePill(chrome.level.toInt().toString(), stringResource(R.string.stackfall_level_label))
                            NextPiecePreview(chrome.next)
                        }
                        StackfallControlsShortWide(enabled = !chrome.gameOver && !paused, onInput = vm::input)
                    }
                }
            } else {
                // Header and controls span the board's width, not the
                // stage's: stage-wide rows stranded Lines/Drop at the
                // stage edges. Both rows have fixed heights, so the
                // board slot's height is known here and boardWidth
                // matches the slot's own sizing below exactly.
                val fullWidthBoardHeight = maxWidth * (20f / 11f)
                val compact = maxHeight < fullWidthBoardHeight + 64.dp + StackfallControlHeight + Tokens.Space.m * 2
                val headerHeight = if (compact) 52.dp else 64.dp
                val rowGap = if (compact) Tokens.Space.xs else Tokens.Space.m
                val slotHeight = (maxHeight - headerHeight - StackfallControlHeight - rowGap * 2).coerceAtLeast(0.dp)
                // The well is 11 cols x 20 rows (snapshot.width/height).
                // Fit the well to the full canvas. Cells widen only when
                // the available height cannot fit a square 11x20 grid.
                val boardWidth: Dp
                val boardHeight: Dp
                boardWidth = maxWidth
                boardHeight = minOf(slotHeight, boardWidth * (20f / 11f))
                val canvasWidth = (boardWidth - 6.dp).coerceAtLeast(0.dp).value
                val canvasHeight = (boardHeight - 6.dp).coerceAtLeast(0.dp).value
                val cellAspect = if (canvasHeight > 0f) {
                    (canvasWidth * 20f / (canvasHeight * 11f)).coerceAtLeast(1f)
                } else {
                    1f
                }
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(rowGap),
                ) {
                    Box(
                        Modifier.width(boardWidth).height(headerHeight),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                            ScorePill(pluralStringResource(R.plurals.stackfall_lines, chrome.lines.toInt(), chrome.lines.toInt()), stringResource(R.string.stackfall_lines_label))
                            ScorePill(chrome.level.toInt().toString(), stringResource(R.string.stackfall_level_label))
                            NextPiecePreview(chrome.next, compact)
                        }
                    }
                    // Size the board from this slot's actual constraints
                    // (the space the header/controls rows leave behind),
                    // not from a guessed chrome allowance off the full
                    // height, which squeezed the card into its slot.
                    // boardWidth/boardHeight/cellAspect come from the
                    // slot maths above, so header, board and controls
                    // all share the one board width.
                    Box(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            Modifier.width(boardWidth).height(boardHeight),
                            shape = RoundedCornerShape(Tokens.Radius.m),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            StackfallBoard(vm.snapshot, Modifier.fillMaxSize(), cellAspect)
                        }
                    }
                    StackfallControls(enabled = !chrome.gameOver && !paused, onInput = vm::input, modifier = Modifier.width(boardWidth))
                }
            }
        }
    }
    if (showResult) {
        // Endless score chase: Score/Best only, never a defeat/win title.
        ResultSheet(
            gameId = vm.setup.gameId,
            status = ResultStatus.GAME_OVER,
            titleOverride = if (newBestScore) stringResource(R.string.common_new_best_score) else stringResource(R.string.common_score_value, chrome.score.toInt()),
            line = resultLine ?: ResultLine.Record(R.string.result_score_best_lines, chrome.score.toInt(), bestScore, chrome.lines.toInt()),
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
private fun NextPiecePreview(next: app.gamevault.core.StackfallPiece?) {
    NextPiecePreview(next, compact = false)
}

@Composable
private fun NextPiecePreview(next: app.gamevault.core.StackfallPiece?, compact: Boolean) {
    val cellSize = if (compact) 8.dp else 12.dp
    val cellGap = if (compact) 1.dp else 2.dp
    Surface(shape = RoundedCornerShape(Tokens.Radius.m), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(
            Modifier.padding(
                horizontal = if (compact) Tokens.Space.xs else Tokens.Space.s,
                vertical = if (compact) 2.dp else Tokens.Space.xs,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (next == null) {
                Text("—", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            } else {
                val cells = next.cells
                val minX = cells.minOfOrNull { it.x.toInt() } ?: 0
                val maxX = cells.maxOfOrNull { it.x.toInt() } ?: 0
                val minY = cells.minOfOrNull { it.y.toInt() } ?: 0
                val maxY = cells.maxOfOrNull { it.y.toInt() } ?: 0
                Column(verticalArrangement = Arrangement.spacedBy(cellGap)) {
                    for (row in maxY downTo minY) {
                        Row(horizontalArrangement = Arrangement.spacedBy(cellGap)) {
                            for (col in minX..maxX) {
                                val filled = cells.any { it.x.toInt() == col && it.y.toInt() == row }
                                Box(
                                    Modifier.size(cellSize).background(
                                        if (filled) blockColor(next.kind.toInt() + 1) else Color.Transparent,
                                        RoundedCornerShape(2.dp),
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.stackfall_next),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ScorePill(value: String, label: String) {
    Surface(shape = RoundedCornerShape(Tokens.Radius.m), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.xs), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StackfallBoard(snapshotFlow: StateFlow<StackfallSnapshot>, modifier: Modifier = Modifier, cellAspect: Float = 1f) {
    // The board is the only collector of the full snapshot flow: every
    // tick recomposes this board (and its Canvas), never the chrome.
    val snapshot by snapshotFlow.collectAsStateWithLifecycle()
    // Canvas (not 200 Boxes): the board redraws every tick, and Box layout
    // churn at ~60fps was the screen's main cost. cellAspect is the cells'
    // width-to-height ratio; height-limited portrait boards widen cells to
    // use the full canvas width.
    val width = snapshot.width.toInt()
    val height = snapshot.height.toInt()
    // Boolean mask instead of a Set<Pair>: the draw loop used to allocate a
    // Pair per cell per frame for the membership test.
    val activeMask = remember(snapshot.current, width, height) {
        BooleanArray(width * height).also { mask ->
            snapshot.current?.cells?.forEach { cell ->
                val cx = cell.x.toInt()
                val cy = cell.y.toInt()
                if (cx in 0 until width && cy in 0 until height) {
                    mask[cy * width + cx] = true
                }
            }
        }
    }
    val activeKind = (snapshot.current?.kind?.toInt() ?: 0) + 1
    val emptyCell = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f)
    Canvas(modifier.padding(3.dp)) {
        // cellW = cellAspect * cellH, fitted inside the canvas and
        // centred: cellH is bounded by both the canvas height and the
        // canvas width divided by the total aspect the well needs.
        val aspect = cellAspect.coerceAtLeast(1f)
        val cellH = minOf(size.height / height, size.width / (width * aspect))
        val cellW = cellH * aspect
        val ox = (size.width - cellW * width) / 2f
        val oy = (size.height - cellH * height) / 2f
        val radius = 3.dp.toPx()
        val gap = 2.dp.toPx()
        val rectW = (cellW - gap).coerceAtLeast(0f)
        val rectH = (cellH - gap).coerceAtLeast(0f)
        for (row in 0 until height) {
            for (col in 0 until width) {
                val cellIndex = row * width + col
                val base = snapshot.cells.getOrElse(cellIndex) { 0 }.toUByte().toInt()
                val value = if (activeMask[cellIndex]) activeKind else base
                val cellTopLeft = Offset(ox + col * cellW, oy + (height - 1 - row) * cellH)
                val cellSize = Size(rectW, rectH)
                val cellRadius = CornerRadius(radius, radius)
                if (value == 0) {
                    drawRoundRect(
                        color = emptyCell,
                        topLeft = cellTopLeft,
                        size = cellSize,
                        cornerRadius = cellRadius,
                    )
                    drawRoundRect(
                        color = emptyCell.copy(alpha = 0.65f),
                        topLeft = cellTopLeft,
                        size = cellSize,
                        cornerRadius = cellRadius,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                } else {
                    drawRoundRect(
                        color = blockColor(value),
                        topLeft = cellTopLeft,
                        size = cellSize,
                        cornerRadius = cellRadius,
                    )
                }
            }
        }
    }
}

private val StackfallControlHeight = 48.dp

@Composable
private fun StackfallControls(enabled: Boolean, onInput: (StackfallControl, Boolean) -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    // Five equal-width, equal-height controls stay legible on phone widths.
    // Arrows are drawn vectors centred in their pills (see HoldButton),
    // never text glyphs, whose font metrics sat visibly off-centre.
    val rotateDescription = stringResource(R.string.tangram_rotate)
    val dropDescription = stringResource(R.string.stackfall_drop)
    BoxWithConstraints(modifier.padding(horizontal = Tokens.Space.s)) {
        val gap = if (maxWidth < 420.dp) 4.dp else 8.dp
        Row(
            Modifier.fillMaxWidth().height(StackfallControlHeight),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HoldButton(StackfallControl.LEFT, enabled, onInput, Modifier.weight(1f).height(StackfallControlHeight))
            HoldButton(StackfallControl.DOWN, enabled, onInput, Modifier.weight(1f).height(StackfallControlHeight))
            HoldButton(StackfallControl.RIGHT, enabled, onInput, Modifier.weight(1f).height(StackfallControlHeight))
            VaultTonalButton(
                onClick = { onInput(StackfallControl.ROTATE, true) },
                enabled = enabled,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.weight(1f).height(StackfallControlHeight).semantics { contentDescription = rotateDescription },
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    RotateGlyph(LocalContentColor.current)
                }
            }
            VaultButton(
                onClick = { onInput(StackfallControl.HARD_DROP, true) },
                enabled = enabled,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.weight(1f).height(StackfallControlHeight).semantics { contentDescription = dropDescription },
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    StackfallArrow(StackfallControl.DOWN, LocalContentColor.current)
                }
            }
        }
    }
}

@Composable
private fun StackfallControlsShortWide(enabled: Boolean, onInput: (StackfallControl, Boolean) -> Unit) {
    // Short-wide controls column (see the <600dp landscape branch): the
    // four icon pills share the column width in one row (weight 1f each,
    // 56dp tall like [StackfallControls]) and Drop takes a full-width row
    // below, so its label always fits in full. Same components,
    // semantics and interaction as the tall branch's single row.
    val rotateDescription = stringResource(R.string.tangram_rotate)
    val dropDescription = stringResource(R.string.stackfall_drop)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.s),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(StackfallControlHeight),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HoldButton(StackfallControl.LEFT, enabled, onInput, Modifier.weight(1f).height(StackfallControlHeight))
            HoldButton(StackfallControl.DOWN, enabled, onInput, Modifier.weight(1f).height(StackfallControlHeight))
            HoldButton(StackfallControl.RIGHT, enabled, onInput, Modifier.weight(1f).height(StackfallControlHeight))
            VaultTonalButton(
                onClick = { onInput(StackfallControl.ROTATE, true) },
                enabled = enabled,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.weight(1f).height(StackfallControlHeight).semantics { contentDescription = rotateDescription },
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    RotateGlyph(LocalContentColor.current)
                }
            }
        }
        VaultButton(
            onClick = { onInput(StackfallControl.HARD_DROP, true) },
            enabled = enabled,
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxWidth().height(StackfallControlHeight).semantics { contentDescription = dropDescription },
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                StackfallArrow(StackfallControl.DOWN, LocalContentColor.current)
            }
        }
    }
}

@Composable
private fun HoldButton(
    control: StackfallControl,
    enabled: Boolean,
    onInput: (StackfallControl, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = when (control) {
        StackfallControl.LEFT -> stringResource(R.string.stackfall_move_left)
        StackfallControl.RIGHT -> stringResource(R.string.stackfall_move_right)
        StackfallControl.DOWN -> stringResource(R.string.stackfall_soft_drop)
        else -> stringResource(R.string.tangram_rotate)
    }
    val interactionSource = remember { MutableInteractionSource() }
    // Touch and keyboard activation already pulse through the interaction
    // collector (Press on down, Release on up), and clickable's onClick
    // fires right after Release — the old onClick pulse moved the piece a
    // second cell per tap. TalkBack activation emits no interactions, so
    // onClick pulses only when no interaction press preceded it. (The
    // Press is emitted on down, well before the up that triggers onClick,
    // so the flag is settled by then.)
    var interactionPressSeen by remember { mutableStateOf(false) }
    LaunchedEffect(interactionSource, enabled) {
        if (!enabled) return@LaunchedEffect
        try {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        interactionPressSeen = true
                        onInput(control, true)
                    }

                    is PressInteraction.Release -> onInput(control, false)

                    is PressInteraction.Cancel -> {
                        interactionPressSeen = false
                        onInput(control, false)
                    }
                }
            }
        } finally {
            interactionPressSeen = false
            onInput(control, false)
        }
    }
    // Pill (50% corners) at the caller's weight x 56dp; the arrow is a
    // drawn vector centred by an inner fill-size Box, mirroring
    // DoodleJump's steer pills, so it cannot drift with font metrics.
    val arrowColor = if (enabled) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.38f)
    }
    Box(
        Modifier.then(modifier)
            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(50))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    if (!interactionPressSeen) {
                        onInput(control, true)
                        onInput(control, false)
                    }
                    interactionPressSeen = false
                },
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            StackfallArrow(control, arrowColor)
        }
    }
}

/**
 * Centred shaft-and-head arrow drawn symmetrically about the canvas
 * centre: tip and tail sit at equal distances either side of the
 * centre along the pointing axis, and the two head wings sit at equal
 * distances either side of that axis. The glyph is therefore centred
 * by construction, independent of any font.
 */
@Composable
private fun StackfallArrow(control: StackfallControl, color: Color) {
    Canvas(Modifier.size(28.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val unit = when (control) {
            StackfallControl.LEFT -> Offset(-1f, 0f)
            StackfallControl.DOWN -> Offset(0f, 1f)
            else -> Offset(1f, 0f)
        }
        val perp = Offset(-unit.y, unit.x)
        val len = size.minDimension * 0.66f
        val headLen = size.minDimension * 0.28f
        val headHalf = size.minDimension * 0.20f
        val strokeWidth = size.minDimension * 0.11f
        val tip = Offset(cx + unit.x * len / 2f, cy + unit.y * len / 2f)
        val tail = Offset(cx - unit.x * len / 2f, cy - unit.y * len / 2f)
        val base = Offset(tip.x - unit.x * headLen, tip.y - unit.y * headLen)
        val wing1 = Offset(base.x + perp.x * headHalf, base.y + perp.y * headHalf)
        val wing2 = Offset(base.x - perp.x * headHalf, base.y - perp.y * headHalf)
        drawLine(color, tail, tip, strokeWidth = strokeWidth, cap = StrokeCap.Round)
        drawLine(color, wing1, tip, strokeWidth = strokeWidth, cap = StrokeCap.Round)
        drawLine(color, wing2, tip, strokeWidth = strokeWidth, cap = StrokeCap.Round)
    }
}

private val BLOCK_COLORS = listOf(
    Color(0xFF35B7D5),
    Color(0xFFFFC247),
    Color(0xFF4B83E6),
    Color(0xFFEF6656),
    Color(0xFF53B879),
    Color(0xFFB17DDB),
    Color(0xFFE69C53),
    Color(0xFF8A9DAA),
    Color(0xFFE563B8),
    Color(0xFF2FD4C4),
)

private fun blockColor(value: Int): Color =
    if (value in 1..BLOCK_COLORS.size) BLOCK_COLORS[value - 1] else Color.Transparent
