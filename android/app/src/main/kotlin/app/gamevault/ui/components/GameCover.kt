package app.gamevault.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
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
    val palette = CoverPalette.of(id, VaultTheme.colors, dimmed)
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
private class CoverPainter(val ds: DrawScope, val p: CoverPalette) {
    private val accent get() = p.accent
    private val deep get() = p.deep
    private val deeper get() = p.deeper
    private val paper get() = p.paper
    private val on get() = p.on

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
    fun piece(path: Path, color: Color, depth: Float = 3.2f, highlight: Boolean = true, stroke: Float = 0f) {
        val lipColor = CoverPalette.mixBlack(color, p.darken)
        val lip = path.shifted(depth)
        ds.drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                this.color = lipColor.toArgb()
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
    fun lines(path: Path, color: Color, width: Float) =
        ds.drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))

    fun rect(x: Float, y: Float, w: Float, h: Float, r: Float): Path =
        Path().apply { addRoundRect(RoundRect(x, y, x + w, y + h, CornerRadius(r))) }

    fun circle(cx: Float, cy: Float, r: Float): Path =
        Path().apply { addOval(Rect(Offset(cx, cy), r)) }

    fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float): Path =
        Path().apply { addOval(Rect(cx - rx, cy - ry, cx + rx, cy + ry)) }

    fun ring(cx: Float, cy: Float, r: Float, thickness: Float): Path =
        evenOdd(circle(cx, cy, r), circle(cx, cy, r - thickness))

    /** The X piece: two rounded bars crossing, length 1.16 × [s]. */
    fun cross(cx: Float, cy: Float, s: Float, thickness: Float): Path {
        val length = s * 1.16f
        val bar = rect(cx - length / 2, cy - thickness / 2, length, thickness, thickness / 2)
        return union(rotate(bar, 45f, cx, cy), rotate(bar, -45f, cx, cy))
    }

    fun rotate(path: Path, degrees: Float, cx: Float, cy: Float): Path {
        val out = Path().apply { addPath(path); fillType = path.fillType }
        out.asAndroidPath().transform(android.graphics.Matrix().apply { setRotate(degrees, cx, cy) })
        return out
    }

    fun Path.shifted(dy: Float, dx: Float = 0f): Path {
        val src = this
        return Path().apply { addPath(src, Offset(dx, dy)); fillType = src.fillType }
    }

    fun union(vararg paths: Path): Path = paths.reduce { a, b -> Path().apply { op(a, b, PathOperation.Union) } }

    fun evenOdd(vararg paths: Path): Path = Path().apply {
        paths.forEach { addPath(it) }
        fillType = PathFillType.EvenOdd
    }

    fun polygon(vararg pts: Float): Path = Path().apply {
        moveTo(pts[0], pts[1])
        var i = 2
        while (i < pts.size) { lineTo(pts[i], pts[i + 1]); i += 2 }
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

    // ---- Covers ----

    /** A 3×3 grid with three pieces, X and O, one X tilted. */
    fun ticTacToe() {
        val tilt = -5f
        piece(rotate(rect(15f, 15f, 70f, 70f, 11f), tilt, 50f, 50f), paper, depth = 3.6f)
        val lines = Path()
        for (i in 1..2) {
            val q = 15f + 70f * i / 3f
            lines.addPath(rect(q - 1.6f, 21f, 3.2f, 58f, 1.6f))
            lines.addPath(rect(21f, q - 1.6f, 58f, 3.2f, 1.6f))
        }
        flat(rotate(lines, tilt, 50f, 50f), accent.copy(alpha = 0.32f))
        val cell = 70f / 3f
        fun cx(col: Float) = 15f + cell * (col + 0.5f)
        piece(rotate(cross(cx(0f), cx(0f) - 1f, 15f, 5f), tilt, 50f, 50f), on, depth = 2.6f)
        piece(rotate(ring(cx(1f), cx(1f) - 1f, 8f, 4.6f), tilt, 50f, 50f), accent, depth = 2.6f)
        // The tilted X, lifted a little as if just placed.
        piece(rotate(cross(cx(2f) + 1f, cx(2f) - 4f, 16f, 5.2f), tilt + 18f, 50f, 50f), on, depth = 3.4f)
    }

    /** Four discs dropping diagonally into a slotted frame. */
    fun fourInARow() {
        val cols = floatArrayOf(25f, 41.67f, 58.33f, 75f)
        val rows = floatArrayOf(48f, 64f, 80f)
        val discR = 6.6f
        // Discs already in the frame sit behind it, seen through the holes.
        for ((c, r) in listOf(1 to 2, 2 to 2, 2 to 1, 3 to 2)) flat(circle(cols[c], rows[r], discR + 0.6f), deep)
        for ((c, r) in listOf(0 to 2, 1 to 1, 2 to 0)) flat(circle(cols[c], rows[r], discR + 0.6f), on)
        val holes = cols.flatMap { c -> rows.map { r -> circle(c, r, discR) } }
        piece(evenOdd(rect(14f, 38f, 72f, 52f, 9f), *holes.toTypedArray()), paper, depth = 3.6f)
        // The fourth disc dropping into the last column, with a faint trail.
        piece(circle(cols[3], 23f, discR + 0.8f), on, depth = 3f)
        flat(circle(cols[3], 9f, 3.2f), on.copy(alpha = on.alpha * 0.35f))
    }

    /** Four seat-coloured pawns around a centre of four triangles, on a paper board. */
    fun ludo() {
        val tilt = -5f
        piece(rotate(rect(12f, 12f, 76f, 76f, 10f), tilt, 50f, 50f), paper, depth = 3.6f)
        val seats = p.seats
        val corners = listOf(17f to 17f, 61f to 17f, 61f to 61f, 17f to 61f)
        corners.forEachIndexed { i, (x, y) ->
            flat(rotate(rect(x, y, 22f, 22f, 6f), tilt, 50f, 50f), seats[i].copy(alpha = 0.22f))
        }
        val h = 11f
        val pts = listOf(50f - h to 50f - h, 50f + h to 50f - h, 50f + h to 50f + h, 50f - h to 50f + h)
        for (i in 0 until 4) {
            val (ax, ay) = pts[i]
            val (bx, by) = pts[(i + 1) % 4]
            flat(rotate(polygon(ax, ay, bx, by, 50f, 50f), tilt, 50f, 50f), seats[i])
        }
        // A round-headed pawn on each home corner; one leans as if just moved.
        val homes = listOf(Triple(28f, 37f, 0f), Triple(72f, 37f, 0f), Triple(72f, 81f, 0f), Triple(28f, 81f, 12f))
        homes.forEachIndexed { i, (x, base, lean) ->
            piece(rotate(ludoPawn(x, base, 24f), tilt + lean, 50f, 50f), seats[i], depth = 2.4f)
            // A soft shine on the round head.
            flat(rotate(circle(x - 1.8f, base - 24f + 5.2f, 1.9f), tilt + lean, 50f, 50f), Color.White.copy(alpha = 0.55f))
        }
    }

    /** Three checkers in a stack, the top one crowned, on two squares. */
    fun checkers() {
        piece(rotate(rect(14f, 56f, 72f, 30f, 7f), -4f, 50f, 70f), paper, depth = 3.4f)
        val dark = Path().apply {
            addRoundRect(
                RoundRect(
                    left = 50f, top = 56f, right = 86f, bottom = 86f,
                    topLeftCornerRadius = CornerRadius.Zero, topRightCornerRadius = CornerRadius(7f),
                    bottomRightCornerRadius = CornerRadius(7f), bottomLeftCornerRadius = CornerRadius.Zero,
                ),
            )
        }
        flat(rotate(dark, -4f, 50f, 70f), deep)
        // A stack of three checkers seen from slightly above.
        val cx = 52f
        val rx = 19f
        val ry = 12.5f
        val thick = 5f
        for (i in 0 until 3) {
            val cy = 66f - i * (thick + 1.4f)
            val color = if (i == 1) deeper else on
            piece(ellipse(cx, cy, rx, ry), color, depth = thick)
            // Groove on the face.
            flat(ellipse(cx, cy, rx * 0.66f, ry * 0.66f), CoverPalette.mixBlack(color, 0.12f))
            flat(ellipse(cx, cy, rx * 0.6f, ry * 0.6f), color)
        }
        // Crown on the top checker.
        val top = 66f - 2 * (thick + 1.4f)
        val w = 18f
        val h = 11f
        val left = cx - w / 2
        val base = top + 3.2f
        val crown = polygon(
            left, base,
            left - 1f, base - h,
            left + w * 0.27f, base - h * 0.45f,
            cx, base - h * 1.15f,
            left + w * 0.73f, base - h * 0.45f,
            left + w + 1f, base - h,
            left + w, base,
        )
        piece(crown, accent, depth = 1.8f, stroke = 2.2f)
    }

    /** Two cards fanned: one face-down with a pattern back, one face-up with a star. */
    fun memory() {
        val w = 40f
        val h = 54f
        piece(rotate(rect(16f, 24f, w, h, 7f), -13f, 36f, 51f), on, depth = 3.2f)
        val pattern = Path()
        for (row in 0 until 4) for (col in 0 until 3) {
            val x = 16f + 8.5f + col * 11.5f
            val y = 24f + 10f + row * 11.4f
            pattern.addPath(polygon(x, y - 3.6f, x + 3.6f, y, x, y + 3.6f, x - 3.6f, y))
        }
        val inner = evenOdd(rect(19.5f, 27.5f, w - 7f, h - 7f, 4.5f), rect(21f, 29f, w - 10f, h - 10f, 3.5f))
        flat(rotate(inner, -13f, 36f, 51f), deep.copy(alpha = 0.55f))
        flat(rotate(pattern, -13f, 36f, 51f), deep.copy(alpha = 0.55f))
        // Face-up card with a star.
        piece(rotate(rect(46f, 22f, w, h, 7f), 9f, 66f, 49f), paper, depth = 3.4f)
        piece(rotate(star(66f, 50f, 13f, 6.2f), 9f, 66f, 49f), accent, depth = 2f, stroke = 2.4f)
    }

    /** A knight silhouette and a pawn on a strip of three squares. */
    fun chess() {
        piece(rect(13f, 68f, 74f, 22f, 6f), paper, depth = 3.4f)
        flat(Path().apply { addRect(Rect(13f + 74f / 3f, 68f, 13f + 74f * 2f / 3f, 90f)) }, deep)
        piece(rotate(knight(14f, 22f, 34f, 50f), -4f, 31f, 72f), deeper, depth = 3f)
        piece(pawn(70f, 74f, 30f), on, depth = 2.8f)
    }

    /** A dot grid with three lines and one filled box. */
    fun dotsAndBoxes() {
        val grid = floatArrayOf(20f, 40f, 60f, 80f)
        flat(rect(grid[1], grid[1], 20f, 20f, 3f), deep)
        val t = 4.4f
        fun hLine(c: Int, r: Int) = rect(grid[c], grid[r] - t / 2, 20f, t, t / 2)
        fun vLine(c: Int, r: Int) = rect(grid[c] - t / 2, grid[r], t, 20f, t / 2)
        for (line in listOf(hLine(1, 1), hLine(1, 2), vLine(1, 1), vLine(2, 1))) piece(line, paper, depth = 2.2f)
        piece(hLine(0, 0), on, depth = 2.2f)
        piece(vLine(3, 2), on, depth = 2.2f)
        // The last line being placed, lifted and tilted.
        piece(rotate(hLine(2, 3).shifted(-5f), -10f, 70f, 75f), on, depth = 3.2f)
        for (x in grid) for (y in grid) piece(circle(x, y, 3.8f), paper, depth = 2f)
    }

    /** A 3×3 box where three cells hold chunky numerals built from rounded bars. */
    fun sudoku() {
        flat(rect(15f, 15f, 70f, 70f, 10f), deep)
        val tile = 20f
        val gap = 3.5f
        val start = 50f - (tile * 3 + gap * 2) / 2
        fun origin(c: Int, r: Int) = Offset(start + c * (tile + gap), start + r * (tile + gap) - 1.5f)
        for (r in 0 until 3) for (c in 0 until 3) {
            if (c == 2 && r == 0) continue
            val o = origin(c, r)
            piece(rect(o.x, o.y, tile, tile, 4.5f), paper, depth = 2.4f)
        }
        fun numeral(n: Int, o: Offset): Path {
            fun seg(path: Path, x1: Float, y1: Float, x2: Float, y2: Float) {
                path.moveTo(o.x + x1 * tile, o.y + y1 * tile)
                path.lineTo(o.x + x2 * tile, o.y + y2 * tile)
            }
            return Path().apply {
                when (n) {
                    1 -> { seg(this, 0.54f, 0.24f, 0.54f, 0.76f); seg(this, 0.54f, 0.24f, 0.38f, 0.36f) }
                    4 -> { seg(this, 0.36f, 0.24f, 0.32f, 0.56f); seg(this, 0.32f, 0.56f, 0.7f, 0.56f); seg(this, 0.6f, 0.3f, 0.6f, 0.76f) }
                    else -> { seg(this, 0.32f, 0.26f, 0.68f, 0.26f); seg(this, 0.68f, 0.26f, 0.44f, 0.76f) }
                }
            }
        }
        val stroke = tile * 0.15f
        lines(numeral(1, origin(0, 0)), accent, stroke)
        lines(numeral(4, origin(1, 1)), accent, stroke)
        lines(numeral(7, origin(0, 2)), accent, stroke)
        // A tile being placed: lifted and tilted, with its numeral.
        val o = origin(2, 0)
        val lift = Offset(o.x, o.y - 6f)
        val ccx = o.x + tile / 2
        val ccy = o.y + tile / 2 - 6f
        piece(rotate(rect(lift.x, lift.y, tile, tile, 4.5f), 12f, ccx, ccy), on, depth = 3.4f)
        lines(rotate(numeral(7, lift), 12f, ccx, ccy), deep, stroke)
    }

    /** Three falling block shapes, one landing. */
    fun stackfall() {
        val u = 11.5f
        val gap = 1.3f
        fun shape(cells: List<Pair<Int, Int>>, x: Float, y: Float, color: Color, tilt: Float = 0f, depth: Float = 2.6f) {
            val maxC = cells.maxOf { it.first } + 1
            val maxR = cells.maxOf { it.second } + 1
            val cx = x + maxC * u / 2
            val cy = y + maxR * u / 2
            val path = Path()
            for ((c, r) in cells) path.addPath(rect(x + c * u + gap / 2, y + r * u + gap / 2, u - gap, u - gap, 2.6f))
            piece(rotate(path, tilt, cx, cy), color, depth = depth)
        }
        val floorY = 80f
        shape(listOf(0 to 0, 1 to 0, 2 to 0, 5 to 0, 6 to 0), 10.5f, floorY, deep)
        shape(listOf(0 to 0, 1 to 0), 10.5f, floorY - u, deep)
        shape(listOf(0 to 0, 0 to 1, 1 to 1, 2 to 1), 10.5f + u * 3, floorY - u * 1.2f, paper, depth = 3f)
        shape(listOf(0 to 0, 1 to 0, 2 to 0, 1 to 1), 16f, 16f, on, tilt = -14f, depth = 3f)
        shape(listOf(1 to 0, 2 to 0, 0 to 1, 1 to 1), 56f, 32f, deeper, tilt = 12f, depth = 3f)
    }

    /** A row of five tiles in three states (hit, near, miss), without letters. */
    fun wordHunch() {
        val tile = 15f
        val gap = 2.6f
        val x0 = 50f - (tile * 5 + gap * 4) / 2
        val rows = floatArrayOf(24f, 43f, 62f)
        rows.forEachIndexed { i, y ->
            if (i == 1) return@forEachIndexed
            for (c in 0 until 5) {
                val x = x0 + c * (tile + gap)
                flat(evenOdd(rect(x, y, tile, tile, 3.6f), rect(x + 1.8f, y + 1.8f, tile - 3.6f, tile - 3.6f, 2.2f)), deep.copy(alpha = 0.55f))
            }
        }
        // The guessed row: hit, miss, near, hit, miss.
        val y = rows[1]
        for (c in 0 until 5) {
            val x = x0 + c * (tile + gap)
            when (c) {
                2 -> piece(rotate(rect(x, y - 6f, tile, tile, 3.6f), 10f, x + tile / 2, y - 6f + tile / 2), paper, depth = 3.2f)
                1, 4 -> flat(rect(x, y + 2f, tile, tile, 3.6f), deeper.copy(alpha = 0.6f))
                else -> piece(rect(x, y, tile, tile, 3.6f), on, depth = 2.6f)
            }
        }
        val nx = x0 + 2 * (tile + gap) + tile / 2
        flat(rotate(circle(nx, y - 6f + tile / 2, 2.6f), 10f, nx, y - 6f + tile / 2), accent)
    }

    /** A tile grid with a flag and one opened region shown as dots. */
    fun minesweeper() {
        val tile = 16f
        val gap = 2.4f
        val start = 50f - (tile * 4 + gap * 3) / 2
        val opened = setOf(8, 12, 13, 9, 14)
        val counts = mapOf(8 to 1, 9 to 2, 13 to 1, 14 to 3)
        val flagged = 6
        for (i in 0 until 16) {
            val x = start + (i % 4) * (tile + gap)
            val y = start + (i / 4) * (tile + gap) - 2f
            if (i in opened) {
                flat(rect(x, y + 2f, tile, tile, 3.4f), deep)
                counts[i]?.let { n ->
                    val dots = when (n) {
                        1 -> listOf(0.5f to 0.5f)
                        2 -> listOf(0.32f to 0.32f, 0.68f to 0.68f)
                        else -> listOf(0.28f to 0.72f, 0.5f to 0.32f, 0.72f to 0.72f)
                    }
                    for ((u, v) in dots) flat(circle(x + u * tile, y + 2f + v * tile, 2.1f), on)
                }
            } else if (i != flagged) {
                piece(rect(x, y, tile, tile, 3.4f), paper, depth = 2.6f)
            }
        }
        // The flagged tile, lifted, with a flag on it.
        val fx = start + (flagged % 4) * (tile + gap)
        val fy = start + (flagged / 4) * (tile + gap) - 6f
        val pcx = fx + tile / 2
        val pcy = fy + tile / 2
        piece(rotate(rect(fx, fy, tile, tile, 3.4f), -8f, pcx, pcy), paper, depth = 3.4f)
        val flag = union(
            polygon(fx + 6.6f, fy + 2.6f, fx + 13.6f, fy + 5.8f, fx + 6.6f, fy + 9f),
            rect(fx + 5.2f, fy + 2.4f, 1.8f, 10.4f, 0.9f),
            rect(fx + 3.6f, fy + 11.6f, 7.6f, 2f, 1f),
        )
        piece(rotate(flag, -8f, pcx, pcy), p.danger, depth = 1f)
    }

    /** A letter-block grid with a translucent highlighter stroke across a diagonal. */
    fun wordSearch() {
        val n = 5
        val tile = 11.6f
        val gap = 3f
        val start = 50f - (tile * n + gap * (n - 1)) / 2
        val span = tile * 5 + gap * 4
        piece(rotate(rect(start - 5f, start - 5f, span + 10f, span + 10f, 9f), -4f, 50f, 50f), paper, depth = 3.4f)
        val blockColor = CoverPalette.mixBlack(paper, 0.07f)
        for (r in 0 until n) for (c in 0 until n) {
            val x = start + c * (tile + gap)
            val y = start + r * (tile + gap) - 1f
            flat(rotate(rect(x, y, tile, tile, 2.6f), -4f, 50f, 50f), blockColor)
            // An abstract glyph stroke instead of a letter.
            val glyph = when ((r * 3 + c * 7) % 3) {
                0 -> rect(x + 3.4f, y + tile / 2 - 1.1f, tile - 6.8f, 2.2f, 1.1f)
                1 -> rect(x + tile / 2 - 1.1f, y + 3.2f, 2.2f, tile - 6.4f, 1.1f)
                else -> circle(x + tile / 2, y + tile / 2, 2.1f)
            }
            val found = c == r && c <= 3
            flat(rotate(glyph, -4f, 50f, 50f), if (found) deeper else accent.copy(alpha = 0.6f))
        }
        // The highlighter: a translucent marigold pill over the found word.
        val a = start + tile / 2 - 1f
        val b = start + (tile + gap) * 3 + tile / 2 - 1f
        val mid = (a + b) / 2
        val len = (b - a) * sqrt(2f) + tile + 7f
        val h = tile + 5f
        val pill = rect(mid - len / 2, mid - h / 2, len, h, h / 2)
        flat(rotate(rotate(pill, 45f, mid, mid), -4f, 50f, 50f), p.brand.copy(alpha = 0.55f))
    }

    /** Unknown ids: a simple stack of tiles. */
    fun fallback() {
        piece(rotate(rect(26f, 30f, 48f, 48f, 10f), -8f, 50f, 54f), paper)
        piece(rotate(rect(34f, 22f, 32f, 32f, 8f), 10f, 50f, 38f), on)
    }
}
