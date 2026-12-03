package app.gamevault.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultColors
import app.gamevault.ui.theme.VaultTheme

/**
 * A game's box-lid cover (DESIGN_LANGUAGE.md §6), drawn in code so it scales
 * from 56dp thumbnails to 400dp headers. Paper-cut: a few flat shapes from the
 * game's own pieces, in its ink, its onAccent and one paper tone, each with a
 * lip and a little tilt. [dimmed] desaturates by 60% for games not playable yet.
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
        drawRect(palette.ink)
        val s = size.minDimension
        val art = CoverArt(this, s, Offset((size.width - s) / 2f, (size.height - s) / 2f), palette)
        art.backdrop()
        when (id) {
            "tictactoe" -> art.ticTacToe()
            "fourinarow" -> art.fourInARow()
            "ludo" -> art.ludo()
            "checkers" -> art.checkers()
            "memory" -> art.memory()
            "chess" -> art.chess()
            "dotsboxes" -> art.dotsBoxes()
            "sudoku" -> art.sudoku()
            "stackfall" -> art.stackfall()
            "wordhunch" -> art.wordHunch()
            "minesweeper" -> art.minesweeper()
            "wordsearch" -> art.wordSearch()
            else -> art.unknown()
        }
    }
}

/** The colours one cover may use. */
internal class CoverPalette(
    val ink: Color,
    /** The ink pressed darker: lips on paper, holes, sunken tiles. */
    val inkDeep: Color,
    /** A slightly darker ink for the backdrop shape. */
    val inkShade: Color,
    val on: Color,
    val onLip: Color,
    val paper: Color,
    val paperLip: Color,
    /** The four seat colours, for games whose art is about players (Ludo's home triangles). */
    val seats: List<Color> = emptyList(),
) {
    companion object {
        fun of(id: String, c: VaultColors, dimmed: Boolean): CoverPalette {
            val ink = c.gameAccent(id)
            // Cover art keeps its light-mode figure colour in dark mode, so a white
            // knight stays white: the dark-mode onAccent is for text, not art.
            val on = Tokens.gameOnAccent[id]?.first ?: c.gameOnAccent(id)
            val deep = lerp(ink, Color.Black, 0.34f)
            val tone: (Color) -> Color = { if (dimmed) desaturate(it, 0.6f) else it }
            // A dark onAccent sinks into a black lip; give it a lifted one instead.
            val onLip = if (on.luminance() < 0.2f) lerp(on, Color.Black, 0.5f) else deep
            return CoverPalette(
                ink = tone(ink),
                inkDeep = tone(deep),
                inkShade = tone(lerp(ink, Color.Black, 0.09f)),
                on = tone(on),
                onLip = tone(onLip),
                paper = tone(c.paper),
                paperLip = tone(deep),
                seats = List(4) { tone(c.seat(it)) },
            )
        }

        fun desaturate(color: Color, amount: Float): Color {
            val l = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
            return lerp(color, Color(l, l, l, color.alpha), amount)
        }
    }
}

/** Drawing helpers in "cover units": 0..1 across the square art area. */
private class CoverArt(val ds: DrawScope, val s: Float, val origin: Offset, val p: CoverPalette) {
    val depth = s * 0.032f

    fun at(x: Float, y: Float) = Offset(origin.x + x * s, origin.y + y * s)
    fun u(v: Float) = v * s
    fun rect(l: Float, t: Float, r: Float, b: Float) = Rect(at(l, t), at(r, b))
    fun box(cx: Float, cy: Float, w: Float, h: Float) = Rect(at(cx - w / 2, cy - h / 2), Size(u(w), u(h)))

    fun tactile(path: Path, face: Color, lip: Color, d: Float = depth) = ds.drawTactile(path, face, lip, d)
    fun paper(path: Path, d: Float = depth) = tactile(path, p.paper, p.paperLip, d)
    fun onColor(path: Path, d: Float = depth) = tactile(path, p.on, p.onLip, d)
    fun flat(path: Path, color: Color) = ds.drawPath(path, color)

