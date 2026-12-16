package app.gamevault.ui.pegsolitaire

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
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
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** The peg: near-black, with a pale outline so it reads on a dark well. */
private val PegFill = Color(0xFF1C1A16)
private val PegOutline = Color(0xFF8C8578)

/**
 * Hole index at each `(row, col)` of the 7×7 lattice, −1 for the 2×2
 * corner cells that are not holes. Row-major over valid cells only,
 * matching the core: row 0 → 0,1,2 · row 1 → 3,4,5 · row 2 → 6–12 ·
 * row 3 → 13–19 (centre (3,3) = 16) · row 4 → 20–26 · row 5 → 27,28,29 ·
 * row 6 → 30,31,32.
 */
private val HOLES_BY_COORD: Array<IntArray> = arrayOf(
    intArrayOf(-1, -1, 0, 1, 2, -1, -1),
    intArrayOf(-1, -1, 3, 4, 5, -1, -1),
    intArrayOf(6, 7, 8, 9, 10, 11, 12),
    intArrayOf(13, 14, 15, 16, 17, 18, 19),
    intArrayOf(20, 21, 22, 23, 24, 25, 26),
    intArrayOf(-1, -1, 27, 28, 29, -1, -1),
    intArrayOf(-1, -1, 30, 31, 32, -1, -1),
)

/**
 * Peg Solitaire (one-seat solo game): 33 holes on the English cross
 * board, all filled except the centre. Tap a peg that can jump to
 * select it, then tap a highlighted destination hole to jump
 * (`from * 33 + to`). Tapping the selected peg again deselects it;
 * taps on other non-movable holes are ignored so the selection stays.
 * Leave exactly one peg to win; getting stuck with more loses.
 */
