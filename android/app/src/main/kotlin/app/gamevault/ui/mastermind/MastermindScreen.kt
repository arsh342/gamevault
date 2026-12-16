package app.gamevault.ui.mastermind

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** Pegs in a Mastermind code (mirrors the core's `CODE_LEN`). */
private const val CODE_PEGS = 4

/** Fixed peg palette by colour index 0–5 (spec: defined in the screen file). */
private val MastermindPegColors = listOf(
    Color(0xFFE53935), // red
    Color(0xFFFB8C00), // orange
    Color(0xFFFDD835), // yellow
    Color(0xFF43A047), // green
    Color(0xFF1E88E5), // blue
    Color(0xFF8E24AA), // purple
)

private fun pegColor(colour: Int): Color = MastermindPegColors[Math.floorMod(colour, MastermindPegColors.size)]

/** Spoken name for a peg colour, or `empty` for an unfilled slot. */
@Composable
private fun pegName(colour: Int?): String = colour?.let {
    stringResource(mastermindColorResIds[Math.floorMod(it, mastermindColorResIds.size)])
} ?: stringResource(R.string.cell_empty)

/**
 * The result-sheet line naming the revealed code. Built at composition so
 * each colour name resolves via `mastermind_color_*` before formatting;
 * [codeIndices] come from the VM (`mastermindCodeColorIndices`).
 */
@Composable
private fun mastermindCodeResultLine(codeIndices: List<Int>, guesses: Int): SharedResultLine {
    val args = codeIndices.map { stringResource(mastermindColorResIds[it]) as Any } + guesses
    return SharedResultLine.Record(R.string.mastermind_result_code_was_guesses, *args.toTypedArray())
}

/**
 * Mastermind (one-seat turn game): past guesses show as rows of four pegs
 * with black/white feedback pegs, and the current row is edited by tapping
 * a slot to cycle its colour forward (long-press cycles back) through the
 * six-colour palette, then submitting the completed row.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MastermindScreen(
    vm: TurnGameViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.Mastermind
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    // Flattened board fields: 4 colours per guess, black+white per guess.
    val guesses = board.guesses.map { it.toUByte() }.chunked(CODE_PEGS)
    val feedbackPairs = board.feedback.map { it.toUByte() }.chunked(2)
    val guessesUsed = guesses.size
    val maxGuesses = board.maxGuesses.toInt().coerceAtLeast(1)
    val guessesLeft = (maxGuesses - guessesUsed).coerceAtLeast(0)

    val statusText = when {
        over && snapshot.outcome is GameOutcome.Won -> stringResource(R.string.mastermind_status_guesses_left_won, guessesLeft)
        over -> stringResource(R.string.mastermind_status_guesses_left_out, guessesLeft)
        else -> stringResource(R.string.mastermind_status_guesses_left, guessesLeft)
    }

    // The result sheet rises a moment after the last guess lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    // The in-progress row, one colour index per slot (null = empty). Keyed
    // by revision, so submitting, undoing or restarting starts a fresh row.
    val draftState = remember(snapshot.revision) {
        mutableStateOf(List<Int?>(CODE_PEGS) { null })
    }
    val draft = draftState.value
    // Peg cycling is a local draft edit (no VM action until Submit), so
    // each cycle ticks here; Submit itself is cued by the VM outcome.
    val tactile = LocalTactileFeedback.current
    val cycleSlot: (Int, Int) -> Unit = { position, delta ->
        if (!over) {
            tactile.select()
            val updated = draftState.value.toMutableList()
            val existing = updated[position]
            updated[position] = if (existing == null) {
                if (delta >= 0) 0 else MastermindPegColors.lastIndex
            } else {
                Math.floorMod(existing + delta, MastermindPegColors.size)
            }
            draftState.value = updated
        }
    }
    val submitGuess: () -> Unit = {
        val current = draftState.value
        if (!over && current.all { it != null }) {
            val code = current.fold(0) { packed, colour ->
                packed * MastermindPegColors.size + (colour ?: 0)
            }
            vm.play(code)
        }
    }

    val statusLine: @Composable () -> Unit = {
        Text(
            statusText,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    val editor: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CurrentRowEditor(draft, enabled = !over, onCycle = cycleSlot)
            if (draft.all { it == null }) {
                Text(
                    stringResource(R.string.mastermind_tap_peg_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PaletteLegend()
            SubmitButton(
                enabled = !over && draft.all { it != null },
                onSubmit = submitGuess,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            )
        }
    }
    val revealedCode: @Composable () -> Unit = {
        if (board.code.size == CODE_PEGS) {
            RevealedCodeRow(board.code.map { it.toUByte() }, Modifier.fillMaxWidth())
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
    ) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.mastermind_caption_pegs_guesses, CODE_PEGS, guessesLeft),
            onClose = onClose,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
            showActions = false,
            actions = {
                if (wide600) {
                    ActionDock(
                        canUndo = snapshot.canUndo,
                        canRestart = snapshot.moveCount > 0u,
                        onUndo = vm::undo,
                        onRestart = vm::restart,
                        onNewSetup = onNewSetup,
                    )
                }
            },
        )
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                )
                .then(if (wide600) Modifier else Modifier.widthIn(max = 600.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (maxHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open):
                // history left, editor right.
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HistoryRows(
                        guesses,
                        feedbackPairs,
                        Modifier.weight(1f).fillMaxHeight(),
                    )
                    Column(
                        Modifier.widthIn(max = 340.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        statusLine()
                        if (!over) editor() else revealedCode()
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    statusLine()
                    HistoryRows(
                        guesses,
                        feedbackPairs,
                        Modifier.weight(1f).fillMaxWidth(),
                    )
                    if (!over) editor() else revealedCode()
                }
            }
        }
        if (!wide600) {
            Box(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                ActionDock(
                    canUndo = snapshot.canUndo,
                    canRestart = snapshot.moveCount > 0u,
                    onUndo = vm::undo,
                    onRestart = vm::restart,
                    onNewSetup = onNewSetup,
                )
            }
        }
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            status = when (snapshot.outcome) {
                is GameOutcome.Won -> ResultStatus.WON
                is GameOutcome.Lost -> ResultStatus.LOST
                GameOutcome.Draw -> ResultStatus.DRAW
                GameOutcome.Ongoing -> ResultStatus.GAME_OVER
            },
            line = if (board.code.size == CODE_PEGS) {
                mastermindCodeResultLine(
                    mastermindCodeColorIndices(board.code.map { it.toUByte() }),
                    snapshot.moveCount.toInt(),
                )
            } else {
                resultLine ?: SharedResultLine.Record(R.string.result_game_complete_guesses_used, snapshot.moveCount.toInt())
            },
            onDismiss = { showResult = false },
            onPlayAgain = {
                showResult = false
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

/** Submitted guesses, oldest first, each row with its black/white pegs. */
@Composable
private fun HistoryRows(
    guesses: List<List<UByte>>,
    feedbackPairs: List<List<UByte>>,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    LaunchedEffect(guesses.size) {
        if (guesses.isNotEmpty()) scroll.scrollTo(scroll.maxValue)
    }
    Column(
        modifier.verticalScroll(scroll),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (guesses.isEmpty()) {
            Text(
                stringResource(R.string.mastermind_no_guesses_yet),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        guesses.forEachIndexed { rowIndex, guess ->
            val pair = feedbackPairs.getOrElse(rowIndex) { emptyList() }
            val black = pair.getOrElse(0) { 0.toUByte() }.toInt()
            val white = pair.getOrElse(1) { 0.toUByte() }.toInt()
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${rowIndex + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(20.dp),
                )
                guess.forEachIndexed { position, colour ->
                    val colourIndex = colour.toInt()
                    Peg(
                        color = pegColor(colourIndex),
                        description = stringResource(R.string.mastermind_position_description, position + 1, pegName(colourIndex)),
                        modifier = Modifier.size(64.dp),
                    )
                }
                FeedbackPegs(black, white, Modifier.padding(start = 4.dp))
            }
        }
    }
}

/** One submitted peg: a coloured circle labelled by its slot and colour. */
@Composable
private fun Peg(color: Color, description: String, modifier: Modifier = Modifier) {
    // Placed-peg pop: history/revealed pegs settle when their colour lands.
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val pegPop = remember { Animatable(1f) }
    LaunchedEffect(color) {
        if (!reduceMotionNow.value) {
            pegPop.snapTo(0.75f)
            pegPop.animateTo(1f, VaultMotion.piece())
        } else {
            pegPop.snapTo(1f)
        }
    }
    Box(
        modifier
            .graphicsLayer {
                scaleX = pegPop.value
                scaleY = pegPop.value
            }
            .background(color, CircleShape)
            .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .semantics { contentDescription = description },
    )
}

/** A black/white feedback summary as a 2×2 grid of small pegs. */
@Composable
private fun FeedbackPegs(black: Int, white: Int, modifier: Modifier = Modifier) {
    val feedbackDescription = stringResource(R.string.mastermind_feedback_description, black, white)
    Column(
        modifier.semantics { contentDescription = feedbackDescription },
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        repeat(2) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(2) { col ->
                    val index = row * 2 + col
                    val fill = when {
                        index < black -> Color(0xFF212121)
                        index < black + white -> Color.White
                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                    }
                    Box(
                        Modifier
                            .size(18.dp)
                            .background(fill, CircleShape)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .clearAndSetSemantics {},
                    )
                }
            }
        }
    }
}

