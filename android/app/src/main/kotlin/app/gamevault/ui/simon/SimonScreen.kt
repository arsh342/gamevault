package app.gamevault.ui.simon

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Pad colours by code: 0 = red, 1 = green, 2 = blue, 3 = yellow,
 * 4 = purple, 5 = orange (Medium), 6 = pink, 7 = teal (Hard).
 * The board lays them out row by row in this order (2×2 Easy,
 * 3×2 Medium, 4×2 Hard). Screen-local on purpose: these hues only
 * mean anything inside Simon.
 */
private val PadColors = listOf(
    Color(0xFFD32F2F),
    Color(0xFF2E7D32),
    Color(0xFF1565C0),
    Color(0xFFF9A825),
    Color(0xFF8E24AA),
    Color(0xFFFB8C00),
    Color(0xFFEC407A),
    Color(0xFF00ACC1),
)

private val PadNameRes = listOf(
    R.string.simon_pad_red,
    R.string.simon_pad_green,
    R.string.simon_pad_blue,
    R.string.simon_pad_yellow,
    R.string.simon_pad_purple,
    R.string.simon_pad_orange,
    R.string.simon_pad_pink,
    R.string.simon_pad_teal,
)

/** How strongly an inactive pad is dimmed towards the board surface. */
private const val INACTIVE_ALPHA = 0.38f

/**
 * Simon (one-seat turn game): watch the core's sequence light up the
 * pads one by one (the ViewModel runs playback and then opens
 * input), then repeat it by tapping the pads. One wrong pad ends the
 * run; completing the level's target round wins (20/28/36 — see the
 * core). Easy shows the original 2×2 pads; Medium/Hard add pads.
 *
 * This screen takes the concrete [SimonViewModel] rather than the
 * shared `TurnGameViewModel` because playback state (`highlightedColor` /
 * `pressedColor`) is owned by the ViewModel — the screen only draws
 * whichever pad is currently lit.
 */
@Composable
fun SimonScreen(
    vm: SimonViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val highlighted by vm.highlightedColor.collectAsStateWithLifecycle()
    val pressed by vm.pressedColor.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.Simon
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val phase = board.phase.toInt()
    val showing = !over && phase == SimonViewModel.PHASE_SHOWING
    val inputOpen = !over && phase == SimonViewModel.PHASE_INPUT
    val score = board.score.toInt()
    // The round in progress is the sequence length: a win appends no
    // 21st colour, and a loss falls on the round being repeated.
    val round = board.sequence.size.coerceAtLeast(1)
    // Playback highlight wins over the player's own press flash; both
    // are null outside their moments, leaving every pad dim.
    val litColor = highlighted ?: pressed

    val statusText = when {
        over && snapshot.outcome is GameOutcome.Won ->
            stringResource(R.string.simon_status_completed_all, board.target.toInt())

        over -> stringResource(R.string.simon_status_wrong_pad, score)

        showing -> stringResource(R.string.simon_status_watching)

        inputOpen -> stringResource(R.string.common_your_turn)

        else -> stringResource(R.string.simon_status_watching)
    }

    // The result sheet rises a moment after the game ends.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val scorePill: @Composable () -> Unit = {
        ScorePill(stringResource(R.string.simon_round, round))
    }
    val statusPill: @Composable () -> Unit = { StatusPill(statusText) }
    val padBoard: @Composable (Modifier) -> Unit = { modifier ->
        PadBoard(
            padCount = board.padCount.toInt(),
            litColor = litColor,
            highlightedColor = highlighted,
            announcePlayback = showing,
            inputEnabled = inputOpen,
            onPad = vm::play,
            modifier = modifier,
        )
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.mode_solo),
            onClose = onClose,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
            showActions = false,
            actions = {
                if (wide600) {
                    ActionDock(
                        canUndo = snapshot.canUndo,
                        canRestart = snapshot.moveCount > 0u,
                        onUndo = vm::undo,
                        onRestart = vm::restart,
                        onNewSetup = onNewSetup,
                    )
                }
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
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (maxHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open):
                // pads left, score and status right.
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        padBoard(Modifier.fillMaxSize())
                    }
                    Column(
                        Modifier.widthIn(max = 340.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        scorePill()
                        statusPill()
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    scorePill()
                    statusPill()
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        padBoard(Modifier.fillMaxSize())
                    }
                }
            }
        }
        if (!wide600) {
            Box(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                ActionDock(
                    canUndo = snapshot.canUndo,
                    canRestart = snapshot.moveCount > 0u,
                    onUndo = vm::undo,
                    onRestart = vm::restart,
                    onNewSetup = onNewSetup,
                )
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
            line = resultLine ?: SharedResultLine.Record(R.string.result_simon_rounds_completed, score),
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

/** The "Round N" score pill. */
@Composable
private fun ScorePill(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(Tokens.Radius.pill),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
        )
    }
}

