package app.gamevault.ui.components
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Two cards fanned: one face-down with a pattern back, one face-up with a star. */
internal fun CoverPainter.memory() {
    val w = 40f
    val h = 54f
    piece(rotate(rect(16f, 24f, w, h, 7f), -13f, 36f, 51f), on, depth = 3.2f)
    val pattern = Path()
    for (row in 0 until 4) {
        for (col in 0 until 3) {
            val x = 16f + 8.5f + col * 11.5f
            val y = 24f + 10f + row * 11.4f
            pattern.addPath(polygon(x, y - 3.6f, x + 3.6f, y, x, y + 3.6f, x - 3.6f, y))
        }
    }
    val inner = evenOdd(rect(19.5f, 27.5f, w - 7f, h - 7f, 4.5f), rect(21f, 29f, w - 10f, h - 10f, 3.5f))
    flat(rotate(inner, -13f, 36f, 51f), deep.copy(alpha = 0.55f))
    flat(rotate(pattern, -13f, 36f, 51f), deep.copy(alpha = 0.55f))
    // Face-up card with a star.
    piece(rotate(rect(46f, 22f, w, h, 7f), 9f, 66f, 49f), paper, depth = 3.4f)
    piece(rotate(star(66f, 50f, 13f, 6.2f), 9f, 66f, 49f), accent, depth = 2f, stroke = 2.4f)
}

