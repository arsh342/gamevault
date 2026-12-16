package app.gamevault.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultColors
import app.gamevault.ui.theme.VaultTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A game's box-lid cover (DESIGN_LANGUAGE.md §6), drawn in code. This is a
 * port of the reference drawing in apple/GameVault/Design/GameCover.swift:
 * every shape, proportion, tilt, colour and lip matches it, so a game looks
 * the same on both platforms. The art lives in a 100×100 space centred in the
 * canvas. [dimmed] desaturates by 60% for games not playable yet.
 */
@Composable
fun GameCover(
    id: String,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    cornerRadius: Dp = Tokens.Radius.m,
    aspectRatio: Float? = null,
) {
    val colors = VaultTheme.colors
    val palette = remember(id, colors, dimmed) { CoverPalette.of(id, colors, dimmed) }
    Canvas(
        modifier
            .then(if (aspectRatio != null) Modifier.aspectRatio(aspectRatio) else Modifier)
            .clip(RoundedCornerShape(cornerRadius))
            .clearAndSetSemantics {},
    ) {
        CoverPainter(this, palette).draw(id)
    }
}

/** The colours a cover uses, resolved for the mode (and desaturated when dimmed). */
internal class CoverPalette(
    val accent: Color,
    val deep: Color,
    val deeper: Color,
    val paper: Color,
    val on: Color,
    val seats: List<Color>,
    val brand: Color,
    val danger: Color,
    val darken: Float,
    val isDark: Boolean,
) {
    companion object {
        fun of(id: String, c: VaultColors, dimmed: Boolean): CoverPalette {
            val tone: (Color) -> Color = { if (dimmed) desaturate(it, 0.6f) else it }
            val accent = c.gameAccent(id)
            return CoverPalette(
                accent = tone(accent),
                deep = tone(mixBlack(accent, 0.26f)),
                deeper = tone(mixBlack(accent, 0.55f)),
                // Paper is cream in both modes: the light surface, or the dark-mode text colour.
                paper = tone(if (c.isDark) c.textPrimary else c.surface),
                on = tone(c.gameOnAccent(id)),
                seats = List(4) { tone(c.seat(it)) },
                brand = tone(c.brand),
                danger = tone(c.danger),
                darken = if (c.isDark) Tokens.Tactile.lipDarkenDark else Tokens.Tactile.lipDarken,
                isDark = c.isDark,
            )
        }

        fun mixBlack(color: Color, amount: Float): Color = lerp(color, Color.Black.copy(alpha = color.alpha), amount)

        fun desaturate(color: Color, amount: Float): Color {
            val l = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
            return lerp(color, Color(l, l, l, color.alpha), amount)
        }
    }
}

/** Draws paper-cut pieces in a 100×100 art space, as the Apple CoverPainter does. */
internal class CoverPainter(val ds: DrawScope, val p: CoverPalette) {
    internal val accent get() = p.accent
    internal val deep get() = p.deep
    internal val deeper get() = p.deeper
    internal val paper get() = p.paper
    internal val on get() = p.on