/** The phase/status pill ("Watch…", "Your turn", …), announced politely. */
@Composable
private fun StatusPill(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            modifier = Modifier
                .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/**
 * The pad board: two rows of pads by difficulty (2×2 Easy, 3×2
 * Medium, 4×2 Hard), codes ascending left-to-right, top-to-bottom.
 *
 * Every pad is SQUARE at every pad count: the cell is
 * `min(slotW/cols, slotH/2)`, gaps and the board surface's own
 * padding accounted for, and the surface is sized to the grid
 * (`cols*cell` × `2*cell`, plus gaps/padding) centred in the slot.
 * Pads take `Modifier.size(cell)` — the one geometry behind the
 * visuals, the tap target and the semantics, never stretched by
 * weight. (Before: a square board whose weighted pads were square
 * only on Easy; Medium/Hard pads came out tall rectangles.)
 */
@Composable
private fun PadBoard(
    padCount: Int,
    litColor: Int?,
    highlightedColor: Int?,
    announcePlayback: Boolean,
    inputEnabled: Boolean,
    onPad: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = SimonViewModel.padRows(padCount)
    val cols = rows.firstOrNull()?.size ?: 1
    val gap = 12.dp
    // GameBoardSurface pads its content by Tokens.Space.s on all sides.
    val surfacePadding = Tokens.Space.s
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val cell = minOf(
            (maxWidth - surfacePadding * 2 - gap * (cols - 1)) / cols,
            (maxHeight - surfacePadding * 2 - gap) / 2,
        ).coerceAtLeast(0.dp)
        GameBoardSurface(
            Modifier.size(
                width = cell * cols + gap * (cols - 1) + surfacePadding * 2,
                height = cell * 2 + gap + surfacePadding * 2,
            ),
        ) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                rows.forEach { rowColors ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        rowColors.forEach { color ->
                            SimonPad(
                                colorIndex = color,
                                active = litColor == color,
                                playbackActive = announcePlayback && highlightedColor == color,
                                announcePlayback = announcePlayback,
                                enabled = inputEnabled,
                                onClick = { onPad(color) },
                                modifier = Modifier.size(cell),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * One pad: its colour, bright while [active] (lit by playback or by
 * the player's own press) and dimmed otherwise. Colour is the only
 * change on a press; with Reduce Motion it snaps instead of fading.
 * Only the currently lit pad reports "active" — never which pad is
 * expected next. During playback ([announcePlayback]) a polite live
 * region inside the pad speaks the pad name as it lights; outside
 * playback it is absent, so the player's own presses never announce.
 */
@Composable
private fun SimonPad(
    colorIndex: Int,
    active: Boolean,
    playbackActive: Boolean,
    announcePlayback: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val base = PadColors[colorIndex]
    val name = stringResource(PadNameRes[colorIndex])
    val padLabel = stringResource(R.string.simon_pad_label, name)
    val padState = stringResource(
        if (active) R.string.simon_a11y_active else R.string.simon_a11y_inactive,
    )
    val reduceMotion = LocalReduceMotion.current
    val color by animateColorAsState(
        targetValue = if (active) base else base.copy(alpha = INACTIVE_ALPHA),
        animationSpec = if (reduceMotion) snap() else tween(Tokens.Motion.quickMs),
        label = "pad-$colorIndex",
    )
    Surface(
        modifier = modifier
            .semantics {
                contentDescription = padLabel
                stateDescription = padState
            }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = color,
        shadowElevation = if (active) 6.dp else 0.dp,
    ) {
        if (announcePlayback) {
            // Stable polite live region for the whole showing phase: its
            // description only changes "" -> pad name when this pad lights,
            // so TalkBack speaks one name per flash. The pad's own label
            // above ("<name> pad", active/inactive) is unchanged.
            Box(
                Modifier.size(1.dp).clearAndSetSemantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = if (playbackActive) name else ""
                },
            )
        }
    }
}