/** A row of five tiles in three states (hit, near, miss), without letters. */
internal fun CoverPainter.wordHunch() {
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

/** A letter-block grid with a translucent highlighter stroke across a diagonal. */
internal fun CoverPainter.crossword() {
    val n = 5
    val tile = 11.6f
    val gap = 3f
    val start = 50f - (tile * n + gap * (n - 1)) / 2
    val span = tile * 5 + gap * 4
    piece(rotate(rect(start - 5f, start - 5f, span + 10f, span + 10f, 9f), -4f, 50f, 50f), paper, depth = 3.4f)
    val blockColor = CoverPalette.mixBlack(paper, 0.07f)
    val blacks = setOf(1 to 1, 1 to 3, 3 to 1, 3 to 3)
    for (r in 0 until n) {
        for (c in 0 until n) {
            val x = start + c * (tile + gap)
            val y = start + r * (tile + gap) - 1f
            val cell = rotate(rect(x, y, tile, tile, 2.6f), -4f, 50f, 50f)
            if ((r to c) in blacks) {
                flat(cell, on)
                continue
            }
            flat(cell, blockColor)
            val glyph =
                when ((r * 3 + c * 7) % 3) {
                    0 -> rect(x + 3.4f, y + tile / 2 - 1.1f, tile - 6.8f, 2.2f, 1.1f)
                    1 -> rect(x + tile / 2 - 1.1f, y + 3.2f, 2.2f, tile - 6.4f, 1.1f)
                    else -> circle(x + tile / 2, y + tile / 2, 2.1f)
                }
            val found = r == 2 && c <= 3
            flat(rotate(glyph, -4f, 50f, 50f), if (found) deeper else accent.copy(alpha = 0.6f))
        }
    }
}

internal fun CoverPainter.wordSearch() {
    val n = 5
    val tile = 11.6f
    val gap = 3f
    val start = 50f - (tile * n + gap * (n - 1)) / 2
    val span = tile * 5 + gap * 4
    piece(rotate(rect(start - 5f, start - 5f, span + 10f, span + 10f, 9f), -4f, 50f, 50f), paper, depth = 3.4f)
    val blockColor = CoverPalette.mixBlack(paper, 0.07f)
    for (r in 0 until n) {
        for (c in 0 until n) {
            val x = start + c * (tile + gap)
            val y = start + r * (tile + gap) - 1f
            flat(rotate(rect(x, y, tile, tile, 2.6f), -4f, 50f, 50f), blockColor)
            // An abstract glyph stroke instead of a letter.
            val glyph =
                when ((r * 3 + c * 7) % 3) {
                    0 -> rect(x + 3.4f, y + tile / 2 - 1.1f, tile - 6.8f, 2.2f, 1.1f)
                    1 -> rect(x + tile / 2 - 1.1f, y + 3.2f, 2.2f, tile - 6.4f, 1.1f)
                    else -> circle(x + tile / 2, y + tile / 2, 2.1f)
                }
            val found = c == r && c <= 3
            flat(rotate(glyph, -4f, 50f, 50f), if (found) deeper else accent.copy(alpha = 0.6f))
        }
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

/** A big die showing five, a smaller one behind, and coins banked in an arc. */
internal fun CoverPainter.pig() {
    die(32f, 32f, 34f, -16f, on, accent, 3, depth = 3f)
    die(58f, 46f, 52f, -7f, paper, deep, 5, depth = 3.4f)
    for ((x, y) in listOf(24f to 70f, 42f to 80f, 60f to 84f)) {
        piece(circle(x, y, 10f), p.brand, depth = 2.4f)
        flat(circle(x, y, 6f), CoverPalette.mixBlack(p.brand, 0.16f))
    }
}

/** Gallows and a rope loop over a row of blanks, one slot filled in. */
internal fun CoverPainter.hangman() {
    piece(rect(22f, 14f, 6f, 64f, 3f), paper, depth = 3.2f)
    piece(rect(22f, 14f, 42f, 6f, 3f), paper, depth = 3.2f)
    piece(polygon(29f, 20f, 52f, 20f, 29f, 40f), paper, depth = 2.2f)
    piece(rect(12f, 78f, 48f, 6f, 3f), paper, depth = 3.2f)
    piece(rect(58f, 20f, 3f, 13f, 1.5f), paper, depth = 2.4f)
    piece(rotate(ring(59.5f, 41f, 7f, 3f), -8f, 59.5f, 41f), on, depth = 2.8f)
    for (i in 0..4) {
        if (i == 2) continue
        flat(rect(28f + i * 10f, 90f, 7f, 2.6f, 1.3f), on.copy(alpha = 0.55f))
    }
    // The filled slot, lifted like a tile just placed.
    piece(rotate(rect(47f, 82f, 10f, 10f, 2.5f), -10f, 52f, 87f), on, depth = 2.8f)
    flat(rotate(circle(52f, 87f, 2.4f), -10f, 52f, 87f), accent)
}

/** Two overlapping cards: a patterned back and diamond pips on the face. */
internal fun CoverPainter.blackjack() {
    piece(rotate(rect(15f, 24f, 42f, 58f, 7f), -13f, 36f, 53f), deep, depth = 3.2f)
    val inner = evenOdd(rect(19f, 28f, 34f, 50f, 5f), rect(21.5f, 30.5f, 29f, 45f, 4f))
    flat(rotate(inner, -13f, 36f, 53f), paper.copy(alpha = 0.5f))
    piece(rotate(rect(43f, 18f, 42f, 58f, 7f), 10f, 64f, 47f), paper, depth = 3.4f)
    val corners = Path()
    for ((x, y) in listOf(51f to 27f, 77f to 27f, 51f to 67f, 77f to 67f)) {
        corners.addPath(polygon(x, y - 4.5f, x + 4.5f, y, x, y + 4.5f, x - 4.5f, y))
    }
    flat(rotate(corners, 10f, 64f, 47f), deep)
    piece(rotate(polygon(64f, 31f, 77f, 47f, 64f, 63f, 51f, 47f), 10f, 64f, 47f), accent, depth = 2.2f)
    // A gaming chip overlapping the bottom corner.
    piece(circle(30f, 78f, 11f), p.brand, depth = 2.6f)
    flat(ring(30f, 78f, 7.5f, 2f), CoverPalette.mixBlack(p.brand, 0.18f))
    flat(circle(30f, 78f, 2.6f), CoverPalette.mixBlack(p.brand, 0.18f))
}

/** A cluster of dice showing scoring faces. */
internal fun CoverPainter.farkle() {
    die(32f, 36f, 36f, -14f, on, accent, 3, depth = 3f)
    die(68f, 32f, 34f, 12f, deep, paper, 2, depth = 3f)
    die(50f, 64f, 46f, 7f, paper, deeper, 5, depth = 3.4f)
}

/** Five shuffled tiles in a row, each tilted and offset, with blank glyphs. */
internal fun CoverPainter.wordScramble() {
    val tiles = listOf(paper, paper, on, accent, paper)
    val offsets = listOf(0f, -6f, 3f, -3f, 5f)
    val tilts = listOf(-8f, 6f, -4f, 10f, -6f)
    for (i in 0..4) {
        val x = 6.5f + i * 18f
        val y = 42f + offsets[i]
        val cx = x + 7.5f
        val cy = y + 7.5f
        piece(rotate(rect(x, y, 15f, 15f, 3.5f), tilts[i], cx, cy), tiles[i], depth = 2.8f)
        val glyph =
            when (i % 3) {
                0 -> rect(x + 3.5f, y + 6.4f, 8f, 2.2f, 1.1f)
                1 -> rect(x + 6.4f, y + 3.5f, 2.2f, 8f, 1.1f)
                else -> circle(cx, cy, 2.1f)
            }
        flat(rotate(glyph, tilts[i], cx, cy), if (i == 2 || i == 3) paper else deep)
    }
}

/** A ladder of blank word tiles between two rails, one tile highlighted. */
internal fun CoverPainter.wordLadder() {
    val tilt = -6f
    val rails = union(rect(37f, 12f, 3.6f, 76f, 1.8f), rect(59.4f, 12f, 3.6f, 76f, 1.8f))
    piece(rotate(rails, tilt, 50f, 50f), paper, depth = 3f)
    listOf(16f, 34f, 52f, 70f).forEachIndexed { i, y ->
        val face = if (i == 2) accent else paper
        piece(rotate(rect(37f, y, 26f, 11f, 3f), tilt, 50f, 50f), face, depth = 2.8f)
        flat(rotate(rect(44f, y + 4.5f, 12f, 2.2f, 1.1f), tilt, 50f, 50f), if (i == 2) paper else deep.copy(alpha = 0.7f))
    }
}

/** Three paper tiles holding bold shapes, the middle raised, under a magnifying glass. */
internal fun CoverPainter.emojiGuess() {
    val tile = 26f
    piece(rect(11f, 38f, tile, tile, 6f), paper, depth = 3.2f)
    piece(rect(65f, 38f, tile, tile, 6f), paper, depth = 3.2f)
    // Middle tile lifted and tilted, as just picked out of the row.
    piece(rotate(rect(38f, 29f, tile, tile, 6f), 9f, 51f, 42f), paper, depth = 3.6f)
    piece(star(24f, 51f, 9f, 4.2f), p.seats[0], depth = 2.2f, stroke = 1.8f)
    piece(rotate(circle(51f, 42f, 8.5f), 9f, 51f, 42f), p.seats[1], depth = 2.4f)
    val heart =
        Path().apply {
            moveTo(78f, 59f)
            cubicTo(69f, 53f, 70f, 44f, 74.5f, 44f)
            cubicTo(77f, 44f, 78f, 47f, 78f, 48.5f)
            cubicTo(78f, 47f, 79f, 44f, 81.5f, 44f)
            cubicTo(86f, 44f, 87f, 53f, 78f, 59f)
            close()
        }
    piece(heart, p.seats[2], depth = 2.2f, stroke = 1.8f)
    // Magnifying glass overlapping the row's bottom-right corner.
    piece(rotate(rect(75.3f, 76.8f, 16f, 5f, 2.5f), 45f, 83.3f, 79.3f), deeper, depth = 2.4f)
    piece(ring(72f, 68f, 11f, 4.5f), deep, depth = 2.6f)
    flat(circle(69f, 64f, 2.2f), Color.White.copy(alpha = 0.5f))
}

/** A fan of three cards rising from a pond, a fish shape in the water. */
internal fun CoverPainter.goFish() {
    flat(ellipse(50f, 84f, 36f, 11f), deep)
    flat(ellipse(58f, 84f, 8f, 3.6f), paper)
    flat(polygon(51f, 84f, 43f, 79f, 43f, 89f), paper)
    piece(rotate(rect(24f, 30f, 32f, 46f, 6f), -18f, 50f, 74f), deep, depth = 3f)
    flat(rotate(polygon(40f, 46f, 47f, 53f, 40f, 60f, 33f, 53f), -18f, 50f, 74f), paper)
    piece(rotate(rect(44f, 30f, 32f, 46f, 6f), 18f, 50f, 74f), on, depth = 3f)
    flat(rotate(polygon(60f, 46f, 67f, 53f, 60f, 60f, 53f, 53f), 18f, 50f, 74f), deep)
    piece(rect(34f, 26f, 32f, 46f, 6f), paper, depth = 3.4f)
    flat(polygon(50f, 41f, 57f, 49f, 50f, 57f, 43f, 49f), accent)
}

/** A paper card with a dark ball of eight dots, a second card behind. */
internal fun CoverPainter.crazyEights() {
    piece(rotate(rect(40f, 15f, 44f, 60f, 8f), 12f, 62f, 45f), on, depth = 3f)
    flat(rotate(polygon(62f, 34f, 70f, 45f, 62f, 56f, 54f, 45f), 12f, 62f, 45f), deep)
    piece(rotate(rect(16f, 22f, 44f, 60f, 8f), -10f, 38f, 52f), paper, depth = 3.4f)
    piece(circle(38f, 50f, 13f), accent, depth = 2.6f)
    val dots = Path()
    for (i in 0..7) {
        val a = i * PI / 4
        dots.addPath(circle(38f + (cos(a) * 7.5).toFloat(), 50f + (sin(a) * 7.5).toFloat(), 2f))
    }
    flat(rotate(dots, -10f, 38f, 52f), paper)
}

/** A scorecard with ruled lines beside two big dice. */
internal fun CoverPainter.yahtzee() {
    piece(rotate(rect(13f, 21f, 42f, 58f, 7f), -8f, 34f, 50f), paper, depth = 3.4f)
    for (i in 0..3) {
        flat(rotate(rect(21f, 34f + i * 10f, 26f, 2.4f, 1.2f), -8f, 34f, 50f), deep.copy(alpha = 0.55f))
    }
    flat(rotate(circle(43f, 35f, 2.4f), -8f, 34f, 50f), accent)
    flat(rotate(circle(43f, 55f, 2.4f), -8f, 34f, 50f), accent)
    die(64f, 42f, 34f, 12f, paper, deep, 5, depth = 3.2f)
    die(74f, 68f, 30f, -10f, on, accent, 3, depth = 3f)
}

/** Dice peeking out from under a lifted cup, bid dots arcing above. */
internal fun CoverPainter.liarsDice() {
    die(35f, 68f, 24f, -8f, paper, deep, 2, depth = 2.6f)
    die(62f, 70f, 24f, 10f, on, accent, 5, depth = 2.6f)
    val cup =
        Path().apply {
            moveTo(22f, 60f)
            quadraticTo(26f, 24f, 50f, 22f)
            quadraticTo(74f, 24f, 78f, 60f)
            close()
        }
    piece(rotate(cup, -3f, 50f, 50f), deep, depth = 3.4f)
    piece(rotate(rect(20f, 58f, 60f, 6f, 3f), -3f, 50f, 50f), deeper, depth = 2.8f)
    piece(rotate(circle(50f, 20f, 4.5f), -3f, 50f, 50f), deep, depth = 2.8f)
    for ((x, y) in listOf(28f to 16f, 42f to 10f, 58f to 10f, 72f to 16f)) {
        flat(rotate(circle(x, y, 2.6f), -3f, 50f, 50f), p.brand)
    }
}

/** Fanned patterned card backs behind one face card carrying a diamond emblem. */
internal fun CoverPainter.cardBluff() {
    // Two face-down backs fanned either side, patterned with small diamonds.
    val backs = listOf(
        Triple(18f, 30f, -16f),
        Triple(50f, 26f, 14f),
    )
    for ((x, y, tilt) in backs) {
        val cx = x + 16f
        val cy = y + 22f
        piece(rotate(rect(x, y, 32f, 44f, 6f), tilt, cx, cy), deep, depth = 3f)
        val inner = evenOdd(rect(x + 3f, y + 3f, 26f, 38f, 4.5f), rect(x + 5f, y + 5f, 22f, 34f, 3.5f))
        flat(rotate(inner, tilt, cx, cy), paper.copy(alpha = 0.5f))
        val pattern = Path()
        for (row in 0 until 3) {
            for (col in 0 until 2) {
                val px = x + 11f + col * 10f
                val py = y + 12f + row * 11f
                pattern.addPath(polygon(px, py - 2.8f, px + 2.8f, py, px, py + 2.8f, px - 2.8f, py))
            }
        }
        flat(rotate(pattern, tilt, cx, cy), paper.copy(alpha = 0.55f))
    }
    // The face-up card in front, with a diamond emblem and corner pips.
    piece(rect(36f, 20f, 34f, 48f, 6f), paper, depth = 3.4f)
    piece(polygon(53f, 32f, 63f, 44f, 53f, 56f, 43f, 44f), accent, depth = 2.2f)
    val corners = Path()
    for ((x, y) in listOf(42f to 27f, 64f to 27f, 42f to 61f, 64f to 61f)) {
        corners.addPath(polygon(x, y - 3f, x + 3f, y, x, y + 3f, x - 3f, y))
    }
    flat(corners, deep)
}

/** Three fanned cards carrying a diamond, an oval and a squiggle. */
internal fun CoverPainter.setGame() {
    piece(rotate(rect(19f, 32f, 26f, 36f, 6f), -10f, 32f, 50f), paper, depth = 3.2f)
    piece(rotate(polygon(32f, 39f, 40f, 50f, 32f, 61f, 24f, 50f), -10f, 32f, 50f), accent, depth = 2.2f)
    piece(rect(37f, 30f, 26f, 36f, 6f), paper, depth = 3.2f)
    piece(ellipse(50f, 48f, 6f, 10f), deep, depth = 2.2f)
    piece(rotate(rect(55f, 32f, 26f, 36f, 6f), 10f, 68f, 50f), paper, depth = 3.4f)
    val squiggle =
        Path().apply {
            moveTo(60f, 57f)
            quadraticTo(64f, 43f, 68f, 51f)
            quadraticTo(72f, 59f, 76f, 45f)
        }
    lines(rotate(squiggle, 10f, 68f, 50f), accent, 4.5f)
}

/** Four cascading tableau columns, a waste pile and a foundation ace. */
internal fun CoverPainter.klondike() {
    piece(rotate(rect(13f, 11f, 19f, 26f, 4f), -8f, 22.5f, 24f), paper, depth = 3f)
    flat(rotate(polygon(22.5f, 17f, 28f, 24f, 22.5f, 31f, 17f, 24f), -8f, 22.5f, 24f), deep)
    piece(rect(68f, 11f, 19f, 26f, 4f), paper, depth = 3f)
    flat(polygon(77.5f, 17f, 83f, 24f, 77.5f, 31f, 72f, 24f), deep)
    listOf(3, 2, 4, 2).forEachIndexed { ci, depth ->
        for (i in 0 until depth) {
            val onTop = i == depth - 1
            val color =
                when {
                    ci == 2 && onTop -> accent
                    onTop -> paper
                    else -> deep
                }
            piece(rect(14f + ci * 19f, 44f + i * 8f, 16f, 21f, 3f), color, depth = 2.2f)
        }
    }
}

/** A top row of four free cells over three cascading columns. */
internal fun CoverPainter.freeCell() {
    for (i in 0..3) {
        piece(rect(15f + i * 19f, 12f, 16f, 16f, 4f), if (i == 1) accent else paper, depth = 2.6f)
    }
    flat(polygon(42f, 15f, 47f, 20f, 42f, 25f, 37f, 20f), paper)
    listOf(3, 4, 2).forEachIndexed { ci, depth ->
        for (i in 0 until depth) {
            val color = if (i == depth - 1) paper else on
            piece(rect(17f + ci * 26f, 38f + i * 8f, 20f, 21f, 3f), color, depth = 2.2f)
        }
    }
    flat(polygon(79f, 48f, 86f, 53f, 79f, 58f, 72f, 53f), deep)
}

/** Two cards flanked by a block arrow pointing up and one pointing down. */
internal fun CoverPainter.higherOrLower() {
    piece(rotate(rect(15f, 31f, 28f, 40f, 6f), -8f, 29f, 51f), paper, depth = 3.2f)
    flat(rotate(polygon(29f, 41f, 36f, 51f, 29f, 61f, 22f, 51f), -8f, 29f, 51f), deep)
    piece(rotate(rect(57f, 31f, 28f, 40f, 6f), 8f, 71f, 51f), on, depth = 3.2f)
    flat(rotate(polygon(71f, 41f, 78f, 51f, 71f, 61f, 64f, 51f), 8f, 71f, 51f), accent)
    piece(polygon(50f, 11f, 59f, 25f, 53.5f, 25f, 53.5f, 34f, 46.5f, 34f, 46.5f, 25f, 41f, 25f), paper, depth = 2.8f)
    piece(polygon(46.5f, 66f, 53.5f, 66f, 53.5f, 75f, 59f, 75f, 50f, 89f, 41f, 75f, 46.5f, 75f), deep, depth = 2.8f)
}

/** Three triangle peak cards over a row of base cards and a foundation card. */
internal fun CoverPainter.triPeaks() {
    piece(rotate(polygon(13f, 62f, 41f, 62f, 27f, 28f), -4f, 27f, 47f), paper, depth = 3f)
    piece(rotate(polygon(36f, 62f, 64f, 62f, 50f, 28f), 3f, 50f, 47f), deeper, depth = 3f)
    piece(rotate(polygon(59f, 62f, 87f, 62f, 73f, 28f), -5f, 73f, 47f), paper, depth = 3f)
    flat(circle(27f, 42f, 3f), deep)
    flat(circle(50f, 42f, 3f), paper)
    flat(circle(73f, 42f, 3f), accent)
    piece(rotate(rect(16f, 58f, 20f, 24f, 4f), -4f, 26f, 70f), paper, depth = 2.8f)
    piece(rotate(rect(40f, 58f, 20f, 24f, 4f), 2f, 50f, 70f), paper, depth = 2.8f)
    piece(rotate(rect(64f, 58f, 20f, 24f, 4f), 5f, 74f, 70f), paper, depth = 2.8f)
    flat(rotate(polygon(26f, 65f, 31f, 70f, 26f, 75f, 21f, 70f), -4f, 26f, 70f), deep)
    flat(rotate(polygon(50f, 65f, 55f, 70f, 50f, 75f, 45f, 70f), 2f, 50f, 70f), accent)
    flat(rotate(polygon(74f, 65f, 79f, 70f, 74f, 75f, 69f, 70f), 5f, 74f, 70f), deep)
    piece(rotate(rect(38f, 72f, 24f, 20f, 4f), 3f, 50f, 82f), on, depth = 3.2f)
    flat(rotate(polygon(50f, 76f, 55f, 82f, 50f, 88f, 45f, 82f), 3f, 50f, 82f), accent)
}

/** A face card with diamond suit pips over two dice. */
internal fun CoverPainter.dicePoker() {
    piece(rotate(rect(52f, 12f, 36f, 48f, 6f), 10f, 70f, 36f), paper, depth = 3.4f)
    piece(rotate(polygon(70f, 25f, 78f, 36f, 70f, 47f, 62f, 36f), 10f, 70f, 36f), accent, depth = 2.2f)
    val corners = Path()
    for ((x, y) in listOf(60f to 20f, 80f to 20f, 60f to 52f, 80f to 52f)) {
        corners.addPath(circle(x, y, 2f))
    }
    flat(rotate(corners, 10f, 70f, 36f), deep)
    die(32f, 58f, 36f, -12f, paper, deep, 6, depth = 3.2f)
    die(60f, 72f, 32f, 9f, on, accent, 5, depth = 3f)
}

/** Four rows of word tiles, each row bar-coloured as a solved group. */
internal fun CoverPainter.connections() {
    val tileW = 16f
    val tileH = 13f
    val gap = 2.5f
    val startX = 50f - (tileW * 4 + gap * 3) / 2
    for (row in 0..3) {
        val y = 17f + row * 18.5f
        flat(rect(startX - 3f, y - 3f, tileW * 4 + gap * 3 + 6f, tileH + 6f, 5f), p.seats[row])
        for (col in 0..3) {
            val x = startX + col * (tileW + gap)
            val cx = x + tileW / 2
            val cy = y + tileH / 2
            piece(rect(x, y, tileW, tileH, 3.5f), paper, depth = 2f)
            val glyph =
                when ((row * 4 + col) % 3) {
                    0 -> rect(x + 4f, cy - 1.1f, tileW - 8f, 2.2f, 1.1f)
                    1 -> rect(cx - 1.1f, y + 3.2f, 2.2f, tileH - 6.4f, 1.1f)
                    else -> circle(cx, cy, 2.1f)
                }
            flat(glyph, deep.copy(alpha = 0.75f))
        }
    }
}

/** A hex hive: six outer cells around an emphasised centre cell. */
internal fun CoverPainter.spellingBee() {
    fun hex(
        cx: Float,
        cy: Float,
        r: Float,
    ): Path {
        val pts = FloatArray(12)
        for (i in 0..5) {
            val a = -PI / 2 + i * PI / 3
            pts[2 * i] = cx + (cos(a) * r).toFloat()
            pts[2 * i + 1] = cy + (sin(a) * r).toFloat()
        }
        return polygon(*pts)
    }
    piece(hex(50f, 50f, 36f), deep, depth = 3.6f)
    val outer =
        listOf(
            50f to 31f,
            66.5f to 40.5f,
            66.5f to 59.5f,
            50f to 69f,
            33.5f to 59.5f,
            33.5f to 40.5f,
        )
    for ((x, y) in outer) {
        piece(hex(x, y, 10.5f), paper, depth = 2.2f)
        flat(circle(x, y, 2.2f), deep)
    }
    // The centre cell, larger mark and accent face.
    piece(hex(50f, 50f, 10.5f), accent, depth = 3f)
    flat(circle(50f, 50f, 3.2f), paper)
    // A small bee visiting the hive.
    piece(rotate(ellipse(76f, 20f, 7f, 4.5f), -25f, 76f, 20f), p.brand, depth = 2.6f)
    flat(rotate(rect(74.9f, 16.5f, 2.2f, 7f, 1.1f), -25f, 76f, 20f), deep)
    flat(rotate(ellipse(72f, 15f, 4.5f, 2.5f), -40f, 72f, 15f), paper.copy(alpha = 0.85f))
}

/** A meld trio laid flat over a fanned hand. */
internal fun CoverPainter.ginRummy() {
    // Meld trio across the top.
    val meld = listOf(Triple(16f, 14f, -6f), Triple(40f, 12f, 3f), Triple(64f, 14f, 8f))
    meld.forEachIndexed { i, (x, y, tilt) ->
        piece(rotate(rect(x, y, 22f, 30f, 5f), tilt, x + 11f, y + 15f), paper, depth = 2.8f)
        flat(
            rotate(polygon(x + 11f, y + 9f, x + 16f, y + 15f, x + 11f, y + 21f, x + 6f, y + 15f), tilt, x + 11f, y + 15f),
            if (i ==
                1
            ) {
                accent
            } else {
                deep
            },
        )
    }
    // A fanned hand along the bottom.
    val faces = listOf(deep, paper, paper, on)
    val pips = listOf(paper, accent, deep, paper)
    val tilts = listOf(-18f, -6f, 6f, 18f)
    for (i in 0..3) {
        val cx = 50f + (i - 1.5f) * 13f
        val tilt = tilts[i]
        piece(rotate(rect(cx - 14f, 46f, 28f, 44f, 6f), tilt, cx, 68f), faces[i], depth = 3f)
        flat(rotate(polygon(cx, 60f, cx + 6f, 68f, cx, 76f, cx - 6f, 68f), tilt, cx, 68f), pips[i])
    }
}

/** Five dealt cards, the middle one raised and marked HELD. */
internal fun CoverPainter.videoPoker() {
    val tilts = listOf(-9f, -4f, 0f, 4f, 9f)
    for (i in 0..4) {
        val cx = 20f + i * 15f
        val held = i == 2
        val cy = if (held) 52f else 60f
        val tilt = tilts[i]
        piece(rotate(rect(cx - 11f, cy - 16f, 22f, 34f, 5f), tilt, cx, cy), paper, depth = if (held) 3.4f else 2.8f)
        flat(
            rotate(polygon(cx, cy - 8f, cx + 5.5f, cy, cx, cy + 8f, cx - 5.5f, cy), tilt, cx, cy),
            if (held) accent else deep.copy(alpha = 0.7f),
        )
    }
    // Held marker: a flag over the raised card and a bar under it.
    flat(rect(49f, 22f, 2.5f, 14f, 1.25f), deep)
    piece(polygon(50f, 24f, 59f, 29f, 50f, 34f), p.brand, depth = 2.4f)
    flat(rect(41f, 72f, 18f, 5f, 2.5f), p.brand)
    flat(circle(50f, 74.5f, 1.8f), paper)
    // A chip overlapping the bottom-right corner.
    piece(circle(80f, 80f, 11f), p.brand, depth = 2.8f)
    flat(ring(80f, 80f, 7.5f, 2f), CoverPalette.mixBlack(p.brand, 0.18f))
    flat(circle(80f, 80f, 2.6f), CoverPalette.mixBlack(p.brand, 0.18f))
}