@Composable
fun PegSolitaireScreen(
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

    val board = snapshot.board as? BoardView.PegSolitaire
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val pegsLeft = board.pegsLeft.toInt()
    val jumps = (32 - pegsLeft).coerceIn(0, 32)
    val over = snapshot.result != null

    // Jump codes are the contract: code / 33 is the source hole,
    // code % 33 the destination hole.
    val legalCodes = remember(snapshot.legalMoves) {
        snapshot.legalMoves.map { it.toInt() }.toSet()
    }
    val fromHoles = remember(legalCodes) { legalCodes.map { it / 33 }.toSet() }
    val destinationsByFrom = remember(legalCodes) {
        legalCodes.groupBy({ it / 33 }, { it % 33 })
    }

    // Two-tap selection; reset on every new revision (move/undo/restart).
    var selectedFrom by remember(snapshot.revision) { mutableStateOf<Int?>(null) }
    val selected = selectedFrom?.takeIf { it in fromHoles && !over }
    val destinations =
        selected?.let { destinationsByFrom[it].orEmpty().toSet() } ?: emptySet<Int>()

    // Selection/deselection is screen-local (a completed jump is cued
    // by the VM Move), so select/deselect tick and an illegal hole
    // buzzes here — exactly one cue per tap.
    val tactile = LocalTactileFeedback.current
    val onHoleTap: (Int) -> Unit = { hole ->
        when {
            over -> Unit

            selected != null && hole in destinations -> {
                vm.play(selected * 33 + hole)
                selectedFrom = null
            }

            hole == selected -> {
                tactile.select()
                selectedFrom = null
            }

            hole in fromHoles -> {
                tactile.select()
                selectedFrom = hole
            }

            // Tapping a non-movable hole keeps the current selection.
            else -> tactile.reject()
        }
    }

    val statusText = when {
        over && snapshot.outcome is GameOutcome.Won ->
            stringResource(R.string.result_one_peg_left_jumps, jumps)

        over -> stringResource(R.string.result_pegs_left_no_jumps, pegsLeft)

        else -> pluralStringResource(R.plurals.pegsolitaire_pegs_left, pegsLeft, pegsLeft)
    }

    // The result sheet rises a moment after the final jump lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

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

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = pluralStringResource(
                R.plurals.pegsolitaire_caption_pegs_jumps,
                pegsLeft,
                pegsLeft,
                jumps,
            ),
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
                    BoxWithConstraints(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        val side = minOf(maxWidth, maxHeight)
                        GameBoardSurface(Modifier.size(side)) {
                            PegSolitaireBoard(
                                pegs = board.pegs,
                                movableFrom = fromHoles,
                                destinations = destinations,
                                selectedFrom = selected,
                                lastTo = board.lastTo?.toInt(),
                                enabled = !over,
                                onHoleTap = onHoleTap,
                            )
                        }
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
                SharedResultLine.Record(R.string.result_one_peg_left_jumps, jumps)
            } else {
                SharedResultLine.Record(R.string.result_pegs_left_no_jumps, pegsLeft)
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

/**
 * The 7×7 lattice: corner cells are invisible spacers (no semantics,
 * not clickable) so the 33 holes align on the square grid; pegs are
 * filled circles, empty holes are small well dots.
 */
@Composable
private fun PegSolitaireBoard(
    pegs: List<Boolean>,
    movableFrom: Set<Int>,
    destinations: Set<Int>,
    selectedFrom: Int?,
    lastTo: Int?,
    enabled: Boolean,
    onHoleTap: (Int) -> Unit,
) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (row in 0 until 7) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                for (col in 0 until 7) {
                    val hole = HOLES_BY_COORD[row][col]
                    if (hole < 0) {
                        Box(Modifier.weight(1f).aspectRatio(1f))
                    } else {
                        PegCell(
                            row = row,
                            col = col,
                            hasPeg = pegs.getOrElse(hole) { false },
                            canJump = hole in movableFrom,
                            isDestination = hole in destinations,
                            isSelected = hole == selectedFrom,
                            isLastTo = hole == lastTo,
                            enabled = enabled,
                            onClick = { onHoleTap(hole) },
                            modifier = Modifier.weight(1f).aspectRatio(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PegCell(
    row: Int,
    col: Int,
    hasPeg: Boolean,
    canJump: Boolean,
    isDestination: Boolean,
    isSelected: Boolean,
    isLastTo: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    // Landing pop when a peg jumps into this hole; seeded with hasPeg
    // so the dealt pegs do not pop at start. (State lives at cell level,
    // not inside the hasPeg branch, so the false->true flip is seen.)
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val pegPop = remember { Animatable(1f) }
    var prevHasPeg by remember { mutableStateOf(hasPeg) }
    LaunchedEffect(hasPeg) {
        val wasHasPeg = prevHasPeg
        prevHasPeg = hasPeg
        if (!wasHasPeg && hasPeg && !reduceMotionNow.value) {
            pegPop.snapTo(0.7f)
            pegPop.animateTo(1f, VaultMotion.piece())
        }
    }
    // The bare positional label: "Row R, column C, peg|empty", with
    // ", can jump" when this peg starts a legal jump.
    val basis = stringResource(
        R.string.cell_description,
        row + 1,
        col + 1,
        stringResource(
            if (hasPeg) R.string.pegsolitaire_a11y_peg else R.string.cell_empty,
        ),
    )
    val label = basis + when {
        canJump -> ", " + stringResource(R.string.pegsolitaire_a11y_can_jump)
        isDestination -> ", " + stringResource(R.string.pegsolitaire_a11y_can_move_here)
        else -> ""
    }
    val state = stringResource(
        when {
            isSelected -> R.string.common_a11y_selected
            isDestination -> R.string.pegsolitaire_a11y_jump_destination
            else -> R.string.common_a11y_not_selected
        },
    )
    Surface(
        modifier = modifier
            .semantics {
                contentDescription = label
                stateDescription = state
            }
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = if (isDestination) {
            scheme.primary.copy(alpha = 0.18f)
        } else {
            scheme.surfaceContainerHighest
        },
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (hasPeg) {
                Box(
                    Modifier
                        .fillMaxSize(0.82f)
                        .graphicsLayer {
                            scaleX = pegPop.value
                            scaleY = pegPop.value
                        }
                        .offset(y = if (isSelected) (-2).dp else 0.dp)
                        .clip(CircleShape)
                        .background(PegFill)
                        .border(
                            width = when {
                                isSelected || isLastTo -> 3.dp
                                canJump -> 2.dp
                                else -> 1.dp
                            },
                            color = when {
                                isSelected || isLastTo -> scheme.primary
                                canJump -> scheme.primary.copy(alpha = 0.65f)
                                else -> PegOutline
                            },
                            shape = CircleShape,
                        ),
                )
            } else {
                Box(
                    Modifier
                        .size(if (isDestination) 16.dp else 12.dp)
                        .clip(CircleShape)
                        .background(
                            if (isDestination) {
                                scheme.primary.copy(alpha = 0.55f)
                            } else {
                                scheme.onSurfaceVariant.copy(alpha = 0.55f)
                            },
                        ),
                )
            }
        }
    }
}
