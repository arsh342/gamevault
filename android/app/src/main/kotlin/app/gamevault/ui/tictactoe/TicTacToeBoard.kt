package app.gamevault.ui.tictactoe

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.gamevault.R
import app.gamevault.core.Mark
import app.gamevault.ui.theme.LocalVaultColors
import app.gamevault.ui.theme.Tokens

/**
 * The 3×3 board. Marks draw themselves in; the winning cells grow and spin and
 * a line is drawn through them. With reduce motion, everything appears at once.
 */
@Composable
fun TicTacToeBoard(
    cells: List<Mark>,
    winningLine: List<Int>,
    canPlay: (Int) -> Boolean,
    placeLabel: String,
    onCell: (Int) -> Unit,
    reduceMotion: Boolean,
    /** Highlight for the winning line: success when the person won, danger when they lost. */
    winColor: Color,
    modifier: Modifier = Modifier,
) {
    val vault = LocalVaultColors.current
    val gridColor = vault.border
    val xColor = vault.seats[0]
    val oColor = vault.seats[1]

    val lineProgress = remember { Animatable(0f) }
    LaunchedEffect(winningLine) {
        if (winningLine.isEmpty()) {
            lineProgress.snapTo(0f)
        } else if (reduceMotion) {
            lineProgress.snapTo(1f)
        } else {
            lineProgress.snapTo(0f)
            lineProgress.animateTo(1f, tween(Tokens.Motion.emphasizedMs, delayMillis = Tokens.Motion.quickMs, easing = FastOutSlowInEasing))
        }
    }

    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(Tokens.Radius.xl))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(Tokens.Space.m),
    ) {
        // Grid lines.
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 3.dp.toPx()
            val third = size.width / 3f
            val inset = stroke * 2
            for (i in 1..2) {
                val p = third * i
                drawLine(gridColor, Offset(p, inset), Offset(p, size.height - inset), stroke, StrokeCap.Round)
                drawLine(gridColor, Offset(inset, p), Offset(size.width - inset, p), stroke, StrokeCap.Round)
            }
        }

        Column(Modifier.fillMaxSize()) {
            for (row in 0..2) {
                Row(Modifier.weight(1f)) {
                    for (col in 0..2) {
                        val index = row * 3 + col
                        Cell(
                            index = index,
                            mark = cells.getOrElse(index) { Mark.EMPTY },
                            isWinning = index in winningLine,
                            enabled = canPlay(index),
                            placeLabel = placeLabel,
                            color = if (cells.getOrNull(index) == Mark.O) oColor else xColor,
                            winColor = winColor,
                            reduceMotion = reduceMotion,
                            onClick = { onCell(index) },
                            modifier = Modifier.weight(1f).fillMaxSize(),
                        )
                    }
                }
            }
        }

        // The line through the winning cells.
        if (winningLine.size >= 2) {
            Canvas(Modifier.fillMaxSize()) {
                val sorted = winningLine.sorted()
                val third = size.width / 3f
                fun center(i: Int) = Offset(third * (i % 3) + third / 2, third * (i / 3) + third / 2)
                val a = center(sorted.first())
                val b = center(sorted.last())
                // Extend a little past the outer cells' centres.
                val dir = (b - a) / (b - a).getDistance()
                val start = a - dir * (third * 0.32f)
                val end = b + dir * (third * 0.32f)
                val p = lineProgress.value
                drawLine(
                    color = winColor.copy(alpha = 0.6f),
                    start = start,
                    end = start + (end - start) * p,
                    strokeWidth = third * 0.09f,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
private fun Cell(
    index: Int,
    mark: Mark,
    isWinning: Boolean,
    enabled: Boolean,
    placeLabel: String,
    color: Color,
    winColor: Color,
    reduceMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // How much of the mark is drawn: 0 = nothing, 1 = complete.
    val drawn = remember { Animatable(if (mark == Mark.EMPTY) 0f else 1f) }
    LaunchedEffect(mark) {
        when {
            mark == Mark.EMPTY -> drawn.snapTo(0f)
            reduceMotion -> drawn.snapTo(1f)
            drawn.value < 1f -> drawn.animateTo(1f, tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing))
        }
    }
    val emphasis by animateFloatAsState(
        targetValue = if (isWinning && !reduceMotion) 1f else 0f,
        animationSpec = if (isWinning) {
            tween(Tokens.Motion.emphasizedMs, delayMillis = Tokens.Motion.quickMs, easing = FastOutSlowInEasing)
        } else {
            spring(stiffness = Spring.StiffnessMediumLow)
        },
        label = "win",
    )
    val highlight by animateFloatAsState(
        targetValue = if (isWinning) 1f else 0f,
        animationSpec = tween(if (reduceMotion) 0 else Tokens.Motion.standardMs),
        label = "highlight",
    )

    val (row, col) = cellPosition(index)
    val markName = when (mark) {
        Mark.X -> "X"
        Mark.O -> "O"
        Mark.EMPTY -> stringResource(R.string.cell_empty)
    }
    val winSuffix = if (isWinning) ", " + stringResource(R.string.winning_line) else ""
    val description = stringResource(R.string.cell_description, row, col, markName) + winSuffix

    Box(
        modifier
            .padding(Tokens.Space.xs)
            .clip(RoundedCornerShape(Tokens.Radius.l))
            .background(winColor.copy(alpha = 0.16f * highlight))
            .clickable(enabled = enabled, onClickLabel = placeLabel, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val scale = 1f + 0.14f * kotlin.math.sin(emphasis * Math.PI.toFloat())
                    scaleX = scale
                    scaleY = scale
                    rotationZ = 360f * emphasis
                },
        ) {
            when (mark) {
                Mark.X -> drawX(color, drawn.value)
                Mark.O -> drawO(color, drawn.value)
                Mark.EMPTY -> Unit
            }
        }
    }
}

private fun DrawScope.drawX(color: Color, progress: Float) {
    val stroke = size.minDimension * 0.1f
    val inset = size.minDimension * 0.24f
    val first = (progress * 2f).coerceIn(0f, 1f)
    val second = (progress * 2f - 1f).coerceIn(0f, 1f)
    val a1 = Offset(inset, inset)
    val b1 = Offset(size.width - inset, size.height - inset)
    if (first > 0f) drawLine(color, a1, a1 + (b1 - a1) * first, stroke, StrokeCap.Round)
    val a2 = Offset(size.width - inset, inset)
    val b2 = Offset(inset, size.height - inset)
    if (second > 0f) drawLine(color, a2, a2 + (b2 - a2) * second, stroke, StrokeCap.Round)
}

private fun DrawScope.drawO(color: Color, progress: Float) {
    val stroke = size.minDimension * 0.1f
    val inset = size.minDimension * 0.22f
    if (progress <= 0f) return
    drawArc(
        color = color,
        startAngle = -90f,
        sweepAngle = 360f * progress,
        useCenter = false,
        topLeft = Offset(inset, inset),
        size = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2),
        style = Stroke(width = stroke, cap = StrokeCap.Round),
    )
}
