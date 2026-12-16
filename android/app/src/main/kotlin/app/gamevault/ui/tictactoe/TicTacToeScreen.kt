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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.Controller
import app.gamevault.core.Difficulty
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayMode
import app.gamevault.feedback.Feedback
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock as SharedActionDock
import app.gamevault.ui.components.GameTopBar as SharedGameTopBar
import app.gamevault.ui.components.GameCover
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.Piece
import app.gamevault.ui.components.PieceShape
import app.gamevault.ui.components.Plaque
import app.gamevault.ui.components.RulesInfoButton
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultIconButton
import app.gamevault.ui.components.VaultTextButton
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

private val ContentMaxWidth = 800.dp

@Composable
fun TicTacToeScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val reduceMotion = LocalReduceMotion.current
    val tactileFeedback = LocalTactileFeedback.current
    val colors = VaultTheme.colors

    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val board = snapshot.board as? BoardView.TicTacToe
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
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
        // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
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
    }
    val plaques: @Composable (Boolean) -> Unit = { stacked -> Plaques(snapshot, setup, scores, stacked) }
    val statusSlot: @Composable (Boolean) -> Unit = { compact -> StatusLine(status, snapshot, compact) }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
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

                        else -> cellForKey(event.key.nativeKeyCode)?.let { cell ->
                            // Keyboard moves take the same single-cue path as
                            // taps: a legal cell plays (VM Move), any other
                            // keyed cell is an illegal move (Reject buzz).
                            if (humanTurn && cell.toUInt() in snapshot.legalMoves) {
                                vm.play(cell)
                            } else {
                                tactileFeedback.reject()
                            }
                            true
                        } ?: false
                    }
                },
        ) {
            Column(Modifier.fillMaxSize()) {
                GameTopBar(setup, onClose = onClose, onRestart = vm::restart, onNewSetup = onNewSetup, topActions = { if (wide600) dock() })
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                ) {
                    val landscape = maxWidth > maxHeight * 1.1f
                    val areaWidth = maxWidth
                    val areaHeight = maxHeight
                    if (landscape && !wide600) {
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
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
                                statusSlot(false)
                                Spacer(Modifier.weight(1f))
                                dock()
                            }
                        }
                    } else if (wide600) {
                        // Wide windows (>=600dp): compact plaques + status
                        // form a slim top band, the board is centred in the
                        // remaining slot at min(width, height), and the dock
                        // lives in the top-bar pill (topActions above).
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.m),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(top = Tokens.Space.s),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                            ) {
                                Box(Modifier.weight(1f)) {
                                    Plaques(snapshot, setup, scores, stacked = false, compact = true)
                                }
                                Box(Modifier.weight(1f)) { statusSlot(false) }
                            }
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                BoxWithConstraints(contentAlignment = Alignment.Center) {
                                    val size = minOf(maxWidth, maxHeight, ContentMaxWidth).coerceAtLeast(0.dp)
                                    boardView(Modifier.size(size))
                                }
                            }
                        }
                    } else if (areaHeight < 480.dp) {
                        // Small heights (e.g. 206x366dp, 274x488dp windows):
                        // strictly compacted chrome is measured first —
                        // 40dp single-line plaques (CompactPlaque, ~11sp,
                        // ellipsis), a <=24dp status line and xs spacings —
                        // and the board then takes the height remaining in
                        // the weighted middle box. The old 140dp floor was
                        // gated on areaHeight >= 320dp, but areaHeight here
                        // is already after the 64dp top bar (and insets), so
                        // at 206x366dp it fell under that gate and the board
                        // collapsed to whatever was left. The floor is now
                        // unconditional in this branch: board = max(remaining,
                        // min(150dp, maxWidth)), still width-capped, so at
                        // 274dp wide the board stays the full 250dp width.
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.m),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.widthIn(max = ContentMaxWidth).padding(top = Tokens.Space.xs)) {
                                Plaques(snapshot, setup, scores, stacked = false, compact = true)
                            }
                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = BiasAlignment(0f, -0.4f)) {
                                val statusHeight = with(LocalDensity.current) { MaterialTheme.typography.titleSmall.lineHeight.toDp() }.coerceAtMost(24.dp)
                                val boardGap = Tokens.Space.xs
                                val minBoard = minOf(150.dp, maxWidth)
                                val size = minOf(
                                    maxWidth,
                                    maxHeight - statusHeight - boardGap,
                                    ContentMaxWidth,
                                ).coerceAtLeast(minBoard).coerceAtLeast(0.dp)
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(boardGap)) {
                                    Box(Modifier.width(size)) { statusSlot(true) }
                                    boardView(Modifier.size(size))
                                }
                            }
                            Box(Modifier.padding(top = Tokens.Space.xs, bottom = Tokens.Space.xs)) { dock() }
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
                                val size = minOf(maxWidth, maxHeight - statusHeight - Tokens.Space.l, ContentMaxWidth).coerceAtLeast(0.dp)
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                                    Box(Modifier.width(size)) { statusSlot(false) }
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
            onExit = {
                showResult = false
                onClose()
            },
        )
    }
}

