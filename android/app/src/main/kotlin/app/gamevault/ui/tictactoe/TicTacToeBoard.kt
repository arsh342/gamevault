package app.gamevault.ui.tictactoe

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import app.gamevault.ui.components.SlabSurface
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.Well
import app.gamevault.ui.components.drawPiece
import app.gamevault.ui.components.drawTactile
import app.gamevault.ui.components.roundRectPath
import app.gamevault.ui.components.rotated
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The piece shape for a mark: X and O are real pieces, never colour alone (§3). */
fun Mark.pieceShape(): PieceShape? = when (this) {
    Mark.X -> PieceShape.X
    Mark.O -> PieceShape.O
    else -> null
}

/**
 * The 3×3 board in a Well (§5, §7). Empty playable cells are slabs that press
 * down; filled cells sink flat and their piece drops in from above. Tapping a
 * filled cell on your turn shakes it. When a line completes, it is drawn
 * under the pieces and the winning pieces pop one after another.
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
    val pieceColor: (Mark) -> Color = { if (it == Mark.O) colors.seat(1) else colors.seat(0) }
    val shakes = remember { List(9) { Animatable(0f) } }
    val scope = rememberCoroutineScope()
    val feedback = LocalTactileFeedback.current

    Well(modifier.aspectRatio(1f), shape = RoundedCornerShape(Tokens.Radius.xl)) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(Tokens.Space.m)) {
            val gap = Tokens.Space.s
            val cell = (maxWidth - gap * 2) / 3
            val lip = Tokens.Tactile.lipDepthLarge
            fun x(i: Int): Dp = (cell + gap) * (i % 3)
            fun y(i: Int): Dp = (cell + gap) * (i / 3)

            // 1. Cells.
            for (i in 0 until 9) {
                val mark = cells.getOrElse(i) { Mark.EMPTY }
                BoardCell(
                    index = i,
                    mark = mark,
                    playable = canPlay(i),
                    sunk = mark != Mark.EMPTY || gameOver,
                    isWinning = i in winningLine,
                    placeLabel = placeLabel,
                    lipDepth = lip,
                    shake = shakes[i].value,
                    onClick = { onCell(i) },
                    onIllegal = {
                        if (humanTurn && mark != Mark.EMPTY) {
                            feedback.reject()
                            if (!reduceMotion) {
                                scope.launch {
                                    val px = 6f
                                    shakes[i].animateTo(0f, keyframes {
                                        durationMillis = Tokens.Motion.standardMs
                                        -px at 40
                                        px at 100
                                        -px * 0.5f at 160
                                        0f at Tokens.Motion.standardMs
                                    })
                                }
                            }
                        }
                    },
                    modifier = Modifier.offset(x(i), y(i)).size(cell, cell + lip),
                )
            }

            // 2. The winning line, under the pieces.
            WinLine(winningLine, cell, gap, lip, reduceMotion)

            // 3. Pieces, sitting on the sunk cell faces.
            for (i in 0 until 9) {
                val mark = cells.getOrElse(i) { Mark.EMPTY }
                val order = winningLine.sorted().indexOf(i)
                DroppingPiece(
                    mark = mark,
                    color = pieceColor(mark),
                    winOrder = order,
                    shake = shakes[i].value,
                    modifier = Modifier
                        .offset(x(i), y(i) + lip)
                        .size(cell)
                        .padding(cell * 0.17f),
                )
            }
        }
    }
}

@Composable
private fun BoardCell(
    index: Int,
    mark: Mark,
    playable: Boolean,
    sunk: Boolean,
    isWinning: Boolean,
    placeLabel: String,
    lipDepth: Dp,
    shake: Float,
    onClick: () -> Unit,
    onIllegal: () -> Unit,
    modifier: Modifier,
) {
    val colors = VaultTheme.colors
    val reduceMotion = LocalReduceMotion.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(
        targetValue = if (sunk || pressed) 1f else 0f,
        animationSpec = if (reduceMotion) snap() else VaultMotion.press(),
        label = "cellPress",
    )
    val (row, col) = cellPosition(index)
    val markName = when (mark) {
        Mark.X -> "X"
        Mark.O -> "O"
        else -> stringResource(R.string.cell_empty)
    }
    val winSuffix = if (isWinning) ", " + stringResource(R.string.winning_line) else ""
    val description = stringResource(R.string.cell_description, row, col, markName) + winSuffix
    SlabSurface(
        press = press,
        face = colors.surfaceRaised,
        lip = colors.neutralLip(colors.surfaceRaised),
        shape = RoundedCornerShape(Tokens.Radius.m),
        lipDepth = lipDepth,
        outline = if (colors.isDark) colors.border else null,
        modifier = modifier
            .graphicsLayer { translationX = shake }
            .then(
                if (playable) {
                    Modifier.clickable(
                        interactionSource = source,
                        indication = null,
                        onClickLabel = placeLabel,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier.pointerInput(mark) { detectTapGestures { onIllegal() } }
                },
            )
            .semantics { contentDescription = description },
    ) { Box(Modifier) }
}

@Composable
private fun DroppingPiece(mark: Mark, color: Color, winOrder: Int, shake: Float, modifier: Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val lip = VaultTheme.colors.lip(color)
    // 1 = still above the board, 0 = landed.
    val drop = remember { Animatable(if (mark == Mark.EMPTY) 1f else 0f) }
    val pop = remember { Animatable(0f) }
    LaunchedEffect(mark) {
        if (mark == Mark.EMPTY) {
            drop.snapTo(1f)
        } else if (drop.value > 0f) {
            if (reduceMotion) {
                drop.snapTo(0f)
            } else {
                drop.snapTo(1f)
                drop.animateTo(0f, VaultMotion.piece())
            }
        }
    }
    LaunchedEffect(winOrder) {
        if (winOrder < 0 || reduceMotion) {
            pop.snapTo(0f)
        } else {
            delay(Tokens.Motion.quickMs + winOrder * 40L)
            pop.animateTo(1f, tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing))
        }
    }
    val shape = mark.pieceShape() ?: return
    Canvas(
        modifier
            .clearAndSetSemantics {}
            .graphicsLayer {
                val d = drop.value
                translationX = shake
                translationY = -d * size.height * 0.9f
                alpha = if (reduceMotion) 1f - d else (1f - d * 1.4f).coerceIn(0f, 1f)
                val p = pop.value
                val s = 1f + d * 0.12f + 0.16f * kotlin.math.sin(p * Math.PI).toFloat()
                scaleX = s
                scaleY = s
            },
    ) { drawPiece(shape, color, lip) }
}

/** A marigold bar through the winning cells' centres, drawn in, under the pieces. */
@Composable
private fun WinLine(line: List<Int>, cell: Dp, gap: Dp, lip: Dp, reduceMotion: Boolean) {
    val colors = VaultTheme.colors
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
        val l = lip.toPx()
        fun center(i: Int) = Offset((c + g) * (i % 3) + c / 2, (c + g) * (i / 3) + c / 2 + l)
        val sorted = line.sorted()
        val a = center(sorted.first())
        val b = center(sorted.last())
        val dir = (b - a) / (b - a).getDistance()
        val start = a - dir * (c * 0.36f)
        val end = b + dir * (c * 0.36f)
        val tip = start + (end - start) * progress.value
        val thick = c * 0.2f
        val len = (tip - start).getDistance()
        if (len <= 0f) return@Canvas
        val mid = (start + tip) / 2f
        val angle = Math.toDegrees(kotlin.math.atan2((tip - start).y, (tip - start).x).toDouble()).toFloat()
        val bar = roundRectPath(
            androidx.compose.ui.geometry.Rect(mid.x - len / 2 - thick / 2, mid.y - thick / 2, mid.x + len / 2 + thick / 2, mid.y + thick / 2),
            thick / 2,
        ).rotated(angle, mid)
        drawTactile(bar, colors.brand, colors.lipLight(colors.brand), l * 0.6f)
    }
}