    fun tile(cx: Float, cy: Float, size: Float, radius: Float = size * 0.22f, tilt: Float = 0f) =
        roundRectPath(box(cx, cy, size, size), u(radius)).rotated(tilt, at(cx, cy))

    fun bar(x1: Float, y1: Float, x2: Float, y2: Float, thick: Float): Path {
        val a = at(x1, y1)
        val b = at(x2, y2)
        val len = (b - a).getDistance()
        val mid = (a + b) / 2f
        val angle = Math.toDegrees(kotlin.math.atan2((b - a).y, (b - a).x).toDouble()).toFloat()
        val r = Rect(mid.x - len / 2 - u(thick) / 2, mid.y - u(thick) / 2, mid.x + len / 2 + u(thick) / 2, mid.y + u(thick) / 2)
        return roundRectPath(r, u(thick) / 2).rotated(angle, mid)
    }

    /** One big soft-edged paper-cut shape behind everything, for depth. */
    fun backdrop() {
        flat(circlePath(at(0.78f, 0.86f), u(0.52f)), p.inkShade)
    }

    // ---- Tic Tac Toe: grid, X, O and a tilted X ----
    fun ticTacToe() {
        val pivot = at(0.5f, 0.5f)
        ds.rotate(-5f, pivot) {
            val t = 0.05f
            listOf(0.39f, 0.61f).forEach { v ->
                paper(bar(v, 0.17f, v, 0.83f, t))
                paper(bar(0.17f, v, 0.83f, v, t))
            }
            onColor(crossPath(at(0.28f, 0.28f), u(0.2f), u(0.065f)))
            paper(ringPath(at(0.5f, 0.5f), u(0.088f), u(0.045f)))
        }
        onColor(crossPath(at(0.735f, 0.72f), u(0.26f), u(0.08f)).rotated(16f, at(0.735f, 0.72f)), depth * 1.3f)
    }

    // ---- Four in a Row: two discs falling into a slotted frame, completing a diagonal ----
    fun fourInARow() {
        val cols = listOf(0.23f, 0.41f, 0.59f, 0.77f)
        val rows = listOf(0.6f, 0.78f)
        val r = 0.068f
        var frame = roundRectPath(rect(0.12f, 0.49f, 0.88f, 0.9f), u(0.06f))
        for (x in cols) for (y in rows) frame = Path().apply { op(frame, circlePath(at(x, y), u(r)), PathOperation.Difference) }
        tactile(frame, p.inkDeep, lerp(p.inkDeep, Color.Black, 0.4f))
        // Two discs seated in the frame and two still falling: a diagonal of four.
        paper(circlePath(at(0.77f, 0.78f), u(r * 0.9f)), depth * 0.6f)
        paper(circlePath(at(0.59f, 0.6f), u(r * 0.9f)), depth * 0.6f)
        paper(circlePath(at(0.41f, 0.37f), u(r * 1.04f)), depth * 1.2f)
        paper(circlePath(at(0.24f, 0.17f), u(r * 1.04f)), depth * 1.4f)
    }