/** Shared title-free back/actions chrome. */
@Composable
private fun GameTopBar(setup: GameSetup, onClose: () -> Unit, onRestart: () -> Unit, onNewSetup: () -> Unit, topActions: (@Composable () -> Unit)? = null) {
    SharedGameTopBar(
        title = localizedGameName(setup.gameId, setup.gameName),
        caption = "",
        onClose = onClose,
        onRestart = onRestart,
        onNewSetup = onNewSetup,
        showActions = false,
        actions = topActions?.let { { it() } },
    )
}

@Composable
private fun Plaques(snapshot: GameSnapshot, setup: GameSetup, scores: List<Int>, stacked: Boolean, compact: Boolean = false) {
    val colors = VaultTheme.colors
    val over = snapshot.result != null
    val content: @Composable (Int, Modifier) -> Unit = { seat, m ->
        val player = snapshot.seats.getOrNull(seat)
        val isAi = player?.controller is Controller.Ai
        val active = !over && snapshot.toMove.toInt() == seat
        val mark = setup.seatLabels.getOrElse(seat) { "" }
        val name = player?.name.orEmpty()
        val detail = if (isAi) {
            difficultyLabel(setup.difficulty)
        } else {
            stringResource(if (seat == 0) R.string.plaque_first else R.string.plaque_second)
        }
        val token: @Composable () -> Unit = {
            Piece(
                shape = if (seat == 0) PieceShape.X else PieceShape.O,
                color = colors.seat(seat),
                modifier = Modifier.size(if (compact) 18.dp else 24.dp),
                contentDescription = mark,
            )
        }
        if (compact) {
            CompactPlaque(
                name = name,
                detail = detail,
                token = token,
                score = scores.getOrElse(seat) { 0 },
                active = active,
                thinking = active && isAi,
                stateLabel = if (active) stringResource(R.string.plaque_to_move) else null,
                modifier = m,
            )
        } else {
            Plaque(
                name = name,
                detail = detail,
                token = token,
                score = scores.getOrElse(seat) { 0 },
                active = active,
                thinking = active && isAi,
                stateLabel = if (active) stringResource(R.string.plaque_to_move) else null,
                modifier = m,
            )
        }
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            snapshot.seats.indices.forEach { content(it, Modifier.fillMaxWidth()) }
        }
    } else if (compact) {
        // Fixed compact height: single-line name/meta (softWrap off, so no
        // mid-word wraps) ellipsise instead of growing the row.
        Row(Modifier.height(40.dp), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
            snapshot.seats.indices.forEach { content(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    } else {
        // Equal heights, so a detail that wraps at large text grows both plaques.
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            snapshot.seats.indices.forEach { content(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

/**
 * Compact plaque for small portrait heights: same colours, token, score
 * and merged/state semantics as the shared [Plaque], but xs padding,
 * ~11sp single-line ellipsising name/meta (name/meta column bounded by
 * weight, so truncation is a clean ellipsis, never clipped glyphs) in
 * a 40dp row.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CompactPlaque(
    name: String,
    detail: String,
    token: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    score: Int? = null,
    active: Boolean = false,
    thinking: Boolean = false,
    stateLabel: String? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val container = if (active) scheme.secondaryContainer else scheme.surfaceContainerHigh
    val contentColor = if (active) scheme.onSecondaryContainer else scheme.onSurface
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) { if (stateLabel != null) stateDescription = stateLabel },
        shape = CircleShape,
        color = container,
        contentColor = contentColor,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.xs, vertical = Tokens.Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
        ) {
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) { token() }
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) contentColor else scheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (thinking) LoadingIndicator(Modifier.size(18.dp), color = scheme.primary)
            if (score != null) {
                Text(
                    score.toString(),
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    color = contentColor,
                )
            }
        }
    }
}

/** The status line, in a fixed-height slot so the layout never jumps. */
@Composable
private fun StatusLine(status: TurnStatus, snapshot: GameSnapshot, compact: Boolean = false) {
    if (status is TurnStatus.YourTurn || status is TurnStatus.TurnOf || status is TurnStatus.AiThinking) return
    val colors = VaultTheme.colors
    val reduceMotion = LocalReduceMotion.current
    val style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge
    val rawHeight = with(LocalDensity.current) { style.lineHeight.toDp() } + if (compact) 0.dp else Tokens.Space.m
    val height = if (compact) rawHeight.coerceAtMost(24.dp) else rawHeight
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
                Spacer(Modifier.size(if (compact) Tokens.Space.xs else Tokens.Space.s))
            }
            Text(statusText(s), style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Undo, Restart and New setup in a One UI pill dock. */
@Composable
private fun ActionDock(canUndo: Boolean, canRestart: Boolean, onUndo: () -> Unit, onRestart: () -> Unit, onNewSetup: () -> Unit) {
    SharedActionDock(canUndo, canRestart, onUndo, onRestart, onNewSetup)
}

/** The result (§7) in a Material bottom sheet: cover, headline, the stat line with its delta, and what next. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ResultSheet(
    gameId: String,
    status: TurnStatus,
    line: SharedResultLine?,
    onExit: () -> Unit,
    onDismiss: () -> Unit,
    onPlayAgain: () -> Unit,
    onChangeSetup: () -> Unit,
) {
    val stackButtons = LocalDensity.current.fontScale > 1.3f ||
        androidx.compose.ui.platform.LocalWindowInfo.current.containerDpSize.width < 400.dp
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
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
                VaultButton(
                    onClick = onPlayAgain,
                    modifier = it.heightIn(min = height),
                ) {
                    Text(stringResource(R.string.play_again), maxLines = 1)
                }
            }
            val change: @Composable (Modifier) -> Unit = {
                VaultTonalButton(
                    onClick = onChangeSetup,
                    modifier = it.heightIn(min = height),
                ) {
                    Text(stringResource(R.string.menu_new_setup), maxLines = 1)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                if (stackButtons) {
                    again(Modifier.fillMaxWidth())
                    change(Modifier.fillMaxWidth())
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                        again(Modifier.weight(1f))
                        change(Modifier.weight(1f))
                    }
                }
                VaultTextButton(onClick = onExit, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.result_back_to_games))
                }
            }
        }
    }
}

@Composable
private fun ResultStat(line: SharedResultLine?) {
    val scheme = MaterialTheme.colorScheme
    val text = when (line) {
        is SharedResultLine.Streak -> stringResource(R.string.result_streak, line.before, line.after)
        is SharedResultLine.StreakEnded -> stringResource(R.string.result_streak_ended, line.before)
        is SharedResultLine.Record -> stringResource(line.resId, *line.args)
        null -> ""
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
        if (line is SharedResultLine.Streak && line.newBest) {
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
    is TurnStatus.YourTurn -> ""
    is TurnStatus.AiThinking -> ""
    is TurnStatus.TurnOf -> ""
    TurnStatus.YouWon -> stringResource(R.string.result_you_won)
    TurnStatus.YouLost -> stringResource(R.string.result_you_lost_you)
    is TurnStatus.OpponentWon -> stringResource(R.string.result_you_lost, status.name)
    is TurnStatus.NamedWinner -> stringResource(R.string.result_named_won, status.name)
    TurnStatus.Draw -> stringResource(R.string.result_draw)
}

@Composable
fun modeLabel(mode: PlayMode, difficulty: Difficulty): String = when (mode) {
    PlayMode.VS_AI -> stringResource(R.string.tictactoe_mode_vs_ai, stringResource(R.string.mode_vs_ai), difficultyLabel(difficulty))
    PlayMode.SOLO -> stringResource(R.string.mode_solo)
    PlayMode.ONLINE -> stringResource(R.string.mode_online)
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