    fun draw(id: String) {
        background()
        val w = ds.size.width
        val h = ds.size.height
        val side = min(w, h) * 0.9f
        val unit = side / 100f
        ds.withTransform({
            translate((w - side) / 2f, (h - side) / 2f)
            scale(unit, unit, Offset.Zero)
        }) {
            when (id) {
                "tictactoe" -> ticTacToe()
                "fourinarow" -> fourInARow()
                "ludo" -> ludo()
                "checkers" -> checkers()
                "memory" -> memory()
                "chess" -> chess()
                "dotsboxes" -> dotsAndBoxes()
                "sudoku" -> sudoku()
                "stackfall" -> stackfall()
                "wordhunch" -> wordHunch()
                "minesweeper" -> minesweeper()
                "wordsearch" -> wordSearch()
                "crossword" -> crossword()
                "reversi" -> reversi()
                "gomoku" -> gomoku()
                "mancala" -> mancala()
                "pig" -> pig()
                "hanoi" -> hanoi()
                "tile2048" -> tile2048()
                "ninemensmorris" -> nineMensMorris()
                "backgammon" -> backgammon()
                "ultimatetictactoe" -> ultimateTicTacToe()
                "battleship" -> battleship()
                "quoridor" -> quoridor()
                "onitama" -> onitama()
                "hangman" -> hangman()
                "blackjack" -> blackjack()
                "farkle" -> farkle()
                "nonogram" -> nonogram()
                "lightsout" -> lightsOut()
                "pegsolitaire" -> pegSolitaire()
                "fifteenpuzzle" -> fifteenPuzzle()
                "flow" -> flow()
                "wordscramble" -> wordScramble()
                "wordladder" -> wordLadder()
                "connections" -> connections()
                "spellingbee" -> spellingBee()
                "gofish" -> goFish()
                "crazyeights" -> crazyEights()
                "mastermind" -> mastermind()
                "yahtzee" -> yahtzee()
                "liarsdice" -> liarsDice()
                "cardbluff" -> cardBluff()
                "set", "setgame" -> setGame()
                "klondike" -> klondike()
                "freecell" -> freeCell()
                "simon" -> simon()
                "reactionsprint" -> reactionSprint()
                "whackamole" -> whackAMole()
                "snake" -> snake()
                "stacker" -> stacker()
                "flappy" -> flappy()
                "breakout" -> breakout()
                "numberguess" -> numberGuess()
                "higherorlower" -> higherOrLower()
                "sokoban" -> sokoban()
                "tripeaks" -> triPeaks()
                "dominoes" -> dominoes()
                "dicepoker" -> dicePoker()
                "ginrummy" -> ginRummy()
                "videopoker" -> videoPoker()
                "tangram" -> tangram()
                "blockblast" -> blockBlast()
                "watersort" -> waterSort()
                "match3swap" -> match3Swap()
                "mahjongsolitaire" -> mahjongSolitaire()
                "doodlejump" -> doodleJump()
                "anagramrush" -> anagramRush()
                "emojiguess" -> emojiGuess()
                else -> fallback()
            }
        }
    }

    private fun background() {
        val w = ds.size.width
        val h = ds.size.height
        ds.drawRect(accent)
        // A large, slightly lighter paper-cut disc behind the art adds depth.
        val r = max(w, h) * 0.62f
        ds.drawCircle(Color.White.copy(alpha = if (p.isDark) 0.10f else 0.12f), r, Offset(w * 0.78f, h * 0.12f))
    }

    // ---- Primitives (all in art units) ----

    private val shadowColor get() =
        if (p.isDark) Color.Black.copy(alpha = 0.45f) else Tokens.Elevation.card.color.copy(alpha = 0.35f)

    /**
     * A paper-cut piece: soft contact shadow, lip [depth] below, face, and a thin
     * highlight along the top edge. [stroke] also outlines the shape with round
     * joins, which softens the points of a crown or star.
     */
    // One Paint reused for every piece of a motif (reset per piece below);
    // allocating one per piece was measurable jank when shelf covers composed.
    private val paint = android.graphics.Paint().apply { isAntiAlias = true }

    fun piece(path: Path, color: Color, depth: Float = 3.2f, highlight: Boolean = true, stroke: Float = 0f) {
        val lipColor = CoverPalette.mixBlack(color, p.darken)
        val lip = path.shifted(depth)
        ds.drawIntoCanvas { canvas ->
            val paint = this.paint.apply {
                this.color = lipColor.toArgb()
                style = android.graphics.Paint.Style.FILL
                // In art units: the canvas already carries the art scale.
                setShadowLayer(1.6f, 0f, 1.2f, shadowColor.toArgb())
            }
            val native = lip.asAndroidPath()
            canvas.nativeCanvas.drawPath(native, paint)
            if (stroke > 0f) {
                paint.style = android.graphics.Paint.Style.STROKE
                paint.strokeWidth = stroke
                paint.strokeJoin = android.graphics.Paint.Join.ROUND
                paint.strokeCap = android.graphics.Paint.Cap.ROUND
                canvas.nativeCanvas.drawPath(native, paint)
            }
        }
        fill(path, color, stroke)
        if (highlight) {
            ds.clipPath(path) {
                drawPath(path, Color.White.copy(alpha = Tokens.Tactile.highlightOpacity + 0.1f))
                drawPath(path.shifted(0.9f), color)
            }
        }
    }

