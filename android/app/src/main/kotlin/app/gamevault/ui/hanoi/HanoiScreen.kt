package app.gamevault.ui.hanoi

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.TurnGameLayout
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Tower of Hanoi (one-seat turn game): three pegs drawn on Canvas, discs as
 * stacked rounded bars (largest at the bottom). Tap a peg to pick up its top
 * disc — it lifts — then tap a peg to put it down. Tapping another peg while
 * a disc is held either moves it there (legal codes only, via the VM) or
 * picks up that peg's top disc instead.
 */
@Composable
fun HanoiScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val reduceMotion = LocalReduceMotion.current
    val tactile = LocalTactileFeedback.current

    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }

    val board = snapshot.board as? BoardView.Hanoi
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val discCount = board.discCount.toInt()
    val minMoves = board.minMoves.toInt()
    val pegOfDisc = board.pegOfDisc.map { it.toInt() }
    val over = snapshot.result != null
    val humanTurn = !snapshot.aiToMove && !over
    val moves = snapshot.moveCount.toInt()

    var selectedPeg by remember { mutableStateOf<Int?>(null) }

    val onPegTap: (Int) -> Unit = { peg ->
        if (humanTurn) {
            val selected = selectedPeg
            when {
                // Pick-up/deselect/switch are screen-local selection
                // changes (only the drop goes to the VM, which cues it),
                // so those taps tick here.
                selected == null -> {
                    if (topDiscSize(pegOfDisc, peg) != null) {
                        tactile.select()
                        selectedPeg = peg
                    }
                }

                selected == peg -> {
                    tactile.select()
                    selectedPeg = null
                }

                else -> {
                    val code = (selected shl 2) or peg
                    if (code.toUInt() in snapshot.legalMoves) {
                        vm.play(code)
                        selectedPeg = null
                    } else if (topDiscSize(pegOfDisc, peg) != null) {
                        // Not a legal landing peg (e.g. larger onto smaller):
                        // pick up this peg's top disc instead.
                        tactile.select()
                        selectedPeg = peg
                    }
                }
            }
        }
    }

    // Any board change (move, undo, restart) drops the held disc.
    LaunchedEffect(snapshot.revision) {
        selectedPeg = null
    }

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
    val celebrate = over && snapshot.outcome is GameOutcome.Won

    val selected = selectedPeg
    val selectedTopSize = selected?.let { topDiscSize(pegOfDisc, it) }
    val status = when {
        over -> if (snapshot.outcome is GameOutcome.Won) {
            stringResource(R.string.hanoi_status_solved_moves, moves)
        } else {
            stringResource(R.string.result_game_complete)
        }

        selected != null && selectedTopSize != null ->
            stringResource(R.string.hanoi_status_disc_selected, selectedTopSize, moves)

        selected != null -> stringResource(R.string.hanoi_status_peg_selected, selected + 1, moves)

        else -> stringResource(R.string.hanoi_status_moves_best, moves, minMoves)
    }

    Box(Modifier.fillMaxSize()) {
        TurnGameLayout(
            snapshot = snapshot,
            setup = setup,
            scores = scores,
            status = status,
            boardAspectRatio = 1.5f,
            fillBoardHeight = true,
            // Solo wide: no identity chip (the single plaque only carried
            // the move count, which the status string already shows);
            // cap the filled board width so discs do not stretch
            // absurdly on tablet-landscape widths.
            wideShowChips = false,
            wideFillMaxWidth = 1100.dp,
            onClose = onClose,
            onUndo = vm::undo,
            onRestart = {
                selectedPeg = null
                vm.restart()
            },
            onNewSetup = onNewSetup,
        ) { modifier ->
            HanoiBoard(
                pegOfDisc = pegOfDisc,
                discCount = discCount,
                selectedPeg = selectedPeg,
                legalTargets = legalTargetsFor(selectedPeg, snapshot.legalMoves),
                canPlay = humanTurn,
                onPegTap = onPegTap,
                modifier = modifier,
            )
        }

        if (celebrate && showResult && !reduceMotion) {
            PaperBurst(
                colors = listOf(
                    VaultTheme.colors.gameAccent(setup.gameId),
                    MaterialTheme.colorScheme.primary,
                    VaultTheme.colors.seat(0),
                    MaterialTheme.colorScheme.tertiary,
                ),
                key = snapshot.revision,
                modifier = Modifier.fillMaxSize(),
                origin = Offset(0.5f, 0.4f),
            )
        }
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            status = when (snapshot.result) {
                PlayerResult.WON -> ResultStatus.WON
                PlayerResult.LOST -> ResultStatus.LOST
                PlayerResult.DRAW -> ResultStatus.DRAW
                null -> ResultStatus.GAME_OVER
            },
            titleOverride = if (snapshot.outcome is GameOutcome.Won) stringResource(R.string.hanoi_title_solved) else null,
            line = resultLine ?: SharedResultLine.Record(R.string.result_solved_best_possible_moves, moves, minMoves),
            onDismiss = { showResult = false },
            onPlayAgain = {
                showResult = false
                selectedPeg = null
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

/** Size (1 = smallest) of the top disc on [peg], or null when the peg is empty. */
private fun topDiscSize(pegOfDisc: List<Int>, peg: Int): Int? {
    // Index 0 is the smallest disc, so the first disc found on the peg is on top.
    val index = pegOfDisc.indexOfFirst { it == peg }
    return if (index >= 0) index + 1 else null
}

/** Disc sizes on [peg], smallest first (top to bottom in the column). */
private fun discsOnPeg(pegOfDisc: List<Int>, peg: Int): List<Int> = pegOfDisc.mapIndexedNotNull { index, p -> if (p == peg) index + 1 else null }

private fun legalTargetsFor(selectedPeg: Int?, legalMoves: List<UInt>): Set<Int> {
    if (selectedPeg == null) return emptySet()
    return legalMoves
        .map { it.toInt() }
        .filter { (it shr 2) == selectedPeg }
        .map { it and 0b11 }
        .toSet()
}

@Composable
private fun HanoiBoard(
    pegOfDisc: List<Int>,
    discCount: Int,
    selectedPeg: Int?,
    legalTargets: Set<Int>,
    canPlay: Boolean,
    onPegTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Shrink the bars on short boards so a full tower always fits.
        val discHeight = ((maxHeight - 60.dp).coerceAtLeast(60.dp) / discCount.coerceAtLeast(1) - 4.dp)
            .coerceIn(14.dp, 160.dp)
        Row(
            Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            for (peg in 0..2) {
                PegColumn(
                    peg = peg,
                    discs = discsOnPeg(pegOfDisc, peg),
                    discCount = discCount,
                    discHeight = discHeight,
                    isSelected = selectedPeg == peg,
                    isLegalTarget = peg in legalTargets,
                    canPlay = canPlay,
                    onTap = { onPegTap(peg) },
                    modifier = Modifier.weight(1f).fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun PegColumn(
    peg: Int,
    discs: List<Int>,
    discCount: Int,
    discHeight: Dp,
    isSelected: Boolean,
    isLegalTarget: Boolean,
    canPlay: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val topSize = discs.firstOrNull()
    // List every disc (smallest/top first) so the stack is reviewable by
    // ear, not just the top disc.
    val baseDescription = when {
        topSize == null -> stringResource(R.string.hanoi_peg_empty, peg + 1)

        isSelected -> stringResource(R.string.hanoi_peg_top, peg + 1, topSize ?: 0, discs.joinToString(", ")) +
            stringResource(R.string.common_selected_suffix)

        else -> stringResource(R.string.hanoi_peg_top, peg + 1, topSize ?: 0, discs.joinToString(", "))
    }
    val description = if (isLegalTarget && !isSelected) {
        baseDescription + stringResource(R.string.hanoi_legal_target_suffix)
    } else {
        baseDescription
    }

    Column(
        modifier
            .clickable(enabled = canPlay, onClick = onTap)
            .semantics { contentDescription = description },
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(Modifier.fillMaxSize()) {
                val highlighted = isSelected || isLegalTarget
                val poleColor = when {
                    isSelected -> scheme.primary
                    highlighted -> scheme.primary.copy(alpha = 0.65f)
                    else -> scheme.onSurfaceVariant.copy(alpha = 0.55f)
                }
                val baseColor = if (highlighted) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.75f)
                val poleWidth = 10.dp.toPx()
                val baseHeight = 10.dp.toPx()
                val baseTop = size.height - 12.dp.toPx() - baseHeight
                val centerX = size.width / 2f
                val poleTop = size.height * 0.08f
                drawRoundRect(
                    color = poleColor,
                    topLeft = Offset(centerX - poleWidth / 2f, poleTop),
                    size = Size(poleWidth, (baseTop - poleTop).coerceAtLeast(0f)),
                    cornerRadius = CornerRadius(poleWidth / 2f, poleWidth / 2f),
                )
                val baseInset = size.width * 0.06f
                drawRoundRect(
                    color = baseColor,
                    topLeft = Offset(baseInset, baseTop),
                    size = Size(size.width - baseInset * 2f, baseHeight),
                    cornerRadius = CornerRadius(baseHeight / 2f, baseHeight / 2f),
                )
            }
            Column(
                // Bottom padding puts the largest disc on top of the Canvas base.
                Modifier.fillMaxSize().padding(bottom = 22.dp),
                verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                discs.forEachIndexed { index, discSize ->
                    DiscBar(
                        discSize = discSize,
                        discCount = discCount,
                        discHeight = discHeight,
                        isSelectedTop = isSelected && discSize == topSize,
                        modifier = Modifier.fillMaxWidth(discWidthFraction(discSize, discCount)),
                    )
                    if (index < discs.lastIndex) Spacer(Modifier.height(4.dp))
                }
            }
        }
        Text(
            text = stringResource(R.string.hanoi_peg_label, peg + 1),
            style = MaterialTheme.typography.labelLarge,
            color = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = Tokens.Space.xs),
        )
    }
}

@Composable
private fun DiscBar(
    discSize: Int,
    discCount: Int,
    discHeight: Dp,
    isSelectedTop: Boolean,
    modifier: Modifier = Modifier,
) {
    val color = discColor(discSize, discCount)
    val reduceMotion = LocalReduceMotion.current
    val lift by animateFloatAsState(
        targetValue = if (isSelectedTop && !reduceMotion) 1f else 0f,
        animationSpec = tween(Tokens.Motion.standardMs),
        label = "discLift",
    )
    val liftPx = with(LocalDensity.current) { (-18).dp.toPx() } * lift
    // Landing settle: pop when this bar's disc changes (a moved disc
    // lands on its new peg as a fresh bar; the lift above already
    // descends it, this adds the small scale pulse on arrival).
    val settlePop = remember { Animatable(1f) }
    LaunchedEffect(discSize) {
        if (!reduceMotion) {
            settlePop.snapTo(0.88f)
            settlePop.animateTo(1f, VaultMotion.piece())
        } else {
            settlePop.snapTo(1f)
        }
    }
    Surface(
        modifier = modifier
            .height(discHeight)
            .graphicsLayer {
                translationY = liftPx
                scaleX = settlePop.value
                scaleY = settlePop.value
            }
            .clearAndSetSemantics {},
        shape = RoundedCornerShape(8.dp),
        color = color,
        border = if (isSelectedTop) BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface) else null,
        shadowElevation = if (isSelectedTop) 4.dp else 1.dp,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = discSize.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = if (color.luminance() > 0.45f) Color(0xFF1C1A16) else Color.White,
            )
        }
    }
}

/** Bar width as a fraction of its peg: the largest disc nearly fills the peg. */
private fun discWidthFraction(discSize: Int, discCount: Int): Float {
    val n = discCount.coerceAtLeast(1)
    return 0.38f + 0.54f * (discSize.toFloat() / n.toFloat())
}

/** The largest disc first, so the biggest bar stands out in every game size. */
private val DiscPaletteLargestFirst = listOf(
    Color(0xFFE5533A),
    Color(0xFFE09A00),
    Color(0xFFCC3580),
    Color(0xFF8549CC),
    Color(0xFF2E5BD4),
    Color(0xFF0B7E74),
)

private fun discColor(discSize: Int, discCount: Int): Color {
    val fromLargest = (discCount - discSize).coerceAtLeast(0)
    return DiscPaletteLargestFirst[fromLargest % DiscPaletteLargestFirst.size]
}
