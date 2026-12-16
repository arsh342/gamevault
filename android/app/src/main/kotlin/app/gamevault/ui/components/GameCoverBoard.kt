package app.gamevault.ui.components
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path

/** A 3×3 grid with three pieces, X and O, one X tilted. */
internal fun CoverPainter.ticTacToe() {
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
internal fun CoverPainter.fourInARow() {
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
internal fun CoverPainter.ludo() {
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
internal fun CoverPainter.checkers() {
    piece(rotate(rect(14f, 56f, 72f, 30f, 7f), -4f, 50f, 70f), paper, depth = 3.4f)
    val dark =
        Path().apply {
            addRoundRect(
                RoundRect(
                    left = 50f,
                    top = 56f,
                    right = 86f,
                    bottom = 86f,
                    topLeftCornerRadius = CornerRadius.Zero,
                    topRightCornerRadius = CornerRadius(7f),
                    bottomRightCornerRadius = CornerRadius(7f),
                    bottomLeftCornerRadius = CornerRadius.Zero,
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
    val crown =
        polygon(
            left,
            base,
            left - 1f,
            base - h,
            left + w * 0.27f,
            base - h * 0.45f,
            cx,
            base - h * 1.15f,
            left + w * 0.73f,
            base - h * 0.45f,
            left + w + 1f,
            base - h,
            left + w,
            base,
        )
    piece(crown, accent, depth = 1.8f, stroke = 2.2f)
}

/** A knight silhouette and a pawn on a strip of three squares. */
internal fun CoverPainter.chess() {
    piece(rect(13f, 68f, 74f, 22f, 6f), paper, depth = 3.4f)
    flat(Path().apply { addRect(Rect(13f + 74f / 3f, 68f, 13f + 74f * 2f / 3f, 90f)) }, deep)
    piece(rotate(knight(14f, 22f, 34f, 50f), -4f, 31f, 72f), deeper, depth = 3f)
    piece(pawn(70f, 74f, 30f), on, depth = 2.8f)
}

/** A dot grid with three lines and one filled box. */
internal fun CoverPainter.dotsAndBoxes() {
    val grid = floatArrayOf(20f, 40f, 60f, 80f)
    flat(rect(grid[1], grid[1], 20f, 20f, 3f), deep)
    val t = 4.4f

    fun hLine(
        c: Int,
        r: Int,
    ) = rect(grid[c], grid[r] - t / 2, 20f, t, t / 2)

    fun vLine(
        c: Int,
        r: Int,
    ) = rect(grid[c] - t / 2, grid[r], t, 20f, t / 2)
    for (line in listOf(hLine(1, 1), hLine(1, 2), vLine(1, 1), vLine(2, 1))) piece(line, paper, depth = 2.2f)
    piece(hLine(0, 0), on, depth = 2.2f)
    piece(vLine(3, 2), on, depth = 2.2f)
    // The last line being placed, lifted and tilted.
    piece(rotate(hLine(2, 3).shifted(-5f), -10f, 70f, 75f), on, depth = 3.2f)
    for (x in grid) for (y in grid) piece(circle(x, y, 3.8f), paper, depth = 2f)
}

/** A paper board with the four-disc opening and one disc flipping in. */
internal fun CoverPainter.reversi() {
    val tilt = -4f
    piece(rotate(rect(15f, 15f, 70f, 70f, 10f), tilt, 50f, 50f), paper, depth = 3.6f)
    val lines = Path()
    for (i in 1..3) {
        val q = 15f + 70f * i / 4f
        lines.addPath(rect(q - 1.2f, 21f, 2.4f, 58f, 1.2f))
        lines.addPath(rect(21f, q - 1.2f, 58f, 2.4f, 1.2f))
    }
    flat(rotate(lines, tilt, 50f, 50f), accent.copy(alpha = 0.3f))
    // The opening four: a disc of each colour on the centre squares.
    for ((x, y) in listOf(41.25f to 41.25f, 58.75f to 58.75f)) {
        piece(rotate(circle(x, y, 7f), tilt, 50f, 50f), on, depth = 2.6f)
        flat(rotate(ring(x, y, 6.6f, 1.1f), tilt, 50f, 50f), accent.copy(alpha = 0.4f))
    }
    for ((x, y) in listOf(58.75f to 41.25f, 41.25f to 58.75f)) {
        piece(rotate(circle(x, y, 7f), tilt, 50f, 50f), deeper, depth = 2.6f)
    }
    // One disc flipping in over the top corner, squashed mid-flip.
    piece(rotate(ellipse(79f, 20f, 9f, 5.5f), tilt - 18f, 50f, 50f), on, depth = 3.2f)
}

/** Five stones in a diagonal on a paper grid, two opponent stones aside. */
internal fun CoverPainter.gomoku() {
    val tilt = -4f
    piece(rotate(rect(15f, 15f, 70f, 70f, 10f), tilt, 50f, 50f), paper, depth = 3.6f)
    val grid = Path()
    for (i in 0..4) {
        val q = 25f + i * 12.5f
        grid.addPath(rect(q - 0.9f, 25f, 1.8f, 50f, 0.9f))
        grid.addPath(rect(25f, q - 0.9f, 50f, 1.8f, 0.9f))
    }
    flat(rotate(grid, tilt, 50f, 50f), deep.copy(alpha = 0.45f))
    // Five in a diagonal, from bottom-left to top-right.
    for (i in 0..4) {
        val pt = 25f + i * 12.5f
        piece(rotate(circle(pt, 75f - i * 12.5f, 5.6f), tilt, 50f, 50f), deeper, depth = 2.6f)
    }
    piece(rotate(circle(25f, 25f, 5.6f), tilt, 50f, 50f), accent, depth = 2.6f)
    piece(rotate(circle(75f, 62.5f, 5.6f), tilt, 50f, 50f), accent, depth = 2.6f)
}

/** A long board with two rows of pits and end stores, stones heaped in a few. */
internal fun CoverPainter.mancala() {
    val tilt = -4f
    piece(rotate(rect(9f, 34f, 82f, 32f, 15f), tilt, 50f, 50f), deep, depth = 3.6f)
    val pits = Path()
    for (col in 0..3) {
        for (row in 0..1) {
            pits.addPath(ellipse(32f + col * 12f, 43.5f + row * 13f, 5f, 4f))
        }
    }
    pits.addPath(ellipse(18f, 50f, 4.5f, 9f))
    pits.addPath(ellipse(82f, 50f, 4.5f, 9f))
    flat(rotate(pits, tilt, 50f, 50f), deeper)
    // Stones heaped in three pits, and one lifted out of the board.
    for ((x, y) in listOf(32f to 43.5f, 44f to 56.5f, 68f to 43.5f)) {
        piece(rotate(circle(x - 2.2f, y - 0.8f, 2.7f), tilt, 50f, 50f), paper, depth = 2f)
        piece(rotate(circle(x + 2.2f, y + 1f, 2.7f), tilt, 50f, 50f), accent, depth = 2f)
        piece(rotate(circle(x, y - 2.4f, 2.3f), tilt, 50f, 50f), paper, depth = 2f)
    }
    piece(circle(56f, 24f, 3.2f), accent, depth = 3f)
    flat(circle(56f, 31f, 1.8f), accent.copy(alpha = 0.5f))
}

/** Three concentric squares joined by spokes, with stones on points. */
internal fun CoverPainter.nineMensMorris() {
    val tilt = -4f
    piece(rotate(rect(13f, 13f, 74f, 74f, 10f), tilt, 50f, 50f), paper, depth = 3.6f)
    val lines = Path()
    for (inset in listOf(0f, 12f, 24f)) {
        val s = 74f - inset * 2
        val o = 13f + inset
        lines.addPath(evenOdd(rect(o, o, s, s, 4f), rect(o + 3f, o + 3f, s - 6f, s - 6f, 3f)))
    }
    // Spokes joining the squares at the side midpoints.
    for (i in 0..1) {
        val near = 13f + i * 12f
        val far = 87f - i * 12f
        lines.addPath(rect(48.5f, near, 3f, 12f, 1.5f))
        lines.addPath(rect(48.5f, far - 12f, 3f, 12f, 1.5f))
        lines.addPath(rect(near, 48.5f, 12f, 3f, 1.5f))
        lines.addPath(rect(far - 12f, 48.5f, 12f, 3f, 1.5f))
    }
    flat(rotate(lines, tilt, 50f, 50f), accent.copy(alpha = 0.55f))
    for ((x, y) in listOf(16f to 16f, 72f to 72f, 40f to 60f)) {
        piece(rotate(circle(x, y, 4.2f), tilt, 50f, 50f), deep, depth = 2.4f)
    }
    for ((x, y) in listOf(84f to 84f, 60f to 40f, 72f to 28f)) {
        piece(rotate(circle(x, y, 4.2f), tilt, 50f, 50f), accent, depth = 2.4f)
    }
}

/** Points of alternating triangles along a board, split by the bar. */
internal fun CoverPainter.backgammon() {
    val tilt = -3f
    piece(rotate(rect(11f, 14f, 78f, 72f, 9f), tilt, 50f, 50f), paper, depth = 3.6f)
    flat(rotate(rect(17f, 20f, 66f, 60f, 6f), tilt, 50f, 50f), deep)
    for (i in 0..5) {
        val x = 19f + i * 10.5f
        flat(rotate(polygon(x, 20f, x + 9f, 20f, x + 4.5f, 44f), tilt, 50f, 50f), if (i % 2 == 0) accent else paper)
        flat(rotate(polygon(x, 80f, x + 9f, 80f, x + 4.5f, 56f), tilt, 50f, 50f), if (i % 2 == 0) paper else accent)
    }
    piece(rotate(rect(47f, 20f, 6f, 60f, 3f), tilt, 50f, 50f), paper, depth = 2.8f)
    // Checkers stacked on a top point and a bottom point.
    piece(rotate(circle(23.5f, 25.5f, 4.2f), tilt, 50f, 50f), on, depth = 2.4f)
    piece(rotate(circle(23.5f, 34f, 4.2f), tilt, 50f, 50f), on, depth = 2.4f)
    piece(rotate(circle(76f, 74.5f, 4.2f), tilt, 50f, 50f), accent, depth = 2.4f)
    piece(rotate(circle(76f, 66f, 4.2f), tilt, 50f, 50f), accent, depth = 2.4f)
}

/** Nine mini boards; one cell holds a big X, the rest show small marks. */
internal fun CoverPainter.ultimateTicTacToe() {
    val tilt = -4f
    piece(rotate(rect(12f, 12f, 76f, 76f, 10f), tilt, 50f, 50f), paper, depth = 3.6f)
    val cell = 76f / 3f
    for (row in 0..2) {
        for (col in 0..2) {
            val x = 12f + col * cell
            val y = 12f + row * cell
            val mini = Path()
            for (i in 1..2) {
                val q = cell * i / 3f
                mini.addPath(rect(x + q - 0.8f, y + 3f, 1.6f, cell - 6f, 0.8f))
                mini.addPath(rect(x + 3f, y + q - 0.8f, cell - 6f, 1.6f, 0.8f))
            }
            flat(rotate(mini, tilt, 50f, 50f), accent.copy(alpha = 0.35f))
            val cx = x + cell / 2
            val cy = y + cell / 2
            when (row * 3 + col) {
                0, 6 -> flat(rotate(cross(cx, cy, 7f, 2.4f), tilt, 50f, 50f), accent.copy(alpha = 0.65f))
                1, 8 -> flat(rotate(ring(cx, cy, 3.8f, 1.9f), tilt, 50f, 50f), accent.copy(alpha = 0.65f))
                else -> Unit
            }
        }
    }
    val grid = Path()
    for (i in 1..2) {
        val q = 12f + cell * i
        grid.addPath(rect(q - 1.6f, 16f, 3.2f, 68f, 1.6f))
        grid.addPath(rect(16f, q - 1.6f, 68f, 3.2f, 1.6f))
    }
    flat(rotate(grid, tilt, 50f, 50f), accent.copy(alpha = 0.4f))
    // The winning big X in the centre board, lifted.
    val cc = 12f + cell * 1.5f
    piece(rotate(cross(cc, cc, 19f, 6f), tilt + 14f, 50f, 50f), on, depth = 3.2f)
}

/** A cross-shaped board with drilled holes and pegs, the centre hole empty. */
internal fun CoverPainter.pegSolitaire() {
    val tilt = -4f
    val board = union(rect(36f, 12f, 28f, 76f, 9f), rect(12f, 36f, 76f, 28f, 9f))
    piece(rotate(board, tilt, 50f, 50f), paper, depth = 3.6f)
    for (r in 0..4) {
        for (c in 0..4) {
            if ((r == 0 || r == 4) && (c == 0 || c == 4)) continue
            val x = 20f + c * 15f
            val y = 20f + r * 15f
            flat(rotate(circle(x, y, 3.2f), tilt, 50f, 50f), deep)
        }
    }
    val pegs =
        setOf(
            0 to 2,
            1 to 1,
            1 to 2,
            1 to 3,
            2 to 0,
            2 to 1,
            2 to 3,
            2 to 4,
            3 to 1,
            3 to 2,
            3 to 3,
            4 to 2,
        )
    for ((r, c) in pegs) {
        val x = 20f + c * 15f
        val y = 20f + r * 15f
        piece(rotate(circle(x, y, 4.4f), tilt, 50f, 50f), accent, depth = 2.6f)
    }
}

/** A code row of four seat-coloured pegs over guess rows with feedback dots. */
internal fun CoverPainter.mastermind() {
    val tilt = -3f
    piece(rotate(rect(13f, 24f, 74f, 54f, 10f), tilt, 50f, 51f), paper, depth = 3.4f)
    for (i in 0..3) {
        piece(rotate(circle(27f + i * 15f, 40f, 6f), tilt, 50f, 51f), p.seats[i], depth = 2.6f)
    }
    val grey = CoverPalette.mixBlack(paper, 0.18f)
    val guesses =
        listOf(
            listOf(accent, deep, deeper, accent),
            listOf(deep, grey, deep, deeper),
        )
    guesses.forEachIndexed { ri, row ->
        row.forEachIndexed { ci, color ->
            flat(rotate(circle(27f + ci * 15f, 56f + ri * 14f, 3.4f), tilt, 50f, 51f), color)
        }
    }
    flat(rotate(circle(80f, 53f, 2f), tilt, 50f, 51f), deep)
    flat(rotate(circle(80f, 59f, 2f), tilt, 50f, 51f), grey)
    flat(rotate(circle(80f, 67f, 2f), tilt, 50f, 51f), accent)
    flat(rotate(circle(80f, 73f, 2f), tilt, 50f, 51f), deep)
}

/** Three dominoes chained diagonally, pip halves split by a centre line. */
internal fun CoverPainter.dominoes() {
    fun spots(n: Int): List<Pair<Float, Float>> = when (n) {
        1 -> listOf(0f to 0f)
        2 -> listOf(-3f to -3f, 3f to 3f)
        3 -> listOf(-3f to -3f, 0f to 0f, 3f to 3f)
        4 -> listOf(-3f to -3f, 3f to -3f, -3f to 3f, 3f to 3f)
        5 -> listOf(-3f to -3f, 3f to -3f, 0f to 0f, -3f to 3f, 3f to 3f)
        else -> listOf(-3f to -3f, 3f to -3f, -3f to 0f, 3f to 0f, -3f to 3f, 3f to 3f)
    }

    fun domino(
        cx: Float,
        cy: Float,
        tilt: Float,
        pip: Color,
        left: Int,
        right: Int,
    ) {
        piece(rotate(rect(cx - 17f, cy - 8f, 34f, 16f, 4f), tilt, cx, cy), paper, depth = 3f)
        flat(rotate(rect(cx - 0.9f, cy - 6f, 1.8f, 12f, 0.9f), tilt, cx, cy), deep.copy(alpha = 0.6f))
        val pips = Path()
        for ((dx, dy) in spots(left)) pips.addPath(circle(cx - 8.5f + dx, cy + dy, 1.7f))
        for ((dx, dy) in spots(right)) pips.addPath(circle(cx + 8.5f + dx, cy + dy, 1.7f))
        flat(rotate(pips, tilt, cx, cy), pip)
    }
    domino(30f, 30f, -8f, deep, 2, 3)
    domino(62f, 44f, 6f, accent, 1, 4)
    domino(34f, 66f, -4f, deep, 6, 2)
}

/** A paper sea grid with a ship silhouette, a hit cross and splash drops. */
internal fun CoverPainter.battleship() {
    val tilt = -4f
    piece(rotate(rect(12f, 12f, 76f, 76f, 9f), tilt, 50f, 50f), paper, depth = 3.6f)
    val grid = Path()
    for (i in 1..5) {
        val q = 12f + i * 76f / 6f
        grid.addPath(rect(q - 0.9f, 14f, 1.8f, 72f, 0.9f))
        grid.addPath(rect(14f, q - 0.9f, 72f, 1.8f, 0.9f))
    }
    flat(rotate(grid, tilt, 50f, 50f), deep.copy(alpha = 0.4f))
    // Ship hull with bow to the right, deckhouse and funnel.
    val hull = polygon(18f, 58f, 56f, 58f, 72f, 65f, 56f, 72f, 24f, 72f, 16f, 65f)
    piece(rotate(hull, tilt, 50f, 50f), on, depth = 3f)
    piece(rotate(rect(28f, 48f, 20f, 10f, 3f), tilt, 50f, 50f), accent, depth = 2.8f)
    piece(rotate(rect(35f, 40f, 6f, 8f, 2f), tilt, 50f, 50f), accent, depth = 2.8f)
    piece(rotate(rect(52f, 50f, 5f, 8f, 2f), tilt, 50f, 50f), deep, depth = 2.6f)
    // A hit marked with a danger cross, splash drops beside a miss ring.
    piece(rotate(cross(68f, 32f, 13f, 4.2f), tilt, 50f, 50f), p.danger, depth = 2.8f)
    flat(rotate(ring(28f, 30f, 6.5f, 2.2f), tilt, 50f, 50f), deep)
    for ((x, y) in listOf(18f to 24f, 24f to 17f, 78f to 46f)) {
        flat(rotate(circle(x, y, 2.4f), tilt, 50f, 50f), accent)
    }
    flat(rotate(circle(80f, 80f, 2.4f), tilt, 50f, 50f), deep.copy(alpha = 0.6f))
}

/** A pawn halted by a wall, dots showing the detour around its end. */
internal fun CoverPainter.quoridor() {
    val tilt = -4f
    piece(rotate(rect(12f, 12f, 76f, 76f, 10f), tilt, 50f, 50f), paper, depth = 3.6f)
    val grid = Path()
    for (i in 1..4) {
        val q = 12f + i * 76f / 5f
        grid.addPath(rect(q - 1f, 15f, 2f, 70f, 1f))
        grid.addPath(rect(15f, q - 1f, 70f, 2f, 1f))
    }
    flat(rotate(grid, tilt, 50f, 50f), deep.copy(alpha = 0.4f))
    // Goal strip along the top edge.
    flat(rotate(rect(16f, 15f, 68f, 5f, 2.5f), tilt, 50f, 50f), accent.copy(alpha = 0.55f))
    // The wall across the pawn's lane, and a second wall standing in its groove.
    piece(rotate(rect(30f, 40f, 30f, 7f, 3.5f), tilt, 50f, 50f), on, depth = 3.2f)
    piece(rotate(rect(63f, 44f, 7f, 24f, 3.5f), tilt, 50f, 50f), deep, depth = 3f)
    // Dots tracing the way around the end of the wall.
    for ((x, y) in listOf(26f to 64f, 26f to 50f, 30f to 36f)) {
        flat(rotate(circle(x, y, 2.6f), tilt, 50f, 50f), p.brand)
    }
    piece(rotate(pawn(70f, 36f, 18f), tilt, 50f, 50f), deep, depth = 2.8f)
    piece(rotate(pawn(42f, 80f, 26f), tilt, 50f, 50f), accent, depth = 3f)
}

/** A movement card beside two pawns facing across a board strip. */
internal fun CoverPainter.onitama() {
    // Movement card with a 5×5 field of marks.
    piece(rotate(rect(8f, 20f, 42f, 60f, 8f), -4f, 29f, 50f), paper, depth = 3.4f)
    val moves = setOf(1 to 2, 3 to 2, 2 to 3, 1 to 4, 3 to 4)
    for (row in 0..4) {
        for (col in 0..4) {
            val x = 14f + col * 7.5f
            val y = 32f + row * 7.5f
            if (col == 2 && row == 4) {
                flat(rotate(ring(x, y, 4f, 1.8f), -4f, 29f, 50f), p.brand)
            } else if ((col to row) in moves) {
                flat(rotate(circle(x, y, 2.8f), -4f, 29f, 50f), accent)
            } else {
                flat(rotate(circle(x, y, 1.6f), -4f, 29f, 50f), deep.copy(alpha = 0.4f))
            }
        }
    }
    flat(rotate(circle(29f, 71f, 3f), -4f, 29f, 50f), accent)
    // Board strip with a pawn at each end, facing off.
    piece(rect(58f, 14f, 34f, 72f, 8f), deep, depth = 3.4f)
    flat(rect(58f, 47f, 34f, 3f, 1.5f), paper.copy(alpha = 0.6f))
    piece(pawn(75f, 78f, 26f), accent, depth = 3f)
    piece(rotate(pawn(75f, 36f, 26f), 180f, 75f, 23f), on, depth = 3f)
}

/** Stacked tiles, the free top tile lit with a bamboo mark. */
internal fun CoverPainter.mahjongSolitaire() {
    fun tile(
        x: Float,
        y: Float,
        color: Color,
        depth: Float = 2.8f,
    ) {
        piece(rect(x, y, 22f, 28f, 4f), color, depth = depth)
    }
    // A half-hidden tile peeking out at the left of the stack.
    tile(8f, 52f, paper, depth = 2.4f)
    for (x in listOf(16f, 40f, 64f)) tile(x, 56f, paper)
    for (x in listOf(28f, 52f)) tile(x, 38f, paper)
    // The free top tile, accent-faced and lifted.
    tile(40f, 18f, accent, depth = 3.4f)
    for (x in listOf(27f, 51f, 75f)) flat(ring(x, 70f, 5f, 1.8f), deep)
    for (x in listOf(39f, 63f)) flat(cross(x, 52f, 9f, 2.2f), deep)
    // Bamboo bars on the top tile.
    for (x in listOf(45f, 50f, 55f)) flat(rect(x, 25f, 3f, 14f, 1.5f), paper)
    flat(star(68f, 16f, 5f, 2.4f), p.brand)
}