    /** A flat shape with no lip (recesses, printed marks). */
    fun flat(path: Path, color: Color) = ds.drawPath(path, color)

    private fun fill(path: Path, color: Color, stroke: Float) {
        ds.drawPath(path, color)
        if (stroke > 0f) ds.drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    /** A stroked line drawing with round caps and joins (numerals). */
    fun lines(path: Path, color: Color, width: Float) = ds.drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))

    fun rect(x: Float, y: Float, w: Float, h: Float, r: Float): Path = Path().apply { addRoundRect(RoundRect(x, y, x + w, y + h, CornerRadius(r))) }

    fun circle(cx: Float, cy: Float, r: Float): Path = Path().apply { addOval(Rect(Offset(cx, cy), r)) }

    fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float): Path = Path().apply { addOval(Rect(cx - rx, cy - ry, cx + rx, cy + ry)) }

    fun ring(cx: Float, cy: Float, r: Float, thickness: Float): Path = evenOdd(circle(cx, cy, r), circle(cx, cy, r - thickness))

    /** The X piece: two rounded bars crossing, length 1.16 × [s]. */
    fun cross(cx: Float, cy: Float, s: Float, thickness: Float): Path {
        val length = s * 1.16f
        val bar = rect(cx - length / 2, cy - thickness / 2, length, thickness, thickness / 2)
        return union(rotate(bar, 45f, cx, cy), rotate(bar, -45f, cx, cy))
    }

    fun rotate(path: Path, degrees: Float, cx: Float, cy: Float): Path {
        val out = Path().apply {
            addPath(path)
            fillType = path.fillType
        }
        out.asAndroidPath().transform(android.graphics.Matrix().apply { setRotate(degrees, cx, cy) })
        return out
    }

    fun Path.shifted(dy: Float, dx: Float = 0f): Path {
        val src = this
        return Path().apply {
            addPath(src, Offset(dx, dy))
            fillType = src.fillType
        }
    }

    fun union(vararg paths: Path): Path = paths.reduce { a, b -> Path().apply { op(a, b, PathOperation.Union) } }

    fun evenOdd(vararg paths: Path): Path = Path().apply {
        paths.forEach { addPath(it) }
        fillType = PathFillType.EvenOdd
    }

    fun polygon(vararg pts: Float): Path = Path().apply {
        moveTo(pts[0], pts[1])
        var i = 2
        while (i < pts.size) {
            lineTo(pts[i], pts[i + 1])
            i += 2
        }
        close()
    }

    /** A chess pawn: round head and collar over a bell-shaped body. */
    fun pawn(cx: Float, base: Float, h: Float): Path {
        val w = h * 0.78f
        val headR = h * 0.2f
        val neckY = base - h * 0.56f
        val body = Path().apply {
            moveTo(cx - w / 2, base - h * 0.06f)
            quadraticTo(cx - w / 2, base, cx - w / 2 + h * 0.06f, base)
            lineTo(cx + w / 2 - h * 0.06f, base)
            quadraticTo(cx + w / 2, base, cx + w / 2, base - h * 0.06f)
            quadraticTo(cx + h * 0.16f, base - h * 0.22f, cx + h * 0.13f, neckY)
            lineTo(cx - h * 0.13f, neckY)
            quadraticTo(cx - h * 0.16f, base - h * 0.22f, cx - w / 2, base - h * 0.06f)
            close()
        }
        val collar = rect(cx - h * 0.21f, neckY - h * 0.05f, h * 0.42f, h * 0.1f, h * 0.05f)
        val head = circle(cx, neckY - h * 0.05f - headR * 0.9f, headR)
        return union(body, collar, head)
    }

    /** A ludo pawn: a ball on a cone-shaped base. */
    fun ludoPawn(cx: Float, base: Float, h: Float): Path {
        val w = h * 0.72f
        val headR = h * 0.24f
        val body = Path().apply {
            moveTo(cx - w / 2, base - h * 0.08f)
            quadraticTo(cx - w / 2, base, cx, base)
            quadraticTo(cx + w / 2, base, cx + w / 2, base - h * 0.08f)
            lineTo(cx + h * 0.1f, base - h * 0.66f)
            lineTo(cx - h * 0.1f, base - h * 0.66f)
            close()
        }
        return union(body, circle(cx, base - h + headR, headR))
    }

    fun star(cx: Float, cy: Float, outer: Float, inner: Float): Path = Path().apply {
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) outer else inner
            val a = -PI / 2 + i * PI / 5
            val x = cx + (cos(a) * r).toFloat()
            val y = cy + (sin(a) * r).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    fun knight(x: Float, y: Float, w: Float, h: Float): Path {
        fun px(u: Float) = x + u * w
        fun py(v: Float) = y + v * h
        val k = Path().apply {
            moveTo(px(0.06f), py(1.0f))
            lineTo(px(0.96f), py(1.0f))
            quadraticTo(px(0.98f), py(0.88f), px(0.9f), py(0.86f))
            quadraticTo(px(0.94f), py(0.68f), px(0.86f), py(0.52f))
            quadraticTo(px(0.86f), py(0.2f), px(0.62f), py(0.06f))
            lineTo(px(0.56f), py(0.0f))
            lineTo(px(0.46f), py(0.1f))
            quadraticTo(px(0.18f), py(0.18f), px(0.06f), py(0.42f))
            quadraticTo(px(0.0f), py(0.52f), px(0.12f), py(0.54f))
            quadraticTo(px(0.3f), py(0.5f), px(0.42f), py(0.46f))
            quadraticTo(px(0.3f), py(0.62f), px(0.2f), py(0.78f))
            quadraticTo(px(0.12f), py(0.8f), px(0.12f), py(0.86f))
            quadraticTo(px(0.04f), py(0.9f), px(0.06f), py(1.0f))
            close()
        }
        // The eye as a cut-out.
        val eye = ellipse(x + w * 0.4f, y + h * 0.24f, 2.2f, 1.8f)
        return Path().apply { op(k, eye, PathOperation.Difference) }
    }

    /** A die face: a rounded square with [count] pips in dice layout, tilted. */
    fun die(cx: Float, cy: Float, size: Float, tilt: Float, face: Color, pip: Color, count: Int, depth: Float = 3f) {
        piece(rotate(rect(cx - size / 2, cy - size / 2, size, size, size * 0.2f), tilt, cx, cy), face, depth = depth)
        val u = size * 0.27f
        val spots = when (count) {
            1 -> listOf(0f to 0f)
            2 -> listOf(-u to -u, u to u)
            3 -> listOf(-u to -u, 0f to 0f, u to u)
            4 -> listOf(-u to -u, u to -u, -u to u, u to u)
            5 -> listOf(-u to -u, u to -u, 0f to 0f, -u to u, u to u)
            else -> listOf(-u to -u, u to -u, -u to 0f, u to 0f, -u to u, u to u)
        }
        val pips = Path()
        for ((dx, dy) in spots) pips.addPath(circle(cx + dx, cy + dy, size * 0.085f))
        flat(rotate(pips, tilt, cx, cy), pip)
    }

    // ---- Covers ----

    /** Unknown ids: a simple stack of tiles. */
    fun fallback() {
        piece(rotate(rect(26f, 30f, 48f, 48f, 10f), -8f, 50f, 54f), paper)
        piece(rotate(rect(34f, 22f, 32f, 32f, 8f), 10f, 50f, 38f), on)
    }
}
