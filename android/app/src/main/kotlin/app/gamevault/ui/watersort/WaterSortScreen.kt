package app.gamevault.ui.watersort

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.feedback.GameSfx
import app.gamevault.feedback.LocalGameSfx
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
 * Water Sort (one-seat turn game): tubes of coloured liquid drawn as
 * stacked segments (bottom unit first). Tap a tube to pick it up — it
 * lifts — then tap another tube to pour its top run into it. Tapping a
 * tube that is not a legal landing tube while one is held instead picks
 * that tube up (the Hanoi two-tap pattern). Pour codes are
 * `from * 16 + to`, checked against the snapshot's legal moves.
 *
 * The board view drawn here is `BoardView.WaterSort`:
 * `tubes` flattened in tube order, `tubeLen[i]` per tube, `capacity`,
 * `moves`, and `completed` (full monochromatic tubes).
 */
@Composable
fun WaterSortScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val gameSfx = LocalGameSfx.current
    val reduceMotion = LocalReduceMotion.current

    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }

    val board = snapshot.board as? BoardView.WaterSort
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val tubes = partitionTubes(board.tubes.map { it.toUByte() }, board.tubeLen.map { it.toUByte() })
    val capacity = board.capacity.toInt()
    val completed = board.completed.toInt()
    val colorCount = tubes.flatten().toSet().size
    val over = snapshot.result != null
    val humanTurn = !snapshot.aiToMove && !over
    val moves = snapshot.moveCount.toInt()

    var selectedTube by remember { mutableStateOf<Int?>(null) }
    val tactile = LocalTactileFeedback.current

    val onTubeTap: (Int) -> Unit = { tube ->
        if (humanTurn) {
            val selected = selectedTube
            when {
                // Pick-up/deselect/switch are screen-local selection
                // changes (only the pour goes to the VM, which cues it),
                // so those taps tick here.
                selected == null -> {
                    if (tubes.getOrNull(tube)?.isNotEmpty() == true) {
                        tactile.select()
                        selectedTube = tube
                    }
                }

                selected == tube -> {
                    tactile.select()
                    selectedTube = null
                }

                else -> {
                    val code = (selected shl 4) or tube
                    if (code.toUInt() in snapshot.legalMoves) {
                        vm.play(code)
                        gameSfx?.play(GameSfx.Pour)
                        selectedTube = null
                    } else if (tubes.getOrNull(tube)?.isNotEmpty() == true) {
                        // Not a legal landing tube (e.g. colour mismatch):
                        // pick up this tube instead.
                        tactile.select()
                        selectedTube = tube
                    }
                }
            }
        }
    }

    // Any board change (pour, undo, restart) drops the held tube.
    LaunchedEffect(snapshot.revision) {
        selectedTube = null
    }

    // The result sheet rises a moment after the last pour lands.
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

    val selected = selectedTube
    val isWon = snapshot.outcome is GameOutcome.Won
    val status = when {
        over -> if (isWon) stringResource(R.string.watersort_status_solved, moves) else stringResource(R.string.watersort_status_no_pours, moves)
        selected != null -> stringResource(R.string.watersort_status_tube_selected, selected + 1, completed, colorCount, moves)
        else -> stringResource(R.string.watersort_status_progress, completed, colorCount, moves)
    }

    // TubeBoard fills any rect via weights and now chooses 1 vs 2 rows
    // from its measured size (see TubeBoard), so this aspect floor is
    // only a height ceiling for the <=5-tube games: it caps the board
    // height at width / 0.75 (still ~83% of a portrait slot, centred)
    // instead of letting 5 tubes stretch the full slot height. It
    // cannot block the short-board single row: on landscape slots the
    // slot height is already below the cap, and on tall slots TubeBoard
    // picks 2 balanced rows under the cap anyway. 6+ tubes fill the
    // slot fully. boardAspectRatio remains only as the non-fill
    // fallback sizing.
    val capBoardHeight = tubes.size <= 5
    val boardAspectRatio = if (capBoardHeight) 1.9f else 1.0f

    Box(Modifier.fillMaxSize()) {
        TurnGameLayout(
            snapshot = snapshot,
            setup = setup,
            scores = scores,
            status = status,
            boardAspectRatio = boardAspectRatio,
            fillBoardHeight = true,
            fillMinAspectRatio = if (capBoardHeight) 0.75f else null,
            // Solo wide: no identity chip (moves/progress already in the
            // status string); cap filled width so tubes only stretch
            // tube width up to a sane tablet size (wider than ~960dp).
            wideShowChips = false,
            wideFillMaxWidth = 960.dp,
            onClose = onClose,
            onUndo = vm::undo,
            onRestart = {
                selectedTube = null
                vm.restart()
            },
            onNewSetup = onNewSetup,
        ) { modifier ->
            TubeBoard(
                tubes = tubes,
                capacity = capacity,
                selectedTube = selectedTube,
                legalTargets = legalTargetsFor(selectedTube, snapshot.legalMoves),
                canPlay = humanTurn,
                onTubeTap = onTubeTap,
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
                origin = androidx.compose.ui.geometry.Offset(0.5f, 0.4f),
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
            titleOverride = if (isWon) stringResource(R.string.watersort_result_title_sorted) else null,
            line = resultLine ?: if (isWon) {
                SharedResultLine.Record(R.string.result_solved_in_pours, moves)
            } else {
                SharedResultLine.Record(R.string.result_no_pours_left_after, moves)
            },
            onDismiss = { showResult = false },
            onPlayAgain = {
                showResult = false
                selectedTube = null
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

/** Splits flattened [flat] contents into tubes of the given [lens] (bottom unit first each). */
private fun partitionTubes(flat: List<UByte>, lens: List<UByte>): List<List<Int>> {
    var offset = 0
    return lens.map { len ->
        val start = offset.coerceAtMost(flat.size)
        val end = (offset + len.toInt()).coerceAtMost(flat.size).coerceAtLeast(start)
        offset += len.toInt()
        flat.subList(start, end).map { it.toInt() }
    }
}

private fun legalTargetsFor(selectedTube: Int?, legalMoves: List<UInt>): Set<Int> {
    if (selectedTube == null) return emptySet()
    return legalMoves
        .map { it.toInt() }
        .filter { (it shr 4) == selectedTube }
        .map { it and 0xF }
        .toSet()
}

private fun isCompleteTube(tube: List<Int>, capacity: Int): Boolean = tube.isNotEmpty() && tube.size == capacity && tube.all { it == tube.first() }

/**
 * Upward travel of a selected tube (`graphicsLayer` translationY in
 * [TubeColumn]). Named once so the lift itself and the headroom reserved
 * for it in [TubeBoard] cannot drift apart.
 */
private val TubeSelectionLift = 14.dp

@Composable
private fun TubeBoard(
    tubes: List<List<Int>>,
    capacity: Int,
    selectedTube: Int?,
    legalTargets: Set<Int>,
    canPlay: Boolean,
    onTubeTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val tubeCount = tubes.size.coerceAtLeast(1)
        // Row choice from the measured board (inside the surface padding):
        //   singleRowTubeAspect = boardHeight / (boardWidth / tubeCount)
        // i.e. how tall each tube would be stretched if all tubes shared
        // one row. Use ONE row when that aspect is <= 4.5 OR the board is
        // short relative to its width (boardHeight < boardWidth * 0.75);
        // otherwise use TWO balanced rows (ceil(n / 2) per row: 4+3 for
        // Medium, 3+2 for Easy, 5+4 for Hard), so both rows fill the
        // width evenly instead of the old ragged 5+2 chunking. Worked
        // examples (inner board size, surface padding excluded):
        //  - phone portrait 371x604, Medium (7): aspect ~11 -> 2 rows 4+3
        //  - phone portrait 371x500 (Easy height-capped), Easy (5):
        //    aspect ~6.7 -> 2 rows 3+2
        //  - landscape phone 541x315, Medium (7): aspect ~4.1 -> 1 row;
        //    Easy (5): aspect ~2.9 -> 1 row; Hard (9): aspect ~5.2 but
        //    315 < 541 * 0.75 -> 1 row (each tube still ~53dp wide)
        //  - fold 760x760, Medium (7): aspect ~7 -> 2 rows 4+3;
        //    Easy (5): aspect ~5 -> 2 rows 3+2
        val boardWidthValue = maxWidth.value
        val boardHeightValue = maxHeight.value
        val measurable = boardWidthValue > 0f && boardHeightValue > 0f &&
            boardWidthValue.isFinite() && boardHeightValue.isFinite()
        val singleRowTubeAspect = if (measurable) {
            boardHeightValue / (boardWidthValue / tubeCount)
        } else {
            Float.POSITIVE_INFINITY
        }
        val useSingleRow = tubeCount == 1 ||
            singleRowTubeAspect <= 4.5f ||
            (measurable && boardHeightValue < boardWidthValue * 0.75f)
        val rowCount = if (useSingleRow) 1 else 2
        val perRow = (tubeCount + rowCount - 1) / rowCount
        val rows = tubes.chunked(perRow)
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            // Lift headroom (all sizes): empty, non-clickable space above
            // the first row so a selected tube + its label, lifted by
            // TubeSelectionLift, stay fully inside the surface clip. This
            // spacer is lift + 8dp clearance; the surface's own 8dp
            // padding sits outside it, and the first tube top is a label
            // + gap below it, so the space above the tube totals at
            // least lift + labelHeight + 8dp. It sits before/outside the
            // tube rows, so it never steals tube taps.
            Spacer(Modifier.fillMaxWidth().height(TubeSelectionLift + Tokens.Space.s))
            rows.forEachIndexed { rowIndex, row ->
                Row(
                    Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    row.forEachIndexed { colInRow, tube ->
                        val tubeIndex = rowIndex * perRow + colInRow
                        TubeColumn(
                            tubeIndex = tubeIndex,
                            tube = tube,
                            capacity = capacity,
                            isSelected = selectedTube == tubeIndex,
                            isLegalTarget = tubeIndex in legalTargets,
                            isComplete = isCompleteTube(tube, capacity),
                            canPlay = canPlay,
                            onTap = { onTubeTap(tubeIndex) },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                    // Keep tube widths identical on a short last row.
                    repeat(perRow - row.size) {
                        Spacer(Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
    }
}

@Composable
private fun TubeColumn(
    tubeIndex: Int,
    tube: List<Int>,
    capacity: Int,
    isSelected: Boolean,
    isLegalTarget: Boolean,
    isComplete: Boolean,
    canPlay: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    val lift by animateFloatAsState(
        targetValue = if (isSelected && !reduceMotion) 1f else 0f,
        animationSpec = tween(Tokens.Motion.standardMs),
        label = "tubeLift",
    )
    val liftPx = with(LocalDensity.current) { -TubeSelectionLift.toPx() } * lift
    val borderColor = when {
        isSelected -> scheme.primary
        isComplete -> scheme.tertiary
        isLegalTarget -> scheme.primary.copy(alpha = 0.65f)
        else -> scheme.onSurfaceVariant.copy(alpha = 0.55f)
    }
    val baseDescription = tubeDescription(tubeIndex, tube, isComplete)
    // Selected was lift/border only; say it on the node itself.
    val description = when {
        isSelected -> baseDescription + stringResource(R.string.common_selected_suffix)
        isLegalTarget -> baseDescription + stringResource(R.string.watersort_a11y_tube_legal_suffix)
        else -> baseDescription
    }
    val tubeShape = RoundedCornerShape(
        topStart = 6.dp,
        topEnd = 6.dp,
        bottomStart = 14.dp,
        bottomEnd = 14.dp,
    )

    Column(
        modifier
            .clickable(enabled = canPlay, role = Role.Button, onClick = onTap)
            .semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The name plaque sits above its tube and lifts with it, so the
        // selected tube never rises over (and hides) its own label.
        // Clickable + semantics stay on the outer Column exactly as
        // before (the label Text itself has no click handling), and the
        // graphicsLayer is on this inner Column, a descendant of the
        // clickable node, as it was on the tube Box before. TubeBoard
        // reserves TubeSelectionLift + 8dp above the first row so the
        // lifted plaque + tube top stay inside the surface clip.
        // Pour-landing settle: pops when this tube's contents change
        // (source drains, destination fills) on top of the lift layer.
        Column(
            Modifier
                .fillMaxSize()
                .settlePop(settleKey = tube, fromScale = 0.94f)
                .graphicsLayer { translationY = liftPx },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.watersort_tube_label, tubeIndex + 1),
                style = MaterialTheme.typography.labelMedium,
                color = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = Tokens.Space.xs),
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(tubeShape)
                    // Sunken well tone, not `surface`: the page/board is also
                    // `surface`, so in light theme an empty tube would wash
                    // out to nothing behind its border.
                    .background(scheme.surfaceContainerHighest),
            ) {
                // Liquid fills the clipped tube from the bottom with no
                // padding or inter-segment spacing: weights total `capacity`
                // (one per slot), so each segment is exactly 1/capacity of the
                // tube height and the segments sum to filledSlots/capacity,
                // anchored at the bottom by the empty space above them.
                // Bottom corners are rounded by this Box's tubeShape clip;
                // only the top segment rounds its top corners (meniscus) —
                // every other segment is a plain rectangle flush with its
                // neighbours above and below.
                val filledSlots = tube.size.coerceIn(0, capacity)
                val emptySlots = capacity - filledSlots
                Column(Modifier.fillMaxSize()) {
                    if (emptySlots > 0) {
                        Spacer(Modifier.weight(emptySlots.toFloat()).fillMaxWidth())
                    }
                    // Top slot first; tube units are bottom-up.
                    for (slot in (filledSlots - 1) downTo 0) {
                        val isTopSegment = slot == filledSlots - 1
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clip(
                                    if (isTopSegment) {
                                        RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
                                    } else {
                                        RectangleShape
                                    },
                                )
                                .background(tubeColor(tube[slot])),
                        )
                    }
                }
                // Glass outline over the liquid, so flush segments that reach
                // the tube walls/bottom (rounded by the clip above) do not
                // paint over the border.
                Box(
                    Modifier
                        .fillMaxSize()
                        .border(if (isSelected || isComplete) 2.5.dp else 1.5.dp, borderColor, tubeShape),
                )
            }
        }
    }
}

@Composable
private fun tubeDescription(tubeIndex: Int, tube: List<Int>, isComplete: Boolean): String {
    if (tube.isEmpty()) return stringResource(R.string.watersort_a11y_tube_empty, tubeIndex + 1)
    var contents = ""
    for ((index, colorId) in tube.withIndex()) {
        if (index > 0) contents += ", "
        contents += tubeColorName(colorId)
    }
    return if (isComplete) {
        stringResource(R.string.watersort_a11y_tube_completed, tubeIndex + 1, contents)
    } else {
        stringResource(R.string.watersort_a11y_tube_contents, tubeIndex + 1, contents, tubeColorName(tube.last()))
    }
}

private val TubePalette = listOf(
    Color(0xFFE5533A),
    Color(0xFFF08A3C),
    Color(0xFFEBC84F),
    Color(0xFF2E9E5B),
    Color(0xFF2E5BD4),
    Color(0xFF8549CC),
    Color(0xFFCC3580),
    Color(0xFF0B7E74),
)

private val TubeColorRes = listOf(
    R.string.common_color_red,
    R.string.common_color_orange,
    R.string.common_color_yellow,
    R.string.common_color_green,
    R.string.common_color_blue,
    R.string.common_color_purple,
    R.string.common_color_pink,
    R.string.common_color_teal,
)

private fun tubeColor(colorId: Int): Color = TubePalette[colorId % TubePalette.size]

@Composable
private fun tubeColorName(colorId: Int): String = stringResource(TubeColorRes[colorId % TubeColorRes.size])

/**
 * Landing settle (H54 card pattern, copied screen-locally): snaps to
 * [fromScale] whenever [settleKey] changes and springs back to 1f with
 * [VaultMotion.piece]; [lifted] raises the piece while selected. With
 * Reduce Motion both settle and lift snap.
 */
@Composable
private fun Modifier.settlePop(
    settleKey: Any?,
    lifted: Boolean = false,
    fromScale: Float = 0.9f,
    playSettle: Boolean = true,
): Modifier {
    val reduceMotion = LocalReduceMotion.current
    val settle = remember { Animatable(1f) }
    LaunchedEffect(settleKey) {
        if (!playSettle || reduceMotion) {
            settle.snapTo(1f)
        } else {
            settle.snapTo(fromScale)
            settle.animateTo(1f, VaultMotion.piece())
        }
    }
    val lift by animateFloatAsState(
        targetValue = if (lifted && !reduceMotion) 1f else 0f,
        animationSpec = tween(Tokens.Motion.quickMs),
        label = "settlePopLift",
    )
    val liftPx = with(LocalDensity.current) { (-4).dp.toPx() } * lift
    return this.graphicsLayer {
        scaleX = settle.value * (1f + 0.07f * lift)
        scaleY = settle.value * (1f + 0.07f * lift)
        translationY = liftPx
    }
}
