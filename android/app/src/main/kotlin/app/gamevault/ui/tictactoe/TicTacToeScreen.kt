package app.gamevault.ui.tictactoe

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.Controller
import app.gamevault.core.Difficulty
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayMode
import app.gamevault.feedback.Feedback
import app.gamevault.ui.GameSetup
import app.gamevault.ui.components.GameCover
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.Piece
import app.gamevault.ui.components.PieceShape
import app.gamevault.ui.components.Plaque
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay

private val ContentMaxWidth = 560.dp

@Composable
fun TicTacToeScreen(vm: TicTacToeViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val reduceMotion = LocalReduceMotion.current
    val colors = VaultTheme.colors
    var showRules by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val board = snapshot.board as? BoardView.TicTacToe ?: return
    val cells = board.cells
    val winning = remember(board.winningLine) { board.winningLine.map { it.toInt() and 0xFF } }
    val over = snapshot.result != null
    val humanTurn = !snapshot.aiToMove && !over
    val moverMark = setup.seatLabels.getOrElse(snapshot.toMove.toInt()) { "" }
    val status = turnStatus(snapshot, setup.mode, setup.seatLabels)

    // The result sheet rises a moment after the last move lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }
    val celebrate = status == TurnStatus.YouWon || status is TurnStatus.NamedWinner

    val boardView: @Composable (Modifier) -> Unit = { m ->
        TicTacToeBoard(
            cells = cells,
            winningLine = winning,
            canPlay = { humanTurn && it.toUInt() in snapshot.legalMoves },
            humanTurn = humanTurn,
            gameOver = over,
            placeLabel = stringResource(R.string.cell_place, moverMark),
            onCell = vm::play,
            modifier = m,
        )
    }
    val plaques: @Composable (Boolean) -> Unit = { stacked -> Plaques(snapshot, setup, scores, stacked) }
    val statusSlot: @Composable () -> Unit = { StatusLine(status, snapshot) }
    val dock: @Composable () -> Unit = {
        ActionDock(canUndo = snapshot.canUndo, canRestart = snapshot.moveCount > 0u, onUndo = vm::undo, onRestart = vm::restart, onNewSetup = onNewSetup)
    }

    val scheme = MaterialTheme.colorScheme
    // A Surface, so text and icons get onSurface as their content colour.
    Surface(Modifier.fillMaxSize(), color = scheme.surface) {
        Box(
            Modifier
                .fillMaxSize()
                .focusRequester(focus)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        event.isCtrlPressed && event.key == Key.Z -> {
                            vm.undo()
                            true
                        }
                        else -> cellForKey(event.key.nativeKeyCode)?.let {
                            vm.play(it)
                            true
                        } ?: false
                    }
                },
        ) {
            Column(Modifier.fillMaxSize()) {
                GameTopBar(setup, onClose = onClose, onRules = { showRules = true }, onRestart = vm::restart, onNewSetup = onNewSetup)
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                ) {
                    val landscape = maxWidth > maxHeight * 1.1f
                    val areaWidth = maxWidth
                    val areaHeight = maxHeight
                    if (landscape) {
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.l, vertical = Tokens.Space.s),
                            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val boardSize = minOf(areaHeight - Tokens.Space.m * 2, areaWidth * 0.55f, ContentMaxWidth)
                            boardView(Modifier.size(boardSize))
                            Column(
                                Modifier.widthIn(max = 420.dp).weight(1f, fill = false).fillMaxHeight(),
                                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                plaques(false)
                                statusSlot()
                                Spacer(Modifier.weight(1f))
                                dock()
                            }
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.m),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.widthIn(max = ContentMaxWidth).padding(top = Tokens.Space.s)) { plaques(false) }
                            // Status and board stay together, a little above centre.
                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = BiasAlignment(0f, -0.4f)) {
                                val statusHeight = with(LocalDensity.current) { MaterialTheme.typography.titleLarge.lineHeight.toDp() } + Tokens.Space.m
                                val size = minOf(maxWidth, maxHeight - statusHeight - Tokens.Space.l, ContentMaxWidth).coerceAtLeast(160.dp)
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                                    Box(Modifier.width(size)) { statusSlot() }
                                    boardView(Modifier.size(size))
                                }
                            }
                            Box(Modifier.padding(top = Tokens.Space.s, bottom = Tokens.Space.l)) { dock() }
                        }
                    }
                }
            }

            // Paper-cut burst on a win (skipped with Reduce Motion).
            if (celebrate && showResult && !reduceMotion) {
                PaperBurst(
                    colors = listOf(colors.gameAccent(setup.gameId), scheme.primary, colors.seat(0), scheme.tertiary),
                    key = snapshot.revision,
                    modifier = Modifier.fillMaxSize(),
                    origin = Offset(0.5f, 0.4f),
                )
            }
        }
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            status = status,
            line = resultLine,
            onDismiss = { showResult = false },
            onPlayAgain = {
                showResult = false
                vm.restart()
            },
            onChangeSetup = {
                showResult = false
                onNewSetup()
            },
        )
    }

    if (showRules) {
        AlertDialog(
            onDismissRequest = { showRules = false },
            icon = { Icon(painterResource(R.drawable.ic_help), null) },
            title = { Text(stringResource(R.string.menu_how_to_play)) },
            text = { Text(stringResource(R.string.how_to_play_tictactoe)) },
            confirmButton = { TextButton(onClick = { showRules = false }) { Text(stringResource(R.string.got_it)) } },
        )
    }
}

