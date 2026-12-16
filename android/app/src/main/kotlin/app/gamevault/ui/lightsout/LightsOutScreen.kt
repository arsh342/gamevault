package app.gamevault.ui.lightsout

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** A lit light: warm amber (the win gold in 2048's ramp). */
private val LitAmber = Color(0xFFF2B418)

private const val SIZE = 5

/**
 * Lights Out (one-seat turn game): a 5×5 board of lights. Tapping a light
 * presses it, toggling it and its orthogonal neighbours (see the core);
 * turn every light off to win.
 */
@Composable
fun LightsOutScreen(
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

    val board = snapshot.board as? BoardView.LightsOut
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val lights = board.lights
    val presses = board.presses.toInt()
    val litCount = lights.count { it }
    val over = snapshot.result != null
    val statusText = stringResource(R.string.lightsout_status, litCount, presses)

    // The result sheet rises a moment after the last press lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val boardStage: @Composable (Modifier) -> Unit = { modifier ->
        LightsOutBoard(
            lights = lights,
            enabled = !over,
            onCell = vm::play,
            modifier = modifier,
        )
    }
    val statusPill: @Composable () -> Unit = { StatusPill(statusText) }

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
                // board left, status right.
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        // The board composable owns slot sizing: it receives
                        // the whole slot and derives its square cell from it.
                        boardStage(Modifier.fillMaxSize())
                    }
                    Column(
                        Modifier.widthIn(max = 340.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        statusPill()
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    statusPill()
                    // Portrait: the board composable derives strictly square
                    // cells from this slot (cell = min(slotW, slotH) / SIZE,
                    // inset/gap-adjusted) and centres the square board, in
                    // both portrait and the short-window branch above.
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        boardStage(Modifier.fillMaxSize())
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
            line = resultLine ?: if (snapshot.outcome is GameOutcome.Won) {
                SharedResultLine.Record(R.string.result_all_lights_out_presses, presses)
            } else {
                SharedResultLine.Record(R.string.result_game_over_presses, presses)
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

/** The "${litCount} lights on · ${presses} presses" pill, announced politely. */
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
 * The 5×5 board: lit cells raised amber tiles, unlit cells wells.
 *
 * Sizing (single source): this composable receives the whole felt slot
 * ([modifier] is fillMaxSize from the caller) and derives one square cell:
 * `cell = min(slotW, slotH) / SIZE`, exact-adjusted for the
 * [GameBoardSurface] inset (Tokens.Space.s per side) and the 3dp gaps.
 * The square board (surface included) is centred in the slot; every cell
 * is `Modifier.size(cell)`, so visual size and the clickable hit area are
 * the same layout values (tap-only, no separate coordinate hit math).
 * Difficulty grid size is unchanged (SIZE); the H55 settlePop animation
 * on each cell is untouched.
 */
@Composable
private fun LightsOutBoard(
    lights: List<Boolean>,
    enabled: Boolean,
    onCell: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gap = 3.dp
    // GameBoardSurface insets its content by Tokens.Space.s on every side;
    // account for that inset here so the derived cell fills the slot exactly.
    val surfacePad = Tokens.Space.s
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val rawCell = minOf(
            (maxWidth - surfacePad * 2 - gap * (SIZE - 1)) / SIZE,
            (maxHeight - surfacePad * 2 - gap * (SIZE - 1)) / SIZE,
        )
        val cell = if (rawCell < 0.dp) 0.dp else rawCell
        val boardSize = surfacePad * 2 + gap * (SIZE - 1) + cell * SIZE
        GameBoardSurface(Modifier.size(boardSize)) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                repeat(SIZE) { row ->
                    Row(
                        Modifier.size(boardSize - surfacePad * 2, cell),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        repeat(SIZE) { col ->
                            val idx = row * SIZE + col
                            LightCell(
                                lit = lights.getOrElse(idx) { false },
                                row = row + 1,
                                col = col + 1,
                                enabled = enabled,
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

@Composable
private fun LightCell(
    lit: Boolean,
    row: Int,
    col: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    // Colour fades on a press (snapping with Reduce Motion); the cell
    // also pops when it toggles (see settlePop on the Surface below).
    val reduceMotion = LocalReduceMotion.current
    val color by animateColorAsState(
        targetValue = if (lit) LitAmber else scheme.surfaceContainerHighest,
        animationSpec = if (reduceMotion) snap() else tween(Tokens.Motion.quickMs),
        label = "light-$row-$col",
    )
    val cellDescription = stringResource(if (lit) R.string.lightsout_cell_lit else R.string.lightsout_cell_unlit, row, col)
    Surface(
        modifier = modifier
            .settlePop(settleKey = lit, fromScale = 0.85f)
            .semantics {
                contentDescription = cellDescription
            }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = color,
        border = if (lit) null else BorderStroke(1.dp, scheme.outlineVariant),
        shadowElevation = if (lit) 4.dp else 0.dp,
    ) {}
}

/**
 * Landing settle (H54 card pattern, copied screen-locally): snaps to
 * [fromScale] whenever [settleKey] changes and springs back to 1f with
 * [VaultMotion.piece]; [lifted] raises the piece while selected. With
 * Reduce Motion both settle and lift snap.
 */
@Composable
private fun Modifier.settlePop(
    settleKey: Any?,
    lifted: Boolean = false,
    fromScale: Float = 0.9f,
    playSettle: Boolean = true,
): Modifier {
    val reduceMotion = LocalReduceMotion.current
    val settle = remember { Animatable(1f) }
    LaunchedEffect(settleKey) {
        if (!playSettle || reduceMotion) {
            settle.snapTo(1f)
        } else {
            settle.snapTo(fromScale)
            settle.animateTo(1f, VaultMotion.piece())
        }
    }
    val lift by animateFloatAsState(
        targetValue = if (lifted && !reduceMotion) 1f else 0f,
        animationSpec = tween(Tokens.Motion.quickMs),
        label = "settlePopLift",
    )
    val liftPx = with(LocalDensity.current) { (-4).dp.toPx() } * lift
    return this.graphicsLayer {
        scaleX = settle.value * (1f + 0.07f * lift)
        scaleY = settle.value * (1f + 0.07f * lift)
        translationY = liftPx
    }
}
