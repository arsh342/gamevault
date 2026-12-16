package app.gamevault.ui.components
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path

/** A 3×3 box where three cells hold chunky numerals built from rounded bars. */
internal fun CoverPainter.sudoku() {
    flat(rect(15f, 15f, 70f, 70f, 10f), deep)
    val tile = 20f
    val gap = 3.5f
    val start = 50f - (tile * 3 + gap * 2) / 2

    fun origin(
        c: Int,
        r: Int,
    ) = Offset(start + c * (tile + gap), start + r * (tile + gap) - 1.5f)
    for (r in 0 until 3) {
        for (c in 0 until 3) {
            if (c == 2 && r == 0) continue
            val o = origin(c, r)
            piece(rect(o.x, o.y, tile, tile, 4.5f), paper, depth = 2.4f)
        }
    }

    fun numeral(
        n: Int,
        o: Offset,
    ): Path {
        fun seg(
            path: Path,
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
        ) {
            path.moveTo(o.x + x1 * tile, o.y + y1 * tile)
            path.lineTo(o.x + x2 * tile, o.y + y2 * tile)
        }
        return Path().apply {
            when (n) {
                1 -> {
                    seg(this, 0.54f, 0.24f, 0.54f, 0.76f)
                    seg(this, 0.54f, 0.24f, 0.38f, 0.36f)
                }

                4 -> {
                    seg(this, 0.36f, 0.24f, 0.32f, 0.56f)
                    seg(this, 0.32f, 0.56f, 0.7f, 0.56f)
                    seg(this, 0.6f, 0.3f, 0.6f, 0.76f)
                }

                else -> {
                    seg(this, 0.32f, 0.26f, 0.68f, 0.26f)
                    seg(this, 0.68f, 0.26f, 0.44f, 0.76f)
                }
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
internal fun CoverPainter.stackfall() {
    val u = 11.5f
    val gap = 1.3f

    fun shape(
        cells: List<Pair<Int, Int>>,
        x: Float,
        y: Float,
        color: Color,
        tilt: Float = 0f,
        depth: Float = 2.6f,
    ) {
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

/** A tile grid with a flag and one opened region shown as dots. */
internal fun CoverPainter.minesweeper() {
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
                val dots =
                    when (n) {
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
    val flag =
        union(
            polygon(fx + 6.6f, fy + 2.6f, fx + 13.6f, fy + 5.8f, fx + 6.6f, fy + 9f),
            rect(fx + 5.2f, fy + 2.4f, 1.8f, 10.4f, 0.9f),
            rect(fx + 3.6f, fy + 11.6f, 7.6f, 2f, 1f),
        )
    piece(rotate(flag, -8f, pcx, pcy), p.danger, depth = 1f)
}

/** Three pegs with stacked bars; the smallest bar is being moved. */
internal fun CoverPainter.hanoi() {
    val base = 78f
    piece(rect(10f, base, 80f, 8f, 4f), deep, depth = 3.4f)
    for (x in listOf(28f, 50f, 72f)) {
        piece(rect(x - 1.8f, 24f, 3.6f, base - 24f, 1.8f), deep, depth = 2.6f)
    }
    piece(rect(11f, base - 7f, 34f, 7f, 3.5f), on, depth = 2.8f)
    piece(rect(15f, base - 16f, 26f, 7f, 3.5f), paper, depth = 2.8f)
    piece(rect(19f, base - 25f, 18f, 7f, 3.5f), paper, depth = 2.8f)
    piece(rect(37f, base - 7f, 26f, 7f, 3.5f), paper, depth = 2.8f)
    // The bar being moved to the third peg, lifted and tilted.
    piece(rotate(rect(63f, 32f, 18f, 7f, 3.5f), -14f, 72f, 35.5f), on, depth = 3.2f)
}

/** Tiles on a board whose values grow as dot counts; one tile slides in. */
internal fun CoverPainter.tile2048() {
    val tilt = -4f
    piece(rotate(rect(13f, 13f, 74f, 74f, 10f), tilt, 50f, 50f), deep, depth = 3.4f)
    val tile = 18f
    val gap = 4f
    val start = 50f - (tile * 3 + gap * 2) / 2

    fun origin(
        c: Int,
        r: Int,
    ) = Offset(start + c * (tile + gap), start + r * (tile + gap))

    fun dots(
        n: Int,
        cx: Float,
        cy: Float,
    ): Path {
        val u = 4.6f
        val spots =
            when (n) {
                1 -> listOf(0f to 0f)
                2 -> listOf(-u to -u, u to u)
                3 -> listOf(-u to u, 0f to -u, u to u)
                else -> listOf(-u to -u, u to -u, -u to u, u to u)
            }
        val path = Path()
        for ((dx, dy) in spots) path.addPath(circle(cx + dx, cy + dy, 2f))
        return path
    }
    for (r in 0..2) {
        for (c in 0..2) {
            val o = origin(c, r)
            flat(rotate(rect(o.x, o.y, tile, tile, 4f), tilt, 50f, 50f), deeper)
        }
    }
    // Filled tiles: dot counts grow toward the far corner.
    for ((c, r, n) in listOf(Triple(0, 0, 2), Triple(1, 1, 3), Triple(2, 2, 1))) {
        val o = origin(c, r)
        val cx = o.x + tile / 2
        val cy = o.y + tile / 2
        val face = if (n == 3) accent else paper
        piece(rotate(rect(o.x, o.y, tile, tile, 4f), tilt, 50f, 50f), face, depth = 2.6f)
        flat(rotate(dots(n, cx, cy), tilt, 50f, 50f), if (n == 3) paper else deep)
    }
    // The sliding tile, lifted and turned, carrying four dots.
    val o = origin(2, 0)
    val cx = o.x + tile / 2
    val cy = o.y + tile / 2 - 7f
    piece(rotate(rect(o.x, o.y - 7f, tile, tile, 4f), tilt + 14f, cx, cy), paper, depth = 3.4f)
    flat(rotate(dots(4, cx, cy), tilt + 14f, cx, cy), accent)
}

/** A paper grid with a diamond of filled cells and clue dots along the edges. */
internal fun CoverPainter.nonogram() {
    val tilt = -3f
    piece(rotate(rect(15f, 15f, 70f, 70f, 9f), tilt, 50f, 50f), paper, depth = 3.4f)
    val tile = 11f
    val gap = 2f
    val start = 50f - (tile * 5 + gap * 4) / 2
    val blockColor = CoverPalette.mixBlack(paper, 0.07f)
    val filled =
        setOf(
            0 to 2,
            1 to 1,
            1 to 2,
            1 to 3,
            2 to 0,
            2 to 1,
            2 to 2,
            2 to 3,
            2 to 4,
            3 to 1,
            3 to 2,
            3 to 3,
            4 to 2,
        )
    for (r in 0..4) {
        for (c in 0..4) {
            val x = start + c * (tile + gap)
            val y = start + r * (tile + gap)
            val cell = rotate(rect(x, y, tile, tile, 2.5f), tilt, 50f, 50f)
            if ((r to c) in filled) piece(cell, deep, depth = 1.8f) else flat(cell, blockColor)
        }
    }
    for (i in 0..4) {
        val q = start + i * (tile + gap) + tile / 2
        flat(rotate(circle(q, 11f, 1.7f), tilt, 50f, 50f), deep)
        flat(rotate(circle(11f, q, 1.7f), tilt, 50f, 50f), deep)
    }
}

/** A 5×5 board of lit tiles in a cross, the rest dark, each lit tile glowing. */
internal fun CoverPainter.lightsOut() {
    val tilt = -3f
    piece(rotate(rect(14f, 14f, 72f, 72f, 10f), tilt, 50f, 50f), deep, depth = 3.4f)
    val tile = 12f
    val gap = 2.6f
    val start = 50f - (tile * 5 + gap * 4) / 2
    val litExtra = setOf(1 to 1, 1 to 3, 3 to 1, 3 to 3)
    for (r in 0..4) {
        for (c in 0..4) {
            val x = start + c * (tile + gap)
            val y = start + r * (tile + gap)
            val cell = rotate(rect(x, y, tile, tile, 3f), tilt, 50f, 50f)
            if (r == 2 || c == 2 || (r to c) in litExtra) {
                piece(cell, paper, depth = 2.4f)
                flat(rotate(circle(x + tile / 2, y + tile / 2, 2.2f), tilt, 50f, 50f), p.brand)
            } else {
                flat(cell, deeper)
            }
        }
    }
}

/** A 4×4 sliding board with one gap; a tile slides into it, lifted. */
internal fun CoverPainter.fifteenPuzzle() {
    val tilt = -4f
    piece(rotate(rect(13f, 13f, 74f, 74f, 10f), tilt, 50f, 50f), deep, depth = 3.4f)
    val tile = 13f
    val gap = 3f
    val start = 50f - (tile * 4 + gap * 3) / 2

    fun origin(
        c: Int,
        r: Int,
    ) = Offset(start + c * (tile + gap), start + r * (tile + gap))
    for (r in 0..3) {
        for (c in 0..3) {
            val o = origin(c, r)
            flat(rotate(rect(o.x, o.y, tile, tile, 3.5f), tilt, 50f, 50f), deeper)
        }
    }
    for (r in 0..3) {
        for (c in 0..3) {
            if ((c == 3 && r == 3) || (c == 2 && r == 3)) continue
            val o = origin(c, r)
            val face = if (r == c) accent else paper
            piece(rotate(rect(o.x, o.y, tile, tile, 3.5f), tilt, 50f, 50f), face, depth = 2.4f)
            flat(rotate(circle(o.x + tile / 2, o.y + tile / 2, 2.2f), tilt, 50f, 50f), if (r == c) paper else deep)
        }
    }
    // The tile sliding into the gap, lifted and turned.
    val o = origin(2, 3)
    val cx = o.x + tile / 2 + 5f
    val cy = o.y + tile / 2
    piece(rotate(rect(o.x + 5f, o.y, tile, tile, 3.5f), tilt + 12f, cx, cy), paper, depth = 3.4f)
    flat(rotate(circle(cx, cy, 2.2f), tilt + 12f, cx, cy), accent)
}

/** Three coloured paths joining endpoint pairs across a paper board. */
internal fun CoverPainter.flow() {
    val tilt = -3f
    piece(rotate(rect(14f, 14f, 72f, 72f, 9f), tilt, 50f, 50f), paper, depth = 3.4f)
    val flows =
        listOf(
            listOf(26f to 26f, 26f to 62f, 50f to 62f),
            listOf(50f to 26f, 74f to 26f, 74f to 50f),
            listOf(74f to 62f, 50f to 80f, 26f to 80f),
        )
    val colors = listOf(accent, deep, deeper)
    flows.forEachIndexed { i, pts ->
        val path =
            Path().apply {
                moveTo(pts[0].first, pts[0].second)
                for ((x, y) in pts.drop(1)) lineTo(x, y)
            }
        lines(rotate(path, tilt, 50f, 50f), colors[i], 6.5f)
        for (end in listOf(pts.first(), pts.last())) {
            piece(rotate(circle(end.first, end.second, 5.8f), tilt, 50f, 50f), colors[i], depth = 2.4f)
            flat(rotate(circle(end.first, end.second, 2.2f), tilt, 50f, 50f), paper)
        }
    }
}

/** A deep board with four quadrant pads, the accent pad lit. */
internal fun CoverPainter.simon() {
    val tilt = -4f
    piece(rotate(rect(15f, 15f, 70f, 70f, 16f), tilt, 50f, 50f), deep, depth = 3.6f)
    piece(rotate(rect(20f, 20f, 26f, 26f, 11f), tilt, 50f, 50f), accent, depth = 3.2f)
    piece(rotate(rect(54f, 20f, 26f, 26f, 11f), tilt, 50f, 50f), paper, depth = 3f)
    piece(rotate(rect(20f, 54f, 26f, 26f, 11f), tilt, 50f, 50f), p.brand, depth = 3f)
    piece(rotate(rect(54f, 54f, 26f, 26f, 11f), tilt, 50f, 50f), on, depth = 3f)
    flat(rotate(circle(28f, 27f, 4f), tilt, 50f, 50f), Color.White.copy(alpha = 0.55f))
}

/** A big paper lightning bolt with speed lines and timer dots. */
internal fun CoverPainter.reactionSprint() {
    val bolt = polygon(56f, 9f, 27f, 55f, 45f, 55f, 37f, 91f, 75f, 41f, 53f, 41f)
    piece(rotate(bolt, -6f, 50f, 50f), paper, depth = 3.6f)
    flat(rotate(rect(8f, 30f, 16f, 3.5f, 1.7f), -6f, 50f, 50f), paper.copy(alpha = 0.55f))
    flat(rotate(rect(4f, 48f, 20f, 3.5f, 1.7f), -6f, 50f, 50f), paper.copy(alpha = 0.55f))
    flat(rotate(rect(10f, 66f, 15f, 3.5f, 1.7f), -6f, 50f, 50f), paper.copy(alpha = 0.55f))
    for ((x, y) in listOf(72f to 14f, 82f to 18f, 89f to 26f, 92f to 36f)) {
        flat(circle(x, y, 2.6f), p.brand)
    }
}

/** Mole heads popping from a 3×3 grid of holes, a mallet raised at the corner. */
internal fun CoverPainter.whackAMole() {
    for (r in 0..2) {
        for (c in 0..2) {
            flat(ellipse(26f + c * 24f, 36f + r * 22f, 10f, 5.5f), deeper)
        }
    }

    fun mole(
        cx: Float,
        cy: Float,
        r: Float,
    ) {
        piece(circle(cx, cy, r), deep, depth = 2.8f)
        flat(ellipse(cx, cy + r * 0.45f, r * 0.55f, r * 0.38f), paper)
        flat(circle(cx, cy + r * 0.35f, r * 0.2f), accent)
        flat(circle(cx - r * 0.35f, cy - r * 0.15f, r * 0.16f), paper)
        flat(circle(cx + r * 0.35f, cy - r * 0.15f, r * 0.16f), paper)
    }
    mole(50f, 48f, 10f)
    mole(74f, 72f, 7.5f)
    piece(rotate(rect(66f, 10f, 6f, 24f, 3f), 32f, 69f, 22f), on, depth = 3f)
    piece(rotate(rect(57f, 6f, 24f, 11f, 5.5f), 32f, 69f, 22f), accent, depth = 3.2f)
}

/** A segmented snake curving toward a red apple with a leaf. */
internal fun CoverPainter.snake() {
    val body =
        listOf(
            Triple(26f, 72f, 8f),
            Triple(36f, 64f, 7f),
            Triple(46f, 60f, 6.5f),
            Triple(56f, 62f, 6f),
            Triple(63f, 56f, 5.5f),
            Triple(67f, 46f, 5f),
            Triple(65f, 35f, 4.5f),
        )
    body.forEachIndexed { i, (x, y, r) ->
        piece(circle(x, y, r), deep, depth = 2.6f)
        if (i % 2 == 1) flat(circle(x, y, r * 0.4f), paper)
    }
    flat(circle(22.5f, 69.5f, 1.7f), paper)
    flat(circle(29.5f, 69.5f, 1.7f), paper)
    flat(rotate(rect(13f, 74f, 9f, 2f, 1f), 15f, 17f, 75f), p.danger)
    piece(circle(80f, 26f, 7f), p.danger, depth = 3f)
    flat(rect(79f, 16f, 2f, 6f, 1f), deep)
    flat(rotate(ellipse(85f, 19f, 4.5f, 2f), -30f, 85f, 19f), paper)
}

/** A tower of offset blocks with the next block sliding in on top. */
internal fun CoverPainter.stacker() {
    val rows =
        listOf(
            Triple(30f, 76f, 40f),
            Triple(26f, 65f, 40f),
            Triple(34f, 54f, 38f),
            Triple(24f, 43f, 36f),
        )
    val colors = listOf(on, deep, paper, p.brand)
    rows.forEachIndexed { i, (x, y, w) ->
        piece(rect(x, y, w, 9f, 3f), colors[i], depth = 2.8f)
    }
    piece(rotate(rect(40f, 32f, 26f, 9f, 3f), 9f, 53f, 36.5f), paper, depth = 3.4f)
}

/** A paper bird flying toward a gap between two pipes, clouds behind. */
internal fun CoverPainter.flappy() {
    flat(ellipse(22f, 20f, 13f, 5f), paper.copy(alpha = 0.65f))
    flat(ellipse(30f, 15f, 9f, 4f), paper.copy(alpha = 0.65f))
    piece(rect(66f, 6f, 16f, 36f, 3f), deep, depth = 3f)
    piece(rect(62f, 36f, 24f, 9f, 3f), deep, depth = 3f)
    piece(rect(66f, 68f, 16f, 32f, 3f), deep, depth = 3f)
    piece(rect(62f, 59f, 24f, 9f, 3f), deep, depth = 3f)
    piece(circle(36f, 51f, 11f), paper, depth = 3.4f)
    flat(rotate(ellipse(33f, 55f, 7f, 4f), -20f, 33f, 55f), accent)
    flat(circle(40f, 47f, 2.2f), deep)
    flat(polygon(45f, 49f, 55f, 52f, 45f, 56f), p.brand)
}

/** Three rows of bricks, a ball in flight and the paddle below. */
internal fun CoverPainter.breakout() {
    val rowColors = listOf(paper, deep, p.brand)
    for (r in 0..2) {
        for (c in 0..4) {
            piece(rect(16f + c * 13.6f, 15f + r * 9f, 11.5f, 6.5f, 2f), rowColors[r], depth = 2f)
        }
    }
    piece(circle(63f, 57f, 4.5f), paper, depth = 2.6f)
    piece(rotate(rect(36f, 76f, 32f, 7f, 3.5f), -3f, 52f, 79.5f), on, depth = 3.2f)
    flat(rotate(rect(42f, 78.5f, 20f, 2f, 1f), -3f, 52f, 79.5f), accent)
}

/** A question mark built from paper dots over a range bar with a thumb. */
internal fun CoverPainter.numberGuess() {
    val dots = Path()
    val marks =
        listOf(
            36f to 24f,
            44f to 17f,
            54f to 17f,
            61f to 24f,
            57f to 33f,
            49f to 38f,
            48f to 46f,
        )
    for ((x, y) in marks) dots.addPath(circle(x, y, 3.4f))
    piece(dots, paper, depth = 3.2f)
    piece(circle(48f, 62f, 3.4f), paper, depth = 3f)
    flat(rect(19f, 83f, 62f, 5f, 2.5f), paper.copy(alpha = 0.7f))
    for (x in listOf(24f, 38f, 66f, 76f)) flat(circle(x, 85.5f, 1.6f), deep)
    piece(circle(57f, 85.5f, 6f), on, depth = 3f)
}

/** A walled room with a crate on a goal dot and the player beside it. */
internal fun CoverPainter.sokoban() {
    val tilt = -3f
    piece(rotate(rect(14f, 14f, 72f, 72f, 9f), tilt, 50f, 50f), paper, depth = 3.4f)
    flat(rotate(rect(22f, 22f, 56f, 56f, 6f), tilt, 50f, 50f), CoverPalette.mixBlack(paper, 0.07f))
    val walls =
        Path().apply {
            addPath(rect(22f, 22f, 56f, 7f, 2f))
            addPath(rect(22f, 71f, 56f, 7f, 2f))
            addPath(rect(22f, 22f, 7f, 56f, 2f))
            addPath(rect(71f, 22f, 7f, 56f, 2f))
        }
    flat(rotate(walls, tilt, 50f, 50f), deep)
    flat(rotate(circle(63f, 63f, 4.5f), tilt, 50f, 50f), accent)
    piece(rotate(rect(42f, 38f, 17f, 17f, 3f), tilt + 8f, 50.5f, 46.5f), accent, depth = 3.2f)
    val crossLines = union(rect(49.4f, 40f, 2.2f, 13f, 1.1f), rect(44f, 45.4f, 13f, 2.2f, 1.1f))
    flat(rotate(crossLines, tilt + 8f, 50.5f, 46.5f), paper)
    piece(rotate(circle(31f, 63f, 5.5f), tilt, 50f, 50f), deep, depth = 2.8f)
    flat(rotate(circle(31f, 63f, 2f), tilt, 50f, 50f), paper)
}

/** Tangram pieces assembled into a house, one spare triangle beside it. */
internal fun CoverPainter.tangram() {
    piece(rect(60f, 26f, 11f, 18f, 2f), deeper, depth = 2.6f)
    piece(rect(27f, 47f, 46f, 37f, 3f), paper, depth = 3.2f)
    flat(rect(12f, 84f, 80f, 4f, 2f), deep)
    piece(polygon(22f, 49f, 50f, 24f, 78f, 49f), accent, depth = 3.4f)
    flat(rect(44f, 63f, 12f, 21f, 3f), deep)
    flat(circle(36f, 60f, 4.5f), p.brand)
    flat(circle(64f, 60f, 4.5f), p.brand)
    piece(polygon(78f, 84f, 92f, 84f, 85f, 69f), on, depth = 2.8f)
}

/** Scattered shuffled tiles under a ticking clock ring. */
internal fun CoverPainter.anagramRush() {
    piece(ring(72f, 25f, 14f, 4.5f), paper, depth = 3.4f)
    flat(rotate(rect(71f, 16f, 2.2f, 9f, 1.1f), 35f, 72f, 25f), deep)
    flat(rotate(rect(71f, 25f, 2.2f, 8f, 1.1f), -70f, 72f, 25f), deep)
    flat(circle(72f, 25f, 3f), accent)
    flat(circle(48f, 18f, 2.4f), p.brand)
    flat(circle(40f, 24f, 2.4f), p.brand)
    val tiles = listOf(paper, accent, paper, on, paper)
    val offsets = listOf(0f, -5f, 4f, -2f, 6f)
    val tilts = listOf(9f, -7f, 5f, -11f, 7f)
    for (i in 0..4) {
        val x = 6.5f + i * 18f
        val y = 60f + offsets[i]
        val cx = x + 7.5f
        val cy = y + 7.5f
        piece(rotate(rect(x, y, 15f, 15f, 3.5f), tilts[i], cx, cy), tiles[i], depth = 2.8f)
        val glyph =
            when (i % 3) {
                0 -> rect(x + 3.5f, y + 6.4f, 8f, 2.2f, 1.1f)
                1 -> rect(x + 6.4f, y + 3.5f, 2.2f, 8f, 1.1f)
                else -> circle(cx, cy, 2.1f)
            }
        flat(rotate(glyph, tilts[i], cx, cy), if (i == 1 || i == 3) paper else deep)
    }
}

/** A board corner filling up, one completed row glowing as it clears. */
internal fun CoverPainter.blockBlast() {
    piece(rect(11f, 11f, 78f, 78f, 10f), deep, depth = 3.6f)
    val tile = 12f
    val gap = 2.5f
    val start = 17f
    val rowY = start + 2 * (tile + gap)
    // Glow behind the row about to clear.
    flat(rect(start - 2.5f, rowY - 2.5f, tile * 5 + gap * 4 + 5f, tile + 5f, 5f), p.brand.copy(alpha = 0.5f))
    val filled =
        mapOf(
            (3 to 0) to paper,
            (3 to 1) to paper,
            (4 to 0) to paper,
            (4 to 1) to paper,
            (4 to 3) to accent,
            (4 to 4) to accent,
            (3 to 4) to accent,
            (0 to 3) to on,
            (0 to 4) to on,
            (1 to 4) to on,
        )
    for (r in 0..4) {
        for (c in 0..4) {
            val x = start + c * (tile + gap)
            val y = start + r * (tile + gap)
            val color = filled[r to c]
            when {
                r == 2 -> piece(rect(x, y, tile, tile, 3f), p.brand, depth = 2.6f)
                color != null -> piece(rect(x, y, tile, tile, 3f), color, depth = 2.4f)
                else -> flat(rect(x, y, tile, tile, 3f), deeper)
            }
        }
    }
    // Sparkles over the clearing row.
    for (x in listOf(24f, 50f, 76f)) {
        flat(polygon(x, rowY - 9f, x + 3.5f, rowY - 5.5f, x, rowY - 2f, x - 3.5f, rowY - 5.5f), paper)
    }
}

/** Three tubes of stacked colour layers, one tube sorted to a single flush. */
internal fun CoverPainter.waterSort() {
    val tubeXs = listOf(17f, 41f, 65f)
    val stacks =
        listOf(
            listOf(0, 0, 0, 0),
            listOf(1, 2, 1, 3),
            listOf(2, 3, 2),
        )
    tubeXs.forEachIndexed { t, x ->
        piece(rect(x, 22f, 20f, 62f, 9f), paper, depth = 3f)
        stacks[t].forEachIndexed { i, seat ->
            val y = 80f - (i + 1) * 12.5f
            flat(rect(x + 3f, y, 14f, 11f, if (i == 0) 6f else 3f), p.seats[seat])
        }
        piece(rect(x - 2.5f, 16f, 25f, 7f, 3.5f), deep, depth = 2.6f)
    }
    flat(star(51f, 9f, 4.5f, 2.2f), p.brand)
}

/** A 3×3 gem board, the middle row matching, a swap arrow on the centre gem. */
internal fun CoverPainter.match3Swap() {
    piece(rect(11f, 11f, 78f, 78f, 10f), deep, depth = 3.4f)
    val cell = 22f
    val gap = 3f
    val start = 50f - (cell * 3 + gap * 2) / 2

    fun gem(
        cx: Float,
        cy: Float,
        shape: Int,
        color: Color,
        depth: Float = 2.6f,
    ) {
        val path =
            when (shape) {
                0 -> circle(cx, cy, 7.5f)
                1 -> polygon(cx, cy - 9f, cx + 8f, cy, cx, cy + 9f, cx - 8f, cy)
                else -> rect(cx - 7f, cy - 7f, 14f, 14f, 4f)
            }
        piece(path, color, depth = depth)
    }
    // Glow behind the matching middle row.
    val midY = start + cell + gap
    flat(rect(start - 2f, midY - 2f, cell * 3 + gap * 2 + 4f, cell + 4f, 6f), p.brand.copy(alpha = 0.5f))
    val colors = listOf(accent, paper, on, p.brand)
    for (r in 0..2) {
        for (c in 0..2) {
            val cx = start + c * (cell + gap) + cell / 2
            val cy = start + r * (cell + gap) + cell / 2
            if (r == 1) {
                gem(cx, cy, 1, accent, depth = 3f)
            } else {
                gem(cx, cy, (r * 3 + c) % 3, colors[(r * 3 + c) % 4])
            }
        }
    }
    // Swap hint: a vertical double arrow printed on the centre gem.
    flat(rect(48.6f, 43f, 2.8f, 14f, 1.4f), paper)
    flat(polygon(50f, 40f, 54.5f, 47f, 45.5f, 47f), paper)
    flat(polygon(50f, 60f, 54.5f, 53f, 45.5f, 53f), paper)
}

/** Platforms zigzagging upward, a blob jumper bouncing between them. */
internal fun CoverPainter.doodleJump() {
    val platforms = listOf(14f to 82f, 54f to 68f, 18f to 54f, 52f to 40f, 20f to 26f)
    platforms.forEachIndexed { i, (x, y) ->
        piece(rect(x, y, 30f, 6f, 3f), if (i == 2) accent else paper, depth = 2.8f)
    }
    // Spring on the lowest platform.
    val spring =
        Path().apply {
            moveTo(24f, 82f)
            lineTo(28f, 77f)
            lineTo(32f, 82f)
            lineTo(36f, 77f)
            lineTo(40f, 82f)
        }
    lines(spring, p.brand, 2.2f)
    // Bounce arc under the jumper.
    val arc =
        Path().apply {
            moveTo(54f, 38f)
            quadraticTo(67f, 31f, 80f, 38f)
        }
    lines(arc, paper.copy(alpha = 0.7f), 2.5f)
    // The jumper blob, mid-bounce above its platform.
    piece(ellipse(67f, 21f, 10f, 11f), on, depth = 3.2f)
    flat(circle(70f, 17f, 2.2f), paper)
    flat(ellipse(61f, 32f, 4f, 2f), p.brand)
    flat(ellipse(73f, 32f, 4f, 2f), p.brand)
    piece(star(88f, 12f, 5f, 2.4f), p.brand, depth = 2.2f)
}