/** Back, the game's name with mode and difficulty as the subtitle, and the overflow menu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GameTopBar(setup: GameSetup, onClose: () -> Unit, onRules: () -> Unit, onRestart: () -> Unit, onNewSetup: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Text(setup.gameName, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
        subtitle = { Text(modeLabel(setup.mode, setup.difficulty), maxLines = 1) },
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back)) }
        },
        actions = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.more_options)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    MenuItem(R.drawable.ic_help, R.string.menu_how_to_play) { menu = false; onRules() }
                    MenuItem(R.drawable.ic_restart_alt, R.string.restart) { menu = false; onRestart() }
                    MenuItem(R.drawable.ic_tune, R.string.menu_new_setup) { menu = false; onNewSetup() }
                }
            }
        },
    )
}

@Composable
private fun MenuItem(icon: Int, label: Int, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = { Icon(painterResource(icon), null) },
        onClick = onClick,
    )
}

@Composable
private fun Plaques(snapshot: GameSnapshot, setup: GameSetup, scores: List<Int>, stacked: Boolean) {
    val colors = VaultTheme.colors
    val over = snapshot.result != null
    val content: @Composable (Int, Modifier) -> Unit = { seat, m ->
        val player = snapshot.seats.getOrNull(seat)
        val isAi = player?.controller is Controller.Ai
        val active = !over && snapshot.toMove.toInt() == seat
        val mark = setup.seatLabels.getOrElse(seat) { "" }
        Plaque(
            name = player?.name.orEmpty(),
            detail = if (isAi) {
                difficultyLabel(setup.difficulty)
            } else {
                stringResource(if (seat == 0) R.string.plaque_first else R.string.plaque_second)
            },
            token = {
                Piece(
                    shape = if (seat == 0) PieceShape.X else PieceShape.O,
                    color = colors.seat(seat),
                    modifier = Modifier.size(24.dp),
                    contentDescription = mark,
                )
            },
            score = scores.getOrElse(seat) { 0 },
            active = active,
            thinking = active && isAi,
            stateLabel = if (active) stringResource(R.string.plaque_to_move) else null,
            modifier = m,
        )
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            snapshot.seats.indices.forEach { content(it, Modifier.fillMaxWidth()) }
        }
    } else {
        // Equal heights, so a detail that wraps at large text grows both plaques.
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            snapshot.seats.indices.forEach { content(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

/** The status line, in a fixed-height slot so the layout never jumps. */
@Composable
private fun StatusLine(status: TurnStatus, snapshot: GameSnapshot) {
    val colors = VaultTheme.colors
    val reduceMotion = LocalReduceMotion.current
    val style = MaterialTheme.typography.titleLarge
    val height = with(LocalDensity.current) { style.lineHeight.toDp() } + Tokens.Space.m
    AnimatedContent(
        targetState = status,
        transitionSpec = {
            if (reduceMotion) {
                fadeIn(tween(Tokens.Motion.quickMs)) togetherWith fadeOut(tween(Tokens.Motion.quickMs))
            } else {
                (fadeIn(tween(Tokens.Motion.quickMs)) + slideInVertically(tween(Tokens.Motion.standardMs)) { it / 3 }) togetherWith
                    (fadeOut(tween(Tokens.Motion.tapMs)) + slideOutVertically(tween(Tokens.Motion.quickMs)) { -it / 3 })
            }
        },
        contentAlignment = Alignment.Center,
        label = "status",
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) { s ->
        Row(
            Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val mover = snapshot.toMove.toInt()
            if (s is TurnStatus.YourTurn || s is TurnStatus.TurnOf) {
                Piece(if (mover == 0) PieceShape.X else PieceShape.O, colors.seat(mover), Modifier.size(18.dp))
                Spacer(Modifier.size(Tokens.Space.s))
            }
            Text(statusText(s), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Undo, Restart and New setup in an M3 Expressive floating toolbar. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ActionDock(canUndo: Boolean, canRestart: Boolean, onUndo: () -> Unit, onRestart: () -> Unit, onNewSetup: () -> Unit) {
    HorizontalFloatingToolbar(expanded = true, colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors()) {
        IconButton(onClick = onUndo, enabled = canUndo) { Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.undo)) }
        IconButton(onClick = onRestart, enabled = canRestart) { Icon(painterResource(R.drawable.ic_restart_alt), stringResource(R.string.restart)) }
        IconButton(onClick = onNewSetup) { Icon(painterResource(R.drawable.ic_tune), stringResource(R.string.menu_new_setup)) }
    }
}

/** The result (§7) in a Material bottom sheet: cover, headline, the stat line with its delta, and what next. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ResultSheet(
    gameId: String,
    status: TurnStatus,
    line: ResultLine?,
    onDismiss: () -> Unit,
    onPlayAgain: () -> Unit,
    onChangeSetup: () -> Unit,
) {
    val stackButtons = LocalDensity.current.fontScale > 1.3f
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = Tokens.Space.l, end = Tokens.Space.l, bottom = Tokens.Space.l),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                GameCover(gameId, Modifier.size(72.dp), cornerRadius = Tokens.Radius.m)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
                    Text(
                        statusText(status),
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.semantics {
                            heading()
                            liveRegion = LiveRegionMode.Assertive
                        },
                    )
                    ResultStat(line)
                }
            }
            val height = ButtonDefaults.MediumContainerHeight
            val again: @Composable (Modifier) -> Unit = {
                Button(
                    onClick = onPlayAgain,
                    shapes = ButtonDefaults.shapesFor(height),
                    contentPadding = ButtonDefaults.contentPaddingFor(height, hasStartIcon = true),
                    modifier = it.heightIn(min = height),
                ) {
                    Icon(painterResource(R.drawable.ic_play_arrow), null, Modifier.size(ButtonDefaults.iconSizeFor(height)))
                    Spacer(Modifier.size(ButtonDefaults.iconSpacingFor(height)))
                    Text(stringResource(R.string.play_again), style = ButtonDefaults.textStyleFor(height), maxLines = 1)
                }
            }
            val change: @Composable (Modifier) -> Unit = {
                FilledTonalButton(
                    onClick = onChangeSetup,
                    shapes = ButtonDefaults.shapesFor(height),
                    contentPadding = ButtonDefaults.contentPaddingFor(height, hasStartIcon = true),
                    modifier = it.heightIn(min = height),
                ) {
                    Icon(painterResource(R.drawable.ic_tune), null, Modifier.size(ButtonDefaults.iconSizeFor(height)))
                    Spacer(Modifier.size(ButtonDefaults.iconSpacingFor(height)))
                    Text(stringResource(R.string.menu_new_setup), style = ButtonDefaults.textStyleFor(height), maxLines = 1)
                }
            }
            if (stackButtons) {
                Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                    again(Modifier.fillMaxWidth())
                    change(Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                    again(Modifier.weight(1f))
                    change(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ResultStat(line: ResultLine?) {
    val scheme = MaterialTheme.colorScheme
    val text = when (line) {
        is ResultLine.Streak -> stringResource(R.string.result_streak, line.before, line.after)
        is ResultLine.StreakEnded -> stringResource(R.string.result_streak_ended, line.before)
        is ResultLine.Record -> line.text
        null -> ""
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
        if (line is ResultLine.Streak && line.newBest) {
            Surface(shape = MaterialTheme.shapes.small, color = scheme.primaryContainer, contentColor = scheme.onPrimaryContainer) {
                Text(
                    stringResource(R.string.result_new_best),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.xxs),
                )
            }
        }
    }
}

@Composable
private fun statusText(status: TurnStatus): String = when (status) {
    is TurnStatus.YourTurn -> stringResource(R.string.status_your_turn)
    is TurnStatus.AiThinking -> stringResource(R.string.status_ai_thinking, status.name)
    is TurnStatus.TurnOf -> stringResource(R.string.status_turn_of, status.name)
    TurnStatus.YouWon -> stringResource(R.string.result_you_won)
    is TurnStatus.OpponentWon -> stringResource(R.string.result_you_lost, status.name)
    is TurnStatus.NamedWinner -> stringResource(R.string.result_named_won, status.name)
    TurnStatus.Draw -> stringResource(R.string.result_draw)
}

@Composable
fun modeLabel(mode: PlayMode, difficulty: Difficulty): String = when (mode) {
    PlayMode.VS_AI -> stringResource(R.string.mode_vs_ai) + " · " + difficultyLabel(difficulty)
    else -> stringResource(R.string.mode_local)
}

@Composable
fun difficultyLabel(d: Difficulty): String = stringResource(
    when (d) {
        Difficulty.EASY -> R.string.difficulty_easy
        Difficulty.MEDIUM -> R.string.difficulty_medium
        Difficulty.HARD -> R.string.difficulty_hard
        else -> R.string.difficulty_hard
    },
)