    // ---- Ludo: a centre cross of four triangles and four pawns ----
    fun ludo() {
        val c = at(0.5f, 0.5f)
        val h = 0.13f
        val tl = at(0.5f - h, 0.5f - h)
        val tr = at(0.5f + h, 0.5f - h)
        val br = at(0.5f + h, 0.5f + h)
        val bl = at(0.5f - h, 0.5f + h)
        val gap = u(0.01f)
        val arm = 0.13f
        val cross = Path().apply {
            op(
                roundRectPath(rect(0.5f - arm, 0.1f, 0.5f + arm, 0.9f), u(0.035f)),
                roundRectPath(rect(0.1f, 0.5f - arm, 0.9f, 0.5f + arm), u(0.035f)),
                PathOperation.Union,
            )
        }
        paper(cross)
        fun tri(a: Offset, b: Offset, dir: Offset) = polygonPath(listOf(a + dir * gap, b + dir * gap, c + dir * gap * 1.6f))
        // Home triangles in the four seat colours, as on a real ludo board.
        val homes = listOf(tri(tl, tr, Offset(0f, -1f)), tri(tr, br, Offset(1f, 0f)), tri(br, bl, Offset(0f, 1f)), tri(bl, tl, Offset(-1f, 0f)))
        homes.forEachIndexed { i, t ->
            val face = p.seats.getOrElse(i) { p.inkDeep }
            tactile(t, face, lerp(face, Color.Black, 0.3f), depth * 0.5f)
        }
        pawn(0.2f, 0.19f, -10f, paperFace = true, scale = 1.15f)
        pawn(0.81f, 0.18f, 8f, paperFace = false, scale = 1.15f)
        pawn(0.8f, 0.8f, -6f, paperFace = true, scale = 1.15f)
        pawn(0.19f, 0.81f, 12f, paperFace = false, scale = 1.15f)
    }

    /** A ludo pawn: a ball head sitting on a smooth flared bell, no collar (not a chess pawn). */
    private fun pawn(cx: Float, cy: Float, tilt: Float, paperFace: Boolean, scale: Float = 1f) {
        val k = scale
        val head = circlePath(at(cx, cy - 0.06f * k), u(0.05f * k))
        val bell = Path().apply {
            moveTo(at(cx - 0.022f * k, cy - 0.03f * k).x, at(cx, cy - 0.03f * k).y)
            lineTo(at(cx + 0.022f * k, cy).x, at(cx, cy - 0.03f * k).y)
            cubicTo(
                at(cx + 0.03f * k, cy).x, at(cx, cy + 0.02f * k).y,
                at(cx + 0.07f * k, cy).x, at(cx, cy + 0.04f * k).y,
                at(cx + 0.072f * k, cy).x, at(cx, cy + 0.07f * k).y,
            )
            lineTo(at(cx - 0.072f * k, cy).x, at(cx, cy + 0.07f * k).y)
            cubicTo(
                at(cx - 0.07f * k, cy).x, at(cx, cy + 0.04f * k).y,
                at(cx - 0.03f * k, cy).x, at(cx, cy + 0.02f * k).y,
                at(cx - 0.022f * k, cy).x, at(cx, cy - 0.03f * k).y,
            )
            close()
        }
        val foot = roundRectPath(box(cx, cy + 0.072f * k, 0.16f * k, 0.036f * k), u(0.018f * k))
        val shape = Path().apply {
            op(head, bell, PathOperation.Union)
            op(this, foot, PathOperation.Union)
        }.rotated(tilt, at(cx, cy))
        if (paperFace) paper(shape) else onColor(shape)
    }