/** The revealed code, shown once the game is over. */
@Composable
private fun RevealedCodeRow(code: List<UByte>, modifier: Modifier = Modifier) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.mastermind_code_label),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        code.forEachIndexed { position, colour ->
            val colourIndex = colour.toInt()
            Peg(
                color = pegColor(colourIndex),
                description = stringResource(R.string.mastermind_position_description, position + 1, pegName(colourIndex)),
                modifier = Modifier.size(64.dp),
            )
        }
    }
}

/**
 * The row being edited: tap a slot to cycle its colour forward through
 * the palette, long-press to cycle back. An unset slot starts at the
 * first colour on tap, the last on long-press.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CurrentRowEditor(
    draft: List<Int?>,
    enabled: Boolean,
    onCycle: (position: Int, delta: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Fill the available width (up to 92dp pegs) instead of a fixed
        // 48dp row centred in a much wider screen.
        val pegSize = ((maxWidth - 30.dp) / 4).coerceIn(40.dp, 92.dp)
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            draft.forEachIndexed { position, colourIndex ->
                val fill = colourIndex?.let(::pegColor)
                    ?: MaterialTheme.colorScheme.surfaceContainerHighest
                val positionDescription = stringResource(
                    R.string.mastermind_position_description,
                    position + 1,
                    pegName(colourIndex),
                )
                val longPressLabel = stringResource(R.string.mastermind_long_press_change_back)
                // Draft-peg pop when a cycle changes this slot's colour.
                val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
                val draftPop = remember { Animatable(1f) }
                var prevColour by remember { mutableStateOf(colourIndex) }
                LaunchedEffect(colourIndex) {
                    val wasColour = prevColour
                    prevColour = colourIndex
                    if (wasColour != colourIndex && !reduceMotionNow.value) {
                        draftPop.snapTo(0.75f)
                        draftPop.animateTo(1f, VaultMotion.piece())
                    }
                }
                Box(
                    Modifier
                        .size(pegSize)
                        .graphicsLayer {
                            scaleX = draftPop.value
                            scaleY = draftPop.value
                        }
                        .background(fill, CircleShape)
                        .border(
                            if (colourIndex == null) 1.5.dp else 2.dp,
                            MaterialTheme.colorScheme.outlineVariant,
                            CircleShape,
                        )
                        .combinedClickable(
                            enabled = enabled,
                            onClick = { onCycle(position, 1) },
                            onLongClick = { onCycle(position, -1) },
                        )
                        .semantics {
                            contentDescription = positionDescription
                            if (enabled) {
                                // Long-press cycles back; expose it as a
                                // state description plus a custom action so
                                // it is discoverable without the gesture.
                                stateDescription = longPressLabel
                                customActions =
                                    listOf(
                                        CustomAccessibilityAction(longPressLabel) {
                                            onCycle(position, -1)
                                            true
                                        },
                                    )
                            }
                        },
                )
            }
        }
    }
}

/** The six colours a peg cycles through, in cycle order. */
@Composable
private fun PaletteLegend(modifier: Modifier = Modifier) {
    val colorNames = mastermindColorResIds.map { stringResource(it) }
    val description = stringResource(R.string.mastermind_colors_in_order, colorNames.joinToString(", "))
    Row(
        modifier.semantics(mergeDescendants = true) { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MastermindPegColors.forEach { colour ->
            Box(
                Modifier
                    .size(24.dp)
                    .background(colour, CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    .clearAndSetSemantics {},
            )
        }
    }
}

@Composable
private fun SubmitButton(enabled: Boolean, onSubmit: () -> Unit, modifier: Modifier = Modifier) {
    val submitLabel = stringResource(R.string.mastermind_submit_guess)
    Button(
        onClick = onSubmit,
        enabled = enabled,
        modifier = modifier.semantics { contentDescription = submitLabel },
        shape = CircleShape,
    ) { Text(submitLabel) }
}
