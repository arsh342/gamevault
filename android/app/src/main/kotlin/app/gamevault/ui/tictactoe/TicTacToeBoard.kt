package app.gamevault.ui.tictactoe

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.gamevault.R
import app.gamevault.core.Mark
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.PieceShape
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.drawPiece
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.launch

/** The piece shape for a mark: X and O are real shapes, never colour alone (§3). */
fun Mark.pieceShape(): PieceShape? = when (this) {
    Mark.X -> PieceShape.X
    Mark.O -> PieceShape.O
    else -> null
}

/**
 * The 3×3 board (§9): a surfaceContainerHigh surface with the large shape,
 * holding flat surfaceContainerHighest tiles (medium shape) that ripple when
 * tapped. Marks are flat and spring in. A finished line is a primary stroke
 * over primaryContainer highlights. Tapping a filled cell on your turn shakes
 * it with the reject haptic; once the game is over, nothing is tappable.
 */
@Composable
fun TicTacToeBoard(
    cells: List<Mark>,
    winningLine: List<Int>,
    canPlay: (Int) -> Boolean,
    humanTurn: Boolean,
    gameOver: Boolean,
    placeLabel: String,
    onCell: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VaultTheme.colors
    val reduceMotion = LocalReduceMotion.current
    val shakes = remember { List(9) { Animatable(0f) } }
    val scope = rememberCoroutineScope()
    val feedback = LocalTactileFeedback.current

    Surface(
        modifier.aspectRatio(1f),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(Tokens.Space.s + Tokens.Space.xxs)) {
            val gap = Tokens.Space.s
            val cell = (maxWidth - gap * 2) / 3
            fun x(i: Int): Dp = (cell + gap) * (i % 3)
            fun y(i: Int): Dp = (cell + gap) * (i / 3)

            for (i in 0 until 9) {
                val mark = cells.getOrElse(i) { Mark.EMPTY }
                BoardCell(
                    index = i,
                    mark = mark,
                    color = if (mark == Mark.O) colors.seat(1) else colors.seat(0),
                    playable = canPlay(i),
                    winOrder = winningLine.sorted().indexOf(i),
                    placeLabel = placeLabel,
                    shake = shakes[i].value,
                    onClick = { onCell(i) },
                    onIllegal = if (humanTurn && !gameOver && mark != Mark.EMPTY) {
                        {
                            feedback.reject()
                            if (!reduceMotion) {
                                scope.launch {
                                    val px = 6f
                                    shakes[i].animateTo(
                                        0f,
                                        keyframes {
                                            durationMillis = Tokens.Motion.standardMs
                                            -px at 40
                                            px at 100
                                            -px * 0.5f at 160
                                            0f at Tokens.Motion.standardMs
                                        },
                                    )
                                }
                            }
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.offset(x(i), y(i)).size(cell),
                )
            }

            WinLine(winningLine, cell, gap, reduceMotion)
        }
    }
}

@Composable
private fun BoardCell(
    index: Int,
    mark: Mark,
    color: Color,
    playable: Boolean,
    winOrder: Int,
    placeLabel: String,
    shake: Float,
    onClick: () -> Unit,
    onIllegal: (() -> Unit)?,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val winning = winOrder >= 0
    val container by animateColorAsState(
        if (winning) scheme.primaryContainer else scheme.surfaceContainerHighest,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "cell",
    )
    val (row, col) = cellPosition(index)
    val markName = when (mark) {
        Mark.X -> "X"
        Mark.O -> "O"
        else -> stringResource(R.string.cell_empty)
    }
    val winSuffix = if (winning) ", " + stringResource(R.string.winning_line) else ""
    val description = stringResource(R.string.cell_description, row, col, markName) + winSuffix
    Surface(
        modifier = modifier
            .graphicsLayer { translationX = shake }
            .clip(shape)
            .then(
                when {
                    playable -> Modifier.clickable(
                        interactionSource = null,
                        indication = ripple(),
                        onClickLabel = placeLabel,
                        role = Role.Button,
                        onClick = onClick,
                    )

                    onIllegal != null -> Modifier.pointerInput(mark) { detectTapGestures { onIllegal() } }

                    else -> Modifier
                },
            )
            .semantics { contentDescription = description },
        shape = shape,
        color = container,
        border = if (winning) null else BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize(0.6f)) { PlacedMark(mark, color, winOrder) }
        }
    }
}

/** A flat mark that springs in when placed, and pops once if it is in the winning line. */
@Composable
private fun PlacedMark(mark: Mark, color: Color, winOrder: Int) {
    val reduceMotion = LocalReduceMotion.current
    val appear = remember { Animatable(if (mark == Mark.EMPTY) 0f else 1f) }
    val pop = remember { Animatable(0f) }
    LaunchedEffect(mark) {
        when {
            mark == Mark.EMPTY -> appear.snapTo(0f)
            appear.value < 1f -> if (reduceMotion) appear.snapTo(1f) else appear.animateTo(1f, VaultMotion.piece())
        }
    }
    LaunchedEffect(winOrder) {
        if (winOrder < 0 || reduceMotion) {
            pop.snapTo(0f)
        } else {
            kotlinx.coroutines.delay(Tokens.Motion.quickMs + winOrder * 60L)
            pop.animateTo(1f, tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing))
        }
    }
    val shape = mark.pieceShape() ?: return
    Canvas(
        Modifier
            .fillMaxSize()
            .clearAndSetSemantics {}
            .graphicsLayer {
                val a = appear.value
                val s = a * (1f + 0.12f * kotlin.math.sin(pop.value * Math.PI).toFloat())
                scaleX = s
                scaleY = s
                alpha = a.coerceIn(0f, 1f)
            },
    ) { drawPiece(shape, color) }
}

/**
 * A stroke through the winning cells, drawn in over the marks. It uses
 * onPrimaryContainer, the M3 role paired with the primaryContainer cell
 * highlight, so it contrasts in every light, dark and dynamic scheme.
 */
@Composable
private fun WinLine(line: List<Int>, cell: Dp, gap: Dp, reduceMotion: Boolean) {
    val primary = MaterialTheme.colorScheme.onPrimaryContainer
    val progress = remember { Animatable(0f) }
    LaunchedEffect(line) {
        if (line.size < 2) {
            progress.snapTo(0f)
        } else if (reduceMotion) {
            progress.snapTo(1f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(Tokens.Motion.emphasizedMs, easing = FastOutSlowInEasing))
        }
    }
    if (line.size < 2) return
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        val c = cell.toPx()
        val g = gap.toPx()
        fun center(i: Int) = Offset((c + g) * (i % 3) + c / 2, (c + g) * (i / 3) + c / 2)
        val sorted = line.sorted()
        val a = center(sorted.first())
        val b = center(sorted.last())
        val distance = (b - a).getDistance()
        if (distance <= 0f) return@Canvas
        val dir = (b - a) / distance
        val start = a - dir * (c * 0.3f)
        val end = b + dir * (c * 0.3f)
        if (progress.value <= 0f) return@Canvas
        drawLine(primary, start, start + (end - start) * progress.value, strokeWidth = c * 0.09f, cap = StrokeCap.Round)
    }
}