    // ---- Checkers: a crowned stack of three on two squares ----
    fun checkers() {
        ds.rotate(-4f, at(0.5f, 0.75f)) {
            paper(roundRectPath(rect(0.18f, 0.64f, 0.5f, 0.86f), u(0.03f)))
            tactile(roundRectPath(rect(0.5f, 0.64f, 0.82f, 0.86f), u(0.03f)), p.inkDeep, lerp(p.inkDeep, Color.Black, 0.3f))
        }
        val cx = 0.47f
        val side = 0.045f
        listOf(0.7f, 0.595f, 0.49f).forEachIndexed { i, cy ->
            val face = if (i == 1) p.inkDeep else p.on
            val edge = if (i == 1) lerp(p.inkDeep, Color.Black, 0.4f) else p.onLip
            val top = Path().apply { addOval(box(cx, cy, 0.4f, 0.15f)) }
            // The checker's edge, then its top face, then a groove.
            ds.drawPath(Path().apply { addOval(box(cx, cy + side, 0.4f, 0.15f)) }, edge)
            ds.drawRect(edge, at(cx - 0.2f, cy), Size(u(0.4f), u(side)))
            ds.drawPath(top, face)
            // A thin pressed ring on the top face, like a real checker.
            ds.drawPath(
                Path().apply {
                    op(
                        Path().apply { addOval(box(cx, cy, 0.3f, 0.11f)) },
                        Path().apply { addOval(box(cx, cy, 0.27f, 0.095f)) },
                        PathOperation.Difference,
                    )
                },
                edge.copy(alpha = 0.22f),
            )
        }
        // Crown on the top checker.
        val crown = polygonPath(listOf(
            at(cx - 0.1f, 0.48f), at(cx - 0.12f, 0.32f), at(cx - 0.055f, 0.39f), at(cx, 0.28f),
            at(cx + 0.055f, 0.39f), at(cx + 0.12f, 0.32f), at(cx + 0.1f, 0.48f),
        )).rotated(-6f, at(cx, 0.42f))
        tactile(crown, p.inkDeep, lerp(p.inkDeep, Color.Black, 0.4f))
    }

    // ---- Memory: two cards fanned, one back up, one face up ----
    fun memory() {
        val back = roundRectPath(box(0.39f, 0.5f, 0.36f, 0.5f), u(0.05f)).rotated(-13f, at(0.39f, 0.5f))
        tactile(back, p.inkDeep, lerp(p.inkDeep, Color.Black, 0.35f))
        ds.rotate(-13f, at(0.39f, 0.5f)) {
            for (i in 0..2) for (j in 0..3) {
                val dot = circlePath(at(0.29f + i * 0.1f, 0.35f + j * 0.1f), u(0.022f))
                flat(dot, p.ink)
            }
        }
        val c = at(0.63f, 0.5f)
        paper(roundRectPath(box(0.63f, 0.5f, 0.36f, 0.5f), u(0.05f)).rotated(9f, c), depth * 1.2f)
        tactile(star(0.63f, 0.49f, 0.1f, 0.045f).rotated(9f, c), p.ink, p.inkDeep, depth * 0.6f)
    }

    private fun star(cx: Float, cy: Float, outer: Float, inner: Float): Path {
        val pts = (0 until 10).map { i ->
            val r = if (i % 2 == 0) outer else inner
            val a = Math.toRadians(-90.0 + i * 36.0)
            at(cx + (r * kotlin.math.cos(a)).toFloat(), cy + (r * kotlin.math.sin(a)).toFloat())
        }
        return polygonPath(pts)
    }

    // ---- Chess: a knight and a pawn on three squares ----
    fun chess() {
        paper(roundRectPath(rect(0.15f, 0.7f, 0.85f, 0.88f), u(0.03f)))
        flat(Path().apply { addRect(rect(0.385f, 0.7f, 0.615f, 0.88f)) }, p.inkDeep)
        knight(0.37f, 0.71f, 0.5f)
        chessPawn(0.71f, 0.71f)
    }

    private fun knight(cx: Float, baseY: Float, height: Float) {
        // Drawn in a 100×100 box, head to the left, then scaled into place.
        val k = height / 100f
        val ox = cx - 50f * k
        val oy = baseY - 100f * k
        fun q(x: Float, y: Float) = at(ox + x * k, oy + y * k)
        val path = Path().apply {
            moveTo(q(18f, 100f).x, q(18f, 100f).y)
            lineTo(q(84f, 100f).x, q(84f, 100f).y)
            lineTo(q(84f, 90f).x, q(84f, 90f).y)
            quadraticTo(q(84f, 84f).x, q(84f, 84f).y, q(77f, 83f).x, q(77f, 83f).y)
            cubicTo(q(77f, 66f).x, q(77f, 66f).y, q(90f, 48f).x, q(90f, 48f).y, q(82f, 31f).x, q(82f, 31f).y)
            cubicTo(q(75f, 15f).x, q(75f, 15f).y, q(60f, 8f).x, q(60f, 8f).y, q(47f, 10f).x, q(47f, 10f).y)
            lineTo(q(43f, 0f).x, q(43f, 0f).y)
            lineTo(q(34f, 12f).x, q(34f, 12f).y)
            cubicTo(q(22f, 20f).x, q(22f, 20f).y, q(14f, 32f).x, q(14f, 32f).y, q(9f, 44f).x, q(9f, 44f).y)
            cubicTo(q(6f, 51f).x, q(6f, 51f).y, q(11f, 57f).x, q(11f, 57f).y, q(18f, 57f).x, q(18f, 57f).y)
            cubicTo(q(26f, 57f).x, q(26f, 57f).y, q(33f, 52f).x, q(33f, 52f).y, q(41f, 50f).x, q(41f, 50f).y)
            cubicTo(q(46f, 59f).x, q(46f, 59f).y, q(36f, 70f).x, q(36f, 70f).y, q(29f, 80f).x, q(29f, 80f).y)
            quadraticTo(q(27f, 83f).x, q(27f, 83f).y, q(24f, 84f).x, q(24f, 84f).y)
            quadraticTo(q(18f, 86f).x, q(18f, 86f).y, q(18f, 92f).x, q(18f, 92f).y)
            close()
        }
        val eye = circlePath(q(37f, 28f), u(4.5f * k))
        val shape = Path().apply { op(path, eye, PathOperation.Difference) }.rotated(-4f, q(50f, 100f))
        onColor(shape)
    }

    private fun chessPawn(cx: Float, baseY: Float) {
        val head = circlePath(at(cx, baseY - 0.24f), u(0.055f))
        val collar = roundRectPath(box(cx, baseY - 0.17f, 0.1f, 0.03f), u(0.015f))
        val body = polygonPath(listOf(at(cx - 0.035f, baseY - 0.17f), at(cx + 0.035f, baseY - 0.17f), at(cx + 0.075f, baseY - 0.035f), at(cx - 0.075f, baseY - 0.035f)))
        val base = roundRectPath(box(cx, baseY - 0.025f, 0.17f, 0.05f), u(0.024f))
        val shape = Path().apply {
            op(head, collar, PathOperation.Union)
            op(this, body, PathOperation.Union)
            op(this, base, PathOperation.Union)
        }.rotated(7f, at(cx, baseY))
        tactile(shape, p.inkDeep, lerp(p.inkDeep, Color.Black, 0.4f))
    }

    // ---- Dots & Boxes: a dot grid, three lines and one claimed box ----
    fun dotsBoxes() {
        ds.rotate(-5f, at(0.5f, 0.5f)) {
            val g = listOf(0.2f, 0.4f, 0.6f, 0.8f)
            val t = 0.045f
            // The claimed box, then lines, then dots on top.
            tactile(roundRectPath(rect(0.41f, 0.41f, 0.59f, 0.59f), u(0.02f)), p.inkDeep, lerp(p.inkDeep, Color.Black, 0.35f), depth * 0.5f)
            paper(bar(0.2f, 0.2f, 0.4f, 0.2f, t))
            paper(bar(0.6f, 0.4f, 0.6f, 0.6f, t))
            paper(bar(0.6f, 0.8f, 0.8f, 0.8f, t))
            for (x in g) for (y in g) paper(circlePath(at(x, y), u(0.04f)))
        }
        // One line being placed: lifted and tilted above its slot.
        paper(bar(0.58f, 0.23f, 0.8f, 0.17f, 0.05f), depth * 1.8f)
    }

    // ---- Sudoku: a 3×3 box with numerals drawn as rounded bars, one filled and one selected cell ----
    fun sudoku() {
        val cell = 0.19f
        val step = 0.225f
        val t = 0.03f
        // Numerals in a cell's own units (-1..1), built from rounded bars only.
        val one = listOf(floatArrayOf(-0.25f, -0.55f, 0.1f, -0.8f), floatArrayOf(0.1f, -0.8f, 0.1f, 0.8f))
        val seven = listOf(floatArrayOf(-0.45f, -0.75f, 0.45f, -0.75f), floatArrayOf(0.45f, -0.75f, -0.1f, 0.8f))
        val four = listOf(floatArrayOf(-0.4f, -0.8f, -0.45f, 0.2f), floatArrayOf(-0.45f, 0.2f, 0.5f, 0.2f), floatArrayOf(0.25f, -0.55f, 0.25f, 0.8f))
        val digits = mapOf(0 to seven, 2 to one, 4 to four, 6 to one, 7 to seven)
        ds.rotate(-4f, at(0.5f, 0.5f)) {
            for (r in 0..2) for (c in 0..2) {
                val i = r * 3 + c
                val cx = 0.275f + c * step
                val cy = 0.275f + r * step
                val given = i == 4
                val selected = i == 8
                when {
                    given -> tactile(tile(cx, cy, cell), p.inkDeep, lerp(p.inkDeep, Color.Black, 0.35f), depth * 0.5f)
                    selected -> {
                        paper(tile(cx, cy, cell))
                        val ring = Path().apply {
                            op(tile(cx, cy, cell * 0.86f, radius = cell * 0.17f), tile(cx, cy, cell * 0.62f, radius = cell * 0.1f), PathOperation.Difference)
                        }
                        flat(ring, p.ink)
                    }
                    else -> paper(tile(cx, cy, cell))
                }
                val glyph = digits[i] ?: continue
                val h = cell * 0.3f
                glyph.forEach { b ->
                    flat(bar(cx + b[0] * h, cy + b[1] * h - 0.006f, cx + b[2] * h, cy + b[3] * h - 0.006f, t), if (given) p.paper else p.ink)
                }
            }
        }
    }

    // ---- Stackfall: three falling blocks, one landing ----
    fun stackfall() {
        val b = 0.12f
        paper(bar(0.12f, 0.88f, 0.88f, 0.88f, 0.035f))
        // Landed L on the floor.
        blocks(listOf(0 to 1, 1 to 1, 2 to 1, 2 to 0), 0.16f, 0.6f, b, 0f) { paper(it) }
        // Falling T, tilted, in deep ink.
        blocks(listOf(0 to 0, 1 to 0, 2 to 0, 1 to 1), 0.47f, 0.3f, b, 14f) {
            tactile(it, p.on, p.onLip, depth * 1.2f)
        }
        // Falling square, higher, tilted the other way.
        blocks(listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1), 0.12f, 0.1f, b, -10f) {
            tactile(it, p.inkDeep, lerp(p.inkDeep, Color.Black, 0.35f), depth * 1.4f)
        }
    }

    private fun blocks(cells: List<Pair<Int, Int>>, x: Float, y: Float, size: Float, tilt: Float, draw: (Path) -> Unit) {
        val cols = cells.maxOf { it.first } + 1
        val rows = cells.maxOf { it.second } + 1
        val pivot = at(x + cols * size / 2, y + rows * size / 2)
        // Bottom rows first so upper lips overlap lower faces correctly.
        cells.sortedBy { it.second }.forEach { (c, r) ->
            draw(tile(x + c * size + size / 2, y + r * size + size / 2, size - 0.012f, radius = 0.028f).rotated(tilt, pivot))
        }
    }

    // ---- WordHunch: a row of five tiles in three states ----
    fun wordHunch() {
        val size = 0.148f
        val step = 0.168f
        val x0 = 0.5f - step * 2
        // hit, miss, near, hit, miss
        val states = listOf(0, 2, 1, 0, 2)
        states.forEachIndexed { i, s ->
            val cx = x0 + i * step
            val cy = 0.4f
            val tilt = if (i == 2) 8f else 0f
            when (s) {
                0 -> paper(tile(cx, cy, size, tilt = tilt))
                1 -> {
                    val ringTile = Path().apply {
                        op(tile(cx, cy, size, tilt = tilt), tile(cx, cy, size * 0.62f, radius = 0.02f, tilt = tilt), PathOperation.Difference)
                    }
                    onColor(ringTile, depth * 1.3f)
                }
                else -> tactile(tile(cx, cy, size), p.inkDeep, lerp(p.inkDeep, Color.Black, 0.35f), depth * 0.35f)
            }
        }
        // The next row, waiting: sunken slots and one tile being typed.
        for (i in 0..4) {
            val cx = x0 + i * step
            if (i == 0) paper(tile(cx, 0.62f, size)) else flat(tile(cx, 0.62f, size), p.inkShade.let { lerp(it, Color.Black, 0.14f) })
        }
    }

    // ---- Minesweeper: raised tiles, a flag and an opened region of dots ----
    fun minesweeper() {
        val size = 0.155f
        val step = 0.18f
        val x0 = 0.5f - step * 1.5f
        val opened = setOf(0 to 2, 1 to 2, 0 to 3, 1 to 3, 2 to 3)
        val counts = mapOf((1 to 2) to 1, (2 to 3) to 2, (1 to 3) to 1)
        for (r in 0..3) for (c in 0..3) {
            val cx = x0 + c * step
            val cy = x0 + r * step
            if (c to r in opened) {
                flat(tile(cx, cy + 0.01f, size), p.inkDeep)
                val n = counts[c to r] ?: 0
                repeat(n) { k ->
                    val dx = if (n == 1) 0f else (k - 0.5f) * 0.05f
                    flat(circlePath(at(cx + dx, cy + 0.01f), u(0.019f)), p.paper)
                }
            } else {
                paper(tile(cx, cy, size))
            }
        }
        // Flag on tile (2, 1).
        val fx = x0 + 2 * step
        val fy = x0 + 1 * step
        val pole = roundRectPath(box(fx + 0.025f, fy, 0.022f, 0.13f), u(0.011f))
        val flag = polygonPath(listOf(at(fx + 0.03f, fy - 0.065f), at(fx - 0.055f, fy - 0.03f), at(fx + 0.03f, fy + 0.005f)))
        tactile(Path().apply { op(pole, flag, PathOperation.Union) }.rotated(-6f, at(fx, fy)), p.ink, p.inkDeep, depth * 0.6f)
    }

    // ---- Word Search: letter blocks with a translucent highlighter over the found word ----
    fun wordSearch() {
        val size = 0.13f
        val step = 0.17f
        val x0 = 0.5f - step * 1.5f
        fun center(r: Int, c: Int) = (x0 + c * step) to (x0 + r * step)
        for (r in 0..3) for (c in 0..3) {
            val (cx, cy) = center(r, c)
            paper(tile(cx, cy, size, radius = 0.03f))
        }
        // The highlighter stroke sits on the blocks, under the letters.
        flat(bar(x0, x0, x0 + 3 * step, x0 + 3 * step, 0.15f), p.ink.copy(alpha = 0.5f))
        for (r in 0..3) for (c in 0..3) {
            val (cx, cy) = center(r, c)
            // A tiny glyph-like mark (not a letter) so blocks read as letters.
            val mark = when ((r * 4 + c) % 3) {
                0 -> bar(cx - 0.025f, cy, cx + 0.025f, cy, 0.022f)
                1 -> circlePath(at(cx, cy), u(0.018f))
                else -> bar(cx, cy - 0.025f, cx, cy + 0.025f, 0.022f)
            }
            flat(mark, if (r == c) p.inkDeep else p.ink.copy(alpha = 0.55f))
        }
    }

    fun unknown() {
        paper(tile(0.5f, 0.5f, 0.36f, tilt = -8f))
    }
}
